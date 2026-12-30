package ar.fran.bloody.recorder;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/** The finished recordings: shared storage holds them, so they outlive the app. Marks are the app's own. */
final class Library {
    /** Android 12 has a folder for recordings; before it, one inside Music. */
    static final String FOLDER = (Build.VERSION.SDK_INT >= 31 ? Environment.DIRECTORY_RECORDINGS
            : Environment.DIRECTORY_MUSIC + "/Recordings") + "/";

    private Library() {}

    static Uri collection() {
        return MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    }

    /** The permission that shows recordings this install did not make. */
    static String readPermission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    static boolean seesAll(Context c) {
        return c.checkSelfPermission(readPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    private static final String WHERE = MediaStore.MediaColumns.RELATIVE_PATH + "=? AND ("
            + MediaStore.MediaColumns.SIZE + " IS NULL OR " + MediaStore.MediaColumns.SIZE + ">0)";

    /** Newest first. Null when storage cannot be read, which is not the same as nothing. */
    static List<Recording> list(Context c) {
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.Audio.AudioColumns.DURATION, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED};
        try (Cursor q = c.getContentResolver().query(collection(), columns, WHERE, new String[]{FOLDER},
                MediaStore.MediaColumns.DATE_ADDED + " DESC," + MediaStore.MediaColumns._ID + " DESC")) {
            if (q == null) return null;
            List<Recording> all = new ArrayList<>(q.getCount());
            while (q.moveToNext()) {
                String file = q.getString(1);
                if (file == null) continue;
                Recording r = new Recording();
                r.id = q.getLong(0);
                int dot = file.lastIndexOf('.');
                r.name = dot > 0 ? file.substring(0, dot) : file;
                r.extension = dot > 0 ? file.substring(dot) : "";
                r.duration = q.getLong(2);
                r.size = q.getLong(3);
                r.added = q.getLong(4) * 1000;
                all.add(r);
            }
            return all;
        } catch (RuntimeException e) {
            Log.w("recorder", "cannot list", e);
            return null;
        }
    }

    static Uri uri(long id) { return ContentUris.withAppendedId(collection(), id); }

    /** Names already used, without extensions. */
    static List<String> names(Context c) {
        List<String> names = new ArrayList<>();
        List<Recording> all = list(c);
        if (all != null) for (Recording r : all) names.add(r.name);
        return names;
    }

    static void setMarks(Context c, Uri uri, String marks) {
        set(c, ContentUris.parseId(uri), marks);
    }

    private static void set(Context c, long id, String marks) {
        android.content.SharedPreferences.Editor e = c.getSharedPreferences("marks", 0).edit();
        if (marks.isEmpty()) e.remove(Long.toString(id));
        else e.putString(Long.toString(id), marks);
        e.apply();
    }

    static long[] marks(Context c, long id) {
        String s = c.getSharedPreferences("marks", 0).getString(Long.toString(id), "");
        if (s.isEmpty()) return new long[0];
        String[] parts = s.split(",");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Long.parseLong(parts[i]);
            } catch (NumberFormatException damaged) {
                return new long[0];
            }
        }
        return out;
    }

    /**
     * For good, on Android 10. That version drops an entry the user allowed to delete, then finds no permission for the
     * file and leaves it there without a word: emptying it first is what makes the sound go.
     */
    static void delete(Context c, Uri uri) {
        if (Build.VERSION.SDK_INT < 30) {
            try (android.os.ParcelFileDescriptor f = c.getContentResolver().openFileDescriptor(uri, "rwt")) {
                if (f != null) android.system.Os.ftruncate(f.getFileDescriptor(), 0);
            } catch (java.io.FileNotFoundException gone) {
                Log.w("recorder", "no file", gone);
            } catch (java.io.IOException | android.system.ErrnoException e) {
                throw new IllegalStateException(e);
            }
        }
        c.getContentResolver().delete(uri, null, null);
    }

    static void forget(Context c, long id) { set(c, id, ""); }
}
