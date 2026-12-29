package ar.fran.bloody.reader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads entries of a zip through a channel, so a book picked from another app needs no copy. Every size is checked
 * against what is really inflated, never against what the file declares. Entry names are never used as file names.
 */
public final class Zip {
    static final int MAX_ENTRIES = 20000;
    private static final int MAX_DIRECTORY = 16 << 20;

    public static final class Entry {
        final String name;
        final int method;
        final long packed, size, header;

        Entry(String name, int method, long packed, long size, long header) {
            this.name = name;
            this.method = method;
            this.packed = packed;
            this.size = size;
            this.header = header;
        }
    }

    /** Why a file cannot be read; {@link #TOO_BIG} is also what a bomb gives. */
    public static final class Damaged extends IOException {
        static final int BROKEN = 0, INCOMPLETE = 1, TOO_BIG = 2;
        final int why;

        Damaged(int why) {
            super("zip " + why);
            this.why = why;
        }
    }

    private final FileChannel file;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private Map<String, Entry> anyCase;

    public Zip(FileChannel file) throws IOException {
        this.file = file;
        long length = file.size();
        int tail = (int) Math.min(length, 65535 + 22);
        ByteBuffer end = read(length - tail, tail);
        int at = tail - 22;
        while (at >= 0 && end.getInt(at) != 0x06054b50) at--;
        // A download cut short has no directory at its end.
        if (at < 0) throw new Damaged(Damaged.INCOMPLETE);
        long count = end.getShort(at + 10) & 0xFFFF, size = end.getInt(at + 12) & 0xFFFFFFFFL,
                offset = end.getInt(at + 16) & 0xFFFFFFFFL;
        if ((count == 0xFFFF || offset == 0xFFFFFFFFL) && at >= 20 && end.getInt(at - 20) == 0x07064b50) {
            ByteBuffer wide = read(end.getLong(at - 12), 56);
            if (wide.getInt(0) != 0x06064b50) throw new Damaged(Damaged.BROKEN);
            count = wide.getLong(32);
            size = wide.getLong(40);
            offset = wide.getLong(48);
        }
        if (count < 0 || count > MAX_ENTRIES || size < 0 || size > MAX_DIRECTORY) throw new Damaged(Damaged.TOO_BIG);
        if (offset < 0 || offset + size > length) throw new Damaged(Damaged.INCOMPLETE);
        ByteBuffer d = read(offset, (int) size);
        int p = 0;
        for (long i = 0; i < count; i++) {
            if (p + 46 > size || d.getInt(p) != 0x02014b50) throw new Damaged(Damaged.BROKEN);
            int method = d.getShort(p + 10) & 0xFFFF;
            long packed = d.getInt(p + 20) & 0xFFFFFFFFL, unpacked = d.getInt(p + 24) & 0xFFFFFFFFL;
            int n = d.getShort(p + 28) & 0xFFFF, extra = d.getShort(p + 30) & 0xFFFF, note = d.getShort(p + 32) & 0xFFFF;
            long header = d.getInt(p + 42) & 0xFFFFFFFFL;
            if (p + 46 + n + extra > size) throw new Damaged(Damaged.BROKEN);
            String name = new String(d.array(), p + 46, n, StandardCharsets.UTF_8);
            // Sizes that do not fit in 32 bits are in an extra field, in this order.
            for (int e = p + 46 + n; e + 4 <= p + 46 + n + extra; e += 4 + (d.getShort(e + 2) & 0xFFFF)) {
                if (d.getShort(e) != 1) continue;
                int v = e + 4, stop = Math.min(v + (d.getShort(e + 2) & 0xFFFF), p + 46 + n + extra);
                if (unpacked == 0xFFFFFFFFL && v + 8 <= stop) { unpacked = d.getLong(v); v += 8; }
                if (packed == 0xFFFFFFFFL && v + 8 <= stop) { packed = d.getLong(v); v += 8; }
                if (header == 0xFFFFFFFFL && v + 8 <= stop) header = d.getLong(v);
                break;
            }
            p += 46 + n + extra + note;
            if (safe(name) && packed >= 0 && header >= 0 && header < length) {
                entries.put(name, new Entry(name, method, packed, unpacked, header));
            }
        }
    }

    /** No way up, out or around: such a name is not part of a book. */
    public static boolean safe(String name) {
        if (name.isEmpty() || name.startsWith("/") || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) return false;
        for (String part : name.split("/")) if (part.equals("..")) return false;
        return true;
    }

    Iterable<Entry> entries() { return entries.values(); }

    /** By exact name, or else ignoring case: books made on Windows get it wrong. */
    public Entry find(String name) {
        Entry e = entries.get(name);
        if (e != null) return e;
        if (anyCase == null) {
            anyCase = new LinkedHashMap<>();
            for (Entry x : entries.values()) anyCase.put(x.name.toLowerCase(Locale.ROOT), x);
        }
        return anyCase.get(name.toLowerCase(Locale.ROOT));
    }

    public byte[] read(Entry e, int limit) throws IOException {
        ByteBuffer h = read(e.header, 30);
        if (h.getInt(0) != 0x04034b50) throw new Damaged(Damaged.BROKEN);
        long data = e.header + 30 + (h.getShort(26) & 0xFFFF) + (h.getShort(28) & 0xFFFF);
        if (e.method == 0) {
            if (e.packed > limit) throw new Damaged(Damaged.TOO_BIG);
            return read(data, (int) e.packed).array();
        }
        if (e.method != 8) throw new Damaged(Damaged.BROKEN);
        Inflater inflater = new Inflater(true);
        try {
            byte[] out = new byte[(int) Math.max(1024, Math.min(e.size, Math.min(limit, 1 << 20)))];
            int length = 0;
            long left = e.packed, at = data;
            while (!inflater.finished()) {
                if (inflater.needsInput()) {
                    if (left <= 0) throw new Damaged(Damaged.INCOMPLETE);
                    ByteBuffer chunk = read(at, (int) Math.min(left, 16384));
                    at += chunk.capacity();
                    left -= chunk.capacity();
                    inflater.setInput(chunk.array());
                }
                if (length == out.length) {
                    if (out.length >= limit) throw new Damaged(Damaged.TOO_BIG);
                    out = Arrays.copyOf(out, (int) Math.min(limit, out.length * 2L));
                }
                int n = inflater.inflate(out, length, out.length - length);
                if (n == 0 && inflater.needsDictionary()) throw new Damaged(Damaged.BROKEN);
                length += n;
                if (length > limit) throw new Damaged(Damaged.TOO_BIG);
                // Nothing honest grows two hundred times.
                if (length > 1 << 20 && length / 200 > e.packed) throw new Damaged(Damaged.TOO_BIG);
            }
            return length == out.length ? out : Arrays.copyOf(out, length);
        } catch (DataFormatException broken) {
            throw new Damaged(Damaged.BROKEN);
        } finally {
            inflater.end();
        }
    }

    private ByteBuffer read(long at, int n) throws IOException {
        if (at < 0 || n < 0) throw new Damaged(Damaged.BROKEN);
        ByteBuffer b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) if (file.read(b, at + b.position()) < 0) throw new Damaged(Damaged.INCOMPLETE);
        return b;
    }
}
