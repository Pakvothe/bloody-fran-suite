package ar.fran.bloody.recorder;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.text.format.DateFormat;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * A recording while it is not yet in shared storage: {@code <id>.aac}, readable however it was cut, and
 * {@code <id>.txt} with its marks and, during the save, the entry being written. Nothing here is deleted before the
 * finished file is safely stored.
 */
final class Drafts {
    private static final String TAG = "recorder";

    /** What became of a draft. {@code uri} is null when it could not be stored yet; the draft stays. */
    static final class Saved {
        Uri uri;
        String name;
    }

    private Drafts() {}

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "drafts");
        d.mkdirs();
        return d;
    }

    static File audio(Context c, long id) { return new File(dir(c), id + ".aac"); }

    private static File meta(Context c, long id) { return new File(dir(c), id + ".txt"); }

    /** Line 1: marks in ms; line 2: the entry of a save in progress. */
    private static String[] read(Context c, long id) {
        String[] out = {"", ""};
        try {
            String[] lines = new String(Files.readAllBytes(meta(c, id).toPath()), StandardCharsets.UTF_8).split("\n", -1);
            for (int i = 0; i < 2 && i < lines.length; i++) out[i] = lines[i];
        } catch (IOException none) { /* no marks */ }
        return out;
    }

    private static void write(Context c, long id, String marks, String pending) {
        File to = meta(c, id), tmp = new File(to.getPath() + ".new");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write((marks + "\n" + pending).getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        } catch (IOException e) {
            Log.w(TAG, "cannot write marks", e);
            return;
        }
        if (!tmp.renameTo(to)) Log.w(TAG, "cannot replace " + to);
    }

    static void marks(Context c, long id, String marks) {
        // Discarded in the meantime.
        if (!audio(c, id).exists()) return;
        write(c, id, marks, read(c, id)[1]);
    }

    static void discard(Context c, long id) {
        audio(c, id).delete();
        meta(c, id).delete();
    }

    /** Ids of everything waiting, oldest first. */
    static List<Long> waiting(Context c) {
        List<Long> ids = new ArrayList<>();
        String[] names = dir(c).list();
        if (names != null) {
            java.util.Arrays.sort(names);
            for (String n : names) {
                if (!n.endsWith(".aac")) continue;
                try {
                    ids.add(Long.parseLong(n.substring(0, n.length() - 4)));
                } catch (NumberFormatException notOurs) { /* leave it */ }
            }
        }
        return ids;
    }

    /** The name a recording started at that moment gets, in the phone's language and clock. */
    static String defaultName(Context c, long when) {
        Locale locale = c.getResources().getConfiguration().getLocales().get(0);
        String pattern = DateFormat.getBestDateTimePattern(locale,
                DateFormat.is24HourFormat(c) ? "d MMM yyyy HHmm" : "d MMM yyyy hmm a");
        return new java.text.SimpleDateFormat(pattern, locale).format(new Date(when));
    }

    /** How far into a draft the whole frames go. */
    static final class Position {
        private long bytes, blocks, rate;
        /** A frame holds 1024 samples. */
        long ms() { return rate == 0 ? -1 : blocks * 1024 * 1000 / rate; }
    }

    /** Walks the frames written since the last call. True when what follows is rubbish. */
    static boolean advance(RandomAccessFile r, Position p) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long length = r.length();
        while (p.bytes < length) {
            r.seek(p.bytes);
            int n = r.read(buffer);
            if (n <= 0) break;
            long[] s = Core.frames(n == buffer.length ? buffer : java.util.Arrays.copyOf(buffer, n));
            if (s == null) throw new IOException("unreadable");
            p.bytes += s[0];
            p.blocks += s[1];
            if (s[2] != 0) p.rate = s[2];
            if (s[4] != 0) return true;
            if (s[0] == 0) break;
        }
        return false;
    }

    /** Cuts the half frame a dead battery or a killed process leaves at the end. Returns the whole frames found. */
    static long repair(File f) throws IOException {
        Position p = new Position();
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            advance(r, p);
            long length = r.length();
            // Only a tail is dropped: a lot of data after a bad spot is kept for the converter to look at.
            if (length - p.bytes < 16 * 1024 && p.bytes > 0 && p.bytes < length) r.setLength(p.bytes);
        }
        return p.blocks;
    }

    /**
     * Turns a draft into an .m4a in Recordings, without encoding again. Null when it holds no sound at all, and then
     * it is removed.
     */
    static synchronized Saved finish(Context c, long id) {
        File aac = audio(c, id);
        if (!aac.exists()) return null;
        Saved saved = new Saved();
        saved.name = defaultName(c, id);
        String[] meta = read(c, id);
        ContentResolver resolver = c.getContentResolver();
        Uri uri = null;
        try {
            // An earlier try was cut while writing: its half file goes before writing again.
            if (!meta[1].isEmpty()) resolver.delete(Uri.parse(meta[1]), null, null);
        } catch (RuntimeException gone) {
            Log.w(TAG, "old entry", gone);
        }
        try {
            // A header and nothing more is no recording. Anything bigger is kept, even if no frame is recognized.
            if (repair(aac) == 0 && aac.length() < 1024) {
                discard(c, id);
                return null;
            }
            saved.name = Core.name(saved.name, Library.names(c), Long.toString(id));
            boolean plain = false;
            uri = insert(c, saved.name, false);
            write(c, id, meta[0], uri.toString());
            try {
                convert(resolver, aac, uri);
            } catch (IllegalArgumentException | IllegalStateException unreadable) {
                // A phone that cannot repackage it: the AAC file itself plays too.
                Log.w(TAG, "kept as AAC", unreadable);
                resolver.delete(uri, null, null);
                plain = true;
                uri = insert(c, saved.name, true);
                write(c, id, meta[0], uri.toString());
                copy(resolver, aac, uri);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, done, null, null) != 1) throw new IOException("entry lost");
            saved.uri = uri;
            Library.setMarks(c, uri, meta[0]);
            discard(c, id);
            Log.i(TAG, "saved " + (plain ? "as AAC " : "") + uri);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "not saved yet", e);
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (RuntimeException left) {
                    Log.w(TAG, "half entry", left);
                }
            }
        }
        return saved;
    }

    private static Uri insert(Context c, String name, boolean aac) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + (aac ? ".aac" : ".m4a"));
        v.put(MediaStore.MediaColumns.MIME_TYPE, aac ? "audio/aac" : "audio/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Library.FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = c.getContentResolver().insert(Library.collection(), v);
        if (uri == null) throw new IOException("no entry");
        return uri;
    }

    private static void convert(ContentResolver resolver, File from, Uri to) throws IOException {
        MediaExtractor in = new MediaExtractor();
        MediaMuxer out = null;
        try (FileInputStream source = new FileInputStream(from);
             ParcelFileDescriptor target = resolver.openFileDescriptor(to, "rw")) {
            if (target == null) throw new IOException("cannot open");
            try {
                in.setDataSource(source.getFD());
            } catch (IOException unreadable) {
                throw new IllegalStateException(unreadable);
            }
            if (in.getTrackCount() == 0) throw new IllegalStateException("no track");
            MediaFormat format = in.getTrackFormat(0);
            in.selectTrack(0);
            out = new MediaMuxer(target.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int track = out.addTrack(format);
            out.start();
            ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long last = -1;
            for (int n; (n = in.readSampleData(buffer, 0)) >= 0; in.advance()) {
                long time = Math.max(in.getSampleTime(), last + 1);
                last = time;
                info.set(0, n, time, MediaCodec.BUFFER_FLAG_KEY_FRAME);
                out.writeSampleData(track, buffer, info);
            }
            // Writes the index; a failure here (a full disk) is an exception, and the draft stays.
            out.stop();
            out.release();
            out = null;
            // On the card before the draft goes.
            target.getFileDescriptor().sync();
        } finally {
            in.release();
            if (out != null) {
                try {
                    out.release();
                } catch (IllegalStateException half) { /* already failing */ }
            }
        }
    }

    private static void copy(ContentResolver resolver, File from, Uri to) throws IOException {
        try (InputStream in = new FileInputStream(from); ParcelFileDescriptor target = resolver.openFileDescriptor(to, "w")) {
            if (target == null) throw new IOException("cannot open");
            OutputStream out = new FileOutputStream(target.getFileDescriptor());
            byte[] b = new byte[64 * 1024];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            target.getFileDescriptor().sync();
        }
    }
}
