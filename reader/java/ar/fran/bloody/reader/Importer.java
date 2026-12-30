package ar.fran.bloody.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Takes a book into the library. The file is only ever read. If its app lets us keep reading it, it is left where it is;
 * if not, the library keeps a copy of its own.
 */
final class Importer {
    private static final long EPUB_LIMIT = 512L << 20, PDF_LIMIT = 2L << 30;
    static final int COVER_WIDTH = 240;

    private Importer() {}

    static File books(Context c) { return new File(c.getFilesDir(), "books"); }

    static File cover(Context c, String id) { return new File(new File(c.getFilesDir(), "covers"), id + ".jpg"); }

    /** The descriptor of a book in the library. */
    static ParcelFileDescriptor open(Context c, Store.Book b) throws IOException {
        if (!b.file.isEmpty()) return ParcelFileDescriptor.open(new File(books(c), b.file), ParcelFileDescriptor.MODE_READ_ONLY);
        if (b.uri.isEmpty()) throw new Problem(R.string.error_gone);
        ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(Uri.parse(b.uri), "r");
        if (fd == null) throw new Problem(R.string.error_gone);
        return fd;
    }

    static FileChannel channel(ParcelFileDescriptor fd) { return new FileInputStream(fd.getFileDescriptor()).getChannel(); }

    /** On a background thread. {@code keep}: the picker gave a grant that can outlive the app. {@code collection} may be empty. Returns the book's id. */
    static String take(Context c, Uri uri, boolean keep, String collection) throws IOException {
        ContentResolver resolver = c.getContentResolver();
        Store.Book b = new Store.Book();
        b.name = name(resolver, uri);
        b.collection = collection;
        boolean kept = false;
        // Past its limit (128 up to Android 10, then 512) Android drops the oldest grants, and those books would be lost.
        if (keep && resolver.getPersistedUriPermissions().size() < (Build.VERSION.SDK_INT >= 30 ? 500 : 120)) {
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                kept = true;
            } catch (SecurityException notAllowed) {
                // Then it is copied.
            }
        }
        File copy = null;
        boolean added = false;
        try {
            ParcelFileDescriptor fd = kept ? seekable(resolver, uri) : null;
            if (fd == null) {
                copy = copy(c, resolver, uri);
                fd = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            try (ParcelFileDescriptor open = fd) {
                FileChannel channel = channel(open);
                b.kind = kind(channel);
                long size = channel.size();
                if (size > (b.kind == Store.PDF ? PDF_LIMIT : EPUB_LIMIT)) throw new Problem(R.string.error_too_big);
                b.id = id(channel);
                Bitmap cover = b.kind == Store.PDF ? pdf(open, b) : epub(channel, b);
                if (cover != null) save(cover, cover(c, b.id));
            }
            Store store = Store.of(c);
            Store.Book old = store.book(b.id);
            if (b.title.isEmpty()) b.title = b.name.replaceFirst("(?i)\\.(epub|pdf)$", "");
            if (copy == null) {
                b.uri = uri.toString();
            } else {
                b.file = b.id + (b.kind == Store.PDF ? ".pdf" : ".epub");
                File target = new File(books(c), b.file);
                if (!copy.renameTo(target)) throw new IOException("rename");
                copy = null;
                if (kept) resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            store.add(b);
            added = true;
            // The same book from another place: the old grant or copy is not needed.
            if (old != null) forget(c, old, b);
            return b.id;
        } finally {
            if (copy != null) copy.delete();
            if (!added && kept) release(resolver, uri.toString());
        }
    }

    private static void release(ContentResolver r, String uri) {
        try {
            r.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException alreadyGone) {
            // Nothing held.
        }
    }

    private static void forget(Context c, Store.Book old, Store.Book now) {
        if (!old.uri.isEmpty() && !old.uri.equals(now.uri)) release(c.getContentResolver(), old.uri);
        if (!old.file.isEmpty() && !old.file.equals(now.file)) new File(books(c), old.file).delete();
    }

    /** Takes a book off the library. Deletes our copy of it, if there is one; never the file it came from. */
    static void remove(Context c, Store.Book b) {
        Store.of(c).hide(b.id);
        if (!b.uri.isEmpty()) release(c.getContentResolver(), b.uri);
        if (!b.file.isEmpty()) new File(books(c), b.file).delete();
        cover(c, b.id).delete();
    }

    private static ParcelFileDescriptor seekable(ContentResolver r, Uri uri) {
        ParcelFileDescriptor fd = null;
        try {
            fd = r.openFileDescriptor(uri, "r");
            if (fd == null) return null;
            Os.lseek(fd.getFileDescriptor(), 0, OsConstants.SEEK_CUR);
            return fd;
        } catch (Exception pipe) {
            try {
                if (fd != null) fd.close();
            } catch (IOException ignored) { /* being thrown away anyway */ }
            return null;
        }
    }

    private static File copy(Context c, ContentResolver r, Uri uri) throws IOException {
        File folder = books(c);
        folder.mkdirs();
        // What a copy cut short by the system left behind.
        File[] left = folder.listFiles((at, name) -> name.startsWith("new-") && name.endsWith(".tmp"));
        long old = System.currentTimeMillis() - 60 * 60 * 1000;
        if (left != null) for (File f : left) if (f.lastModified() < old) f.delete();
        File out = File.createTempFile("new-", ".tmp", folder);
        boolean done = false;
        try (InputStream in = r.openInputStream(uri); OutputStream to = new FileOutputStream(out)) {
            if (in == null) throw new Problem(R.string.error_gone);
            byte[] buffer = new byte[64 << 10];
            long total = 0;
            for (int n; (n = in.read(buffer)) > 0; ) {
                total += n;
                if (total > PDF_LIMIT) throw new Problem(R.string.error_too_big);
                if (folder.getUsableSpace() < 32 << 20) throw new Problem(R.string.error_space);
                to.write(buffer, 0, n);
            }
            done = true;
        } finally {
            if (!done) out.delete();
        }
        return out;
    }

    private static String name(ContentResolver r, Uri uri) {
        try (Cursor c = r.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (RuntimeException ignored) { /* a provider that cannot say its name */ }
        String last = uri.getLastPathSegment();
        return last == null ? "" : last.substring(last.lastIndexOf('/') + 1);
    }

    /** By content, never by name or type. */
    private static int kind(FileChannel f) throws IOException {
        ByteBuffer head = ByteBuffer.allocate(1024);
        f.read(head, 0);
        String start = new String(head.array(), 0, head.position(), StandardCharsets.ISO_8859_1);
        if (start.startsWith("PK")) return Store.EPUB;
        if (start.contains("%PDF-")) return Store.PDF;
        throw new Problem(R.string.error_not_book);
    }

    /** The size and the two ends: the same book keeps its place wherever it comes from. */
    private static String id(FileChannel f) throws IOException {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            long size = f.size();
            sha.update(Long.toString(size).getBytes(StandardCharsets.US_ASCII));
            for (long at : new long[] {0, Math.max(0, size - 65536)}) {
                ByteBuffer part = ByteBuffer.allocate((int) Math.min(65536, size - at));
                while (part.hasRemaining() && f.read(part, at + part.position()) >= 0) { /* fill */ }
                sha.update(part.array(), 0, part.position());
            }
            StringBuilder hex = new StringBuilder();
            byte[] d = sha.digest();
            for (int i = 0; i < 16; i++) hex.append(String.format("%02x", d[i] & 0xFF));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static Bitmap epub(FileChannel channel, Store.Book b) throws IOException {
        Epub book = new Epub(new Zip(channel));
        b.title = book.title;
        b.author = book.author;
        try {
            String path = book.cover;
            if (path.isEmpty()) {
                Chapter first = book.chapter(0, 0, "");
                for (Chapter.Picture p : first.pictures.values()) {
                    if (path.isEmpty() || p.at == first.from) path = p.path;
                }
            }
            byte[] image = path.isEmpty() ? null : book.image(path);
            return image == null ? null : sampled(image, COVER_WIDTH);
        } catch (IOException | OutOfMemoryError noCover) {
            return null;
        }
    }

    /** Never more pixels than about twice what is wanted, whatever the image claims. */
    static Bitmap sampled(byte[] image, int width) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0 || (long) o.outWidth * o.outHeight > 40_000_000L) return null;
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= width || o.outHeight / (o.inSampleSize * 2) >= width * 3) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(image, 0, image.length, o);
    }

