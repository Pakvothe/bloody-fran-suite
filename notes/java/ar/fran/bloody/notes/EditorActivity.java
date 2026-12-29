package ar.fran.bloody.notes;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.util.Calendar;
import java.util.GregorianCalendar;

/** One note. It saves by itself while being written and always before leaving the screen. */
public final class EditorActivity extends BloodyActivity {
    static final String ID = "id", KIND = "kind";
    /** Saved this long after the writing stops, and at least this often while it does not. */
    private static final long PAUSE_MS = 700, LONGEST_MS = 5000;

    /** What survives turning the phone: the history, and the text as it was when the note was opened. */
    private static final class Kept {
        UndoStack undo;
        String openedBody;
        int openedKind;
    }

    private Store store;
    private Note note;
    private Kept kept;
    private String savedBody;
    private int savedKind;
    /** The note was trashed or deleted from here: nothing more to save. */
    private boolean gone;
    private boolean readOnly, loading;

    private View screen;
    private EditText text;
    private Checklist list;
    private TextView info;
    private ImageButton undoKey, redoKey, pinKey, bellKey;
    private Dialog dialog;
    private final Runnable autosave = this::step;
    /** When the oldest change not yet saved was typed; 0 when there is none. */
    private long typedSince;
    private boolean resumed;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = Store.get(this);
        Intent intent = getIntent();
        long id = saved != null ? saved.getLong(ID) : intent.getLongExtra(ID, 0);
        int kind = saved != null ? saved.getInt(KIND) : intent.getIntExtra(KIND, Note.TEXT);
        String shared = saved == null && Intent.ACTION_SEND.equals(intent.getAction())
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0 ? shared(intent) : null;
        if (Intent.ACTION_SEND.equals(intent.getAction()) && shared == null && id == 0) {
            finish();
            return;
        }
        if (id != 0) {
            long wanted = id;
            note = store.sync(() -> store.note(wanted));
            if (note == null) {
                Toast.makeText(this, R.string.not_found, Toast.LENGTH_SHORT).show();
                gone = true;
                finish();
                return;
            }
        } else {
            note = new Note();
            note.kind = kind;
            note.created = note.updated = System.currentTimeMillis();
        }
        readOnly = note.trashed != 0;
        savedBody = note.body;
        savedKind = note.kind;
        kept = (Kept) getLastNonConfigurationInstance();
        if (kept == null || !kept.undo.body.equals(note.body)) {
            kept = new Kept();
            kept.undo = new UndoStack(note.body, note.kind);
            kept.openedBody = note.body;
            kept.openedKind = note.kind;
        }
        setScreen(build());
        show(note.body, note.kind);
        if (shared != null) {
            apply(shared, Note.TEXT);
            persist(true);
        }
        boolean fresh = id == 0 && shared == null;
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (fresh ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                : WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN));
        if (fresh) {
            if (note.kind == Note.LIST) list.focusStart();
            else text.requestFocus();
        } else if (saved != null && saved.getInt("cursor", -1) >= 0 && text.getVisibility() == View.VISIBLE) {
            text.requestFocus();
            text.setSelection(Math.min(saved.getInt("cursor"), text.length()));
        }
    }

    private String shared(Intent intent) {
        CharSequence body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
        if (body == null && subject == null) return null;
        String s = body == null ? "" : body.toString();
        if (subject != null && !subject.isEmpty() && !s.startsWith(subject)) s = subject + (s.isEmpty() ? "" : "\n" + s);
        if (s.length() > Note.MAX_CHARS) {
            s = s.substring(0, Note.MAX_CHARS);
            Toast.makeText(this, R.string.cut_short, Toast.LENGTH_LONG).show();
        }
        return s.trim().isEmpty() ? null : s;
    }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        screen = root;

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        bar.addView(Views.icon(this, R.drawable.ic_back, R.string.back, v -> finish()));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (readOnly) {
            bar.addView(Views.icon(this, R.drawable.ic_restore, R.string.restore, v -> {
                store.async(() -> store.restore(note.id));
                gone = true;
                finish();
            }));
            bar.addView(Views.icon(this, R.drawable.ic_delete, R.string.delete_forever, v -> confirmDelete()));
        } else {
            undoKey = Views.icon(this, R.drawable.ic_undo, R.string.undo, v -> travel(false));
            redoKey = Views.icon(this, R.drawable.ic_redo, R.string.redo, v -> travel(true));
            pinKey = Views.icon(this, R.drawable.ic_pin, R.string.pin, v -> {
                note.pinned = !note.pinned;
                boolean on = note.pinned;
                if (note.id != 0) store.async(() -> store.pin(note.id, on));
                refresh();
            });
            bellKey = Views.icon(this, R.drawable.ic_bell, R.string.reminder, v -> reminder());
            bar.addView(undoKey);
            bar.addView(redoKey);
            bar.addView(pinKey);
            bar.addView(bellKey);
            bar.addView(Views.icon(this, R.drawable.ic_more, R.string.more, this::menu));
        }
        root.addView(new Views.Column(this, bar), -1, -2);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        info = Ui.text(this, "", 13, R.color.text_dim);
        info.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 4));
        page.addView(info, -1, -2);

        text = new EditText(this);
        text.setBackground(null);
        text.setSaveEnabled(false);
        text.setGravity(Gravity.TOP | Gravity.START);
        text.setTextColor(getColor(R.color.text));
        text.setHintTextColor(getColor(R.color.text_dim));
        text.setTextSize(17);
        text.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 32));
        text.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        if (readOnly) {
            text.setKeyListener(null);
            text.setTextIsSelectable(true);
        } else {
            text.setHint(R.string.note_hint);
        }
        Views.tappableLinks(text);
        text.setOnFocusChangeListener((v, has) -> {
            if (!has) Views.linkify(text);
        });
        text.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (!loading) typed();
            }
        });
        page.addView(text, new LinearLayout.LayoutParams(-1, 0, 1));

        list = new Checklist(this, new Checklist.Listener() {
            @Override public void before() {
                record();
            }

            @Override public void changed(boolean step) {
                if (step) step();
                else typed();
            }
        });
        page.addView(list, -1, -2);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(new Views.Column(this, page), -1, -2);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    // What is on screen

    /** A trashed list, and one too long for rows, are shown as text. */
    private void show(String body, int kind) {
        loading = true;
        boolean rows = kind == Note.LIST && !readOnly && list.load(body);
        list.setVisibility(rows ? View.VISIBLE : View.GONE);
        text.setVisibility(rows ? View.GONE : View.VISIBLE);
        if (!rows) {
            String shown = body;
            if (readOnly && kind == Note.LIST) {
                String plain = Core.run(Core.LIST_TO_TEXT, body);
                if (plain != null) shown = plain;
            }
            // A filter also cuts what setText gets, so it never goes below what is already there.
            text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(Math.max(Note.MAX_CHARS, shown.length()))});
            text.setText(shown);
            // After the first frame: looking for phone numbers in a long text takes a while.
            text.post(() -> Views.linkify(text));
        }
        loading = false;
        refresh();
    }

    /** The text as it would be saved. */
    private String current() {
        if (readOnly) return note.body;
        if (list.getVisibility() == View.VISIBLE) {
            String s = list.body();
            return s != null ? s : savedBody;
        }
        return text.getText().toString();
    }

    private void refresh() {
        StringBuilder line = new StringBuilder();
        if (note.remind.length() > 0 && !readOnly) {
            line.append("⏰ ").append(DateUtils.formatDateTime(this, note.nextAt,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL));
            if (note.repeat != 0) line.append(" · ").append(getString(note.repeat == 1 ? R.string.daily : R.string.weekly));
            line.append("\n");
        }
        if (readOnly) line.append(getString(R.string.in_trash));
        else if (note.id != 0) {
            line.append(getString(R.string.edited, DateUtils.formatDateTime(this, note.updated,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL)));
        }
        info.setText(line.toString().trim());
        info.setVisibility(info.length() > 0 ? View.VISIBLE : View.GONE);
        screen.setBackgroundColor(MainActivity.tint(this, R.color.bg, note.color, 0.12f));
        if (readOnly) return;
        Views.enable(undoKey, kept.undo.canUndo() || !current().equals(kept.undo.body));
        Views.enable(redoKey, kept.undo.canRedo());
        pinKey.setImageResource(note.pinned ? R.drawable.ic_pinned : R.drawable.ic_pin);
        pinKey.setImageTintList(ColorStateList.valueOf(getColor(note.pinned ? R.color.accent : R.color.text)));
        pinKey.setSelected(note.pinned);
        pinKey.setContentDescription(getString(note.pinned ? R.string.unpin : R.string.pin));
        bellKey.setImageTintList(ColorStateList.valueOf(getColor(note.remind.isEmpty() ? R.color.text : R.color.accent)));
    }

    // History and saving

    private void typed() {
        long now = android.os.SystemClock.uptimeMillis();
        if (typedSince == 0) {
            typedSince = now;
            Views.enable(undoKey, true);
        }
        text.removeCallbacks(autosave);
        text.postDelayed(autosave, Math.max(0, Math.min(PAUSE_MS, typedSince + LONGEST_MS - now)));
    }

    /** Puts what was typed into the history and returns the text, which is read from the screen only once. */
    private String record() {
        typedSince = 0;
        String body = current();
        kept.undo.record(body, note.kind);
        return body;
    }

    /** One entry in the history, and on disk. */
    private void step() {
        text.removeCallbacks(autosave);
        persist(record(), false);
        Views.enable(undoKey, kept.undo.canUndo());
        Views.enable(redoKey, kept.undo.canRedo());
    }

    private void travel(boolean forward) {
        text.removeCallbacks(autosave);
        record();
        int at = forward ? kept.undo.redo() : kept.undo.undo();
        if (at < 0) return;
        note.kind = kept.undo.kind;
        show(kept.undo.body, note.kind);
        if (text.getVisibility() == View.VISIBLE) {
            text.requestFocus();
            text.setSelection(Math.min(at, text.length()));
        }
        persist(false);
    }

    /** Replaces the whole note, as one step that can be undone. */
    private void apply(String body, int kind) {
        note.kind = kind;
        kept.undo.record(body, kind);
        show(body, kind);
    }

    private boolean dirty(String body) {
        return !readOnly && !gone && (note.kind != savedKind || !body.equals(savedBody));
    }

    private void persist(boolean wait) {
        persist(current(), wait);
    }

    private void persist(String body, boolean wait) {
        if (dirty(body)) {
            int kind = note.kind;
            // A new note gets its row only once there is something in it.
            boolean isNew = note.id == 0;
            if (!isNew || !Note.blank(body, kind)) {
                savedBody = body;
                savedKind = kind;
                note.updated = System.currentTimeMillis();
                Note copy = new Note();
                copy.body = body;
                copy.kind = kind;
                copy.color = note.color;
                copy.pinned = note.pinned;
                copy.archived = note.archived;
                copy.created = note.created;
                copy.updated = note.updated;
                Runnable write = () -> {
                    try {
                        copy.id = note.id;
                        note.id = store.saveContent(copy);
                    } catch (RuntimeException e) {
                        android.util.Log.e("notes", "save failed", e);
                        runOnUiThread(() -> {
                            savedBody = null;
                            Toast.makeText(getApplicationContext(), R.string.save_failed, Toast.LENGTH_LONG).show();
                        });
                    }
                };
                if (wait || isNew) {
                    store.sync(() -> {
                        write.run();
                        return null;
                    });
                    note.body = body;
                    return;
                }
                note.body = body;
                store.async(write);
            }
        }
        // Whatever was queued has to be on disk before the process may be killed.
        if (wait) store.sync(() -> null);
    }

    @Override protected void onResume() {
        super.onResume();
        // The first time, it was read a moment ago.
        boolean again = resumed;
        resumed = true;
        if (!again || note == null || gone || note.id == 0 || dirty(current())) return;
        // It may have changed elsewhere: another screen of this note, or its alarm.
        Note fresh = store.sync(() -> store.note(note.id));
        if (fresh == null || (fresh.trashed != 0) != readOnly) {
            gone = true;
            finish();
            return;
        }
        if (fresh.body.equals(savedBody) && fresh.kind == savedKind) {
            note = fresh;
            refresh();
        } else {
            note = fresh;
            savedBody = fresh.body;
            savedKind = fresh.kind;
            kept.undo = new UndoStack(fresh.body, fresh.kind);
            show(fresh.body, fresh.kind);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        if (note == null || gone || readOnly) return;
        text.removeCallbacks(autosave);
        String body = record();
        if (isFinishing() && Note.blank(body, note.kind)) {
            discard();
            return;
        }
        persist(body, true);
    }

    /** Empty notes are not kept. One emptied just now goes to the trash with the text it had. */
    private void discard() {
        gone = true;
        boolean had = !Note.blank(kept.openedBody, kept.openedKind);
        String body = kept.openedBody;
        int kind = kept.openedKind;
        store.sync(() -> {
            if (note.id == 0) return null;
            if (had) {
                note.body = body;
                note.kind = kind;
                store.saveContent(note);
                store.trash(note.id);
            } else {
                store.delete(note.id);
            }
            return null;
        });
        if (had) Toast.makeText(getApplicationContext(), R.string.moved_to_trash, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (note == null) return;
        out.putLong(ID, note.id);
        out.putInt(KIND, note.kind);
        out.putInt("cursor", text.hasFocus() ? text.getSelectionStart() : -1);
    }

    @Override public Object onRetainNonConfigurationInstance() { return kept; }

    @Override protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }

    // Actions

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, note.kind == Note.LIST ? R.string.to_text : R.string.to_list);
        m.getMenu().add(0, 2, 0, R.string.color);
        m.getMenu().add(0, 3, 0, note.archived ? R.string.unarchive : R.string.archive);
        m.getMenu().add(0, 4, 0, R.string.share);
        m.getMenu().add(0, 5, 0, R.string.delete);
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: convert(); break;
                case 2: pickColor(); break;
                case 3: archive(); break;
                case 4: share(); break;
                default: trash(); break;
            }
            return true;
        });
        m.show();
    }

    private void convert() {
        step();
        boolean toList = note.kind != Note.LIST;
        String out = Core.run(toList ? Core.TEXT_TO_LIST : Core.LIST_TO_TEXT, current());
        if (out == null) return;
        if (toList && Checklist.count(out) > Checklist.MAX_ITEMS) {
            Toast.makeText(this, R.string.too_many_items, Toast.LENGTH_SHORT).show();
            return;
        }
        apply(out, toList ? Note.LIST : Note.TEXT);
        persist(false);
        if (toList && out.isEmpty()) list.focusStart();
    }

    private void pickColor() {
        String[] names = new String[Views.COLOR_NAMES.length];
        for (int i = 0; i < names.length; i++) names[i] = getString(Views.COLOR_NAMES[i]);
        dialog = new AlertDialog.Builder(this).setTitle(R.string.color)
                .setSingleChoiceItems(names, note.color, (d, which) -> {
                    note.color = which;
                    if (note.id != 0) store.async(() -> store.color(note.id, which));
                    refresh();
                    d.dismiss();
                }).show();
    }

    private void archive() {
        step();
        note.archived = !note.archived;
        boolean on = note.archived;
        if (note.id != 0) store.async(() -> store.archive(note.id, on));
        finish();
    }

    private void share() {
        step();
        String body = current();
        if (note.kind == Note.LIST) {
            String plain = Core.run(Core.LIST_TO_TEXT, body);
            if (plain != null) body = plain;
        }
        if (body.length() > 100_000) {
            Toast.makeText(this, R.string.too_long_to_share, Toast.LENGTH_LONG).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body);
        try {
            startActivity(Intent.createChooser(send, null));
        } catch (ActivityNotFoundException e) {
            Ui.copy(this, body);
        }
    }

    private void trash() {
        text.removeCallbacks(autosave);
        record();
        if (!Note.blank(current(), note.kind)) {
            persist(true);
            store.async(() -> store.trash(note.id));
            gone = true;
            Toast.makeText(this, R.string.moved_to_trash, Toast.LENGTH_SHORT).show();
        }
        // An empty one is handled on the way out.
        finish();
    }

    private void confirmDelete() {
        dialog = new AlertDialog.Builder(this).setMessage(R.string.delete_forever_ask)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    store.async(() -> store.delete(note.id));
                    gone = true;
                    finish();
                }).show();
    }

    // Reminders

    private void reminder() {
        step();
        if (note.id == 0 || Note.blank(current(), note.kind)) {
            Toast.makeText(this, R.string.write_first, Toast.LENGTH_SHORT).show();
            return;
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(text.getWindowToken(), 0);
        if (note.remind.isEmpty()) {
            ask();
            return;
        }
        String[] options = {getString(R.string.change_reminder), getString(R.string.remove_reminder)};
        dialog = new AlertDialog.Builder(this).setTitle(R.string.reminder)
                .setItems(options, (d, which) -> {
                    if (which == 0) ask();
                    else remind("", 0);
                }).show();
    }

    private void ask() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            pickDate();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        // The reminder is kept even if the answer is no; a notice says it will stay silent.
        if (note != null && !gone) pickDate();
    }

    private void pickDate() {
        Calendar start = note.remind.isEmpty() ? null : Reminders.parse(note.remind);
        if (start == null) {
            start = new GregorianCalendar();
            start.add(Calendar.HOUR_OF_DAY, 1);
            start.set(Calendar.MINUTE, 0);
        }
        Calendar c = start;
        DatePickerDialog date = new DatePickerDialog(this, (v, year, month, day) -> {
            c.set(year, month, day);
            dialog = new TimePickerDialog(this, (t, hour, minute) -> {
                c.set(Calendar.HOUR_OF_DAY, hour);
                c.set(Calendar.MINUTE, minute);
                pickRepeat(Reminders.wall(c));
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this));
            dialog.show();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        dialog = date;
        date.show();
    }

    private void pickRepeat(String when) {
        String[] options = {getString(R.string.once), getString(R.string.daily), getString(R.string.weekly)};
        int[] chosen = {note.repeat};
        dialog = new AlertDialog.Builder(this).setTitle(R.string.repeat)
                .setSingleChoiceItems(options, chosen[0], (d, which) -> chosen[0] = which)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> remind(when, chosen[0])).show();
    }

    private void remind(String when, int repeat) {
        long id = note.id;
        boolean set = store.sync(() -> store.remind(id, when, repeat));
        Note fresh = store.sync(() -> store.note(id));
        if (fresh != null) {
            note.remind = fresh.remind;
            note.repeat = fresh.repeat;
            note.nextAt = fresh.nextAt;
        }
        if (!set) {
            Toast.makeText(this, R.string.time_passed, Toast.LENGTH_LONG).show();
        } else if (!when.isEmpty()) {
            Reminders.channel(this);
            if (!getSystemService(NotificationManager.class).areNotificationsEnabled()) {
                Toast.makeText(this, R.string.notifications_off, Toast.LENGTH_LONG).show();
            }
        }
        refresh();
    }
}
