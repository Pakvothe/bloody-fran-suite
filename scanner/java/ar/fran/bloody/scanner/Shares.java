package ar.fran.bloody.scanner;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;

/** Hands files of the cache to the app chosen to share with, read only and only those asked for. */
public final class Shares extends ContentProvider {
    private static final String AUTHORITY = "ar.fran.bloody.scanner.share";

    /** An empty folder for what is about to be shared. Older ones may still be read by who received them. */
    static File folder(Context c) {
        File all = new File(c.getCacheDir(), "share");
        File[] old = all.listFiles();
        if (old != null) for (File f : old) {
            if (System.currentTimeMillis() - f.lastModified() < 60 * 60_000) continue;
            File[] inside = f.listFiles();
            if (inside != null) for (File i : inside) i.delete();
            f.delete();
        }
        File mine = new File(all, Long.toString(System.currentTimeMillis()));
        mine.mkdirs();
        return mine;
    }

    static Uri uri(File f) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(f.getParentFile().getName())
                .appendPath(f.getName()).build();
    }

    /** The share sheet for one or more files of one type. */
    static Intent send(List<Uri> uris, String type) {
        Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(type);
        ClipData clip = ClipData.newRawUri("", uris.get(0));
        for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
        if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
        i.setClipData(clip);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(i, null);
    }

    private File file(Uri uri) throws FileNotFoundException {
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 2 || parts.get(0).contains("/") || parts.get(0).startsWith(".") || parts.get(1).contains("/")
                || parts.get(1).startsWith(".")) throw new FileNotFoundException();
        File f = new File(new File(new File(getContext().getCacheDir(), "share"), parts.get(0)), parts.get(1));
        if (!f.isFile()) throw new FileNotFoundException();
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return String.valueOf(uri.getLastPathSegment()).endsWith(".pdf") ? "application/pdf" : "image/jpeg";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String[] columns = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(columns, 1);
        try {
            File f = file(uri);
            MatrixCursor.RowBuilder row = c.newRow();
            for (String column : columns) {
                row.add(OpenableColumns.DISPLAY_NAME.equals(column) ? f.getName()
                        : OpenableColumns.SIZE.equals(column) ? (Object) f.length() : null);
            }
        } catch (FileNotFoundException gone) { /* an empty answer */ }
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
