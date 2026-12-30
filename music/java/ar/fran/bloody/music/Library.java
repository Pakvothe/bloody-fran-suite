package ar.fran.bloody.music;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The audio on the phone, from the media store, ordered and grouped by the core. Loaded off the main thread and kept
 * while the process lives; used from the UI thread.
 */
final class Library {
    Song[] songs = new Song[0];
    /** Positions of the music (books apart) by title. */
    int[] byTitle = new int[0];
    Group[] albums = new Group[0], artists = new Group[0], folders = new Group[0], books = new Group[0];
    private HashMap<String, Song> paths;
    private long signature;
    /** False for the empty one that stands in while the phone's cannot be read. */
    private boolean read;

    static Library current;
    private static boolean loading, stale = true;
    private static final List<Runnable> waiting = new ArrayList<>(), listeners = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static ExecutorService disk;

    /** One thread for all reading and writing, gone when idle. */
    static ExecutorService disk() {
        if (disk == null) {
            ThreadPoolExecutor t = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
            t.allowCoreThreadTimeOut(true);
            disk = t;
        }
        return disk;
    }

    static boolean allowed(Context c) {
        String p = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** Called when the library loaded is a different one. */
    static void listen(Runnable r, boolean on) {
        if (on) listeners.add(r);
        else listeners.remove(r);
    }

    /** The files may have changed: the next {@link #with} reads them again. */
    static void changed() {
        stale = true;
    }

    private static long stamp;

    /** The screen comes back: read again only if the media store changed while nobody was watching. */
    static void stale(Context context) {
        Context c = context.getApplicationContext();
        if (!allowed(c)) return;
        disk().execute(() -> {
            long now = 17;
            if (Build.VERSION.SDK_INT >= 30) {
                now = MediaStore.getGeneration(c, MediaStore.VOLUME_EXTERNAL);
            } else {
                try (Cursor q = c.getContentResolver().query(MediaStore.Files.getContentUri("external"),
                        new String[]{"_id", "date_modified", "_size"}, "media_type=2 OR _display_name LIKE '%.m4b'", null, null)) {
                    while (q != null && q.moveToNext()) now = now * 31 + q.getLong(0) * 7 + q.getLong(1) * 3 + q.getLong(2);
                } catch (RuntimeException e) {
                    return;
                }
            }
            long found = now;
            main.post(() -> {
                boolean other = stamp != 0 && stamp != found;
                stamp = found;
                if (other) {
                    changed();
                    Covers.get(c).forget();
                    with(c, null);
                }
            });
        });
    }

    /** Runs with a library that is up to date: now if it is, else when it has been read. */
    static void with(Context context, Runnable ready) {
        if (current != null && !stale && !loading && (current.read || !allowed(context))) {
            if (ready != null) ready.run();
            return;
        }
        if (ready != null) waiting.add(ready);
        if (loading) return;
        loading = true;
        stale = false;
        Context c = context.getApplicationContext();
        Map<String, Boolean> marks = Store.marks(c);
        disk().execute(() -> {
            Library l = load(c, marks);
            main.post(() -> done(c, l));
        });
    }

    /** The library is another one and nobody was told yet: a second reading in a row finds nothing new. */
    private static boolean untold;

    private static void done(Context c, Library l) {
        loading = false;
        if (current == null || l != null && (!current.read || l.signature != current.signature)) {
            current = l != null ? l : new Library();
            untold = true;
        }
        // Something changed while it was being read.
        if (stale) {
            with(c, null);
            return;
        }
        if (untold) {
            untold = false;
            Player.libraryChanged(c, current, l != null);
            for (Runnable r : new ArrayList<>(listeners)) r.run();
        }
        List<Runnable> ready = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable r : ready) r.run();
    }

