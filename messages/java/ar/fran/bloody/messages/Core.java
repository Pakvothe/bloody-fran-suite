package ar.fran.bloody.messages;

import ar.fran.bloody.NativeCore;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The operations of the Blood core; the numbers are documented at the top of messages.blood. Every call answers null
 * when the core cannot load or fails: receiving, storing and notifying must work without it.
 */
final class Core {
    static final int CODE = 0, SNIPPET = 1, TIMELINE = 2, SENT = 3, REPORT = 4, PEOPLE = 5, DECODE = 6, ENCODE = 7;
    private static final int TOO_SMALL = -5;

    private Core() {}

    static byte[] bytes(int op, byte[] in) {
        try {
            for (long size = in.length * 2L + 2048; size <= 16 << 20; size *= 4) {
                byte[] out = new byte[(int) size];
                int n = NativeCore.call(op, in, out);
                if (n >= 0) return java.util.Arrays.copyOf(out, n);
                if (n != TOO_SMALL) break;
            }
        } catch (Throwable e) {
            // A library that does not load is an Error, not an Exception.
            Log.w("messages", "core", e);
        }
        return null;
    }

    static String run(int op, String input) {
        byte[] out = bytes(op, input.getBytes(StandardCharsets.UTF_8));
        return out == null ? null : new String(out, StandardCharsets.UTF_8);
    }

    /** The one-time code of a message, or null. */
    static String code(String body) {
        if (body == null || body.length() > 2000) return null;
        // Without a digit there is nothing to look for.
        for (int i = 0; i < body.length(); i++) if (Character.isDigit(body.charAt(i))) return run(CODE, body);
        return null;
    }

    /** One field of an MMS packet, as mms.blood reads and writes them. */
    static final class Record {
        final int tag, charset;
        final byte[] value;

        Record(int tag, int charset, byte[] value) {
            this.tag = tag;
            this.charset = charset;
            this.value = value;
        }

        String text() { return new String(value, Core.charset(charset)); }
    }

    static java.nio.charset.Charset charset(int mib) {
        String name = mib == 3 ? "US-ASCII" : mib == 4 ? "ISO-8859-1" : mib == 1015 || mib == 1000 ? "UTF-16"
                : mib == 1013 ? "UTF-16BE" : mib == 1014 ? "UTF-16LE" : mib == 17 ? "Shift_JIS" : "UTF-8";
        return java.nio.charset.Charset.forName(name);
    }

    static List<Record> decode(byte[] packet) {
        byte[] out = packet == null ? null : bytes(DECODE, packet);
        if (out == null) return null;
        List<Record> all = new ArrayList<>();
        for (int at = 0; at + 7 <= out.length;) {
            int n = (out[at + 3] & 255) << 24 | (out[at + 4] & 255) << 16 | (out[at + 5] & 255) << 8 | (out[at + 6] & 255);
            all.add(new Record(out[at] & 255, (out[at + 1] & 255) << 8 | (out[at + 2] & 255),
                    java.util.Arrays.copyOfRange(out, at + 7, at + 7 + n)));
            at += 7 + n;
        }
        return all;
    }

    /** Builds the input of {@link #ENCODE}. */
    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Writer add(int tag, byte[] value) {
            int n = value.length;
            out.write(tag);
            out.write(0);
            out.write(0);
            out.write(n >>> 24);
            out.write(n >>> 16);
            out.write(n >>> 8);
            out.write(n);
            out.write(value, 0, n);
            return this;
        }

        Writer add(int tag, String value) { return add(tag, value.getBytes(StandardCharsets.UTF_8)); }

        byte[] encode() { return bytes(ENCODE, out.toByteArray()); }
    }
}
