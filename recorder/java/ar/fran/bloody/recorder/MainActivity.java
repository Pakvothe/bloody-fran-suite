package ar.fran.bloody.recorder;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One screen with two faces: the list with the record button, and the recording in progress while the service lives.
 * Also answers apps that ask for a recording.
 */
public final class MainActivity extends BloodyActivity implements RecordService.Listener {
    private static final int ASK_MIC = 1, ASK_READ = 2, CONSENT = 3;
    private static final int RENAME = 1, DELETE = 2;
    private static final ExecutorService DISK = Executors.newSingleThreadExecutor();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean answer, wantStart, starting, started, searching, showingRecorder, resumed;
    private long maxBytes;

    private List<Recording> all = new ArrayList<>();
    /** Headings (String) and recordings, as listed. */
    private final List<Object> items = new ArrayList<>();
    private String query = "";
    private int waiting, loads;
    private boolean loaded, unreadable;

    private RecordScreen recording;
    private FrameLayout emptyBox, noticeBox;
    private EditText search;
    private View dock;
    private ListView list;
    private Player player;
    private long openId;

    /** A change waiting for the system to allow it. */
    private int pendingOp;
    private long pendingId;
    private String pendingName = "";
    /** A rename half typed when the screen was built again, to open as it was. */
    private long retypeId;
    private String retype = "";
    private EditText renameText;
    private long renameId;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        answer = MediaStore.Audio.Media.RECORD_SOUND_ACTION.equals(getIntent().getAction());
        if (answer) {
            maxBytes = getIntent().getLongExtra(MediaStore.Audio.Media.EXTRA_MAX_BYTES, 0);
            setResult(RESULT_CANCELED);
        }
        if (saved != null) {
            searching = saved.getBoolean("searching");
            query = saved.getString("query", "");
            openId = saved.getLong("open");
            pendingOp = saved.getInt("op");
            pendingId = saved.getLong("opId");
            pendingName = saved.getString("opName", "");
            retypeId = saved.getLong("retypeId");
            retype = saved.getString("retype", "");
            wantStart = saved.getBoolean("wantStart");
        }
        // Asked to record by another app: the button is the question, no list to wade through.
        build();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("searching", searching);
        out.putString("query", query);
        out.putLong("open", player != null ? player.id() : openId);
        out.putInt("op", pendingOp);
        out.putLong("opId", pendingId);
        out.putString("opName", pendingName);
        out.putLong("retypeId", renameText != null ? renameId : retypeId);
        out.putString("retype", renameText != null ? renameText.getText().toString() : retype);
        out.putBoolean("wantStart", wantStart);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        RecordService.listener = this;
        if (showingRecorder != (RecordService.active != null)) build();
        changed();
        recover(false);
        reload();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        // Only now is the app surely on screen, which a microphone service needs.
        if (wantStart) {
            wantStart = false;
            record();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onStop() {
        started = false;
        if (RecordService.listener == this) RecordService.listener = null;
        if (recording != null) recording.stop();
        if (player != null) {
            // The sheet comes back, stopped, also after the screen is built again.
            openId = player.id();
            player.close();
        }
        super.onStop();
    }

    @Override public void onConfigurationChanged(Configuration now) {
        super.onConfigurationChanged(now);
        build();
        if (recording != null && started) recording.update();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_BACKGROUND || started) return;
        loads++;
        all = new ArrayList<>();
        items.clear();
        loaded = false;
        adapter.notifyDataSetChanged();
    }

    // The service

    @Override public void changed() {
        RecordService s = RecordService.active;
        if (s != null) starting = false;
        if ((s != null) != showingRecorder) {
            if (s != null && player != null) player.close();
            build();
            if (s == null) reload();
        }
        if (recording != null) recording.update();
        RecordService.Outcome o = RecordService.outcome;
        if (o != null && s == null) {
            RecordService.outcome = null;
            starting = false;
            told(o);
        }
    }

