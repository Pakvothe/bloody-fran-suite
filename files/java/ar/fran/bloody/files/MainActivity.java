package ar.fran.bloody.files;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends BloodyActivity implements Scan.Words {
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
    private TextView up, title, status, stopKey, empty, searchKey, menuKey, aboutKey, hereKey, everywhereKey;
    private HorizontalScrollView crumbScroll;
    private LinearLayout crumbs, statusLine, scope, bar;
    private EditText query;
    private Scan scan;
    private boolean interrupted, allowed, built;
    private long folderTime;
    private int loading;
    private Trashed trashed = new Trashed();
    private AlertDialog progressDialog, questionDialog;
    private ProgressBar progressBar;
    private TextView progressName;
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
        if (progressDialog != null) progressDialog.dismiss();
        if (questionDialog != null) {
            questionDialog.setOnCancelListener(null);
            questionDialog.dismiss();
        }
    }

    // Permission

    private boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void showPermission() {
        Capped column = new Capped(this);
        column.setPadding(dp(24), dp(48), dp(24), dp(24));
        column.addView(Ui.text(this, getString(R.string.permission_title), 24, R.color.text));
        TextView why = Ui.text(this, getString(R.string.permission_why), 16, R.color.text_dim);
        why.setPadding(0, dp(16), 0, dp(24));
        column.addView(why);
        column.addView(Ui.button(this, getString(R.string.permission_allow), 16, R.color.on_accent,
                R.color.accent, null, v -> askAccess()), -1, -2);
        column.addView(Ui.button(this, getString(R.string.about), 14, R.color.text_dim, 0, null,
                v -> Ui.about(this)), -1, -2);
        ScrollView scroll = new ScrollView(this);
        FrameLayout center = new FrameLayout(this);
        center.addView(column, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL));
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

    private TextView key(String label, int description, View.OnClickListener click) {
        TextView t = Ui.button(this, label, 22, R.color.text, 0, getString(description), click);
        // Glyphs must not grow past their 48dp key with large fonts.
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 22);
        return t;
    }

    private void build() {
        Capped column = new Capped(this);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(4), dp(4), dp(4));
        up = key("‹", R.string.back, v -> back());
        header.addView(up, dp(48), dp(48));

        FrameLayout middle = new FrameLayout(this);
        title = Ui.text(this, "", 20, R.color.text);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(8), 0, dp(8), 0);
        title.setAccessibilityHeading(true);
        middle.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        crumbScroll = new HorizontalScrollView(this);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        crumbs = new LinearLayout(this);
        crumbScroll.addView(crumbs);
        middle.addView(crumbScroll, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        query = new EditText(this);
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

        searchKey = key("⌕", R.string.search, v -> openSearch());
        searchKey.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 30);
        header.addView(searchKey, dp(48), dp(48));
        menuKey = key("⋮", R.string.more, this::menu);
        header.addView(menuKey, dp(48), dp(48));
        aboutKey = key("ⓘ", R.string.about, v -> Ui.about(this));
        header.addView(aboutKey, dp(48), dp(48));
        column.addView(header, -1, -2);

        scope = new LinearLayout(this);
        scope.setPadding(dp(8), 0, dp(8), dp(4));
        hereKey = Ui.button(this, getString(R.string.search_here), 14, R.color.text, R.color.surface, null,
                v -> setScope(false));
        everywhereKey = Ui.button(this, getString(R.string.search_everywhere), 14, R.color.text, R.color.surface,
                null, v -> setScope(true));
        scope.addView(hereKey, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1);
        second.setMarginStart(dp(8));
        scope.addView(everywhereKey, second);
        column.addView(scope, -1, -2);

        statusLine = new LinearLayout(this);
        statusLine.setGravity(Gravity.CENTER_VERTICAL);
        statusLine.setPadding(dp(16), 0, dp(8), 0);
        status = Ui.text(this, "", 14, R.color.text_dim);
        statusLine.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        stopKey = Ui.button(this, getString(R.string.stop), 14, R.color.accent, 0, null, v -> stopScan());
        stopKey.setPadding(dp(12), 0, dp(12), 0);
        statusLine.addView(stopKey, -2, -2);
        column.addView(statusLine, -1, -2);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        adapter = new RowAdapter(this, selected.keySet());
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> tap(adapter.getItem(i)));
        list.setOnItemLongClickListener((p, v, i, id) -> {
            Row row = adapter.getItem(i);
            if (row.file == null || row.action != null) return false;
            toggle(row);
            return true;
        });
        body.addView(list);
        empty = Ui.text(this, "", 16, R.color.text_dim);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), dp(32), dp(32), dp(32));
        body.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        bar = new LinearLayout(this);
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.setBackgroundColor(getColor(R.color.surface));
        column.addView(bar, -1, -2);

        FrameLayout center = new FrameLayout(this);
        center.addView(column, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        setScreen(center);
        built = true;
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
        empty.setText("");
        status.setText("");
        statusLine.setVisibility(View.GONE);
        crumbScroll.setVisibility(s.kind == FOLDER ? View.VISIBLE : View.GONE);
        query.setVisibility(s.kind == SEARCH ? View.VISIBLE : View.GONE);
        scope.setVisibility(s.kind == SEARCH && s.dir != null ? View.VISIBLE : View.GONE);
        title.setVisibility(s.kind == FOLDER || s.kind == SEARCH ? View.GONE : View.VISIBLE);
        up.setVisibility(s.kind == HOME ? View.GONE : View.VISIBLE);
        searchKey.setVisibility(s.kind == HOME || s.kind == FOLDER ? View.VISIBLE : View.GONE);
        menuKey.setVisibility(s.kind == HOME || s.kind == FOLDER || s.kind == TRASH ? View.VISIBLE : View.GONE);
        aboutKey.setVisibility(s.kind == HOME ? View.VISIBLE : View.GONE);
        if (s.results != null) {
            if (s.kind == SEARCH) {
                if (!query.getText().toString().equals(s.query)) query.setText(s.query);
                setScopeKeys(s);
            } else {
                title.setText(s.kind == SPACE ? R.string.space : R.string.duplicates);
            }
            statusLine.setVisibility(View.VISIBLE);
            stopKey.setVisibility(View.GONE);
            status.setText(s.said);
            adapter.set(s.results);
            prune(s);
            list.setSelectionFromTop(s.first, s.top);
        } else if (s.kind == HOME) {
            title.setText(R.string.app_name);
            home();
        } else if (s.kind == FOLDER) {
            crumbs(s.dir);
            folder(s);
        } else if (s.kind == SEARCH) {
            if (!query.getText().toString().equals(s.query)) query.setText(s.query);
            setScopeKeys(s);
            if (s.query.isEmpty()) {
                query.requestFocus();
                query.post(() -> keyboard(true));
            } else {
                startSearch();
            }
        } else if (s.kind == SPACE) {
            title.setText(R.string.space);
            startScan(Scan.SPACE);
        } else if (s.kind == DUPLICATES) {
            title.setText(R.string.duplicates);
            startScan(Scan.DUPLICATES);
        } else {
            title.setText(R.string.trash);
            trash(s);
        }
        refreshSelection();
    }

    private void home() {
        List<Row> rows = new ArrayList<>();
        File main = Environment.getExternalStorageDirectory();
        String[] dirs = {Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DCIM, Environment.DIRECTORY_PICTURES,
                Environment.DIRECTORY_DOCUMENTS, Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_MOVIES};
        int[] names = {R.string.downloads, R.string.camera, R.string.pictures, R.string.documents, R.string.music,
                R.string.videos};
        int[] icons = {R.drawable.ic_folder, R.drawable.ic_image, R.drawable.ic_image, R.drawable.ic_file,
                R.drawable.ic_audio, R.drawable.ic_video};
        for (int i = 0; i < dirs.length; i++) {
            File dir = new File(main, dirs[i]);
            if (dir.isDirectory()) rows.add(shortcut(getString(names[i]), "", icons[i], () -> openFolder(dir)));
        }
        rows.add(Row.header(getString(R.string.storage)));
        for (Storage.Volume v : volumes) {
            String sub = "";
            try {
                StatFs fs = new StatFs(v.root.getPath());
                sub = getString(R.string.used_free, Format.size(fs.getTotalBytes() - fs.getAvailableBytes()),
                        Format.size(fs.getAvailableBytes()));
            } catch (IllegalArgumentException ignored) { /* just removed */ }
            rows.add(shortcut(v.name, sub, R.drawable.ic_storage, () -> openFolder(v.root)));
        }
        rows.add(Row.header(getString(R.string.tools)));
        rows.add(shortcut(getString(R.string.space), getString(R.string.space_hint), R.drawable.ic_space,
                () -> open(new Screen(SPACE, null))));
        rows.add(shortcut(getString(R.string.duplicates), getString(R.string.duplicates_hint), R.drawable.ic_copies,
                () -> open(new Screen(DUPLICATES, null))));
        rows.add(shortcut(getString(R.string.trash), "", R.drawable.ic_trash, () -> open(new Screen(TRASH, null))));
        adapter.set(rows);
    }

    private static Row shortcut(String name, String sub, int icon, Runnable action) {
        Row r = new Row();
        r.name = name;
        r.sub = sub;
        r.icon = icon;
        r.action = action;
        return r;
    }

    private String volumeName(File dir) {
        Storage.Volume v = Storage.of(volumes, dir);
        return v == null ? dir.getName() : v.root.equals(dir) ? v.name : dir.getName();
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
            TextView t = Ui.button(this, last ? name : name + "  ›", 16, last ? R.color.text : R.color.text_dim,
                    0, name, v -> {
                        if (!f.equals(dir)) jump(f);
                    });
            t.setPadding(dp(8), 0, dp(8), 0);
            crumbs.addView(t, -2, -2);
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
    private void load(Screen s, int emptyText, Load work) {
        int turn = loading;
        Runnable slow = () -> {
            if (turn == loading) empty.setText(R.string.loading);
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
                empty.setText(done.isEmpty() ? getString(message) : "");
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
        load(s, R.string.empty_folder, () -> {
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
        load(s, R.string.trash_empty, () -> {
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
        setScopeKeys(s);
        startSearch();
    }

    private void setScopeKeys(Screen s) {
        for (TextView t : new TextView[]{hereKey, everywhereKey}) {
            boolean on = (t == everywhereKey) == s.everywhere;
            t.setBackground(Ui.round(this, getColor(on ? R.color.accent : R.color.surface), 18));
            t.setTextColor(getColor(on ? R.color.on_accent : R.color.text));
            t.setSelected(on);
        }
    }

    private void startSearch() {
        Screen s = top();
        if (s.kind != SEARCH) return;
        if (scan != null) scan.stop = true;
        selected.clear();
        refreshSelection();
        s.results = null;
        adapter.set(Collections.emptyList());
        empty.setText("");
        if (s.query.trim().isEmpty()) {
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
                    empty.setText(n == 0 ? getString(search ? R.string.no_results : kind == Scan.SPACE
                            ? R.string.empty_folder : R.string.no_duplicates) : "");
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
        if (row.action != null) row.action.run();
        else if (row.header) return;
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

    private void refreshSelection() {
        Screen s = top();
        boolean picking = !selected.isEmpty();
        catchBack(picking || stack.size() > 1);
        adapter.notifyDataSetChanged();
        if (picking) {
            title.setVisibility(View.VISIBLE);
            title.setText(getString(R.string.selected, selected.size()));
            crumbScroll.setVisibility(View.GONE);
            query.setVisibility(View.GONE);
            up.setVisibility(View.VISIBLE);
            up.setText("✕");
            searchKey.setVisibility(View.GONE);
            menuKey.setVisibility(View.GONE);
        } else if (up.getText().equals("✕")) {
            up.setText("‹");
            up.setVisibility(s.kind == HOME ? View.GONE : View.VISIBLE);
            crumbScroll.setVisibility(s.kind == FOLDER ? View.VISIBLE : View.GONE);
            query.setVisibility(s.kind == SEARCH ? View.VISIBLE : View.GONE);
            title.setVisibility(s.kind == FOLDER || s.kind == SEARCH ? View.GONE : View.VISIBLE);
            title.setText(s.kind == SPACE ? R.string.space : s.kind == DUPLICATES ? R.string.duplicates
                    : s.kind == TRASH ? R.string.trash : R.string.app_name);
            searchKey.setVisibility(s.kind == HOME || s.kind == FOLDER ? View.VISIBLE : View.GONE);
            menuKey.setVisibility(s.kind == HOME || s.kind == FOLDER || s.kind == TRASH ? View.VISIBLE : View.GONE);
        }
        buttons(s, picking);
    }

    private void button(int label, View.OnClickListener click) {
        TextView t = Ui.button(this, getString(label), 14, R.color.text, 0, null, click);
        t.setPadding(dp(4), 0, dp(4), 0);
        Ui.fit(t, 14);
        bar.addView(t, new LinearLayout.LayoutParams(0, dp(52), 1));
    }

    private void buttons(Screen s, boolean picking) {
        bar.removeAllViews();
        if (picking && s.kind == TRASH) {
            button(R.string.restore, v -> restoreSelected());
            button(R.string.delete_forever, v -> deleteForever(picked()));
            button(R.string.select_all, v -> selectAll());
        } else if (picking) {
            button(R.string.copy, v -> cut(false));
            button(R.string.move, v -> cut(true));
            button(R.string.delete, v -> throwAway());
            button(R.string.share, v -> share());
            button(R.string.more, this::selectionMenu);
        } else if (!clip.isEmpty() && (s.kind == FOLDER || s.kind == HOME)) {
            if (s.kind == FOLDER) {
                button(clipMoves ? R.string.move_here : R.string.paste_here, v -> paste(s.dir));
                button(R.string.new_folder, v -> newFolder(s.dir));
            }
            button(R.string.cancel, v -> {
                clip = new ArrayList<>();
                refreshSelection();
            });
        } else if (s.kind == DUPLICATES && !adapter.rows.isEmpty() && stopKey.getVisibility() != View.VISIBLE) {
            button(R.string.select_extras, v -> selectExtras());
        }
        bar.setVisibility(bar.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void selectAll() {
        for (Row row : adapter.rows) if (row.file != null) selected.put(row.file.getPath(), row.dir);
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

    private void menu(View anchor) {
        Screen s = top();
        PopupMenu m = new PopupMenu(this, anchor);
        if (s.kind == FOLDER) {
            m.getMenu().add(R.string.new_folder).setOnMenuItemClickListener(i -> run(() -> newFolder(s.dir)));
            m.getMenu().add(R.string.sort).setOnMenuItemClickListener(i -> run(this::sortDialog));
            m.getMenu().add(R.string.select_all).setOnMenuItemClickListener(i -> run(this::selectAll));
            m.getMenu().add(R.string.refresh).setOnMenuItemClickListener(i -> run(this::show));
            m.getMenu().add(R.string.space_here).setOnMenuItemClickListener(i -> run(() -> open(new Screen(SPACE, s.dir))));
            m.getMenu().add(R.string.duplicates_here)
                    .setOnMenuItemClickListener(i -> run(() -> open(new Screen(DUPLICATES, s.dir))));
        }
        if (s.kind == TRASH) {
            m.getMenu().add(R.string.empty_trash).setOnMenuItemClickListener(i -> run(this::emptyTrash));
        } else {
            m.getMenu().add(R.string.show_hidden).setCheckable(true).setChecked(hidden()).setOnMenuItemClickListener(i -> run(() -> {
                prefs.edit().putBoolean("hidden", !hidden()).apply();
                show();
            }));
        }
        m.getMenu().add(R.string.about).setOnMenuItemClickListener(i -> run(() -> Ui.about(this)));
        m.show();
    }

    private static boolean run(Runnable r) {
        r.run();
        return true;
    }

    private void selectionMenu(View anchor) {
        List<File> files = picked();
        Screen s = top();
        PopupMenu m = new PopupMenu(this, anchor);
        if (files.size() == 1) {
            File f = files.get(0);
            m.getMenu().add(R.string.rename).setOnMenuItemClickListener(i -> run(() -> rename(f)));
            if (s.kind != FOLDER) m.getMenu().add(R.string.show_in_folder).setOnMenuItemClickListener(i -> run(() -> {
                openFolder(f.getParentFile());
            }));
            if (!selected.get(f.getPath())) {
                m.getMenu().add(R.string.open_with).setOnMenuItemClickListener(i -> run(() -> view(f)));
                if (f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".zip"))
                    m.getMenu().add(R.string.extract).setOnMenuItemClickListener(i -> run(() -> extract(f)));
            }
        }
        m.getMenu().add(R.string.details).setOnMenuItemClickListener(i -> run(() -> details(files)));
        if (s.kind == FOLDER) m.getMenu().add(R.string.compress).setOnMenuItemClickListener(i -> run(() -> compress(files, s.dir)));
        m.getMenu().add(R.string.delete_forever).setOnMenuItemClickListener(i -> run(() -> deleteForever(files)));
        m.getMenu().add(R.string.select_all).setOnMenuItemClickListener(i -> run(this::selectAll));
        m.show();
    }

    private void sortDialog() {
        String[] keys = {getString(R.string.sort_name), getString(R.string.sort_date), getString(R.string.sort_size),
                getString(R.string.sort_type)};
        int[] choice = {prefs.getInt("sort", 0)};
        new AlertDialog.Builder(this).setTitle(R.string.sort)
                .setSingleChoiceItems(keys, choice[0], (d, i) -> choice[0] = i)
                .setPositiveButton(R.string.ascending, (d, w) -> sortBy(choice[0], false))
                .setNegativeButton(R.string.descending, (d, w) -> sortBy(choice[0], true))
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
        new AlertDialog.Builder(this).setTitle(f.getName())
                .setPositiveButton(R.string.extract, (d, w) -> extract(f))
                .setNeutralButton(R.string.open_with, (d, w) -> view(f))
                .setNegativeButton(R.string.cancel, null).show();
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
        new AlertDialog.Builder(this).setMessage(message)
                .setPositiveButton(action, (d, w) -> yes.run())
                .setNegativeButton(R.string.cancel, null).show();
    }

    private String describeSelection(List<File> files) {
        return files.size() == 1 ? files.get(0).getName() : getString(R.string.items, files.size());
    }

    private void throwAway() {
        if (busy()) return;
        List<File> files = picked();
        List<Storage.Volume> on = volumes;
        confirm(getString(R.string.ask_trash, describeSelection(files)), R.string.delete,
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
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setText(suggested);
        int dot = suggested.lastIndexOf('.');
        if (selectStem && dot > 0) input.setSelection(0, dot);
        else input.selectAll();
        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(dp(20), dp(8), dp(20), 0);
        frame.addView(input);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(action).setView(frame)
                .setPositiveButton(R.string.ok, (x, w) -> {
                    String name = input.getText().toString().trim();
                    if (valid(name)) then.name(name);
                    else toast(getString(R.string.bad_name));
                })
                .setNegativeButton(R.string.cancel, null).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        input.requestFocus();
    }

    private void newFolder(File dir) {
        askName(R.string.new_folder, "", false, name -> {
            File f = new File(dir, name);
            if (Ops.taken(f)) toast(getString(R.string.name_taken));
            else if (!f.mkdir()) toast(getString(R.string.cant_write));
            else show();
        });
    }

    private void rename(File f) {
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
        String fixed = one ? getString(R.string.detail_path, f.getPath()) + "\n\n" + getString(R.string.detail_date,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(f.lastModified()))) + "\n\n" : "";
        AlertDialog d = new AlertDialog.Builder(this).setTitle(head)
                .setMessage(fixed + getString(R.string.calculating))
                .setPositiveButton(R.string.ok, null).show();
        // Its own thread: a big folder must not hold back the next listing, and closing the dialog stops it.
        Thread t = new Thread(() -> {
            long[] sum = new long[3];
            for (File file : files) measure(file, 0, sum);
            ui.post(() -> d.setMessage(fixed + getString(R.string.detail_size, Format.size(sum[0]), sum[1], sum[2])));
        }, "details");
        d.setOnDismissListener(x -> t.interrupt());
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
        if (progressDialog == null) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(dp(24), dp(16), dp(24), 0);
            progressName = Ui.text(this, "", 14, R.color.text_dim);
            progressName.setSingleLine();
            progressName.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            column.addView(progressName);
            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setMax(1000);
            column.addView(progressBar, -1, -2);
            progressDialog = new AlertDialog.Builder(this).setTitle(job.title).setView(column)
                    .setNegativeButton(R.string.cancel, (d, w) -> {
                        job.cancel();
                        progressDialog = null;
                        ui.post(watchJob);
                    }).setCancelable(false).show();
        }
        // Setting the same text would lay the dialog out again for nothing.
        if (!TextUtils.equals(progressName.getText(), job.name)) progressName.setText(job.name);
        if (progressBar.isIndeterminate() != (job.total == 0)) progressBar.setIndeterminate(job.total == 0);
        if (job.total > 0) progressBar.setProgress((int) (job.bytes * 1000 / job.total));
        Job.Question q = job.question;
        if (q != null && (q != asked || questionDialog == null || !questionDialog.isShowing())) ask(job, q);
        ui.postDelayed(watchJob, 200);
    }

    private void ask(Job job, Job.Question q) {
        asked = q;
        CheckBox all = new CheckBox(this);
        all.setText(R.string.apply_all);
        all.setMinHeight(dp(48));
        LinearLayout frame = new LinearLayout(this);
        frame.setPadding(dp(20), dp(8), dp(20), 0);
        frame.addView(all);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.conflict, q.dest.getName()))
                .setView(frame)
                .setPositiveButton(R.string.keep_both, (d, w) -> job.answer(Ops.KEEP_BOTH, all.isChecked()))
                .setNeutralButton(R.string.skip, (d, w) -> job.answer(Ops.SKIP, all.isChecked()))
                .setOnCancelListener(d -> job.cancel());
        if (q.canReplace) b.setNegativeButton(q.dest.isDirectory() ? R.string.merge : R.string.replace,
                (d, w) -> job.answer(Ops.REPLACE, all.isChecked()));
        questionDialog = b.show();
    }

    private void endJob(Job job) {
        Job.current = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (progressDialog != null) progressDialog.dismiss();
        progressDialog = null;
        Ops ops = job.ops;
        if (ops.failed > 0) {
            new AlertDialog.Builder(this).setTitle(getString(R.string.failed, ops.failed)).setMessage(ops.error)
                    .setPositiveButton(R.string.ok, null).show();
        } else if (ops.skipped > 0) {
            toast(getString(R.string.skipped, ops.skipped));
        }
        if (!built) return;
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
