package ar.fran.bloody.tvlauncher.data;

import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import ar.fran.bloody.NativeCore;

/**
 * The calls into the Blood core. A home screen that crashes leaves a television without a way in, so every failure here
 * (a library that does not load, a trap, a short buffer) has a plain fallback in the caller.
 */
public final class Core {
    private static final int INDEX = 0, FOCUS = 1, COLOR = 2, PACK = 3, UNPACK = 4;

    private Core() {}

    static void warm() {
        index(new String[] {"a"});
    }

    /** Negative on failure. One at a time: the disk thread packs pictures while the screen moves the focus. */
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

    public static ByteBuffer little(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** n × u16 (place in A-Z order -> given position), then n × u8 (letter); or null. */
    static ByteBuffer index(String[] labels) {
        byte[][] names = new byte[labels.length][];
        int bytes = 0;
        for (int i = 0; i < names.length; i++) {
            String s = labels[i];
            // The core takes names of up to 256 bytes; 80 characters never exceed that.
            if (s.length() > 80) s = s.substring(0, Character.isHighSurrogate(s.charAt(79)) ? 79 : 80);
            names[i] = s.getBytes(StandardCharsets.UTF_8);
            bytes += names[i].length;
        }
        ByteBuffer in = little(new byte[2 + 2 * names.length + bytes]);
        in.putShort((short) names.length);
        for (byte[] n : names) in.putShort((short) n.length).put(n);
        byte[] out = new byte[2 + 3 * names.length];
        if (call(INDEX, in.array(), out) != out.length) return null;
        ByteBuffer b = little(out);
        b.position(2);
        return b;
    }

    public static boolean focus(byte[] in, byte[] out) {
        return call(FOCUS, in, out) == out.length;
    }

    /** What goes behind an app without a banner, from the pixels of its icon (RGBA). */
    static int color(byte[] pixels) {
        byte[] out = new byte[3];
        if (call(COLOR, pixels, out) != 3) return 0xFF2A2E3A;
        return 0xFF000000 | (out[0] & 255) << 16 | (out[1] & 255) << 8 | out[2] & 255;
    }

    /** {@code scratch} has room for five bytes a pixel. */
    static byte[] pack(byte[] pixels, byte[] scratch) {
        int n = call(PACK, pixels, scratch);
        return n < 0 ? null : java.util.Arrays.copyOf(scratch, n);
    }

    static boolean unpack(byte[] packed, byte[] pixels) {
        return call(UNPACK, packed, pixels) == pixels.length;
    }
}
