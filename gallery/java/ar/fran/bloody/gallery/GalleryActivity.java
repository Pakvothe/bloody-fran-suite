package ar.fran.bloody.gallery;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** The gallery: photos by date and albums, search, selection, trash, and picking for other apps. */
public final class GalleryActivity extends BloodyActivity implements PhotoGrid.Listener, Viewer.Host {
    private static final int REQUEST_READ = 10;
    private static final long NO_ALBUM = Long.MIN_VALUE;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Actions actions;
    private Info info;

    private Library library = Library.empty();
    private boolean loaded, libraryTrash;
    private int generation, shownGeneration;

    // What is on screen.
    private boolean albumsTab, trash, searching;
    private long album = NO_ALBUM;
    private int filter, albumOrder;
    private String query = "";
    private long restoreViewer = -1, restoreScroll = -1;

    // Picking for another app.
    private boolean picking, pickMultiple, pickImages = true, pickVideos = true;

    private PhotoGrid grid;
    private Viewer viewer;
    private TextView title, pickDone;
    private ImageView back, searchKey, moreKey, settingsKey;
    private EditText search;
    private LinearLayout column, banner, tabs, selectionBar;
    private FrameLayout emptyBox;
    private TextView selShare, selDelete, selMove, selRestore, selMore;
    private int chosen;

