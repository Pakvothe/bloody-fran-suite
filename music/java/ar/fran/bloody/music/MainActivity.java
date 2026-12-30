package ar.fran.bloody.music;

import android.Manifest;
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
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import ar.fran.bloody.R;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

import java.util.ArrayList;
import java.util.List;

/** The library: songs, albums, artists, folders, playlists and books, with search and the player at the bottom. */
public final class MainActivity extends MusicActivity {
    private static final int SONGS = 0, BROWSE = 1, LISTS = 2, BOOKS = 3;
    /** Pages opened from a tab. */
    private static final int ALBUM = 0, ARTIST = 1, FOLDER = 2, PLAYLIST = 3, BOOK = 4;

    private int tab, segment;
    /** What was opened, one over the other, as {@code type:key}. */
    private final ArrayList<String> pages = new ArrayList<>();
    /** Null while not searching. */
    private String query;

    private LinearLayout root, header, body, bottom, tabs;
    private FrameLayout content;
    private MiniPlayer mini;
    private ListView list;
    private Rows rows;
    /** Where each page was scrolled to. */
    private final java.util.HashMap<String, int[]> scrolled = new java.util.HashMap<>();
    private String shown = "";
    private boolean flying, asked, started;
    private String playingPath = "";
    private Search search;
    private int searches;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable render = this::render;
    private final Runnable played = this::played;
    private final Runnable coversIn = () -> {
        if (rows != null) rows.notifyDataSetChanged();
    };
    private final Runnable reread = () -> Library.with(this, null);
    private ContentObserver observer;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            tab = saved.getInt("tab");
            segment = saved.getInt("segment");
            query = saved.getString("query");
            ArrayList<String> p = saved.getStringArrayList("pages");
            if (p != null) pages.addAll(p);
            asked = saved.getBoolean("asked");
        }
        build();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putInt("segment", segment);
        out.putString("query", query);
        out.putStringArrayList("pages", pages);
        out.putBoolean("asked", asked);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        Library.listen(render, true);
        player().listen(played, true);
        observer = new ContentObserver(handler) {
            @Override public void onChange(boolean self) {
                Library.changed();
                // A copy of many files tells of each one.
                handler.removeCallbacks(reread);
                handler.postDelayed(reread, 2000);
            }
        };
        getContentResolver().registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer);
        Library.stale(this);
        render();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        Library.listen(render, false);
        player().listen(played, false);
        getContentResolver().unregisterContentObserver(observer);
        handler.removeCallbacksAndMessages(null);
    }

    private void build() {
        Configuration c = getResources().getConfiguration();
        // A phone on its side has no height for a bar of tabs: they stand at the side.
        boolean side = c.screenHeightDp < 480 && c.screenWidthDp > c.screenHeightDp;
        root = new LinearLayout(this);
        root.setOrientation(side ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body = Views.column(this);
        header = Views.column(this);
        body.addView(header);
        content = new FrameLayout(this);
        body.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        mini = new MiniPlayer(this);
        body.addView(mini);
        tabs = Ui.tabs(this, new int[]{R.drawable.ic_note, R.drawable.ic_album, R.drawable.ic_list, R.drawable.ic_book},
                new CharSequence[]{getString(R.string.songs), getString(R.string.browse), getString(R.string.playlists),
                        getString(R.string.books)}, tab, i -> {
                    tab = i;
                    pages.clear();
                    query = null;
                    scrolled.clear();
                    shown = "";
                    render();
                });
        if (side) {
            tabs.setOrientation(LinearLayout.VERTICAL);
            tabs.setGravity(Gravity.CENTER);
            for (int i = 0; i < tabs.getChildCount(); i++) {
                tabs.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
                ((TextView) tabs.getChildAt(i)).setGravity(Gravity.CENTER);
            }
            root.addView(tabs, new LinearLayout.LayoutParams(Ui.dp(this, 88), -1));
            root.addView(body, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
            root.addView(tabs);
        }
        setScreen(root);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 9) {
            Library.with(this, render);
            render();
        }
    }

    private static String permission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    @Override void reload() {
        render();
    }

    /** The player changed: the small one always, the rows only when another song is playing. */
    private void played() {
        mini.show();
        Song s = player().song();
        String path = s == null ? "" : s.path();
        if (!path.equals(playingPath)) {
            playingPath = path;
            // The page of the book being read shows where it is.
            if (rows != null) rows.notifyDataSetChanged();
        }
    }

    // Navigation

    private void openPage(int type, String key) {
        remember();
        pages.add(type + ":" + key);
        query = null;
        shown = "";
        render();
    }

    private void back() {
        if (query != null) query = null;
        else if (!pages.isEmpty()) scrolled.remove(pages.remove(pages.size() - 1));
        shown = "";
        render();
    }

    @Override protected void onBack() {
        back();
    }

    private String where() {
        return query != null ? "search" : !pages.isEmpty() ? pages.get(pages.size() - 1) : "tab" + tab + "." + segment;
    }

    private void remember() {
        if (list == null || shown.isEmpty()) return;
        View first = list.getChildAt(0);
        scrolled.put(shown, new int[]{list.getFirstVisiblePosition(), first == null ? 0 : first.getTop()});
    }

    // Screens

    private void render() {
        if (!started) return;
        catchBack(query != null || !pages.isEmpty());
        mini.show();
        if (!Library.allowed(this)) {
            put(bar(getString(R.string.app_name), false), ask());
            tabs.setVisibility(View.GONE);
            return;
        }
        tabs.setVisibility(View.VISIBLE);
        Library l = Library.current;
        if (l == null) {
            Library.with(this, render);
            if (Library.current == null) {
                put(bar(getString(R.string.app_name), false), note(getString(R.string.loading)));
                return;
            }
            l = Library.current;
        }
        Song s = player().song();
        playingPath = s == null ? "" : s.path();
        if (query != null) {
            searching(l);
            return;
        }
        remember();
        if (!pages.isEmpty()) {
            page(l, pages.get(pages.size() - 1));
            return;
        }
        switch (tab) {
            case SONGS:
                songs(l);
                break;
            case BROWSE:
                browse(l);
                break;
            case LISTS:
                playlists(l);
                break;
            default:
                books(l);
        }
    }

    private void put(View top, View middle) {
        header.removeAllViews();
        if (top != null) header.addView(top);
        content.removeAllViews();
        content.addView(Views.narrow(this, middle));
        list = null;
        rows = null;
        shown = "";
    }

    private void putList(View top, Rows r, View head) {
        ListView l = r.list(this, head);
        put(top, l);
        list = l;
        rows = r;
        shown = where();
        int[] at = scrolled.get(shown);
        if (at != null) l.setSelectionFromTop(at[0], at[1]);
        l.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView v, int state) {
                ((Rows.Fast) v).moving(state);
                boolean fast = state == SCROLL_STATE_FLING;
                if (flying && !fast) {
                    flying = false;
                    // Now the covers that were skipped.
                    r.notifyDataSetChanged();
                }
                flying = fast;
            }

            @Override public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {}
        });
    }

    private View bar(CharSequence title, boolean back, View... more) {
        List<View> buttons = new ArrayList<>(List.of(more));
        if (Library.allowed(this)) {
            buttons.add(Ui.iconButton(this, R.drawable.b_search, getString(R.string.search), false, v -> {
                remember();
                query = "";
                shown = "";
                render();
            }));
        }
        if (!back) buttons.add(Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false, v -> Ui.about(this)));
        return Ui.bar(this, title, back ? v -> back() : null, buttons.toArray(new View[0]));
    }

    private View note(CharSequence text) {
        return Ui.empty(this, R.drawable.ic_note, text, null);
    }

    private View ask() {
        boolean refused = asked && !shouldShowRequestPermissionRationale(permission());
        TextView allow = Ui.primary(this, getString(refused ? R.string.open_settings : R.string.allow), v -> {
            if (refused) {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
            } else {
                asked = true;
                // Android 10 shows one question for both, and only with both can the .m4b files be seen.
                requestPermissions(Build.VERSION.SDK_INT == 29 ? new String[]{permission(), Manifest.permission.WRITE_EXTERNAL_STORAGE}
                        : new String[]{permission()}, 9);
            }
        });
        return scrolling(Ui.empty(this, R.drawable.ic_note, getString(R.string.why_permission), allow));
    }

    private View scrolling(View v) {
        android.widget.ScrollView s = new android.widget.ScrollView(this);
        s.setFillViewport(true);
        s.addView(v);
        return s;
    }

    private String unknown(String name, int word) {
        return name.isEmpty() ? getString(word) : name;
    }

    // Songs

    private void bindSong(RowView r, Song s, boolean faint, Runnable more) {
        Player p = player();
        boolean active = p.song() != null && p.song().id == s.id && !p.isExternal();
        r.set(s.title, s.artist.isEmpty() ? getString(R.string.unknown_artist) : s.artist,
                s.duration > 0 ? Core.time(s.duration) : "", active, faint, more);
        r.icon(R.drawable.ic_note, active ? R.color.accent : R.color.text_dim);
        r.cover(Covers.get(this).get(s, Ui.dp(this, 48), flying ? null : coversIn));
    }

    private void songMenu(Song s) {
        Sheet sheet = new Sheet(this, s.title);
        goRows(sheet, s);
        Menus.song(this, sheet, s);
        sheet.show();
    }

    private void goRows(Sheet sheet, Song s) {
        Library l = Library.current;
        if (l == null) return;
        Group album = holding(l.albums, s), artist = holding(l.artists, s);
        if (album != null) sheet.row(R.drawable.ic_album, getString(R.string.go_to_album), null, () -> openPage(ALBUM, album.key));
        if (artist != null) sheet.row(R.drawable.ic_artist, getString(R.string.go_to_artist), null, () -> openPage(ARTIST, artist.key));
    }

    private static Group holding(Group[] groups, Song s) {
        Library l = Library.current;
        for (Group g : groups) for (int i : g.songs) if (l.songs[i] == s) return g;
        return null;
    }

    private void play(List<Song> list, int from, boolean shuffled) {
        player().start(list, from, shuffled, null, 0);
    }

    private void songs(Library l) {
        View top = bar(getString(R.string.songs), false);
        int[] order = l.byTitle;
        if (order.length == 0) {
            put(top, scrolling(note(getString(R.string.no_music))));
            return;
        }
        LinearLayout head = Views.column(this);
        TextView all = Ui.primary(this, getString(R.string.shuffle_all), v -> play(l.songs(order), -1, true));
        withIcon(all, R.drawable.ic_shuffle, R.color.on_accent);
        head.addView(all, Views.margins(this, -1, -2, 16, 4, 16, 8));
        Rows r = new Rows() {
            @Override public int getCount() {
                return order.length;
            }

            @Override void bind(RowView row, int i) {
                Song s = l.songs[order[i]];
                bindSong(row, s, false, () -> songMenu(s));
            }

            @Override void click(int i) {
                play(l.songs(order), i, player().shuffle);
            }
        };
        putList(top, r, head);
        ((Rows.Fast) list).quick(order.length > 60);
    }

    /** The icon and the words together in the middle of a button. */
    private void withIcon(TextView button, int icon, int color) {
        android.text.SpannableString s = new android.text.SpannableString("   " + button.getText());
        android.graphics.drawable.Drawable d = Ui.icon(this, icon, color, 22);
        s.setSpan(new android.text.style.ImageSpan(d, android.text.style.ImageSpan.ALIGN_BASELINE) {
            @Override public void draw(android.graphics.Canvas canvas, CharSequence text, int start, int end, float x, int top,
                    int y, int bottom, android.graphics.Paint paint) {
                canvas.save();
                // Centred on the capitals of the line.
                canvas.translate(x, y - paint.getTextSize() * 0.36f - d.getBounds().height() / 2f);
                d.draw(canvas);
                canvas.restore();
            }
        }, 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setContentDescription(button.getText());
        button.setText(s);
    }

    // Albums, artists, folders

    private void browse(Library l) {
        LinearLayout top = Views.column(this);
        top.addView(bar(getString(R.string.browse), false));
        LinearLayout choose = Ui.segments(this, new CharSequence[]{getString(R.string.albums), getString(R.string.artists),
                getString(R.string.folders)}, segment, i -> {
                    remember();
                    segment = i;
                    shown = "";
                    render();
                });
        top.addView(choose, Views.margins(this, -1, -2, 16, 0, 16, 8));
        Group[] groups = segment == 0 ? l.albums : segment == 1 ? l.artists : l.folders;
        if (groups.length == 0) {
            put(top, scrolling(note(getString(R.string.no_music))));
            return;
        }
        int type = segment == 0 ? ALBUM : segment == 1 ? ARTIST : FOLDER;
        Rows r = new Rows() {
            @Override public int getCount() {
                return groups.length;
            }

            @Override void bind(RowView row, int i) {
                bindGroup(row, type, groups[i]);
            }

            @Override void click(int i) {
                openPage(type, groups[i].key);
            }
        };
        putList(top, r, null);
        ((Rows.Fast) list).quick(groups.length > 60);
    }

    private String nameOf(int type, Group g) {
        if (type == ALBUM) return unknown(g.name, R.string.unknown_album);
        if (type == ARTIST) return unknown(g.name, R.string.unknown_artist);
        return unknown(g.name, R.string.storage);
    }

    private String underOf(int type, Group g) {
        String count = Menus.count(this, g.songs.length);
        if (type == ALBUM) {
            Song s = Library.current.songs[g.songs[0]];
            return unknown(s.artist, R.string.unknown_artist) + " · " + count;
        }
        if (type == FOLDER) return g.key.isEmpty() ? count : g.key.substring(0, g.key.length() - 1) + " · " + count;
        return count;
    }

    private void bindGroup(RowView r, int type, Group g) {
        r.set(nameOf(type, g), underOf(type, g), "", false, false, () -> groupMenu(type, g));
        r.icon(type == ARTIST ? R.drawable.ic_artist : type == FOLDER ? R.drawable.ic_folder
                : R.drawable.ic_album, R.color.text_dim);
        if (type == ALBUM) {
            r.cover(Covers.get(this).get(Library.current.songs[g.songs[0]], Ui.dp(this, 48), flying ? null : coversIn));
        }
    }

    private void groupMenu(int type, Group g) {
        Library l = Library.current;
        List<Song> songs = l.songs(g.songs);
        Sheet s = new Sheet(this, type == BOOK ? g.name : nameOf(type, g));
        if (type == BOOK) {
            s.row(R.drawable.ic_play, getString(R.string.play), null, () -> player().startBook(l, g));
            s.row(R.drawable.ic_previous, getString(R.string.start_over), null, () -> {
                Store.Mark m = Store.book(this, g.key);
                m.path = songs.get(0).path();
                m.position = 0;
                Store.book(this, g.key, m);
                player().start(songs, 0, false, g.key, 0);
            });
            s.row(R.drawable.ic_note, getString(R.string.not_a_book), null, () -> mark(songs.get(0).folder, false));
        } else {
            s.row(R.drawable.ic_play, getString(R.string.play), null, () -> play(songs, 0, false));
            s.row(R.drawable.ic_shuffle, getString(R.string.shuffle), null, () -> play(songs, -1, true));
            Menus.queueRows(this, s, songs);
            if (type == FOLDER && !g.key.isEmpty()) {
                s.row(R.drawable.ic_book, getString(R.string.mark_as_book), null, () -> mark(g.key, true));
            }
        }
        s.show();
    }

    /** A folder becomes a book, or stops being one; the library is arranged again. */
    private void mark(String folder, boolean book) {
        Store.mark(this, folder, book);
        if (book && player().book == null) player().forget(folder);
        pages.clear();
        shown = "";
        Library.changed();
        Library.with(this, render);
    }

    // Books

    private String progress(Library l, Group g) {
        Store.Mark m = Store.book(this, g.key);
        int[] lengths = new int[g.songs.length];
        int chapter = -1;
        for (int i = 0; i < lengths.length; i++) {
            Song s = l.songs[g.songs[i]];
            lengths[i] = s.duration;
            if (s.path().equals(m.path)) chapter = i;
        }
        Core.Place p = chapter < 0 ? null : Core.seek(lengths, chapter, m.position, 0);
        long total = 0;
        for (int d : lengths) total += d;
        if (p == null || p.total == 0 || p.elapsed == 0) return total > 0 ? Core.time(total) : "";
        return getString(R.string.progress, (int) (p.elapsed * 100 / p.total), Core.time(p.total - p.elapsed));
    }

    private void bindBook(RowView r, Library l, Group g) {
        boolean active = g.key.equals(player().book) && !player().isExternal();
        r.set(g.name, progress(l, g), "", active, false, () -> groupMenu(BOOK, g));
        r.icon(R.drawable.ic_book, active ? R.color.accent : R.color.text_dim);
        r.cover(Covers.get(this).get(l.songs[g.songs[0]], Ui.dp(this, 48), flying ? null : coversIn));
    }

    private void books(Library l) {
        View top = bar(getString(R.string.books), false);
        if (l.books.length == 0) {
            put(top, scrolling(Ui.empty(this, R.drawable.ic_book, getString(R.string.no_books), null)));
            return;
        }
        Group last = null;
        long when = 0;
        for (Group g : l.books) {
            Store.Mark m = Store.book(this, g.key);
            if (!m.path.isEmpty() && m.played > when) {
                when = m.played;
                last = g;
            }
        }
        LinearLayout head = null;
        if (last != null) {
            Group g = last;
            head = Views.column(this);
            LinearLayout card = Ui.card(this);
            card.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
            card.addView(Ui.label(this, getString(R.string.resume)));
            TextView name = Ui.title(this, g.name);
            card.addView(name, Views.margins(this, -1, -2, 0, 8, 0, 0));
            card.addView(Ui.detail(this, progress(l, g)), Views.margins(this, -1, -2, 0, 2, 0, 0));
            TextView go = Ui.primary(this, getString(R.string.resume), v -> player().startBook(l, g));
            withIcon(go, R.drawable.ic_play, R.color.on_accent);
            card.addView(go, Views.margins(this, -1, -2, 0, 16, 0, 0));
            head.addView(card, Views.margins(this, -1, -2, 16, 4, 16, 12));
        }
        Rows r = new Rows() {
            @Override public int getCount() {
                return l.books.length;
            }

            @Override void bind(RowView row, int i) {
                bindBook(row, l, l.books[i]);
            }

            @Override void click(int i) {
                openPage(BOOK, l.books[i].key);
            }
        };
        putList(top, r, head);
    }

    // Playlists

    private void playlists(Library l) {
        View more = Ui.iconButton(this, R.drawable.b_more, getString(R.string.b_more), false, v -> new Sheet(this, getString(R.string.playlists))
                .row(R.drawable.ic_import, getString(R.string.import_m3u), null, this::importPlaylist).show());
        View top = bar(getString(R.string.playlists), false, more);
        List<Store.Playlist> all = Store.playlists(this);
        TextView add = Ui.primary(this, getString(R.string.new_playlist), v -> Menus.newPlaylist(this, new ArrayList<>()));
        if (all.isEmpty()) {
            put(top, scrolling(Ui.empty(this, R.drawable.ic_list, getString(R.string.no_playlists), add)));
            return;
        }
        LinearLayout head = Views.column(this);
        head.addView(add, Views.margins(this, -1, -2, 16, 4, 16, 8));
        Rows r = new Rows() {
            @Override public int getCount() {
                return all.size();
            }

            @Override void bind(RowView row, int i) {
                bindPlaylist(row, all.get(i));
            }

            @Override void click(int i) {
                openPage(PLAYLIST, all.get(i).key());
            }
        };
        putList(top, r, head);
    }

    private void bindPlaylist(RowView r, Store.Playlist p) {
        r.set(p.name, Menus.count(this, p.paths.size()), "", false, false, () -> playlistMenu(p.key()));
        r.icon(R.drawable.ic_list, R.color.text_dim);
    }

    private List<Song> present(Library l, Store.Playlist p) {
        List<Song> r = new ArrayList<>();
        for (String path : p.paths) {
            Song s = l.byPath(path);
            if (s != null) r.add(s);
        }
        return r;
    }

    private void playlistMenu(String key) {
        Store.Playlist p = Store.playlist(this, key);
        if (p == null) return;
        Library l = Library.current;
        List<Song> songs = present(l, p);
        Sheet s = new Sheet(this, p.name);
        if (!songs.isEmpty()) {
            s.row(R.drawable.ic_play, getString(R.string.play), null, () -> play(songs, 0, false));
            s.row(R.drawable.ic_shuffle, getString(R.string.shuffle), null, () -> play(songs, -1, true));
            Menus.queueRows(this, s, songs);
        }
        s.row(R.drawable.b_edit, getString(R.string.rename), null, () -> Menus.name(this, getString(R.string.rename), p.name, name -> {
            p.name = name;
            p.save();
            render();
        }));
        s.row(R.drawable.ic_export, getString(R.string.export_m3u), null, () -> exportPlaylist(p));
        s.danger(R.drawable.b_delete, getString(R.string.delete_playlist), () -> new Sheet(this, getString(R.string.delete_one, p.name))
                .text(getString(R.string.delete_playlist_note))
                .danger(R.drawable.b_delete, getString(R.string.delete), () -> {
                    p.delete();
                    if (!pages.isEmpty()) pages.remove(pages.size() - 1);
                    shown = "";
                    render();
                }).show());
        s.show();
    }

    // A page: one album, artist, folder, playlist or book

    private void page(Library l, String page) {
        int type = page.charAt(0) - '0';
        String key = page.substring(2);
        Store.Playlist playlist = type == PLAYLIST ? Store.playlist(this, key) : null;
        Group group = type == PLAYLIST ? null : Library.find(type == ALBUM ? l.albums : type == ARTIST ? l.artists
                : type == FOLDER ? l.folders : l.books, key);
        if (playlist == null && group == null) {
            // It is not there any more.
            pages.remove(pages.size() - 1);
            render();
            return;
        }
        List<Song> songs = playlist != null ? present(l, playlist) : l.songs(group.songs);
        String name = playlist != null ? playlist.name : type == BOOK ? group.name : nameOf(type, group);
        View more = Ui.iconButton(this, R.drawable.b_more, getString(R.string.b_more), false, v -> {
            if (type == PLAYLIST) playlistMenu(key);
            else groupMenu(type, group);
        });
        View top = bar("", true, more);

        LinearLayout head = Views.column(this);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        Configuration c = getResources().getConfiguration();
        if ((type == ALBUM || type == BOOK) && c.screenHeightDp >= 560 && c.fontScale <= 1.3f) {
            Views.Cover cover = new Views.Cover(this, type == BOOK ? R.drawable.ic_book : R.drawable.ic_album, 144);
            int side = Ui.dp(this, 144);
            cover.set(Covers.get(this).get(songs.get(0), side, () -> {
                if (started && where().equals(page)) render();
            }));
            head.addView(cover, new LinearLayout.LayoutParams(side, side));
        }
        TextView title = Ui.title(this, name);
        title.setGravity(Gravity.CENTER);
        head.addView(title, Views.margins(this, -1, -2, 24, 8, 24, 0));
        long total = 0;
        for (Song s : songs) total += s.duration;
        String info = type == BOOK ? progress(l, group) : Menus.count(this, songs.size()) + (total > 0 ? " · " + Core.time(total) : "");
        TextView under = Ui.detail(this, info);
        under.setGravity(Gravity.CENTER);
        head.addView(under, Views.margins(this, -1, -2, 24, 4, 24, 0));
        if (!songs.isEmpty()) {
            boolean book = type == BOOK;
            Store.Mark mark = book ? Store.book(this, key) : null;
            TextView play = Ui.primary(this, getString(book && !mark.path.isEmpty() ? R.string.resume : R.string.play), v -> {
                if (book) player().startBook(l, group);
                else play(songs, 0, false);
            });
            withIcon(play, R.drawable.ic_play, R.color.on_accent);
            View actions = play;
            if (!book) {
                TextView mix = Ui.secondary(this, getString(R.string.shuffle), v -> play(songs, -1, true));
                withIcon(mix, R.drawable.ic_shuffle, R.color.text);
                actions = Views.side(this, play, mix);
            }
            head.addView(actions, Views.margins(this, -1, -2, 16, 16, 16, 12));
        }

        if (type == PLAYLIST) {
            playlistRows(l, playlist, top, head);
            return;
        }
        Rows r = new Rows() {
            @Override public int getCount() {
                return songs.size();
            }

            @Override void bind(RowView row, int i) {
                Song s = songs.get(i);
                Runnable menu = type == BOOK ? () -> chapterMenu(group, songs, i) : () -> songMenu(s);
                bindSong(row, s, false, menu);
                if (type == ALBUM || type == BOOK) {
                    boolean active = player().song() != null && player().song().path().equals(s.path());
                    if (type == BOOK) {
                        boolean here = active || s.path().equals(Store.book(MainActivity.this, group.key).path);
                        row.set(s.title, here ? getString(R.string.you_are_here) : "", Core.time(s.duration), active, false, menu);
                    }
                    row.cover(null);
                    row.number(String.valueOf(type == ALBUM && s.track % 1000 > 0 ? s.track % 1000 : i + 1));
                }
            }

            @Override void click(int i) {
                if (type == BOOK) player().start(songs, i, false, group.key, 0);
                else play(songs, i, player().shuffle);
            }
        };
        putList(top, r, head);
    }

    private void chapterMenu(Group book, List<Song> songs, int i) {
        Song s = songs.get(i);
        Sheet sheet = new Sheet(this, s.title);
        sheet.row(R.drawable.ic_play, getString(R.string.play_from_here), null,
                () -> player().start(songs, i, false, book.key, 0));
        sheet.row(R.drawable.b_share, getString(R.string.share), null, () -> Menus.share(this, s));
        sheet.row(R.drawable.b_info, getString(R.string.details), null, () -> Menus.details(this, s));
        sheet.danger(R.drawable.b_delete, getString(R.string.delete), () -> delete(new ArrayList<>(List.of(s))));
        sheet.show();
    }

    private void playlistRows(Library l, Store.Playlist p, View top, View head) {
        Rows r = new Rows() {
            @Override public int getCount() {
                return p.paths.size();
            }

            @Override void bind(RowView row, int i) {
                String path = p.paths.get(i);
                Song s = l.byPath(path);
                if (s != null) {
                    bindSong(row, s, false, () -> entryMenu(p.key(), i, path));
                } else {
                    row.set(path.substring(path.lastIndexOf('/') + 1), getString(R.string.missing), "", false, true,
                            () -> entryMenu(p.key(), i, path));
                    row.icon(R.drawable.b_close, R.color.dim);
                }
            }

            @Override void click(int i) {
                // The position among those that are there.
                int at = 0;
                for (int k = 0; k < i; k++) if (l.byPath(p.paths.get(k)) != null) at++;
                if (l.byPath(p.paths.get(i)) != null) play(present(l, p), at, player().shuffle);
            }
        };
        putList(top, r, head);
    }

    /** A song of a playlist: move it, take it out, and what any song offers. */
    private void entryMenu(String key, int at, String path) {
        Song s = Library.current.byPath(path);
        Sheet sheet = new Sheet(this, s != null ? s.title : path.substring(path.lastIndexOf('/') + 1));
        if (at > 0) sheet.row(R.drawable.ic_up, getString(R.string.move_up), null, () -> entry(key, at, path, at - 1));
        sheet.row(R.drawable.ic_down, getString(R.string.move_down), null, () -> entry(key, at, path, at + 1));
        sheet.row(R.drawable.b_close, getString(R.string.remove_from_playlist), null, () -> entry(key, at, path, -1));
        if (s != null) Menus.song(this, sheet, s);
        sheet.show();
    }

    /** Moves entry {@code at} to {@code to}, or removes it with -1, on the whole list as it is on disk now. */
    private void entry(String key, int at, String path, int to) {
        Store.Playlist p = Store.playlist(this, key);
        if (p == null || at >= p.paths.size() || !p.paths.get(at).equals(path)) return;
        if (to >= p.paths.size()) return;
        p.paths.remove(at);
        if (to >= 0) p.paths.add(to, path);
        if (!p.save()) android.widget.Toast.makeText(this, R.string.cannot_save, android.widget.Toast.LENGTH_LONG).show();
        render();
    }

    // Search

    private EditText field;

    private void searching(Library l) {
        if (field != null && field.getParent() != null && "search".equals(shown)) {
            // The library or a list changed under the search: the same words again.
            find(l, query);
            return;
        }
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        top.addView(Ui.iconButton(this, R.drawable.b_back, getString(R.string.b_back), false, v -> back()));
        field = Ui.field(new EditText(this));
        field.setSingleLine(true);
        field.setHint(R.string.search);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setText(query);
        field.setSelection(field.length());
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}

            @Override public void afterTextChanged(Editable e) {
                if (query == null) return;
                query = e.toString();
                find(Library.current, query);
            }
        });
        top.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        put(top, new FrameLayout(this));
        shown = "search";
        if (query.isEmpty()) {
            field.requestFocus();
            field.post(() -> getSystemService(InputMethodManager.class).showSoftInput(field, 0));
        }
        find(l, query);
    }

    /** A line of the results: a heading, or a song or group. */
    private static final class Hit {
        int heading, type = -1;
        Song song;
        Group group;
        Store.Playlist list;
    }

    private void find(Library l, String words) {
        int turn = ++searches;
        if (words.trim().isEmpty()) {
            results(l, new ArrayList<>(), "");
            return;
        }
        if (search == null || search.library() != l) search = new Search(l);
        Search s = search;
        List<Store.Playlist> mine = Store.playlists(this);
        String[] unknowns = {getString(R.string.unknown_album), getString(R.string.unknown_artist), getString(R.string.storage)};
        Library.disk().execute(() -> {
            List<Hit> hits = new ArrayList<>();
            int[] songs = s.songs(words);
            if (songs.length > 0) hits.add(heading(R.string.songs));
            for (int i : songs) {
                Hit h = new Hit();
                h.song = l.songs[i];
                hits.add(h);
            }
            Group[][] all = {l.albums, l.artists, l.folders, l.books};
            int[] type = {ALBUM, ARTIST, FOLDER, BOOK};
            int[] word = {R.string.albums, R.string.artists, R.string.folders, R.string.books};
            for (int k = 0; k < all.length; k++) {
                String[] names = new String[all[k].length];
                for (int i = 0; i < names.length; i++) {
                    Group g = all[k][i];
                    names[i] = !g.name.isEmpty() || k > 2 ? g.name : unknowns[k];
                }
                int[] found = Search.names(words, names);
                if (found.length > 0) hits.add(heading(word[k]));
                for (int i : found) {
                    Hit h = new Hit();
                    h.group = all[k][i];
                    h.type = type[k];
                    hits.add(h);
                }
            }
            String[] names = new String[mine.size()];
            for (int i = 0; i < names.length; i++) names[i] = mine.get(i).name;
            int[] found = Search.names(words, names);
            if (found.length > 0) hits.add(heading(R.string.playlists));
            for (int i : found) {
                Hit h = new Hit();
                h.list = mine.get(i);
                h.type = PLAYLIST;
                hits.add(h);
            }
            handler.post(() -> {
                if (turn == searches && started && query != null) results(l, hits, words);
            });
        });
    }

    private static Hit heading(int word) {
        Hit h = new Hit();
        h.heading = word;
        return h;
    }

    private void results(Library l, List<Hit> hits, String words) {
        content.removeAllViews();
        list = null;
        rows = null;
        if (hits.isEmpty()) {
            if (!words.isEmpty()) {
                content.addView(Views.narrow(this, scrolling(Ui.empty(this, R.drawable.b_search, getString(R.string.no_results), null))));
            }
            return;
        }
        List<Song> songs = new ArrayList<>();
        for (Hit h : hits) if (h.song != null) songs.add(h.song);
        Rows r = new Rows() {
            @Override public int getCount() {
                return hits.size();
            }

            @Override public int getViewTypeCount() {
                return 2;
            }

            @Override public int getItemViewType(int i) {
                return hits.get(i).heading != 0 ? 1 : 0;
            }

            @Override public boolean areAllItemsEnabled() {
                return false;
            }

            @Override public boolean isEnabled(int i) {
                return hits.get(i).heading == 0;
            }

            @Override public View getView(int i, View old, ViewGroup parent) {
                Hit h = hits.get(i);
                if (h.heading == 0) return super.getView(i, old, parent);
                TextView t = old instanceof TextView ? (TextView) old : Ui.label(MainActivity.this, "");
                t.setText(h.heading);
                t.setPadding(Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 8));
                return t;
            }

            @Override void bind(RowView row, int i) {
                Hit h = hits.get(i);
                if (h.song != null) bindSong(row, h.song, false, () -> songMenu(h.song));
                else if (h.list != null) bindPlaylist(row, h.list);
                else if (h.type == BOOK) bindBook(row, l, h.group);
                else bindGroup(row, h.type, h.group);
            }

            @Override void click(int i) {
                Hit h = hits.get(i);
                getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
                if (h.song != null) play(songs, songs.indexOf(h.song), false);
                else openPage(h.type, h.list != null ? h.list.key() : h.group.key);
            }
        };
        ListView view = r.list(this, null);
        content.addView(Views.narrow(this, view));
        list = view;
        rows = r;
    }
}
