package ar.fran.bloody.music;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Playlists in and out as M3U files. */
final class Playlists {
    private Playlists() {}

    private static final int MOST = 2 * 1024 * 1024;

    static void write(MusicActivity a, String key, Uri to) {
        Store.Playlist p = Store.playlist(a, key);
        Library l = Library.current;
        if (p == null || l == null) return;
        // Paths from the root of the storage, which is how players on the phone and a computer can find them.
        Core.In in = new Core.In().num(p.paths.size());
        for (String path : p.paths) {
            Song s = l.byPath(path);
            in.num(s == null ? 0 : s.duration).text(s == null ? "" : s.artist).text(s == null ? path : s.title).text("/" + path);
        }
        byte[] out = Core.exportList(in);
        Context c = a.getApplicationContext();
        Library.disk().execute(() -> {
            boolean ok = false;
            if (out != null) {
                try (OutputStream o = c.getContentResolver().openOutputStream(to, "wt")) {
                    if (o != null) {
                        o.write(out);
                        ok = true;
                    }
                } catch (IOException | RuntimeException e) {
                    android.util.Log.w("music", "cannot export", e);
                }
            }
            int word = ok ? R.string.saved : R.string.cannot_save;
            a.getMainExecutor().execute(() -> Toast.makeText(c, word, Toast.LENGTH_LONG).show());
        });
    }

    static void read(MusicActivity a, Uri from) {
        Library l = Library.current;
        if (l == null) return;
        Context c = a.getApplicationContext();
        String[] paths = new String[l.songs.length];
        for (int i = 0; i < paths.length; i++) paths[i] = l.songs[i].path();
        Library.disk().execute(() -> {
            byte[] file = null;
            String name = null;
            try (InputStream in = c.getContentResolver().openInputStream(from)) {
                if (in != null) {
                    ByteArrayOutputStream all = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) > 0 && all.size() <= MOST; ) all.write(buffer, 0, n);
                    if (all.size() <= MOST) file = all.toByteArray();
                }
                try (Cursor q = c.getContentResolver().query(from, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (q != null && q.moveToFirst()) name = q.getString(0);
                }
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("music", "cannot import", e);
            }
            int[] missing = new int[1];
            int[] found = file == null ? null : Core.importList(file, paths, missing);
            String title = name == null ? "M3U" : name.replaceFirst("(?i)\\.m3u8?$", "");
            a.getMainExecutor().execute(() -> {
                if (found == null || found.length == 0) {
                    Toast.makeText(c, R.string.nothing_imported, Toast.LENGTH_LONG).show();
                    return;
                }
                List<String> list = new ArrayList<>(found.length);
                for (int i : found) list.add(paths[i]);
                if (Store.create(c, title, list) == null) {
                    Toast.makeText(c, R.string.cannot_save, Toast.LENGTH_LONG).show();
                    return;
                }
                Toast.makeText(c, c.getString(R.string.imported, list.size(), missing[0]), Toast.LENGTH_LONG).show();
                a.reload();
            });
        });
    }
}
