package ar.fran.bloody.reader;

import ar.fran.bloody.NativeCore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The operations of the Blood core. The numbers are documented at the top of reader.blood. */
final class Core {
    static final int ENCODING = 1, CONTAINER = 2, PACKAGE = 3, CONTENTS = 4, STYLESHEETS = 5, CHAPTER = 6, SEARCH = 7,
            PROTECTION = 8, POSITION = 9, ORDER = 10;
    private static final int TOO_SMALL = -5, LIMIT = 24 << 20;

    private Core() {}

    static byte[] run(int op, byte[] in) throws IOException {
        int size = op == ENCODING || op == PROTECTION || op == POSITION ? 256 : Math.min(in.length + 4096, 512 << 10);
        while (true) {
            byte[] out = new byte[size];
            int n = NativeCore.call(op, in, out);
            if (n >= 0) return Arrays.copyOf(out, n);
            if (n != TOO_SMALL || size >= LIMIT) throw new IOException("core " + op + ": " + n);
            size = Math.min(size * 4, LIMIT);
        }
    }

    static String text(int op, byte[] in) throws IOException { return new String(run(op, in), StandardCharsets.UTF_8); }

    /** A header of lines followed by the bytes of one or more files. */
    static byte[] join(String header, byte[]... files) {
        byte[] head = header.getBytes(StandardCharsets.UTF_8);
        int n = head.length;
        for (byte[] f : files) n += f.length;
        byte[] out = Arrays.copyOf(head, n);
        int at = head.length;
        for (byte[] f : files) {
            System.arraycopy(f, 0, out, at, f.length);
            at += f.length;
        }
        return out;
    }
}
