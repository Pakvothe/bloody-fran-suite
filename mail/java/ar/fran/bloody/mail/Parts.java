package ar.fran.bloody.mail;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * Lends attachments, read only, to who is given their address: {@code part/id} of a received message and
 * {@code out/id/file} of one being written. Files are named by number here; the sender's name is only shown.
 */
public final class Parts extends ContentProvider {
    private static Uri base(Context c, String path) {
        return Uri.parse("content://" + c.getPackageName() + ".files/" + path);
    }

    static Uri part(Context c, long id) { return base(c, "part/" + id); }

    static Uri draft(Context c, long out, String file) { return base(c, "out/" + out + "/" + file); }

    static File cached(Context c, long part) {
        File d = new File(c.getCacheDir(), "att");
        d.mkdirs();
        return new File(d, Long.toString(part));
    }

    @Override public boolean onCreate() { return true; }

    private File file(Uri uri) throws FileNotFoundException {
        List<String> p = uri.getPathSegments();
        if (p.size() == 2 && p.get(0).equals("part") && p.get(1).matches("[0-9]{1,18}")) {
            return cached(getContext(), Long.parseLong(p.get(1)));
        }
        if (p.size() == 3 && p.get(0).equals("out") && p.get(1).matches("[0-9]{1,18}")
                && p.get(2).matches("[0-9a-f]{32}")) {
            return new File(Runner.folder(getContext(), Long.parseLong(p.get(1))), p.get(2));
        }
        throw new FileNotFoundException();
    }

    /** Name and type. */
    private String[] about(Uri uri) {
        List<String> p = uri.getPathSegments();
        try {
            file(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        if (p.get(0).equals("part")) {
            try (Cursor q = Store.db(getContext()).rawQuery("SELECT name, mime FROM part WHERE id=?",
                    Store.strings(p.get(1)))) {
                return q.moveToFirst() ? new String[]{Names.safe(q.getString(0)), q.getString(1)} : null;
            }
        }
        String files = Store.string(Store.db(getContext()), "SELECT files FROM outbox WHERE id=?", p.get(1));
        for (String line : (files == null ? "" : files).split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length == 3 && f[0].equals(p.get(2))) return new String[]{f[2], f[1]};
        }
        return null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!mode.equals("r")) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        String[] a = about(uri);
        return a == null ? "application/octet-stream" : a[1];
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String[] columns = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(columns);
        String[] a = about(uri);
        if (a == null) return c;
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = a[0];
            if (OpenableColumns.SIZE.equals(columns[i])) {
                try {
                    row[i] = file(uri).length();
                } catch (FileNotFoundException ignored) { /* checked above */ }
            }
        }
        c.addRow(row);
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
