package ar.fran.bloody.mail;

import ar.fran.bloody.NativeCore;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The operations of the Blood core (documented in mail/core). Records are tag u8, length u32 big-endian, value. The
 * door can be replaced so that the protocol classes run on a PC, where the library is not there.
 */
final class Core {
    interface Door {
        int call(int op, byte[] in, byte[] out);
    }

    static volatile Door door = (op, in, out) -> NativeCore.call(op, in, out);

    static final int RESPONSE = 0, HEADERS = 1, STRUCTURE = 2, TRANSFER = 3, SNIPPET = 4, HTML = 5, COMPOSE = 6,
            ADDRESSES = 7, QUOTE = 8, UTF7 = 9, FOLD = 10;
    private static final int TOO_SMALL = -5, MOST = 32 << 20;

    private Core() {}

    /** Null when the core cannot load or refuses the input: callers go on with less. */
    static byte[] run(int op, byte[] in) {
        try {
            for (long size = Math.min(MOST, in.length * 3L + 4096); ; size = Math.min(MOST, size * 4)) {
                byte[] out = new byte[(int) size];
                int n = door.call(op, in, out);
                if (n >= 0) return Arrays.copyOf(out, n);
                if (n != TOO_SMALL || size == MOST) return null;
            }
        } catch (RuntimeException | UnsatisfiedLinkError | ExceptionInInitializerError | NoClassDefFoundError e) {
            return null;
        }
    }

    static String text(int op, String in) {
        byte[] out = run(op, in.getBytes(StandardCharsets.UTF_8));
        return out == null ? null : new String(out, StandardCharsets.UTF_8);
    }

    static final class Record {
        final int tag;
        final byte[] value;

        Record(int tag, byte[] value) {
            this.tag = tag;
            this.value = value;
        }

        String text() { return new String(value, StandardCharsets.UTF_8); }
    }

    static List<Record> records(byte[] out) { return records(out, Integer.MAX_VALUE); }

    static List<Record> records(byte[] out, int most) {
        List<Record> all = new ArrayList<>();
        if (out == null) return all;
        for (int at = 0; at + 5 <= out.length && all.size() < most;) {
            int n = (out[at + 1] & 255) << 24 | (out[at + 2] & 255) << 16 | (out[at + 3] & 255) << 8 | (out[at + 4] & 255);
            if (n < 0 || n > out.length - at - 5) break;
            all.add(new Record(out[at] & 255, Arrays.copyOfRange(out, at + 5, at + 5 + n)));
            at += 5 + n;
        }
        return all;
    }

    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Writer add(int tag, byte[] value) {
            int n = value.length;
            out.write(tag);
            out.write(n >>> 24);
            out.write(n >>> 16);
            out.write(n >>> 8);
            out.write(n);
            out.write(value, 0, n);
            return this;
        }

        Writer add(int tag, String value) { return add(tag, value.getBytes(StandardCharsets.UTF_8)); }

        byte[] bytes() { return out.toByteArray(); }
    }
}
