package ar.fran.bloody.notes;

import android.Manifest;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.style.TypefaceSpan;
import android.text.style.AbsoluteSizeSpan;
import android.text.TextUtils;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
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

    private EditText text;
    private Checklist list;
    private TextView info;
    private ImageView undoKey, redoKey, pinKey, bellKey;
    private TextView remindChip;
    private AbsoluteSizeSpan titleSize;
    private TypefaceSpan titleFace;
    private Dialog picker;
    private Sheet sheet;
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

        View bar;
        if (readOnly) {
            bar = Ui.bar(this, "", v -> finish());
        } else {
            pinKey = Views.icon(this, R.drawable.ic_pin, R.string.pin, v -> {
                note.pinned = !note.pinned;
                boolean on = note.pinned;
                if (note.id != 0) store.async(() -> store.pin(note.id, on));
                refresh();
            });
            bellKey = Views.icon(this, R.drawable.ic_bell, R.string.reminder, v -> reminder());
            bar = Ui.bar(this, "", v -> finish(), pinKey, bellKey, Views.icon(this, R.drawable.b_more, R.string.b_more, v -> options()));
        }
        root.addView(new Views.Column(this, bar), -1, -2);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        remindChip = Ui.button(this, "", 14, R.color.accent, 0, null, v -> reminder());
        remindChip.setBackground(Ui.chosen(this, 999));
        remindChip.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        remindChip.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_bell, R.color.accent, 18), null, null, null);
        remindChip.setCompoundDrawablePadding(Ui.dp(this, 8));
        LinearLayout.LayoutParams chip = new LinearLayout.LayoutParams(-2, -2);
        chip.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
        page.addView(remindChip, chip);

        text = new EditText(this);
        text.setBackground(null);
        text.setSaveEnabled(false);
        text.setGravity(Gravity.TOP | Gravity.START);
        text.setTypeface(Ui.regular(this));
        text.setTextColor(getColor(R.color.text));
        text.setHintTextColor(getColor(R.color.dim));
        text.setTextSize(17);
        text.setLineSpacing(0, 1.2f);
        text.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), Ui.dp(this, 32));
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
                heading(s);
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

        // Below: when it was written, and going back and forth through the changes.
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        info = Ui.text(this, "", 13, R.color.dim);
        info.setCompoundDrawablePadding(Ui.dp(this, 8));
        foot.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        if (readOnly) {
            foot.setOrientation(LinearLayout.VERTICAL);
            foot.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 12));
            info.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            info.setGravity(Gravity.CENTER);
            info.setPadding(0, 0, 0, Ui.dp(this, 8));
            foot.addView(Ui.primary(this, getString(R.string.restore), v -> {
                store.async(() -> store.restore(note.id));
                gone = true;
                finish();
            }), -1, -2);
            TextView delete = Ui.button(this, getString(R.string.delete_forever), 15, R.color.danger, 0, null, v -> confirmDelete());
            delete.setTypeface(Ui.strong(this));
            delete.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.b_delete, R.color.danger, 20), null, null, null);
            delete.setCompoundDrawablePadding(Ui.dp(this, 8));
            delete.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
            l.gravity = Gravity.CENTER_HORIZONTAL;
            foot.addView(delete, l);
        } else {
            undoKey = Views.icon(this, R.drawable.ic_undo, R.string.undo, v -> travel(false));
            redoKey = Views.icon(this, R.drawable.ic_redo, R.string.redo, v -> travel(true));
            foot.addView(undoKey);
            foot.addView(redoKey);
        }
        root.addView(new Views.Column(this, foot), -1, -2);
        return root;
    }

    /** The first line is the title of the note, and looks it. */
    private void heading(Editable s) {
        int end = TextUtils.indexOf(s, '\n');
        if (end < 0) end = s.length();
        if (titleSize == null) {
            titleSize = new AbsoluteSizeSpan(22, true);
            titleFace = new TypefaceSpan(Ui.strong(this));
        }
        if (end == 0) {
            s.removeSpan(titleSize);
            s.removeSpan(titleFace);
        } else if (s.getSpanStart(titleSize) != 0 || s.getSpanEnd(titleSize) != end) {
            s.setSpan(titleSize, 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.setSpan(titleFace, 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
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
        boolean reminds = !note.remind.isEmpty() && !readOnly;
        remindChip.setVisibility(reminds ? View.VISIBLE : View.GONE);
        if (reminds) {
            String when = DateUtils.formatDateTime(this, note.nextAt,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL);
            if (note.repeat != 0) when += " · " + getString(note.repeat == 1 ? R.string.daily : R.string.weekly);
            remindChip.setText(when);
        }
        String line = "";
        if (readOnly) line = getString(R.string.in_trash);
        else if (note.id != 0) {
            line = getString(R.string.edited, DateUtils.formatDateTime(this, note.updated,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL));
        }
        info.setText(line);
        info.setCompoundDrawablesRelative(note.color > 0 && note.color < Views.COLORS.length
                ? Views.dot(this, note.color, 10) : null, null, null, null);
        if (readOnly) return;
        Views.enable(undoKey, kept.undo.canUndo() || !current().equals(kept.undo.body));
        Views.enable(redoKey, kept.undo.canRedo());
        pinKey.setImageDrawable(Ui.icon(this, note.pinned ? R.drawable.ic_pinned : R.drawable.ic_pin,
                note.pinned ? R.color.accent : R.color.text, 24));
        pinKey.setSelected(note.pinned);
        pinKey.setContentDescription(getString(note.pinned ? R.string.unpin : R.string.pin));
        bellKey.setImageDrawable(Ui.icon(this, R.drawable.ic_bell, reminds ? R.color.accent : R.color.text, 24));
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
        if (picker != null) picker.dismiss();
        if (sheet != null) sheet.dismiss();
        super.onDestroy();
    }

    // Actions

    private void options() {
        boolean list = note.kind == Note.LIST;
        show(new Sheet(this, getString(R.string.options))
                .view(Views.colorPicker(this, note.color, which -> {
                    note.color = which;
                    if (note.id != 0) store.async(() -> store.color(note.id, which));
                    refresh();
                    sheet.dismiss();
                }))
                .row(list ? R.drawable.ic_note : R.drawable.ic_list, getString(list ? R.string.to_text : R.string.to_list),
                        null, this::convert)
                .row(R.drawable.ic_archive, getString(note.archived ? R.string.unarchive : R.string.archive), null,
                        this::archive)
                .row(R.drawable.b_share, getString(R.string.share), null, this::share)
                .danger(R.drawable.b_delete, getString(R.string.delete), this::trash));
    }

    private void show(Sheet s) {
        sheet = s;
        s.show();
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
        show(new Sheet(this, getString(R.string.delete_forever_ask))
                .danger(R.drawable.b_delete, getString(R.string.delete_forever), () -> {
                    store.async(() -> store.delete(note.id));
                    gone = true;
                    finish();
                }));
    }

    // Reminders

    private void reminder() {
        step();
        if (note.id == 0 || Note.blank(current(), note.kind)) {
            Toast.makeText(this, R.string.write_first, Toast.LENGTH_SHORT).show();
            return;
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(text.getWindowToken(), 0);
        ask();
    }

    private void ask() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            reminderSheet();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        // The reminder is kept even if the answer is no; a notice says it will stay silent.
        if (note != null && !gone) reminderSheet();
    }

    private void reminderSheet() {
        Calendar saved = note.remind.isEmpty() ? null : Reminders.parse(note.remind);
        if (saved == null) {
            saved = new GregorianCalendar();
            saved.add(Calendar.HOUR_OF_DAY, 1);
            saved.set(Calendar.MINUTE, 0);
        }
        Calendar c = saved;
        int[] repeat = {note.repeat};
        TextView time = Ui.figure(this, "", 48);
        time.setGravity(Gravity.CENTER);
        time.setMinHeight(Ui.dp(this, 72));
        time.setBackground(Ui.control(this, 14));
        TextView date = Ui.secondary(this, "", null);
        Runnable say = () -> {
            time.setText(DateFormat.getTimeFormat(this).format(c.getTime()));
            time.setContentDescription(getString(R.string.change_time) + " " + time.getText());
            date.setText(DateUtils.formatDateTime(this, c.getTimeInMillis(),
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY));
        };
        say.run();
        time.setOnClickListener(v -> {
            picker = new TimePickerDialog(this, (t, hour, minute) -> {
                c.set(Calendar.HOUR_OF_DAY, hour);
                c.set(Calendar.MINUTE, minute);
                say.run();
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this));
            picker.show();
        });
        date.setOnClickListener(v -> {
            picker = new DatePickerDialog(this, (p, year, month, day) -> {
                c.set(year, month, day);
                say.run();
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
            picker.show();
        });
        CharSequence[] names = {getString(R.string.once), getString(R.string.daily), getString(R.string.weekly)};
        Sheet s = new Sheet(this, getString(R.string.reminder)).view(time).view(date)
                .view(Ui.segments(this, names, repeat[0], i -> repeat[0] = i))
                .primary(getString(R.string.set_reminder), () -> remind(Reminders.wall(c), repeat[0]));
        if (!note.remind.isEmpty()) s.danger(R.drawable.b_delete, getString(R.string.remove_reminder), () -> remind("", 0));
        show(s);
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