    /** Null when it cannot be read: no permission, or the media store failed. That is not an empty library. */
    private static Library load(Context c, Map<String, Boolean> marks) {
        if (!allowed(c)) return null;
        List<Song> found = new ArrayList<>();
        HashMap<String, String> same = new HashMap<>();
        String[] columns = {"_id", "title", "artist", "album", "album_id", "track", "duration", "relative_path",
                "_display_name", "volume_name", "_size"};
        try (Cursor q = c.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns,
                "is_ringtone=0 AND is_notification=0 AND is_alarm=0", null, null)) {
            if (q == null) return null;
            while (q.moveToNext()) {
                Song s = new Song();
                s.id = q.getLong(0);
                s.title = q.getString(1) == null ? "" : clean(q.getString(1));
                s.artist = once(same, known(q.getString(2)));
                s.album = once(same, known(q.getString(3)));
                s.albumId = q.getLong(4);
                s.track = q.getInt(5);
                s.duration = (int) Math.min(q.getLong(6), Integer.MAX_VALUE);
                s.folder = once(same, folder(q.getString(9), q.getString(7)));
                s.file = q.getString(8) == null ? "" : q.getString(8);
                if (s.title.isEmpty()) s.title = s.file;
                s.size = q.getLong(10);
                found.add(s);
            }
            if (Build.VERSION.SDK_INT == 29) audiobookFiles(c, found);
        } catch (RuntimeException e) {
            android.util.Log.e("music", "cannot read the library", e);
            return null;
        }
        Library l = new Library();
        l.read = true;
        l.songs = found.toArray(new Song[0]);
        return l.arrange(marks) ? l : null;
    }

    /** Android 10 does not know that .m4b is audio: they are found by name, and their length is read once. */
    private static void audiobookFiles(Context c, List<Song> into) {
        String[] columns = {"_id", "_display_name", "relative_path", "volume_name", "_size"};
        SharedPreferences lengths = c.getSharedPreferences("tags", 0);
        SharedPreferences.Editor learned = lengths.edit();
        try (Cursor q = c.getContentResolver().query(MediaStore.Files.getContentUri("external"), columns,
                "media_type=0 AND _display_name LIKE '%.m4b'", null, null)) {
            while (q != null && q.moveToNext()) {
                Song s = new Song();
                s.plainFile = true;
                s.id = q.getLong(0);
                s.file = q.getString(1);
                s.folder = folder(q.getString(3), q.getString(2));
                s.size = q.getLong(4);
                s.title = s.file.substring(0, s.file.length() - 4);
                String known = s.path() + "|" + s.size;
                String tags = lengths.getString(known, null);
                if (tags == null) {
                    tags = read(c, s.uri());
                    learned.putString(known, tags);
                }
                String[] t = tags.split("\n", -1);
                s.duration = Integer.parseInt(t[0]);
                if (!clean(t[1]).isEmpty()) s.title = clean(t[1]);
                s.artist = clean(t[2]);
                s.album = clean(t[3]);
                if (s.artist.equals(MediaStore.UNKNOWN_STRING)) s.artist = "";
                into.add(s);
            }
        }
        learned.apply();
    }

    /** {@code length\ntitle\nartist\nalbum}. */
    private static String read(Context c, Uri u) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        String length = "0", title = "", artist = "", album = "";
        try {
            r.setDataSource(c, u);
            length = line(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION), "0");
            title = line(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE), "");
            artist = line(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST), "");
            album = line(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM), "");
        } catch (Exception e) {
            android.util.Log.w("music", "cannot read " + u, e);
        } finally {
            try {
                r.release();
            } catch (Exception ignored) { /* nothing to do */ }
        }
        return length + "\n" + title + "\n" + artist + "\n" + album;
    }

    private static String line(String s, String or) {
        String t = s == null ? "" : clean(s);
        return t.isEmpty() ? or : t;
    }

    private static String known(String s) {
        return s == null || s.equals(MediaStore.UNKNOWN_STRING) ? "" : clean(s);
    }

    /** Some taggers leave blanks or control characters where there is nothing to say. */
    private static String clean(String s) {
        StringBuilder r = new StringBuilder(s.length());
        boolean visible = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isISOControl(ch) || Character.isSpaceChar(ch) || ch == '\uFEFF' || ch == '\u200B' || ch == '\uFFFD') {
                r.append(' ');
            } else {
                r.append(ch);
                visible = true;
            }
        }
        // A tag of nothing that can be seen is no tag.
        return visible ? r.toString().trim() : "";
    }

    /** Thousands of songs share a few artists, albums and folders. */
    private static String once(HashMap<String, String> same, String s) {
        String had = same.putIfAbsent(s, s);
        return had != null ? had : s;
    }

    private static String folder(String volume, String relative) {
        String f = relative == null ? "" : relative;
        return volume == null || volume.equals("external_primary") || volume.equals("external") ? f : volume + ":" + f;
    }

    private boolean arrange(Map<String, Boolean> marks) {
        Core.In in = new Core.In().num(songs.length).num(marks.size());
        for (Map.Entry<String, Boolean> m : marks.entrySet()) in.flag(m.getValue()).text(m.getKey());
        // Changes in any of this make it a different library; so do the marks.
        long sum = songs.length * 31L + marks.hashCode();
        for (Song s : songs) {
            in.num(s.track).num((int) s.albumId).num(s.m4b() ? 1 : 0)
                    .text(s.folder).text(s.file).text(s.title).text(s.artist).text(s.album);
            sum = sum * 31 + s.id;
            sum = sum * 31 + s.duration;
            sum = sum * 31 + s.title.hashCode() + s.artist.hashCode() * 3L + s.album.hashCode() * 7L + s.path().hashCode() * 11L;
        }
        signature = sum;
        return Core.index(in, this);
    }

    Song byPath(String path) {
        if (paths == null) {
            paths = new HashMap<>(songs.length * 2);
            for (Song s : songs) paths.put(s.path(), s);
        }
        return paths.get(path);
    }

    Song byId(long id) {
        for (Song s : songs) if (s.id == id) return s;
        return null;
    }

    List<Song> songs(int[] positions) {
        List<Song> r = new ArrayList<>(positions.length);
        for (int i : positions) r.add(songs[i]);
        return r;
    }

    static Group find(Group[] in, String key) {
        for (Group g : in) if (g.key.equals(key)) return g;
        return null;
    }
}
