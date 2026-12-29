package ar.fran.bloody.launcher.data;

import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import ar.fran.bloody.NativeCore;

/**
 * The calls into the Blood core. A home screen that crashes locks its owner out of the phone, so every failure here
 * (a library that does not load, a trap, a short buffer) has a plain fallback in the caller.
 */
public final class Core {
    private static final int INDEX = 0, SEARCH = 1, RANK = 2, PACK = 3, UNPACK = 4;
    static final int QUERY_ROOM = 64;

    private Core() {}

    /** Negative on failure. One at a time: the disk thread unpacks icons while the screen searches. */
    private static synchronized int call(int op, byte[] in, byte[] out) {
        try {
            int n = NativeCore.call(op, in, out);
            if (n < 0) Log.w("BloodyLauncher", "core op " + op + " failed: " + n);
            return n;
        } catch (Throwable t) {
            // UnsatisfiedLinkError and friends: the launcher goes on without the core.
            Log.w("BloodyLauncher", "core unavailable", t);
            return -100;
        }
    }

    static ByteBuffer little(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    static byte[] index(byte[][] names) {
        int bytes = 0;
        for (byte[] n : names) bytes += n.length;
        ByteBuffer in = little(new byte[2 + 2 * names.length + bytes]);
        in.putShort((short) names.length);
        for (byte[] n : names) in.putShort((short) n.length).put(n);
        // Folding can turn two bytes into three at most.
        byte[] out = new byte[2 + 13 * names.length + 2 * bytes];
        int n = call(INDEX, in.array(), out);
        return n < 0 ? null : java.util.Arrays.copyOf(out, n);
    }

    static int search(byte[] in, byte[] out) {
        return call(SEARCH, in, out);
    }

    /** The new order of the favorites as positions in the current one, or null to leave them. */
    public static int[] rank(long[] weights) {
        int n = Math.min(weights.length, 255);
        ByteBuffer in = little(new byte[1 + 8 * n]);
        in.put((byte) n);
        for (int i = 0; i < n; i++) in.putLong(weights[i]);
        byte[] out = new byte[n];
        if (n == 0 || call(RANK, in.array(), out) != n) return null;
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = out[i] & 255;
        return order;
    }

    /** {@code scratch} has room for five bytes a pixel. */
    static byte[] pack(byte[] pixels, byte[] scratch) {
        int n = call(PACK, pixels, scratch);
        return n < 0 ? null : java.util.Arrays.copyOf(scratch, n);
    }

    static boolean unpack(byte[] packed, byte[] pixels) {
        return packed != null && call(UNPACK, packed, pixels) == pixels.length;
    }

    static byte[] utf8(String s) {
        // The core takes names of up to 256 bytes; 80 characters never exceed that.
        if (s.length() > 80) s = s.substring(0, Character.isHighSurrogate(s.charAt(79)) ? 79 : 80);
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