    private final Runnable reload = this::reload;
    private final Runnable searchNow = () -> show(false);
    private ContentObserver observer;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        actions = new Actions(this);
        info = new Info(this);
        albumOrder = getPreferences(MODE_PRIVATE).getInt("albums", 0);
        readIntent();
        if (saved != null) {
            albumsTab = saved.getBoolean("albumsTab");
            trash = saved.getBoolean("trash");
            album = saved.getLong("album", NO_ALBUM);
            filter = saved.getInt("filter");
            searching = saved.getBoolean("searching");
            query = saved.getString("query", "");
            restoreViewer = saved.getLong("viewer", -1);
            restoreScroll = saved.getLong("scroll", -1);
        }
        build();
        if (saved == null && !canRead()) askToRead();
    }

    private void readIntent() {
        Intent i = getIntent();
        String action = i.getAction();
        picking = Intent.ACTION_PICK.equals(action) || Intent.ACTION_GET_CONTENT.equals(action);
        if (!picking) return;
        pickMultiple = i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        String[] types = i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        if (types == null) {
            String type = i.getType();
            if (type == null && i.getData() != null) type = getContentResolver().getType(i.getData());
            types = new String[] {type == null ? "*/*" : type};
        }
        pickImages = pickVideos = false;
        for (String t : types) {
            boolean any = t.startsWith("*");
            pickImages |= any || t.startsWith("image/") || t.endsWith("/image");
            pickVideos |= any || t.startsWith("video/") || t.endsWith("/video");
        }
        if (!pickImages && !pickVideos) pickImages = pickVideos = true;
    }

    // ---- screen ----

    private void build() {
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(Ui.dp(this, 64));
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        back = Icons.button(this, R.drawable.b_back, R.string.back, v -> onBack());
        title = Ui.title(this, "");
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        search = Ui.field(new EditText(this));
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setHint(R.string.search_hint);
        search.setMinHeight(Ui.dp(this, 48));
        searchKey = Icons.button(this, R.drawable.b_search, R.string.search, v -> openSearch());
        moreKey = Icons.button(this, R.drawable.b_more, R.string.more, v -> menu());
        settingsKey = Icons.button(this, R.drawable.b_settings, R.string.settings, v -> Ui.about(this));
        top.addView(back);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(searchKey);
        top.addView(moreKey);
        top.addView(settingsKey);
        column.addView(top);

        banner = new LinearLayout(this);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        banner.setBackground(Ui.shape(this, getColor(R.color.surface_high), 14));
        banner.addView(Ui.detail(this, getString(R.string.partial)), new LinearLayout.LayoutParams(0, -2, 1));
        banner.addView(Ui.button(this, getString(R.string.choose_more), 14, R.color.accent, 0, null, v -> askToRead()));
        LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(-1, -2);
        card.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
        column.addView(banner, card);

        FrameLayout middle = new FrameLayout(this);
        grid = new PhotoGrid(this, this);
        grid.setContentDescription(getString(R.string.app_name));
        middle.addView(grid);
        emptyBox = new FrameLayout(this);
        middle.addView(emptyBox);
        column.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1));

        tabs = Ui.tabs(this, new int[] {R.drawable.ic_photo, R.drawable.ic_albums},
                new CharSequence[] {getString(R.string.photos), getString(R.string.albums)}, albumsTab ? 1 : 0,
                i -> tab(i == 1));
        column.addView(tabs);

        selShare = Icons.action(this, R.drawable.b_share, R.string.share, R.color.text, v -> actions.share(selected()));
        selRestore = Icons.action(this, R.drawable.ic_restore, R.string.restore, R.color.text,
                v -> actions.restore(selected(), this::done));
        selMove = Icons.action(this, R.drawable.ic_move, R.string.move, R.color.text,
                v -> actions.transfer(selected(), library, true, this::done));
        selDelete = Icons.action(this, R.drawable.b_delete, R.string.delete, R.color.danger, v -> {
            if (trash) actions.deleteForever(selected(), this::done);
            else actions.delete(selected(), this::done);
        });
        selMore = Icons.action(this, R.drawable.b_more, R.string.b_more, R.color.text, v -> selectionMenu());
        selectionBar = Icons.bar(this, selShare, selRestore, selMove, selDelete, selMore);
        // A sheet resting at the bottom, rounded on top like every sheet.
        android.graphics.drawable.GradientDrawable rest = Ui.shape(this, getColor(R.color.surface), 24);
        float round = Ui.dp(this, 24);
        rest.setCornerRadii(new float[] {round, round, round, round, 0, 0, 0, 0});
        selectionBar.setBackground(rest);
        column.addView(selectionBar);

        pickDone = Ui.primary(this, "", v -> returnPicked());
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(-1, -2);
        wide.setMargins(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        column.addView(pickDone, wide);

        viewer = new Viewer(this, this, actions, info);
        viewer.setVisibility(View.GONE);
        FrameLayout root = new FrameLayout(this);
        root.addView(column);
        root.addView(viewer);
        setScreen(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int ime = in.getInsets(WindowInsets.Type.ime()).bottom;
                l = i.left; t = i.top; r = i.right; b = i.bottom;
                column.setPadding(l, t, r, Math.max(b, ime));
            } else {
                l = in.getSystemWindowInsetLeft(); t = in.getSystemWindowInsetTop();
                r = in.getSystemWindowInsetRight(); b = in.getSystemWindowInsetBottom();
                column.setPadding(l, t, r, b);
            }
            viewer.insets(l, t, r, b);
            return in;
        });

        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}

            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                main.removeCallbacks(searchNow);
                main.postDelayed(searchNow, 200);
            }
        });
        chrome();
    }

    /** Titles and which bars are showing, for the current state. */
    private void chrome() {
        boolean selecting = chosen > 0;
        boolean inside = album != NO_ALBUM || trash || searching || selecting;
        back.setVisibility(inside ? View.VISIBLE : View.GONE);
        Icons.set(back, selecting ? R.drawable.b_close : R.drawable.b_back, selecting ? R.string.cancel : R.string.back);
        boolean typing = searching && !selecting;
        search.setVisibility(typing ? View.VISIBLE : View.GONE);
        title.setVisibility(typing ? View.GONE : View.VISIBLE);
        title.setPadding(Ui.dp(this, inside ? 8 : 12), 0, Ui.dp(this, 4), 0);
        Library.Album a = library.albums.get(album);
        title.setText(selecting ? getResources().getQuantityString(R.plurals.selected, chosen, chosen)
                : trash ? getString(R.string.trash)
                : album != NO_ALBUM && a != null ? a.name
                : getString(filter == 1 ? R.string.photos : filter == 2 ? R.string.videos : filter == 3 ? R.string.favourites
                : filter == 4 ? R.string.screenshots : picking ? R.string.choose : albumsTab ? R.string.albums : R.string.photos));
        searchKey.setVisibility(typing || selecting || trash ? View.GONE : View.VISIBLE);
        moreKey.setVisibility(selecting || picking ? View.GONE : View.VISIBLE);
        settingsKey.setVisibility(selecting || picking || inside ? View.GONE : View.VISIBLE);
        tabs.setVisibility(selecting || inside ? View.GONE : View.VISIBLE);
        Ui.tab(tabs, albumsTab ? 1 : 0);
        selectionBar.setVisibility(selecting && !picking ? View.VISIBLE : View.GONE);
        selRestore.setVisibility(trash ? View.VISIBLE : View.GONE);
        selShare.setVisibility(trash ? View.GONE : View.VISIBLE);
        selMove.setVisibility(trash ? View.GONE : View.VISIBLE);
        selMore.setVisibility(trash ? View.GONE : View.VISIBLE);
        pickDone.setVisibility(picking && selecting ? View.VISIBLE : View.GONE);
        pickDone.setText(getString(R.string.add, chosen));
        banner.setVisibility(partial() && !selecting ? View.VISIBLE : View.GONE);
        catchBack(inside || viewer.opened());
    }

    // ---- permissions ----

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean partial() {
        return Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                && !granted(Manifest.permission.READ_MEDIA_IMAGES);
    }

    private boolean canRead() {
        if (Build.VERSION.SDK_INT < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE);
        return granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO) || partial();
    }

    private void askToRead() {
        String[] ask;
        if (Build.VERSION.SDK_INT >= 34) {
            ask = new String[] {Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        } else if (Build.VERSION.SDK_INT >= 33) {
            ask = new String[] {Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO};
        } else if (Build.VERSION.SDK_INT >= 30) {
            ask = new String[] {Manifest.permission.READ_EXTERNAL_STORAGE};
        } else {
            // One dialog covers both on Android 10, and deleting needs the second.
            ask = new String[] {Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE};
        }
        requestPermissions(ask, REQUEST_READ);
    }

    /** After "don't ask again" only the settings screen can grant it. */
    private void askAgain() {
        boolean asked = getPreferences(MODE_PRIVATE).getBoolean("denied", false);
        String first = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (asked && !shouldShowRequestPermissionRationale(first)) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } else {
            askToRead();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == REQUEST_READ) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("denied", !canRead()).apply();
            reload();
        } else if (!actions.permission(request, results)) {
            info.permission(request, results);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        actions.result(request, result);
    }

    // ---- content ----

    @Override protected void onStart() {
        super.onStart();
        observer = new ContentObserver(main) {
            @Override public void onChange(boolean self) {
                // Camera bursts and scans send many notices: read once when they calm down.
                main.removeCallbacks(reload);
                main.postDelayed(reload, 500);
            }
        };
        viewer.start();
        getContentResolver().registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer);
        reload();
    }

    @Override protected void onStop() {
        super.onStop();
        getContentResolver().unregisterContentObserver(observer);
        main.removeCallbacks(reload);
        main.removeCallbacks(searchNow);
        viewer.stop();
        grid.thumbs().stop();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        viewer.destroy();
        worker.shutdownNow();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (grid != null) grid.thumbs().trim(level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_CRITICAL);
    }

    private void reload() {
        if (!canRead()) {
            library = Library.empty();
            loaded = true;
            show(false);
            return;
        }
        boolean fromTrash = trash;
        int mine = ++generation;
        worker.execute(() -> {
            if (mine != generation) return;
            Library next = Library.load(getContentResolver(), fromTrash);
            main.post(() -> {
                if (mine != generation || isDestroyed()) return;
                boolean same = loaded && libraryTrash == fromTrash;
                Media open = viewer.opened() ? viewer.photoMedia() : null;
                library = next;
                libraryTrash = fromTrash;
                loaded = true;
                grid.thumbs().forgive();
                show(same, open);
            });
        });
    }

    private void show(boolean keepPlace) {
        show(keepPlace, null);
    }

    /** Works out the list for the current state off the main thread, then puts it in the grid. */
    private void show(boolean keepPlace, Media open) {
        boolean albums = albumsTab && album == NO_ALBUM && !trash && query.isEmpty() && filter == 0 && !picking;
        boolean albumsForPick = picking && albumsTab && album == NO_ALBUM;
        Library from = library;
        String text = searching ? query : "";
        int wanted = filter, order = albumOrder;
        long inside = album;
        boolean inTrash = libraryTrash;
        int mine = ++shownGeneration;
        worker.execute(() -> {
            if (mine != shownGeneration) return;
            Library.Album[] list = null;
            int[] items = null;
            if (albums || albumsForPick) {
                list = from.albumList(order);
            } else {
                int[] some = new int[from.size];
                int n = 0;
                for (int i = 0; i < from.size; i++) {
                    if (inside != NO_ALBUM && from.album[i] != inside) continue;
                    if (picking && !(from.video(i) ? pickVideos : pickImages)) continue;
                    some[n++] = i;
                }
                items = java.util.Arrays.copyOf(some, n);
                if (wanted > 0 || !text.isEmpty()) items = from.search(getContentResolver(), inTrash, items, wanted, text);
            }
            Library.Album[] a = list;
            int[] found = items;
            main.post(() -> {
                if (mine != shownGeneration || isDestroyed() || from != library) return;
                if (a != null) grid.showAlbums(from, a, keepPlace);
                else grid.showItems(from, found, true, keepPlace);
                shown(open);
            });
        });
    }

    private void shown(Media open) {
        empty(loaded && grid.count() == 0);
        chrome();
        if (restoreScroll >= 0 && loaded) {
            grid.scrollToId(restoreScroll);
            restoreScroll = -1;
        }
        if (restoreViewer >= 0 && loaded) {
            for (int i = 0; i < grid.count(); i++) {
                if (library.id[grid.item(i)] == restoreViewer) {
                    viewer.open(i);
                    break;
                }
            }
            restoreViewer = -1;
            chrome();
        } else if (open != null && viewer.opened()) {
            // The list changed under the viewer: stay on the same file, or on its place if it is gone.
            int at = viewer.position();
            for (int i = 0; i < grid.count(); i++) {
                if (library.uri(grid.item(i)).equals(open.uri)) {
                    at = i;
                    break;
                }
            }
            viewer.refresh(at);
        }
    }

    private void empty(boolean none) {
        emptyBox.removeAllViews();
        if (!none) return;
        boolean denied = !canRead(), filtered = !query.isEmpty() || filter > 0;
        TextView allow = denied ? Ui.primary(this, getString(R.string.allow), v -> askAgain()) : null;
        emptyBox.addView(Ui.empty(this, filtered ? R.drawable.b_search : trash ? R.drawable.b_delete : R.drawable.ic_photo,
                getString(denied ? R.string.need_access : filtered ? R.string.no_matches
                        : trash ? R.string.trash_empty : R.string.nothing), allow));
    }

    // ---- navigation ----

    private void tab(boolean albums) {
        albumsTab = albums;
        album = NO_ALBUM;
        chrome();
        show(false);
    }

    private void openSearch() {
        searching = true;
        chrome();
        search.requestFocus();
        search.post(() -> getSystemService(InputMethodManager.class).showSoftInput(search, 0));
    }

    private void closeSearch() {
        searching = false;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.setText("");
        query = "";
        library.forgetNames();
        main.removeCallbacks(searchNow);
    }

    @Override protected void onBack() {
        if (viewer.opened()) {
            if (!viewer.handleBack()) closeViewer();
        } else if (chosen > 0) {
            grid.clearSelection();
        } else if (searching) {
            closeSearch();
            chrome();
            show(false);
        } else if (trash) {
            trash = false;
            chrome();
            reload();
        } else if (album != NO_ALBUM) {
            album = NO_ALBUM;
            chrome();
            show(false);
        }
    }

    // ---- sheets ----

    private void chooseFilter() {
        List<Integer> codes = new ArrayList<>(List.of(0, 1, 2, 4));
        List<Integer> names = new ArrayList<>(List.of(R.string.everything, R.string.photos, R.string.videos, R.string.screenshots));
        if (Build.VERSION.SDK_INT >= 30) {
            codes.add(3);
            names.add(R.string.favourites);
        }
        Sheet s = new Sheet(this, getString(R.string.filter));
        for (int i = 0; i < codes.size(); i++) {
            int code = codes.get(i);
            s.option(getString(names.get(i)), code == filter, () -> {
                filter = code;
                chrome();
                show(false);
            });
        }
        s.show();
    }

    private void menu() {
        Sheet s = new Sheet(this, getString(R.string.b_more));
        boolean albums = albumsTab && album == NO_ALBUM && !trash && query.isEmpty() && filter == 0;
        if (!trash) s.row(R.drawable.ic_filter, getString(R.string.filter), null, this::chooseFilter);
        if (albums) s.row(R.drawable.ic_sort, getString(R.string.sort_albums), null, this::chooseOrder);
        if (grid.count() > 0 && !albums && !trash) {
            s.row(R.drawable.ic_play, getString(R.string.slideshow), null, () -> {
                viewer.open(0);
                viewer.startSlides();
                chrome();
            });
        }
        if (Build.VERSION.SDK_INT >= 30 && !trash) {
            s.row(R.drawable.b_delete, getString(R.string.trash), null, () -> {
                closeSearch();
                filter = 0;
                album = NO_ALBUM;
                trash = true;
                chrome();
                reload();
            });
        }
        if (trash && grid.count() > 0) s.danger(R.drawable.b_delete, getString(R.string.empty_trash), () -> {
            grid.selectAll();
            actions.deleteForever(selected(), this::done);
        });
        if (partial()) s.row(R.drawable.ic_add, getString(R.string.choose_more), null, this::askToRead);
        s.show();
    }

    private void chooseOrder() {
        int[] names = {R.string.sort_newest, R.string.sort_name, R.string.sort_count};
        Sheet s = new Sheet(this, getString(R.string.sort_albums));
        for (int i = 0; i < names.length; i++) {
            int which = i;
            s.option(getString(names[i]), i == albumOrder, () -> {
                albumOrder = which;
                getPreferences(MODE_PRIVATE).edit().putInt("albums", which).apply();
                show(false);
            });
        }
        s.show();
    }

    private void selectionMenu() {
        Sheet s = new Sheet(this, getResources().getQuantityString(R.plurals.selected, chosen, chosen))
                .row(R.drawable.ic_copy, getString(R.string.copy_to), null,
                        () -> actions.transfer(selected(), library, false, this::done));
        if (Build.VERSION.SDK_INT >= 30) {
            s.row(R.drawable.ic_heart, getString(R.string.favourite), null,
                    () -> actions.favourite(selected(), true, this::done));
            s.row(R.drawable.ic_heart_on, getString(R.string.unfavourite), null,
                    () -> actions.favourite(selected(), false, this::done));
        }
        if (chosen == 1) {
            s.row(R.drawable.ic_rename, getString(R.string.rename), null,
                    () -> actions.rename(selected().get(0), this::done));
        }
        s.row(R.drawable.ic_select, getString(R.string.select_all), null, grid::selectAll);
        s.show();
    }

    private List<Media> selected() {
        int[] items = grid.selection();
        List<Media> list = new ArrayList<>(items.length);
        for (int i : items) list.add(Media.of(library, i));
        return list;
    }

    /** After an action on the selection. */
    private void done() {
        grid.clearSelection();
        reload();
    }

    // ---- grid ----

    @Override public void open(int position) {
        if (grid.count() == 0) return;
        if (albumsTab && album == NO_ALBUM && !trash && query.isEmpty() && (filter == 0 || picking)) {
            album = grid.album(position).id;
            chrome();
            show(false);
        } else if (picking) {
            if (pickMultiple) grid.pick(position);
            else give(List.of(Media.of(library, grid.item(position))));
        } else {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
            viewer.open(position);
            chrome();
        }
    }

    @Override public void selected(int count) {
        chosen = count;
        if (title != null) chrome();
    }

    // ---- picking ----

    private void returnPicked() {
        give(selected());
    }

    private void give(List<Media> items) {
        if (items.isEmpty()) return;
        Intent result = new Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (pickMultiple) {
            ClipData clip = ClipData.newRawUri("", items.get(0).uri);
            for (int i = 1; i < Math.min(items.size(), 500); i++) clip.addItem(new ClipData.Item(items.get(i).uri));
            result.setClipData(clip);
        }
        result.setData(items.get(0).uri);
        setResult(RESULT_OK, result);
        finish();
    }

    // ---- viewer ----

    @Override public int count() {
        return grid.count();
    }

    @Override public Media get(int position) {
        Media m = Media.of(library, grid.item(position));
        m.trashed = libraryTrash;
        return m;
    }

    @Override public Library library() {
        return library;
    }

    /** The grid under an opaque viewer would only cost the GPU work nobody sees. */
    @Override public void covering(boolean on) {
        column.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
    }

    @Override public void closeViewer() {
        int at = viewer.position();
        viewer.close();
        grid.reveal(at);
        chrome();
    }

    @Override public void changed() {
        reload();
    }

    // ---- state ----

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("albumsTab", albumsTab);
        out.putBoolean("trash", trash);
        out.putLong("album", album);
        out.putInt("filter", filter);
        out.putBoolean("searching", searching);
        out.putString("query", query);
        int at = viewer.position();
        out.putLong("viewer", viewer.opened() && at >= 0 && at < grid.count() ? library.id[grid.item(at)] : -1);
        out.putLong("scroll", grid.firstVisibleId());
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        getWindow().getDecorView().requestApplyInsets();
    }
}