    private static Bitmap pdf(ParcelFileDescriptor fd, Store.Book b) throws IOException {
        // The renderer closes the descriptor it is given: give it its own.
        ParcelFileDescriptor own = fd.dup();
        PdfRenderer renderer;
        try {
            renderer = new PdfRenderer(own);
        } catch (SecurityException locked) {
            own.close();
            // It can be asked for when opened, from Android 15.
            if (android.os.Build.VERSION.SDK_INT >= 35) return null;
            throw new Problem(R.string.error_password_old);
        } catch (IOException damaged) {
            own.close();
            throw new Problem(R.string.error_damaged);
        }
        try (PdfRenderer r = renderer) {
            if (r.getPageCount() == 0) throw new Problem(R.string.error_damaged);
            try (PdfRenderer.Page page = r.openPage(0)) {
                int h = Math.max(1, Math.min(COVER_WIDTH * 2, COVER_WIDTH * page.getHeight() / Math.max(1, page.getWidth())));
                Bitmap cover = Bitmap.createBitmap(COVER_WIDTH, h, Bitmap.Config.ARGB_8888);
                cover.eraseColor(Color.WHITE);
                page.render(cover, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return cover;
            } catch (RuntimeException | OutOfMemoryError badPage) {
                return null;
            }
        }
    }

    private static void save(Bitmap image, File to) {
        to.getParentFile().mkdirs();
        File part = new File(to.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(part)) {
            image.compress(Bitmap.CompressFormat.JPEG, 82, out);
        } catch (IOException noSpace) {
            part.delete();
            return;
        }
        part.renameTo(to);
    }
}
