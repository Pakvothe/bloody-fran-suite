package ar.fran.bloody.files;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends BloodyActivity implements Scan.Words, Home.Go {
    private static final int HOME = 0, FOLDER = 1, SEARCH = 2, SPACE = 3, DUPLICATES = 4, TRASH = 5;
    private static final int MAX_SHARE = 200;
    private static final String SORT_KEYS = "ndst";

    /** One level of the back stack. */
    private static final class Screen {
        final int kind;
        File dir;
        String query = "";
        boolean everywhere;
        int first, top;
        /** A finished walk, kept so that coming back to it does not walk again. */
        List<Row> results;
        String said;
        Screen(int kind, File dir) { this.kind = kind; this.dir = dir; }
    }

    // What was cut or copied outlives the screen, not the process.
    private static List<File> clip = new ArrayList<>();
    private static boolean clipMoves;

    private final ArrayList<Screen> stack = new ArrayList<>();
    /** Selected paths, in the order they were picked; true for folders. */
    private final LinkedHashMap<String, Boolean> selected = new LinkedHashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private SharedPreferences prefs;
    private List<Storage.Volume> volumes = new ArrayList<>();
    private RowAdapter adapter;
    private ListView list;
    private TextView title, status, stopKey;
    private View up, searchKey, menuKey, settingsKey, closeKey, allKey;
    private HorizontalScrollView crumbScroll;
    private LinearLayout crumbs, statusLine, scope, bar, home;
    private ScrollView homeScroll;
    private FrameLayout empty;
    private JobPanel panel;
    private EditText query;
    private Scan scan;
    private boolean interrupted, allowed, built;
    private long folderTime;
    private int loading;
    private Trashed trashed = new Trashed();
    private Sheet questionSheet;
    private Job.Question asked;

    private static final class Trashed {
        final LinkedHashMap<String, Trash.Item> byPath = new LinkedHashMap<>();
    }

    private final Runnable searchLater = this::startSearch;
    private final Runnable watchJob = this::watchJob;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("files", MODE_PRIVATE);
        stack.add(new Screen(HOME, null));
        if (saved != null) restore(saved);
        Job.cleanUp(this);
    }

    private void restore(Bundle saved) {
        ArrayList<String> all = saved.getStringArrayList("stack");
        if (all == null) return;
        stack.clear();
        for (String s : all) {
            String[] p = s.split("\n", -1);
            Screen screen = new Screen(Integer.parseInt(p[0]), p[1].isEmpty() ? null : new File(p[1]));
            screen.everywhere = p[2].equals("1");
            screen.query = p[3];
            stack.add(screen);
        }
        ArrayList<String> picked = saved.getStringArrayList("selected");
        if (picked != null) for (String p : picked) selected.put(p, new File(p).isDirectory());
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        ArrayList<String> all = new ArrayList<>();
        for (Screen s : stack)
            all.add(s.kind + "\n" + (s.dir == null ? "" : s.dir.getPath()) + "\n" + (s.everywhere ? 1 : 0) + "\n" + s.query);
        out.putStringArrayList("stack", all);
        // A very long selection does not fit in what Android keeps.
        if (selected.size() <= 500) out.putStringArrayList("selected", new ArrayList<>(selected.keySet()));
    }

    @Override protected void onResume() {
        super.onResume();
        boolean now = hasAccess();
        if (!now) {
            allowed = false;
            built = false;
            showPermission();
        } else {
            boolean fresh = !allowed || !built;
            allowed = true;
            if (!built) build();
            volumes = Storage.volumes(this);
            Screen s = top();
            if (fresh || interrupted || s.kind == HOME || s.kind == TRASH
                    || s.kind == FOLDER && s.dir.lastModified() != folderTime) show();
            interrupted = false;
        }
        if (Job.current != null) watchJob();
    }

    @Override protected void onStop() {
        super.onStop();
        ui.removeCallbacks(searchLater);
        if (scan != null && scan.isAlive()) {
            scan.stop = true;
            interrupted = true;
        }
        if (built) keepPlace();
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacks(watchJob);
    }

    /** A huge listing is rebuilt on return rather than held while the app is away. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_UI_HIDDEN || !built || top().kind != FOLDER || adapter.getCount() < 2000) return;
        loading++;
        adapter.rows.clear();
        adapter.rows.trimToSize();
        adapter.notifyDataSetChanged();
        interrupted = true;
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (scan != null) scan.stop = true;
        io.shutdownNow();
        if (questionSheet != null) {
            // Closing it because the screen goes away is not an answer.
            asked = null;
            questionSheet.dismiss();
        }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        // The folder cards of the home screen take as many columns as fit.
        if (built && top().kind == HOME) show();
    }

    // Permission

    private boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void showPermission() {
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.addView(Ui.primary(this, getString(R.string.permission_allow), v -> askAccess()), -1, -2);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(8);
        buttons.addView(Ui.secondary(this, getString(R.string.about), v -> Ui.about(this)), l);
        Capped column = new Capped(this);
        LinearLayout message = Ui.empty(this, R.drawable.ic_folder, getString(R.string.permission_why), buttons);
        TextView t = Ui.title(this, getString(R.string.permission_title));
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(-1, -2);
        m.topMargin = dp(16);
        message.addView(t, 1, m);
        column.addView(message, -1, -2);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout center = new FrameLayout(this);
        center.addView(column, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        scroll.addView(center);
        setScreen(scroll);
    }

    private void askAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, appUri()));
            } catch (ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        }
    }

    private Uri appUri() { return Uri.fromParts("package", getPackageName(), null); }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        // Refused for good: only the app's settings page can change it.
        if (results.length > 0 && results[0] != PackageManager.PERMISSION_GRANTED
                && !shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE))
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri()));
    }

    // The screen

    private int dp(int v) { return Ui.dp(this, v); }

    private View key(int icon, int description, View.OnClickListener click) {
        return Ui.iconButton(this, icon, getString(description), false, click);
    }

    private void build() {
        Capped column = new Capped(this);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(64));
        header.setPadding(dp(4), dp(8), dp(8), dp(4));
        up = key(R.drawable.b_back, R.string.b_back, v -> back());
        header.addView(up, dp(48), dp(48));
        closeKey = key(R.drawable.b_close, R.string.selection_cancel, v -> back());
        header.addView(closeKey, dp(48), dp(48));

        FrameLayout middle = new FrameLayout(this);
        middle.setPadding(dp(12), 0, dp(4), 0);
        title = Ui.title(this, "");
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        // Shrinks before losing its end; only a very long folder name is still cut.
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setAutoSizeTextTypeUniformWithConfiguration(15, 22, 1, TypedValue.COMPLEX_UNIT_SP);
        middle.addView(title, new FrameLayout.LayoutParams(-1, dp(56), Gravity.CENTER_VERTICAL));
        query = Ui.field(new EditText(this));
        query.setSingleLine();
        query.setHint(R.string.search);
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                Screen screen = top();
                if (screen.kind != SEARCH || screen.query.equals(s.toString())) return;
                screen.query = s.toString();
                ui.removeCallbacks(searchLater);
                ui.postDelayed(searchLater, 350);
            }
        });
        query.setOnEditorActionListener((v, action, event) -> {
            ui.removeCallbacks(searchLater);
            startSearch();
            keyboard(false);
            return true;
        });
        middle.addView(query, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        header.addView(middle, new LinearLayout.LayoutParams(0, -2, 1));

        searchKey = key(R.drawable.b_search, R.string.search, v -> openSearch());
        header.addView(searchKey, dp(48), dp(48));
        allKey = key(R.drawable.ic_select_all, R.string.select_all, v -> selectAll());
        header.addView(allKey, dp(48), dp(48));
        menuKey = key(R.drawable.b_more, R.string.b_more, v -> menu());
        header.addView(menuKey, dp(48), dp(48));
        settingsKey = key(R.drawable.b_settings, R.string.settings, v -> Ui.about(this));
        header.addView(settingsKey, dp(48), dp(48));
        column.addView(header, -1, -2);

        crumbScroll = new HorizontalScrollView(this);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        crumbScroll.setPadding(dp(8), 0, dp(8), 0);
        crumbs = new LinearLayout(this);
        crumbs.setGravity(Gravity.CENTER_VERTICAL);
        crumbScroll.addView(crumbs);
        column.addView(crumbScroll, -1, -2);

        scope = Ui.segments(this, new CharSequence[]{getString(R.string.search_here), getString(R.string.search_everywhere)},
                0, i -> setScope(i == 1));
        scope.setPadding(dp(16), dp(4), dp(16), dp(4));
        column.addView(scope, -1, -2);

        statusLine = new LinearLayout(this);
        statusLine.setGravity(Gravity.CENTER_VERTICAL);
        statusLine.setPadding(dp(16), 0, dp(8), 0);
        statusLine.setMinimumHeight(dp(48));
        status = Ui.detail(this, "");
        statusLine.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        stopKey = Ui.button(this, getString(R.string.stop), 15, R.color.accent, 0, null, v -> stopScan());
        stopKey.setTypeface(Ui.strong(this));
        stopKey.setPadding(dp(12), 0, dp(12), 0);
        statusLine.addView(stopKey, -2, -2);
        column.addView(statusLine, -1, -2);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        // A line between rows, starting where the names do.
        list.setDivider(new InsetDrawable(new ColorDrawable(getColor(R.color.hairline)), dp(56), 0, dp(16), 0));
        list.setDividerHeight(Math.max(1, dp(1) / 2));
        list.setHeaderDividersEnabled(false);
        adapter = new RowAdapter(this, selected.keySet());
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> tap(adapter.getItem(i)));
        list.setOnItemLongClickListener((p, v, i, id) -> {
            Row row = adapter.getItem(i);
            if (row.header) return false;
            toggle(row);
            return true;
        });
        body.addView(list);
        empty = new FrameLayout(this);
        body.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        homeScroll = new ScrollView(this);
        home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        home.setPadding(dp(16), dp(4), dp(16), dp(24));
        homeScroll.addView(home);
        body.addView(homeScroll);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        panel = new JobPanel(this, () -> {
            if (Job.current != null) Job.current.cancel();
        });
        LinearLayout.LayoutParams around = new LinearLayout.LayoutParams(-1, -2);
        around.setMargins(dp(12), dp(8), dp(12), dp(8));
        column.addView(panel, around);

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(getColor(R.color.surface));
        column.addView(bar, -1, -2);

        FrameLayout center = new FrameLayout(this);
        center.addView(column, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        setScreen(center);
        built = true;
    }

    /** What an empty list says instead of being blank; nothing when {@code sentence} is 0. */
    private void emptyState(int icon, int sentence) {
        empty.removeAllViews();
        if (sentence != 0) empty.addView(Ui.empty(this, icon, getString(sentence), null));
    }

    private void keyboard(boolean on) {
        InputMethodManager m = getSystemService(InputMethodManager.class);
        if (on) m.showSoftInput(query, 0);
        else m.hideSoftInputFromWindow(query.getWindowToken(), 0);
    }

    // Navigation

    private Screen top() { return stack.get(stack.size() - 1); }

    private void keepPlace() {
        Screen s = top();
        s.first = list.getFirstVisiblePosition();
        View v = list.getChildAt(0);
        s.top = v == null ? 0 : v.getTop() - list.getPaddingTop();
    }

    private void open(Screen s) {
        keepPlace();
        selected.clear();
        stack.add(s);
        show();
    }

    private void openFolder(File dir) { open(new Screen(FOLDER, dir)); }

    private void back() {
        if (!selected.isEmpty()) {
            selected.clear();
            refreshSelection();
        } else if (stack.size() > 1) {
            keyboard(false);
            stack.remove(stack.size() - 1);
            show();
        }
    }

    @Override protected void onBack() { back(); }

    /** Draws the header for the screen on top and loads its rows. */
    private void show() {
        Screen s = top();
        if (scan != null) scan.stop = true;
        ui.removeCallbacks(searchLater);
        loading++;
        adapter.set(Collections.emptyList());
        emptyState(0, 0);
        status.setText("");
        statusLine.setVisibility(View.GONE);
        homeScroll.setVisibility(s.kind == HOME ? View.VISIBLE : View.GONE);
        if (s.results != null) {
            if (s.kind == SEARCH && !query.getText().toString().equals(s.query)) query.setText(s.query);
            statusLine.setVisibility(View.VISIBLE);
            stopKey.setVisibility(View.GONE);
            status.setText(s.said);
            prune(s);
            list.setSelectionFromTop(s.first, s.top);
        } else if (s.kind == HOME) {
            Home.fill(this, home, volumes, Math.min(640, getResources().getConfiguration().screenWidthDp), this);
        } else if (s.kind == FOLDER) {
            crumbs(s.dir);
            folder(s);
        } else if (s.kind == SEARCH) {
            if (!query.getText().toString().equals(s.query)) query.setText(s.query);
            if (s.query.isEmpty()) {
                emptyState(R.drawable.b_search, R.string.search_hint);
                // Posted: the field is not on screen yet.
                query.post(() -> {
                    query.requestFocus();
                    keyboard(true);
                });
            } else {
                startSearch();
            }
        } else if (s.kind == SPACE) {
            startScan(Scan.SPACE);
        } else if (s.kind == DUPLICATES) {
            startScan(Scan.DUPLICATES);
        } else {
            trash(s);
        }
        if (s.kind == SEARCH) Ui.choose(scope, s.everywhere ? 1 : 0);
        refreshSelection();
    }

    @Override public void folder(File dir) { openFolder(dir); }
    @Override public void space() { open(new Screen(SPACE, null)); }
    @Override public void duplicates() { open(new Screen(DUPLICATES, null)); }
    @Override public void trash() { open(new Screen(TRASH, null)); }

    private String volumeName(File dir) {
        Storage.Volume v = Storage.of(volumes, dir);
        return v != null && v.root.equals(dir) ? v.name : dir.getName();
    }

    private void crumbs(File dir) {
        crumbs.removeAllViews();
        Storage.Volume volume = Storage.of(volumes, dir);
        List<File> path = new ArrayList<>();
        for (File f = dir; f != null; f = f.getParentFile()) {
            path.add(0, f);
            if (volume != null && f.equals(volume.root)) break;
        }
        for (File f : path) {
            boolean last = f.equals(dir);
            String name = volumeName(f);
            TextView t = Ui.button(this, name, 14, last ? R.color.text : R.color.text_dim, 0, null, v -> {
                if (!f.equals(dir)) jump(f);
            });
            if (last) t.setTypeface(Ui.strong(this));
            t.setPadding(dp(8), 0, dp(8), 0);
            crumbs.addView(t, -2, -2);
            if (!last) {
                ImageView next = new ImageView(this);
                next.setImageDrawable(Ui.icon(this, R.drawable.b_next, R.color.dim, 16));
                crumbs.addView(next, dp(16), dp(16));
            }
        }
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    /** Back to that folder if it is behind us, otherwise into it. */
    private void jump(File dir) {
        for (int i = stack.size() - 2; i > 0; i--) {
            if (stack.get(i).kind == FOLDER && stack.get(i).dir.equals(dir)) {
                selected.clear();
                while (stack.size() > i + 1) stack.remove(stack.size() - 1);
                show();
                return;
            }
        }
        openFolder(dir);
    }

    private boolean hidden() { return prefs.getBoolean("hidden", false); }

    private interface Load {
        List<Row> rows() throws IOException;
    }

    /** Loads a screen off the main thread; the result is dropped if another screen is there by then. */
    private void load(Screen s, int icon, int emptyText, Load work) {
        int turn = loading;
        Runnable slow = () -> {
            if (turn != loading) return;
            status.setText(R.string.loading);
            stopKey.setVisibility(View.GONE);
            statusLine.setVisibility(View.VISIBLE);
        };
        ui.postDelayed(slow, 250);
        io.execute(() -> {
            List<Row> rows;
            int text = emptyText;
            try {
                rows = work.rows();
            } catch (IOException e) {
                rows = Collections.emptyList();
                text = R.string.cant_read;
            }
            List<Row> done = rows;
            int message = text;
            ui.post(() -> {
                ui.removeCallbacks(slow);
                if (turn != loading) return;
                adapter.set(done);
                statusLine.setVisibility(View.GONE);
                emptyState(icon, done.isEmpty() ? message : 0);
                list.setSelectionFromTop(s.first, s.top);
                // What disappeared can't stay selected.
                if (!selected.isEmpty()) {
                    selected.keySet().removeIf(p -> !Ops.taken(new File(p)));
                    refreshSelection();
                }
            });
        });
    }

    private void folder(Screen s) {
        File dir = s.dir;
        folderTime = dir.lastModified();
        boolean all = hidden();
        String order = "" + SORT_KEYS.charAt(prefs.getInt("sort", 0)) + (prefs.getBoolean("down", false) ? 'd' : 'a')
                + (all ? '1' : '0');
        android.content.Context c = getApplicationContext();
        load(s, R.drawable.ic_folder, R.string.empty_folder, () -> {
            long t0 = System.nanoTime();
            String[] names = dir.list();
            if (names == null) throw new IOException("can't read");
            Core.Request r = new Core.Request(order);
            List<Row> rows = new ArrayList<>(names.length);
            for (String name : names) {
                if (name.equals(Trash.DIR)) continue;
                File f = new File(dir, name);
                Row row = Row.of(f, Stat.of(f.getPath()));
                rows.add(row);
                r.add((row.dir ? "d" : "f") + row.size + ":" + row.time + ":" + name);
            }
            long t1 = System.nanoTime();
            List<Row> sorted = new ArrayList<>(rows.size());
            for (int i : Core.numbers(r.run(Core.SORT))) sorted.add(rows.get(i));
            long t2 = System.nanoTime();
            Format.describe(c, sorted);
            android.util.Log.i("BFT", "n=" + names.length + " stat=" + (t1 - t0) / 1000000 + " sort=" + (t2 - t1) / 1000000 + " describe=" + (System.nanoTime() - t2) / 1000000);
            return sorted;
        });
    }

    private void trash(Screen s) {
        List<File> roots = new ArrayList<>();
        for (Storage.Volume v : volumes) roots.add(v.root);
        android.content.Context c = getApplicationContext();
        Trashed next = new Trashed();
        trashed = next;
        load(s, R.drawable.ic_trash, R.string.trash_empty, () -> {
            List<Row> rows = new ArrayList<>();
            for (Trash.Item item : Trash.list(roots)) {
                Row row = Row.of(item.file, Stat.of(item.file.getPath()));
                row.time = item.thrown / 1000;
                rows.add(row);
                next.byPath.put(item.file.getPath(), item);
            }
            Format.describe(c, rows);
            for (Row row : rows) row.sub += " · " + next.byPath.get(row.file.getPath()).from;
            return rows;
        });
    }

    // Search, space and duplicates

    private void openSearch() {
        Screen here = top();
        Screen s = new Screen(SEARCH, here.kind == FOLDER ? here.dir : null);
        s.everywhere = s.dir == null;
        open(s);
    }

    private void setScope(boolean everywhere) {
        Screen s = top();
        if (s.kind != SEARCH || s.everywhere == everywhere) return;
        s.everywhere = everywhere;
        startSearch();
    }

    private void startSearch() {
        Screen s = top();
        if (s.kind != SEARCH) return;
        if (scan != null) scan.stop = true;
        selected.clear();
        refreshSelection();
        s.results = null;
        adapter.set(Collections.emptyList());
        emptyState(0, 0);
        if (s.query.trim().isEmpty()) {
            emptyState(R.drawable.b_search, R.string.search_hint);
            statusLine.setVisibility(View.GONE);
            return;
        }
        startScan(Scan.SEARCH);
    }

    private void startScan(int kind) {
        Screen s = top();
        List<File> roots = new ArrayList<>();
        if (s.dir != null && !(s.kind == SEARCH && s.everywhere)) roots.add(s.dir);
        else for (Storage.Volume v : volumes) roots.add(v.root);
        android.content.Context c = getApplicationContext();
        boolean search = kind == Scan.SEARCH;
        adapter.set(Collections.emptyList());
        statusLine.setVisibility(View.VISIBLE);
        stopKey.setVisibility(View.VISIBLE);
        status.setText(getString(search ? R.string.searching : R.string.scanning, 0));
        scan = new Scan(kind, roots, s.query, hidden(), this, (from, rows, looked, finished) -> {
            try {
                Format.describe(c, rows);
                // Say where each result is.
                for (Row row : rows)
                    if (!row.header) row.sub += " · " + where(row.file);
            } catch (IOException ignored) { /* names are enough */ }
            ui.post(() -> {
                if (from != scan || from.stop) return;
                if (!rows.isEmpty()) {
                    adapter.rows.addAll(rows);
                    adapter.notifyDataSetChanged();
                    refreshSelection();
                }
                if (finished) {
                    stopKey.setVisibility(View.GONE);
                    int n = 0;
                    for (Row row : adapter.rows) if (!row.header) n++;
                    status.setText(getString(R.string.found, n));
                    emptyState(search ? R.drawable.b_search : kind == Scan.SPACE ? R.drawable.ic_space : R.drawable.ic_copies,
                            n != 0 ? 0 : search ? R.string.no_results : kind == Scan.SPACE ? R.string.empty_folder
                                    : R.string.no_duplicates);
                    s.results = new ArrayList<>(adapter.rows);
                    s.said = status.getText().toString();
                    refreshSelection();
                } else {
                    status.setText(getString(search ? R.string.searching : R.string.scanning, looked));
                }
            });
        });
        scan.start();
    }

    /** Drops rows of files that are gone, and groups of duplicates left with one. */
    private void prune(Screen s) {
        List<Row> left = new ArrayList<>(), group = new ArrayList<>();
        Row header = null;
        for (Row row : s.results) {
            if (row.header) {
                close(s, header, group, left);
                header = row;
            } else if (Ops.taken(row.file)) {
                group.add(row);
            }
        }
        close(s, header, group, left);
        s.results = left;
        adapter.set(left);
        emptyState(R.drawable.ic_check, left.isEmpty() ? R.string.empty_folder : 0);
    }

    private static void close(Screen s, Row header, List<Row> group, List<Row> out) {
        if (group.size() > (s.kind == DUPLICATES ? 1 : 0)) {
            if (header != null) out.add(header);
            out.addAll(group);
        }
        group.clear();
    }

    private void stopScan() {
        if (scan == null) return;
        scan.stop = true;
        stopKey.setVisibility(View.GONE);
        status.setText(R.string.stopped);
    }

    private String where(File f) {
        Storage.Volume v = Storage.of(volumes, f);
        String parent = f.getParent();
        if (v == null || parent == null) return "";
        String root = v.root.getPath();
        return parent.length() <= root.length() ? v.name : parent.substring(root.length() + 1);
    }

    @Override public String biggestFolders() { return getString(R.string.biggest_folders); }
    @Override public String biggestFiles() { return getString(R.string.biggest_files); }
    @Override public String copies(int n, long size) { return getString(R.string.copies, n, Format.size(size)); }
    @Override public String size(long size) { return Format.size(size); }

    // Taps and selection

    private void tap(Row row) {
        if (row.header) return;
        else if (!selected.isEmpty() || top().kind == TRASH) toggle(row);
        else if (row.dir) openFolder(row.file);
        else if (row.name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) openZip(row.file);
        else view(row.file);
    }

    private void toggle(Row row) {
        String path = row.file.getPath();
        if (selected.remove(path) == null) selected.put(path, row.dir);
        keyboard(false);
        refreshSelection();
    }

    private List<File> picked() {
        List<File> out = new ArrayList<>();
        for (String p : selected.keySet()) out.add(new File(p));
        return out;
    }

    private static void visible(View v, boolean on) { v.setVisibility(on ? View.VISIBLE : View.GONE); }

    /** The header and the foot, for the screen on top and what is selected. */
    private void refreshSelection() {
        Screen s = top();
        boolean picking = !selected.isEmpty();
        catchBack(picking || stack.size() > 1);
        adapter.notifyDataSetChanged();
        title.setText(picking ? getString(R.string.selected, selected.size()) : s.kind == HOME ? getString(R.string.home_title)
                : s.kind == FOLDER ? volumeName(s.dir) : s.kind == SPACE ? getString(R.string.space)
                : s.kind == DUPLICATES ? getString(R.string.duplicates) : s.kind == TRASH ? getString(R.string.trash) : "");
        visible(title, picking || s.kind != SEARCH);
        visible(query, !picking && s.kind == SEARCH);
        visible(up, !picking && s.kind != HOME);
        visible(closeKey, picking);
        visible(searchKey, !picking && (s.kind == HOME || s.kind == FOLDER));
        visible(allKey, picking);
        visible(menuKey, !picking && (s.kind == FOLDER || s.kind == TRASH));
        visible(settingsKey, !picking && s.kind == HOME);
        visible(crumbScroll, !picking && s.kind == FOLDER);
        visible(scope, !picking && s.kind == SEARCH && s.dir != null);
        buttons(s, picking);
    }

    /** An icon over a word, for what can be done with the selection. */
    private void action(int icon, int word, int color, View.OnClickListener click) {
        TextView t = Ui.button(this, getString(word), 12, color, 0, null, click);
        t.setCompoundDrawables(null, Ui.icon(this, icon, color, 24), null, null);
        t.setCompoundDrawablePadding(dp(4));
        t.setPadding(dp(2), dp(10), dp(2), dp(8));
        t.setBackground(Ui.control(this, 14));
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        // Five words share the width: with large text they shrink instead of breaking.
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(8, 16, 1, TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, dp(72), 1);
        l.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(t, l);
    }

    private void buttons(Screen s, boolean picking) {
        bar.removeAllViews();
        bar.setPadding(dp(8), dp(12), dp(8), dp(12));
        if (picking && s.kind == TRASH) {
            action(R.drawable.ic_restore, R.string.restore, R.color.text, v -> restoreSelected());
            action(R.drawable.b_delete, R.string.delete_forever, R.color.danger, v -> deleteForever(picked()));
        } else if (picking) {
            action(R.drawable.ic_copies, R.string.copy, R.color.text, v -> cut(false));
            action(R.drawable.ic_move, R.string.move, R.color.text, v -> cut(true));
            action(R.drawable.b_delete, R.string.delete, R.color.danger, v -> throwAway());
            action(R.drawable.b_share, R.string.share, R.color.text, v -> share());
            action(R.drawable.b_more, R.string.b_more, R.color.text, v -> selectionMenu());
        } else if (!clip.isEmpty() && (s.kind == FOLDER || s.kind == HOME)) {
            bar.setPadding(dp(12), dp(12), dp(12), dp(12));
            bar.addView(Ui.iconButton(this, R.drawable.b_close, getString(R.string.cancel), true, v -> {
                clip = new ArrayList<>();
                refreshSelection();
            }), dp(56), dp(56));
            if (s.kind == FOLDER) {
                bar.addView(Ui.iconButton(this, R.drawable.ic_new_folder, getString(R.string.new_folder), true,
                        v -> newFolder(s.dir)), beside(dp(56), 0));
                bar.addView(Ui.primary(this, getString(clipMoves ? R.string.move_here : R.string.paste_here),
                        v -> paste(s.dir)), beside(0, 1));
            } else {
                TextView hint = Ui.detail(this, getString(R.string.go_to_folder));
                bar.addView(hint, beside(0, 1));
            }
        } else if (s.kind == DUPLICATES && !adapter.rows.isEmpty() && stopKey.getVisibility() != View.VISIBLE) {
            bar.setPadding(dp(12), dp(12), dp(12), dp(12));
            bar.addView(Ui.primary(this, getString(R.string.select_extras), v -> selectExtras()), -1, -2);
        }
        visible(bar, bar.getChildCount() > 0);
    }

    private LinearLayout.LayoutParams beside(int width, float weight) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(width, -2, weight);
        if (width > 0) l.height = dp(56);
        l.setMarginStart(dp(12));
        return l;
    }

    private void selectAll() {
        for (Row row : adapter.rows) if (!row.header) selected.put(row.file.getPath(), row.dir);
        refreshSelection();
    }

    /** All but the first copy of every group. */
    private void selectExtras() {
        boolean first = false;
        for (Row row : adapter.rows) {
            if (row.header) first = true;
            else if (first) first = false;
            else selected.put(row.file.getPath(), false);
        }
        refreshSelection();
    }

    // Menus

    private void menu() {
        Screen s = top();
        if (s.kind == TRASH) {
            new Sheet(this, getString(R.string.trash)).danger(R.drawable.b_delete, getString(R.string.empty_trash),
                    this::emptyTrash).show();
            return;
        }
        Sheet m = new Sheet(this, volumeName(s.dir));
        m.row(R.drawable.ic_new_folder, getString(R.string.new_folder), null, () -> newFolder(s.dir));
        m.row(R.drawable.ic_sort, getString(R.string.sort), null, this::sortSheet);
        m.row(R.drawable.ic_select_all, getString(R.string.select_all), null, this::selectAll);
        m.row(R.drawable.ic_eye, getString(hidden() ? R.string.hide_hidden : R.string.show_hidden), null, () -> {
            prefs.edit().putBoolean("hidden", !hidden()).apply();
            show();
        });
        m.row(R.drawable.ic_refresh, getString(R.string.refresh), null, this::show);
        m.row(R.drawable.ic_space, getString(R.string.space_here), null, () -> open(new Screen(SPACE, s.dir)));
        m.row(R.drawable.ic_copies, getString(R.string.duplicates_here), null, () -> open(new Screen(DUPLICATES, s.dir)));
        m.row(R.drawable.b_settings, getString(R.string.settings), null, () -> Ui.about(this));
        m.show();
    }

    private void selectionMenu() {
        List<File> files = picked();
        Screen s = top();
        boolean one = files.size() == 1;
        File f = files.get(0);
        Sheet m = new Sheet(this, describeSelection(files));
        if (one) {
            m.row(R.drawable.b_edit, getString(R.string.rename), null, () -> rename(f));
            if (s.kind != FOLDER) m.row(R.drawable.ic_folder, getString(R.string.show_in_folder), null,
                    () -> openFolder(f.getParentFile()));
            if (!selected.get(f.getPath())) {
                m.row(R.drawable.b_next, getString(R.string.open_with), null, () -> view(f));
                if (f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".zip"))
                    m.row(R.drawable.ic_zip, getString(R.string.extract), null, () -> extract(f));
            }
        }
        m.row(R.drawable.b_info, getString(R.string.details), null, () -> details(files));
        if (s.kind == FOLDER) m.row(R.drawable.ic_zip, getString(R.string.compress), null, () -> compress(files, s.dir));
        m.danger(R.drawable.b_delete, getString(R.string.delete_forever), () -> deleteForever(files));
        m.show();
    }

    private void sortSheet() {
        CharSequence[] keys = {getString(R.string.sort_name), getString(R.string.sort_date), getString(R.string.sort_size),
                getString(R.string.sort_type)};
        CharSequence[] ways = {getString(R.string.ascending), getString(R.string.descending)};
        new Sheet(this, getString(R.string.sort))
                .view(Ui.segments(this, keys, prefs.getInt("sort", 0),
                        i -> sortBy(i, prefs.getBoolean("down", false))))
                .view(Ui.segments(this, ways, prefs.getBoolean("down", false) ? 1 : 0,
                        i -> sortBy(prefs.getInt("sort", 0), i == 1)))
                .show();
    }

    private void sortBy(int key, boolean down) {
        prefs.edit().putInt("sort", key).putBoolean("down", down).apply();
        top().first = top().top = 0;
        show();
    }

    // Opening and sharing

    private void view(File f) {
        if (!Storage.shareable(this, f)) {
            toast(getString(R.string.cant_open));
            return;
        }
        String type = OpenProvider.type(f.getName());
        boolean unknown = type.equals("application/octet-stream");
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(OpenProvider.uri(f), unknown ? "*/*" : type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(unknown ? Intent.createChooser(i, f.getName()) : i);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(getString(R.string.cant_open));
        }
    }

    private void openZip(File f) {
        new Sheet(this, f.getName())
                .primary(getString(R.string.extract), () -> extract(f))
                .secondary(getString(R.string.open_with), () -> view(f))
                .show();
    }

    private void share() {
        ArrayList<Uri> uris = new ArrayList<>();
        String type = null;
        for (String path : selected.keySet()) {
            File f = new File(path);
            if (selected.get(path) || !Storage.shareable(this, f)) continue;
            uris.add(OpenProvider.uri(f));
            String t = OpenProvider.type(f.getName());
            type = type == null || type.equals(t) ? t : "*/*";
        }
        if (uris.isEmpty() || uris.size() > MAX_SHARE) {
            toast(getString(uris.isEmpty() ? R.string.share_folders : R.string.share_too_many, MAX_SHARE));
            return;
        }
        Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(type);
        if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        ClipData grant = ClipData.newRawUri("", uris.get(0));
        for (int k = 1; k < uris.size(); k++) grant.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(grant);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, getString(R.string.share)));
    }

    // Changing files

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    private void cut(boolean move) {
        clip = picked();
        clipMoves = move;
        selected.clear();
        refreshSelection();
        toast(getString(R.string.go_to_folder));
    }

    private boolean busy() {
        if (Job.current == null) return false;
        toast(getString(R.string.busy));
        return true;
    }

    private void start(int title, List<File> measure, Job.Body body) {
        selected.clear();
        refreshSelection();
        Job.start(this, title, measure, body);
        watchJob();
    }

    private void paste(File dir) {
        if (busy()) return;
        List<File> from = clip;
        boolean move = clipMoves;
        clip = new ArrayList<>();
        // Within one volume a move only renames: there is nothing to measure.
        boolean measure = !move;
        for (File f : from) measure |= Storage.of(volumes, f) != Storage.of(volumes, dir);
        start(move ? R.string.moving : R.string.copying, measure ? from : null, ops -> ops.transfer(from, dir, move));
    }

    private void confirm(String message, int action, Runnable yes) {
        new Sheet(this, message).danger(R.drawable.b_delete, getString(action), yes).show();
    }

    private String describeSelection(List<File> files) {
        return files.size() == 1 ? files.get(0).getName() : getString(R.string.items, files.size());
    }

    private void throwAway() {
        if (busy()) return;
        List<File> files = picked();
        List<Storage.Volume> on = volumes;
        confirm(getString(R.string.ask_trash, describeSelection(files)), R.string.to_trash,
                () -> start(R.string.deleting, null, ops -> {
                    for (File f : files) {
                        if (ops.cancelled()) return;
                        Storage.Volume v = Storage.of(on, f);
                        try {
                            if (v == null) throw new IOException("unknown volume");
                            Trash.put(f, v.root);
                            ops.done++;
                            ops.note(f);
                        } catch (IOException e) {
                            ops.fail(f, e);
                        }
                    }
                }));
    }

    private void deleteForever(List<File> files) {
        if (busy()) return;
        boolean fromTrash = top().kind == TRASH;
        confirm(getString(R.string.ask_forever, describeSelection(files)), R.string.delete_forever,
                () -> start(R.string.deleting, null, ops -> {
                    for (File f : files) {
                        ops.delete(f);
                        if (fromTrash) Trash.forget(f.getParentFile());
                    }
                }));
    }

    private void emptyTrash() {
        if (busy() || adapter.rows.isEmpty()) return;
        List<File> all = new ArrayList<>();
        for (Row row : adapter.rows) all.add(row.file);
        deleteForever(all);
    }

    private void restoreSelected() {
        if (busy()) return;
        List<Trash.Item> items = new ArrayList<>();
        for (String path : selected.keySet()) {
            Trash.Item item = trashed.byPath.get(path);
            if (item != null) items.add(item);
        }
        start(R.string.restoring, null, ops -> {
            for (Trash.Item item : items) {
                try {
                    Trash.restore(item, ops);
                } catch (IOException e) {
                    ops.fail(item.file, e);
                }
            }
        });
    }

    private void extract(File zip) {
        if (busy()) return;
        start(R.string.extracting, null, ops -> ops.extract(zip, zip.getParentFile()));
    }

    private void compress(List<File> files, File dir) {
        if (busy()) return;
        String suggested = files.size() == 1 ? files.get(0).getName() : dir.getName();
        askName(R.string.compress, suggested + ".zip", false, name -> start(R.string.compressing, files,
                ops -> ops.compress(files, dir, name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip") ? name : name + ".zip")));
    }

    private interface Named {
        void name(String name);
    }

    private static boolean valid(String name) {
        return !name.isEmpty() && !name.equals(".") && !name.equals("..") && name.indexOf('/') < 0 && name.indexOf('\0') < 0
                && name.getBytes(StandardCharsets.UTF_8).length <= 255;
    }

    private void askName(int action, String suggested, boolean selectStem, Named then) {
        EditText input = Ui.field(new EditText(this));
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setContentDescription(getString(action));
        input.setText(suggested);
        int dot = suggested.lastIndexOf('.');
        if (selectStem && dot > 0) input.setSelection(0, dot);
        else input.selectAll();
        Runnable done = () -> {
            String name = input.getText().toString().trim();
            if (valid(name)) then.name(name);
            else toast(getString(R.string.bad_name));
        };
        Sheet sheet = new Sheet(this, getString(action)).view(input).primary(getString(R.string.ok), done).keyboard();
        input.setOnEditorActionListener((v, a, e) -> {
            sheet.dismiss();
            done.run();
            return true;
        });
        // The keyboard can outlive the sheet it was raised for.
        sheet.onClose(() -> ui.postDelayed(() -> {
            if (top().kind != SEARCH) keyboard(false);
        }, 100));
        sheet.show();
        input.requestFocus();
    }

    private void newFolder(File dir) {
        if (busy()) return;
        askName(R.string.new_folder, "", false, name -> {
            File f = new File(dir, name);
            if (Ops.taken(f)) toast(getString(R.string.name_taken));
            else if (!f.mkdir()) toast(getString(R.string.cant_write));
            else show();
        });
    }

    private void rename(File f) {
        if (busy()) return;
        askName(R.string.rename, f.getName(), !f.isDirectory(), name -> {
            if (name.equals(f.getName())) return;
            File target = new File(f.getParentFile(), name);
            boolean ok;
            if (name.equalsIgnoreCase(f.getName())) {
                // Only the case changes: on these volumes both names are the same file, so go through a third one.
                File step = new File(f.getParentFile(), ".bf" + System.nanoTime() + ".rename");
                ok = f.renameTo(step);
                if (ok && !(ok = !Ops.taken(target) && step.renameTo(target))) step.renameTo(f);
            } else if (Ops.taken(target)) {
                toast(getString(R.string.name_taken));
                return;
            } else {
                ok = f.renameTo(target);
            }
            if (!ok) toast(getString(R.string.cant_write));
            else android.media.MediaScannerConnection.scanFile(getApplicationContext(),
                    new String[]{f.getPath(), target.getPath()}, null, null);
            selected.clear();
            show();
        });
    }

    private void details(List<File> files) {
        boolean one = files.size() == 1;
        File f = files.get(0);
        String head = one ? f.getName() : getString(R.string.items, files.size());
        Date changed = new Date(f.lastModified());
        String fixed = one ? getString(R.string.detail_path, f.getPath()) + "\n\n" + getString(R.string.detail_date,
                android.text.format.DateFormat.getMediumDateFormat(this).format(changed) + " "
                        + android.text.format.DateFormat.getTimeFormat(this).format(changed)) + "\n\n" : "";
        TextView text = Ui.text(this, fixed + getString(R.string.calculating), 17, R.color.text_dim);
        // Its own thread: a big folder must not hold back the next listing, and closing the sheet stops it.
        Thread t = new Thread(() -> {
            long[] sum = new long[3];
            for (File file : files) measure(file, 0, sum);
            ui.post(() -> text.setText(fixed + getString(R.string.detail_size, Format.size(sum[0]), sum[1], sum[2])));
        }, "details");
        new Sheet(this, head).view(text).onClose(t::interrupt).show();
        t.start();
    }

    /** Adds bytes, files and folders. */
    private static void measure(File f, int depth, long[] sum) {
        if (Thread.currentThread().isInterrupted() || depth > 64) return;
        Stat s = Stat.of(f.getPath());
        if (s.dir && !s.link) {
            sum[2]++;
            File[] children = f.listFiles();
            if (children != null) for (File child : children) measure(child, depth + 1, sum);
        } else {
            sum[1]++;
            sum[0] += s.size;
        }
    }

    // The running job: looked at only while this screen is visible.

    private void watchJob() {
        ui.removeCallbacks(watchJob);
        Job job = Job.current;
        if (job == null || isDestroyed()) return;
        if (job.finished) {
            endJob(job);
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (built) panel.show(job);
        Job.Question q = job.question;
        if (q != null && q != asked) ask(job, q);
        ui.postDelayed(watchJob, 200);
    }

    private void ask(Job job, Job.Question q) {
        asked = q;
        boolean[] all = {false};
        LinearLayout same = Ui.row(this, R.drawable.ic_box, getString(R.string.apply_all), null, null);
        same.setBackground(Ui.control(this, 14));
        same.setClickable(true);
        same.setFocusable(true);
        same.setOnClickListener(v -> {
            all[0] = !all[0];
            same.setSelected(all[0]);
            ((ImageView) same.getChildAt(0)).setImageDrawable(Ui.icon(this,
                    all[0] ? R.drawable.ic_select_all : R.drawable.ic_box, all[0] ? R.color.accent : R.color.text_dim, 24));
            same.setBackground(all[0] ? Ui.chosen(this, 14) : Ui.control(this, 14));
        });
        Sheet sheet = new Sheet(this, getString(R.string.conflict, q.dest.getName())).view(same)
                .primary(getString(R.string.keep_both), () -> job.answer(Ops.KEEP_BOTH, all[0]));
        if (q.canReplace) sheet.secondary(getString(q.dest.isDirectory() ? R.string.merge : R.string.replace),
                () -> job.answer(Ops.REPLACE, all[0]));
        sheet.secondary(getString(R.string.skip), () -> job.answer(Ops.SKIP, all[0]));
        // Closed without choosing: the whole operation stops.
        sheet.onClose(() -> {
            if (asked == q && job.question == q) job.cancel();
        });
        questionSheet = sheet;
        sheet.show();
    }

    private void endJob(Job job) {
        Job.current = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (questionSheet != null) questionSheet.dismiss();
        Ops ops = job.ops;
        if (ops.failed > 0) {
            new Sheet(this, getString(R.string.failed, ops.failed)).text(ops.error).show();
        } else if (ops.skipped > 0) {
            toast(getString(R.string.skipped, ops.skipped));
        }
        if (!built) return;
        panel.setVisibility(View.GONE);
        // A walk is not repeated for what was just changed: what is gone leaves the list.
        if (top().results != null) {
            prune(top());
            refreshSelection();
        } else {
            keepPlace();
            show();
        }
    }
}
