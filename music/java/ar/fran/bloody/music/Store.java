package ar.fran.bloody.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the app remembers, all by path (ids change when the media store is rebuilt): the queue, the place in each book,
 * the folders marked as books and the playlists. Files are written whole and renamed.
 */
final class Store {
    private Store() {}

    // Folders marked as books (true) or as not books (false).

    static Map<String, Boolean> marks(Context c) {
        HashMap<String, Boolean> r = new HashMap<>();
        for (Map.Entry<String, ?> e : c.getSharedPreferences("marks", 0).getAll().entrySet()) {
            if (e.getValue() instanceof Boolean) r.put(e.getKey(), (Boolean) e.getValue());
        }
        return r;
    }

    static void mark(Context c, String folder, boolean book) {
        SharedPreferences.Editor e = c.getSharedPreferences("marks", 0).edit();
        // Marks further down are overruled by this one.
        for (String f : marks(c).keySet()) if (f.startsWith(folder)) e.remove(f);
        e.putBoolean(folder, book).apply();
    }

    // Books

    /** Where a book was left. */
    static final class Mark {
        long played;
        float speed = 1;
        String path = "";
        int position;
    }

    static Mark book(Context c, String key) {
        String v = c.getSharedPreferences("books", 0).getString(key, null);
        Mark m = new Mark();
        if (v == null) return m;
        String[] t = v.split("\t", 4);
        try {
            m.played = Long.parseLong(t[0]);
            m.speed = Float.parseFloat(t[1]);
            m.position = Integer.parseInt(t[2]);
            m.path = t[3];
        } catch (RuntimeException damaged) {
            return new Mark();
        }
        return m;
    }

    static void book(Context c, String key, Mark m) {
        c.getSharedPreferences("books", 0).edit()
                .putString(key, m.played + "\t" + m.speed + "\t" + m.position + "\t" + m.path).apply();
    }

    // Files

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder r = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                ch = next == 'n' ? '\n' : next == 'r' ? '\r' : next;
            }
            r.append(ch);
        }
        return r.toString();
    }

    /** The lines of a file; empty if there is none, null if it cannot be read. */
    static List<String> read(File f) {
        AtomicFile a = new AtomicFile(f);
        try {
            String all = new String(a.readFully(), StandardCharsets.UTF_8);
            List<String> r = new ArrayList<>();
            for (int from = 0; from < all.length(); ) {
                int to = all.indexOf('\n', from);
                if (to < 0) to = all.length();
                r.add(unescape(all.substring(from, to)));
                from = to + 1;
            }
            return r;
        } catch (java.io.FileNotFoundException none) {
            return new ArrayList<>();
        } catch (IOException e) {
            android.util.Log.e("music", "cannot read " + f, e);
            return null;
        }
    }

    static boolean write(File f, List<String> lines) {
        StringBuilder s = new StringBuilder();
        for (String l : lines) s.append(escape(l)).append('\n');
        AtomicFile a = new AtomicFile(f);
        FileOutputStream out = null;
        try {
            out = a.startWrite();
            out.write(s.toString().getBytes(StandardCharsets.UTF_8));
            a.finishWrite(out);
            return true;
        } catch (IOException e) {
            android.util.Log.e("music", "cannot write " + f, e);
            if (out != null) a.failWrite(out);
            return false;
        }
    }

    // Playlists: one file each, the name in the first line and then the paths, those that are missing too.

    static final class Playlist {
        final File file;
        String name;
        final List<String> paths;

        Playlist(File file, String name, List<String> paths) {
            this.file = file;
            this.name = name;
            this.paths = paths;
        }

        String key() {
            return file.getName();
        }

        boolean save() {
            List<String> l = new ArrayList<>(paths.size() + 1);
            l.add(name);
            l.addAll(paths);
            return write(file, l);
        }

        void delete() {
            new AtomicFile(file).delete();
        }
    }

    private static File playlistDir(Context c) {
        File d = new File(c.getFilesDir(), "playlists");
        d.mkdirs();
        return d;
    }

    static Playlist playlist(Context c, String key) {
        File f = new File(playlistDir(c), key);
        List<String> l = read(f);
        if (l == null || l.isEmpty()) return null;
        return new Playlist(f, l.get(0), new ArrayList<>(l.subList(1, l.size())));
    }

    /** By name. */
    static List<Playlist> playlists(Context c) {
        List<Playlist> all = new ArrayList<>();
        String[] files = playlistDir(c).list();
        if (files != null) {
            for (String f : files) {
                // AtomicFile's own leftovers are not playlists.
                if (f.endsWith(".new") || f.endsWith(".bak")) continue;
                Playlist p = playlist(c, f);
                if (p != null) all.add(p);
            }
        }
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).name;
        List<Playlist> r = new ArrayList<>(all.size());
        for (int i : Core.order(names)) r.add(all.get(i));
        return r;
    }

    static Playlist create(Context c, String name, List<String> paths) {
        long n = System.currentTimeMillis();
        File f;
        do {
            f = new File(playlistDir(c), "p" + n++);
        } while (f.exists());
        Playlist p = new Playlist(f, name, new ArrayList<>(paths));
        return p.save() ? p : null;
    }
}