    private void told(RecordService.Outcome o) {
        Drafts.Saved saved = o.saved;
        boolean stored = saved != null && saved.uri != null;
        if (answer && stored) {
            setResult(RESULT_OK, new Intent().setData(saved.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            finish();
            return;
        }
        int why = o.why == RecordService.FULL ? R.string.stopped_full
                : o.why == RecordService.NO_SPACE ? R.string.no_space
                : o.why == RecordService.NO_MICROPHONE ? R.string.no_microphone
                : o.why == RecordService.LIMIT_REACHED ? R.string.stopped_limit
                : o.why == RecordService.FAILED ? R.string.failed : 0;
        String what = stored ? getString(R.string.saved_as, saved.name)
                : saved != null ? getString(R.string.kept_for_later) : null;
        if (why != 0) {
            Sheet sheet = new Sheet(this, getString(why));
            if (what != null) sheet.text(what);
            sheet.show();
        } else if (what == null) {
            Toast.makeText(this, R.string.nothing_recorded, Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, what, Toast.LENGTH_LONG).show();
        }
        reload();
    }

    private void record() {
        if (RecordService.active != null || starting) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            return;
        }
        if (player != null) player.close();
        starting = true;
        try {
            RecordService.start(this, Quality.get(this), maxBytes);
        } catch (RuntimeException refused) {
            Log.e("recorder", "cannot start", refused);
            starting = false;
            new Sheet(this, getString(R.string.failed)).show();
            return;
        }
        // If the service never reports back, the button works again.
        handler.postDelayed(() -> starting = false, 5000);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == ASK_MIC) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                wantStart = true;
                if (resumed) {
                    wantStart = false;
                    record();
                }
            } else if (results.length > 0) {
                denied(R.string.need_microphone, !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO));
            }
        } else if (request == ASK_READ) {
            if (Library.seesAll(this)) reload();
            else if (results.length > 0) {
                denied(R.string.need_read, !shouldShowRequestPermissionRationale(Library.readPermission()));
            }
        }
    }

    private void denied(int why, boolean forGood) {
        Sheet sheet = new Sheet(this, getString(why));
        if (forGood) {
            sheet.text(getString(R.string.allow_in_settings)).primary(getString(R.string.open_settings), () ->
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null))));
        }
        sheet.show();
    }

    // Screens

    boolean isAnswer() { return answer; }

    private int dp(float v) { return Ui.dp(this, v); }

    private boolean wide() {
        Configuration c = getResources().getConfiguration();
        return c.screenWidthDp > c.screenHeightDp && c.screenHeightDp < 600;
    }

    private void build() {
        if (recording != null) recording.stop();
        recording = null;
        list = null;
        search = null;
        showingRecorder = RecordService.active != null;
        if (showingRecorder) {
            recording = new RecordScreen(this, answer);
            setScreen(recording.view);
        } else {
            setScreen(home());
            showList();
        }
        back();
    }

    private View home() {
        LinearLayout root = new LinearLayout(this);
        boolean wide = wide();
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setFocusableInTouchMode(true);
        // It only takes the focus off the search field: it must not light up.
        column.setDefaultFocusHighlightEnabled(false);
        if (!answer) {
            column.addView(Ui.bar(this, getString(R.string.title), null,
                    Ui.iconButton(this, ar.fran.bloody.R.drawable.b_search, getString(ar.fran.bloody.R.string.search), false,
                            v -> toggleSearch()),
                    Ui.iconButton(this, ar.fran.bloody.R.drawable.b_settings, getString(ar.fran.bloody.R.string.settings),
                            false, v -> settings())), -1, -2);
            search = Ui.field(new EditText(this));
            search.setHint(ar.fran.bloody.R.string.search);
            search.setSingleLine();
            search.setSaveEnabled(false);
            search.setText(query);
            search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    query = s.toString().trim();
                    showList();
                }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.setMargins(dp(16), 0, dp(16), dp(8));
            search.setVisibility(searching ? View.VISIBLE : View.GONE);
            column.addView(search, p);
        }
        noticeBox = new FrameLayout(this);
        column.addView(noticeBox, -1, -2);

        FrameLayout body = new FrameLayout(this);
        if (!answer) {
            list = new ListView(this);
            list.setDivider(null);
            list.setDividerHeight(0);
            list.setSelector(android.R.color.transparent);
            list.setClipToPadding(false);
            list.setPadding(dp(16), 0, dp(16), dp(16));
            list.setAdapter(adapter);
            list.setOnItemClickListener((p, v, at, id) -> {
                if (items.get(at) instanceof Recording) play((Recording) items.get(at), true);
            });
            body.addView(list, -1, -1);
        }
        emptyBox = new FrameLayout(this);
        body.addView(emptyBox, -1, -1);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout dock = new LinearLayout(this);
        this.dock = dock;
        // With the keyboard open, a small screen would have room for the button and no results.
        dock.setVisibility(searching ? View.GONE : View.VISIBLE);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setGravity(Gravity.CENTER);
        // A sheet of its own: rounded where it meets the list, also when a tablet leaves room at its sides.
        android.graphics.drawable.GradientDrawable sheet = Ui.shape(this, getColor(ar.fran.bloody.R.color.surface), 24);
        float r = dp(24);
        sheet.setCornerRadii(wide ? new float[]{r, r, 0, 0, 0, 0, r, r} : new float[]{r, r, r, r, 0, 0, 0, 0});
        dock.setBackground(sheet);
        dock.setPadding(dp(16), dp(12), dp(16), dp(12));
        ImageView button = new ImageView(this);
        button.setImageDrawable(Ui.icon(this, R.drawable.ic_mic, ar.fran.bloody.R.color.on_accent, 40));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setBackground(Ui.round(this, getColor(ar.fran.bloody.R.color.action), 999));
        button.setContentDescription(getString(R.string.record));
        button.setFocusable(true);
        button.setOnClickListener(v -> record());
        // A short screen (a phone on its side) keeps the list usable.
        int size = getResources().getConfiguration().screenHeightDp < 400 ? 80 : 96;
        int around = dp((size - 40) / 2f);
        button.setPadding(around, around, around, around);
        dock.addView(button, dp(size), dp(size));
        TextView label = Ui.body(this, getString(R.string.record));
        label.setTypeface(Ui.strong(this));
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(8), 0, 0);
        // The button above already says it.
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dock.addView(label, -2, -2);

        root.addView(column, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1));
        root.addView(dock, wide ? dp(176) : -1, wide ? -1 : -2);
        return Column.wrap(this, root, wide ? 960 : 640);
    }

    private void toggleSearch() {
        searching = !searching;
        search.setVisibility(searching ? View.VISIBLE : View.GONE);
        dock.setVisibility(searching ? View.GONE : View.VISIBLE);
        android.view.inputmethod.InputMethodManager keyboard =
                getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (searching) {
            search.requestFocus();
            keyboard.showSoftInput(search, 0);
        } else {
            keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
            search.setText("");
        }
        back();
    }

    private void back() {
        catchBack(showingRecorder ? answer : searching);
    }

    @Override protected void onBack() {
        if (showingRecorder) recording.askDiscard();
        else if (searching) toggleSearch();
    }

    // The list

    private void reload() {
        if (answer || RecordService.active != null) return;
        int mine = ++loads;
        Context app = getApplicationContext();
        DISK.execute(() -> {
            if (mine != loads) return;
            List<Recording> found = Library.list(app);
            if (found != null) describe(app, found);
            int drafts = 0;
            for (long id : Drafts.waiting(app)) if (id != RecordService.liveId) drafts++;
            int left = drafts;
            handler.post(() -> {
                if (mine != loads || isDestroyed()) return;
                unreadable = found == null;
                all = found == null ? new ArrayList<>() : found;
                waiting = left;
                loaded = true;
                showList();
                if (openId != 0 && player == null && started) {
                    for (Recording r : all) if (r.id == openId) play(r, false);
                    openId = 0;
                }
                if (retypeId != 0 && started) {
                    for (Recording r : all) if (r.id == retypeId) rename(r, retype);
                    retypeId = 0;
                }
            });
        });
    }

    /** One call to the core for every length of the list. */
    private static void describe(Context c, List<Recording> all) {
        long[] lengths = new long[all.size()];
        for (int i = 0; i < lengths.length; i++) lengths[i] = all.get(i).duration;
        String[] times = Core.times(lengths);
        for (int i = 0; i < lengths.length; i++) {
            Recording r = all.get(i);
            r.detail = times[i] + " · " + Formatter.formatShortFileSize(c, r.size);
        }
    }

    /** Filters, groups by date, and says what is missing. */
    private void showList() {
        items.clear();
        List<Recording> shown = all;
        if (!query.isEmpty()) {
            List<String> names = new ArrayList<>(all.size());
            for (Recording r : all) names.add(r.name);
            BitSet found = Core.search(query, names);
            shown = new ArrayList<>();
            for (int i = found.nextSetBit(0); i >= 0; i = found.nextSetBit(i + 1)) shown.add(all.get(i));
        }
        ZoneId zone = ZoneId.systemDefault();
        long[] days = new long[shown.size()];
        for (int i = 0; i < days.length; i++) {
            days[i] = Instant.ofEpochMilli(shown.get(i).added).atZone(zone).toLocalDate().toEpochDay();
        }
        // The phone's first day of the week: 1 is Sunday there, 0 is Monday in the core.
        int weekStart = (java.util.Calendar.getInstance().getFirstDayOfWeek() + 5) % 7;
        String[] groups = Core.groups(LocalDate.now().toEpochDay(), weekStart, days);
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        String last = null;
        for (int i = 0; i < days.length; i++) {
            if (!groups[i].equals(last)) {
                last = groups[i];
                items.add(heading(last, days[i], locale));
            }
            items.add(shown.get(i));
        }
        adapter.notifyDataSetChanged();
        showNotice();
        showEmpty();
    }

    private String heading(String group, long day, Locale locale) {
        if (group.equals("0")) return getString(R.string.today);
        if (group.equals("1")) return getString(R.string.yesterday);
        if (group.equals("2")) return getString(R.string.this_week);
        return LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("LLLL yyyy", locale));
    }

    private void showNotice() {
        noticeBox.removeAllViews();
        if (waiting == 0 || answer) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.row(this, ar.fran.bloody.R.drawable.b_history, getResources().getQuantityString(
                R.plurals.waiting, waiting, waiting), getString(R.string.tap_to_save), v -> recover(true)));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), 0, dp(16), dp(8));
        noticeBox.addView(card, p);
    }

    private void showEmpty() {
        emptyBox.removeAllViews();
        if (answer) {
            emptyBox.addView(Ui.empty(this, R.drawable.ic_mic, getString(R.string.answer_hint), null), -1, -1);
            emptyBox.setVisibility(View.VISIBLE);
            return;
        }
        boolean nothing = items.isEmpty() && loaded;
        emptyBox.setVisibility(nothing ? View.VISIBLE : View.GONE);
        if (!nothing) return;
        View older = null;
        if (query.isEmpty() && !unreadable && !Library.seesAll(this)) {
            older = Ui.secondary(this, getString(R.string.show_older), v -> askRead());
        }
        int sentence = unreadable ? R.string.cannot_list : query.isEmpty() ? R.string.empty : R.string.no_match;
        emptyBox.addView(Ui.empty(this, query.isEmpty() ? R.drawable.ic_mic : ar.fran.bloody.R.drawable.b_search,
                getString(sentence), older), -1, -1);
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }

        @Override public Object getItem(int at) { return items.get(at); }

        @Override public long getItemId(int at) { return at; }

        @Override public int getViewTypeCount() { return 2; }

        @Override public int getItemViewType(int at) { return items.get(at) instanceof String ? 0 : 1; }

        @Override public boolean areAllItemsEnabled() { return false; }

        @Override public boolean isEnabled(int at) { return items.get(at) instanceof Recording; }

        @Override public View getView(int at, View old, ViewGroup parent) {
            Context c = MainActivity.this;
            if (items.get(at) instanceof String) {
                TextView t = (TextView) old;
                if (t == null) {
                    t = Ui.label(c, "");
                    t.setPadding(dp(4), dp(16), 0, dp(8));
                }
                t.setText((String) items.get(at));
                return t;
            }
            // The row is drawn by one view; the frame only spaces the tiles.
            FrameLayout frame = (FrameLayout) old;
            if (frame == null) {
                frame = new FrameLayout(c);
                frame.setPadding(0, dp(4), 0, dp(4));
                frame.addView(new RowView(c), -1, -2);
            }
            ((RowView) frame.getChildAt(0)).bind((Recording) items.get(at));
            return frame;
        }
    };

    // Recovery

    /** {@code asked}: from the card, so a failure is said. */
    private void recover(boolean asked) {
        Context app = getApplicationContext();
        DISK.execute(() -> {
            List<String> names = new ArrayList<>();
            boolean failed = false;
            for (long id : Drafts.waiting(app)) {
                if (id == RecordService.liveId) continue;
                Drafts.Saved s = Drafts.finish(app, id);
                if (s != null && s.uri != null) names.add(s.name);
                else failed |= s != null;
            }
            if (failed && asked) handler.post(() -> Toast.makeText(app, R.string.kept_for_later, Toast.LENGTH_LONG).show());
            if (names.isEmpty()) return;
            handler.post(() -> {
                if (isDestroyed()) return;
                reload();
                new Sheet(this, getString(R.string.recovered)).text(getString(R.string.recovered_text) + "\n\n"
                        + String.join("\n", names)).show();
            });
        });
    }

    // Settings

    private void settings() {
        Sheet sheet = new Sheet(this, getString(ar.fran.bloody.R.string.settings));
        TextView hint = Ui.detail(this, getString(Quality.get(this) == Quality.HIGH
                ? R.string.quality_high_hint : R.string.quality_voice_hint));
        sheet.view(Ui.label(this, getString(R.string.quality)));
        sheet.view(Ui.segments(this, new CharSequence[]{getString(R.string.voice), getString(R.string.high)},
                Quality.get(this), i -> {
                    Quality.set(this, i);
                    hint.setText(i == Quality.HIGH ? R.string.quality_high_hint : R.string.quality_voice_hint);
                }));
        sheet.view(hint);
        if (!Library.seesAll(this)) {
            sheet.row(ar.fran.bloody.R.drawable.b_history, getString(R.string.show_older),
                    getString(R.string.show_older_hint), this::askRead);
        }
        sheet.row(ar.fran.bloody.R.drawable.b_info, getString(R.string.theme_and_about), null, () -> Ui.about(this));
        sheet.show();
    }

    private void askRead() {
        requestPermissions(new String[]{Library.readPermission()}, ASK_READ);
    }

    // One recording

    private void play(Recording r, boolean now) {
        if (player != null) player.close();
        player = new Player(this, r, now);
    }

    void closed(Player p) {
        if (player == p) player = null;
    }

    void share(Recording r) {
        Intent send = new Intent(Intent.ACTION_SEND).setType(r.extension.equals(".aac") ? "audio/aac" : "audio/mp4")
                .putExtra(Intent.EXTRA_STREAM, Library.uri(r.id)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(android.content.ClipData.newRawUri(r.name, Library.uri(r.id)));
        try {
            startActivity(Intent.createChooser(send, getString(ar.fran.bloody.R.string.share)));
        } catch (ActivityNotFoundException none) {
            Log.w("recorder", "nothing to share with", none);
        }
    }

    void rename(Recording r, String typed) {
        EditText e = Ui.field(new EditText(this));
        e.setText(typed);
        e.setSingleLine();
        e.setSaveEnabled(false);
        e.setSelectAllOnFocus(true);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        e.setContentDescription(getString(R.string.name));
        renameText = e;
        renameId = r.id;
        Sheet sheet = new Sheet(this, getString(R.string.rename));
        Runnable save = () -> {
            String wanted = e.getText().toString();
            renameText = null;
            apply(RENAME, r, wanted);
        };
        e.setOnEditorActionListener((v, action, event) -> {
            sheet.dismiss();
            save.run();
            return true;
        });
        sheet.view(e).primary(getString(R.string.save), save).keyboard().onClose(() -> {
            // Closed by hand, not by leaving: forget what was typed.
            if (renameText == e && !isChangingConfigurations() && started) renameText = null;
        });
        e.requestFocus();
        sheet.show();
    }

    void askDelete(Recording r) {
        new Sheet(this, getString(R.string.delete_question))
                .text(r.name + "\n" + getString(Build.VERSION.SDK_INT >= 30 ? R.string.to_trash : R.string.for_good))
                .danger(ar.fran.bloody.R.drawable.b_delete, getString(ar.fran.bloody.R.string.delete),
                        () -> apply(DELETE, r, ""))
                .show();
    }

    /**
     * Renames or deletes. A recording of an earlier install belongs to nobody, and the system asks before it is
     * touched; then the change runs again.
     */
    private void apply(int op, Recording r, String name) {
        pendingOp = op;
        pendingId = r.id;
        pendingName = name;
        Uri uri = Library.uri(r.id);
        try {
            if (op == DELETE) {
                if (Build.VERSION.SDK_INT >= 30) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.IS_TRASHED, 1);
                    getContentResolver().update(uri, v, null, null);
                } else {
                    Library.delete(this, uri);
                }
                Library.forget(this, r.id);
            } else {
                List<String> taken = new ArrayList<>();
                for (Recording other : all) if (other.id != r.id) taken.add(other.name);
                String safe = Core.name(name, taken, r.name);
                if (!safe.equals(r.name)) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe + r.extension);
                    if (getContentResolver().update(uri, v, null, null) != 1) throw new IllegalStateException("gone");
                }
            }
            done();
        } catch (SecurityException notOurs) {
            consent(op, uri, notOurs);
        } catch (RuntimeException e) {
            Log.w("recorder", "cannot change", e);
            done();
            new Sheet(this, getString(R.string.cannot_change)).show();
        }
    }

    private void done() {
        pendingOp = 0;
        pendingName = "";
        reload();
    }

    private void consent(int op, Uri uri, SecurityException why) {
        try {
            IntentSender sender = null;
            if (Build.VERSION.SDK_INT >= 30) {
                PendingIntent p = op == DELETE
                        ? MediaStore.createTrashRequest(getContentResolver(), java.util.Collections.singletonList(uri), true)
                        : MediaStore.createWriteRequest(getContentResolver(), java.util.Collections.singletonList(uri));
                sender = p.getIntentSender();
            } else if (why instanceof RecoverableSecurityException) {
                sender = ((RecoverableSecurityException) why).getUserAction().getActionIntent().getIntentSender();
            }
            if (sender == null) throw why;
            startIntentSenderForResult(sender, CONSENT, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException | RuntimeException e) {
            Log.w("recorder", "not allowed", e);
            done();
            new Sheet(this, getString(R.string.cannot_change)).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != CONSENT) return;
        if (result != Activity.RESULT_OK) {
            done();
            return;
        }
        int op = pendingOp;
        long id = pendingId;
        String name = pendingName;
        // Allowed for a trash request means it is already in the trash.
        if (op == DELETE && Build.VERSION.SDK_INT >= 30) {
            Library.forget(this, id);
            done();
            return;
        }
        Context app = getApplicationContext();
        DISK.execute(() -> {
            List<Recording> found = Library.list(app);
            handler.post(() -> {
                if (found == null || isDestroyed()) return;
                all = found;
                describe(app, all);
                for (Recording r : all) {
                    if (r.id == id) {
                        apply(op, r, name);
                        return;
                    }
                }
                done();
            });
        });
    }
}
