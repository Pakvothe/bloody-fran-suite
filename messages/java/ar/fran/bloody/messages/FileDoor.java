package ar.fran.bloody.messages;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * Lends files by address, only to who is given one: `pdu/name`, the packets the phone sends and downloads for us, and
 * `part/id`, an attachment of a message, to be opened by another app.
 */
public final class FileDoor extends ContentProvider {
    static Uri part(android.content.Context c, long id) {
        return Uri.parse("content://" + c.getPackageName() + ".files/part/" + id);
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        List<String> path = uri.getPathSegments();
        if (path.size() != 2 || !path.get(1).matches("[a-z0-9]+")) throw new FileNotFoundException();
        if (path.get(0).equals("pdu")) {
            File f = Mms.file(getContext(), path.get(1));
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode));
        }
        if (!path.get(0).equals("part") || !mode.equals("r")) throw new FileNotFoundException();
        long caller = Binder.clearCallingIdentity();
        try {
            return getContext().getContentResolver()
                    .openFileDescriptor(Uri.withAppendedPath(Store.PARTS, path.get(1)), "r");
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
    }

    @Override public String getType(Uri uri) {
        List<String> path = uri.getPathSegments();
        if (path.size() != 2 || !path.get(0).equals("part")) return "application/octet-stream";
        long caller = Binder.clearCallingIdentity();
        try {
            return Store.string(getContext(), Uri.withAppendedPath(Store.PARTS, path.get(1)), "ct");
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String type = getType(uri);
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME});
        String end = type == null ? "bin" : android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
        c.addRow(new Object[]{"message-" + uri.getLastPathSegment() + "." + (end == null ? "bin" : end)});
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
