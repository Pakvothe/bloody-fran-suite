package ar.fran.bloody.scanner;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** The saved documents: PDF files in Documents/Scans, where other apps see them too. */
final class Library {
    private Library() {}

    static final String FOLDER = Environment.DIRECTORY_DOCUMENTS + "/Scans/";

    static final class Doc {
        long id, size, modified;
        String name;
        /** 0 until counted. */
        int pages;

        Uri uri() { return ContentUris.withAppendedId(files(), id); }

        /** The name without ".pdf". */
        String title() { return name.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? name.substring(0, name.length() - 4) : name; }
    }

    private static Uri files() { return MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY); }

    /** Newest first. Null when the phone's store could not be asked. */
    static List<Doc> list(Context c) {
        List<Doc> docs = new ArrayList<>();
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED};
        try (Cursor q = c.getContentResolver().query(files(), columns, MediaStore.MediaColumns.RELATIVE_PATH + "=? AND "
                        + MediaStore.MediaColumns.MIME_TYPE + "=?", new String[]{FOLDER, "application/pdf"},
                MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            if (q == null) return null;
            while (q.moveToNext()) {
                Doc d = new Doc();
                d.id = q.getLong(0);
                d.name = q.getString(1);
                d.size = q.getLong(2);
                d.modified = q.getLong(3) * 1000;
                if (d.name != null) docs.add(d);
            }
        } catch (RuntimeException unavailable) {
            return null;
        }
        return docs;
    }

    /** Writes the draft's pages as a PDF, one picture in memory at a time. */
    static void write(Draft draft, List<Draft.Page> pages, OutputStream out) throws IOException {
        List<int[]> sizes = new ArrayList<>();
        for (Draft.Page p : pages) {
            File f = draft.page(p);
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0) throw new IOException("a page is missing");
            sizes.add(new int[]{o.outWidth, o.outHeight, (int) f.length()});
        }
        List<byte[]> pieces = Core.pdf(sizes);
        if (pieces == null || pieces.size() != pages.size() + 1) throw new IOException("no layout");
        byte[] buffer = new byte[1 << 16];
        for (int i = 0; i < pages.size(); i++) {
            out.write(pieces.get(i));
            long left = sizes.get(i)[2];
            try (InputStream in = new FileInputStream(draft.page(pages.get(i)))) {
                for (int n; left > 0 && (n = in.read(buffer, 0, (int) Math.min(buffer.length, left))) > 0; left -= n) {
                    out.write(buffer, 0, n);
                }
            }
            if (left != 0) throw new IOException("a page changed");
        }
        out.write(pieces.get(pages.size()));
    }

    /** Saves a PDF in Documents/Scans; other apps see it only when it is whole. */
    static Uri save(Context c, Draft draft, List<Draft.Page> pages, String name) throws IOException {
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".pdf");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri;
        try {
            uri = r.insert(files(), v);
        } catch (RuntimeException refused) {
            throw new IOException(refused);
        }
        if (uri == null) throw new IOException("no place to write");
        boolean done = false;
        try {
            try (ParcelFileDescriptor fd = r.openFileDescriptor(uri, "w"); FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
                write(draft, pages, out);
                out.getFD().sync();
            }
            v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (r.update(uri, v, null, null) != 1) throw new IOException("not published");
            done = true;
        } catch (RuntimeException failed) {
            throw new IOException(failed);
        } finally {
            if (!done) r.delete(uri, null, null);
        }
        return uri;
    }

    /** Gives a document another name. {@code d} then stands for the renamed one. */
    static boolean rename(Context c, Doc d, String name) {
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".pdf");
        try {
            if (r.update(d.uri(), v, null, null) != 1) return false;
            d.name = name + ".pdf";
            return true;
        } catch (IllegalArgumentException cannotMove) {
            // Android 10 does not move files it does not class as pictures or sound: copy, then remove the old one.
            return copyAs(c, d, name);
        } catch (RuntimeException refused) {
            return false;
        }
    }

    /** The old file goes only once the new one is whole; on any failure the new one is removed. */
    private static boolean copyAs(Context c, Doc d, String name) {
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".pdf");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri to = null;
        boolean done = false;
        try {
            to = r.insert(files(), v);
            if (to == null) return false;
            try (InputStream in = r.openInputStream(d.uri());
                 ParcelFileDescriptor fd = r.openFileDescriptor(to, "w");
                 FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                out.getFD().sync();
            }
            v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            done = r.update(to, v, null, null) == 1;
        } catch (IOException | RuntimeException failed) {
            return false;
        } finally {
            if (!done && to != null) r.delete(to, null, null);
        }
        if (!done) return false;
        // Both left in sight if the old one cannot go: never neither.
        delete(c, d);
        d.id = ContentUris.parseId(to);
        // Android adds a number when the name is taken.
        d.name = name + ".pdf";
        try (Cursor q = r.query(to, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst()) d.name = q.getString(0);
        }
        return true;
    }

    /** True when the file is gone too, not only its entry. On Android 10 the storage permission must be granted. */
    static boolean delete(Context c, Doc d) {
        ContentResolver r = c.getContentResolver();
        try {
            if (Build.VERSION.SDK_INT == 29) {
                try (Cursor q = r.query(d.uri(), new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
                    if (q == null || !q.moveToFirst() || q.getString(0) == null) return false;
                    File file = new File(q.getString(0));
                    if (!file.delete() && file.exists()) return false;
                }
                r.delete(d.uri(), null, null);
                return true;
            }
            return r.delete(d.uri(), null, null) == 1;
        } catch (RuntimeException refused) {
            return false;
        }
    }

    /** One page as a picture {@code width} wide, or as high as {@code width} allows. */
    static Bitmap page(PdfRenderer pdf, int index, int width) {
        try (PdfRenderer.Page p = pdf.openPage(index)) {
            int w = Math.max(1, width), h = Math.max(1, Math.round(w * (p.getHeight() / (float) Math.max(1, p.getWidth()))));
            if (h > w * 4) h = w * 4;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            Matrix m = new Matrix();
            float s = Math.min(w / (float) p.getWidth(), h / (float) p.getHeight());
            m.setScale(s, s);
            p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return b;
        }
    }

    static PdfRenderer open(Context c, Uri uri) throws IOException {
        ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(uri, "r");
        if (fd == null) throw new IOException("gone");
        try {
            return new PdfRenderer(fd);
        } catch (IOException | RuntimeException bad) {
            fd.close();
            throw new IOException(bad);
        }
    }
}
