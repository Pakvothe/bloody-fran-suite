package ar.fran.bloody.scanner;

import ar.fran.bloody.NativeCore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The ops of the Blood core, described at the top of scanner.blood. */
final class Core {
    private Core() {}

    static final int EAN13 = 1, EAN8 = 2, UPCA = 3;
    private static final int TOO_SMALL = -5;

    static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer call(int op, byte[] in, int capacity) {
        byte[] out = new byte[capacity];
        int n = NativeCore.call(op, in, out);
        return n < 0 ? null : ByteBuffer.wrap(out, 0, n).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** A gray picture as the core takes it, with room for the pixels after its size. */
    static byte[] gray(int before, int w, int h) {
        ByteBuffer b = buffer(before + 8 + w * h);
        b.position(before);
        b.putInt(w).putInt(h);
        return b.array();
    }

    /** Four corners in pixels of the picture, and whether they are those of a sheet. */
    static boolean corners(byte[] gray, float[] into) {
        ByteBuffer out = call(0, gray, 36);
        if (out == null) return false;
        boolean sure = out.getInt() != 0;
        for (int i = 0; i < 8; i++) into[i] = out.getFloat();
        return sure;
    }

    /** Width and height of the straightened page, or null when the corners do not make one. */
    static int[] size(int width, int height, int longest, float[] corners) {
        ByteBuffer in = buffer(44);
        in.putInt(width).putInt(height).putInt(longest);
        for (float c : corners) in.putFloat(c);
        ByteBuffer out = call(1, in.array(), 8);
        return out == null ? null : new int[]{out.getInt(), out.getInt()};
    }

    /** How bright the paper is over the page: width, height and one byte per cell. */
    static byte[] paper(byte[] gray) {
        ByteBuffer out = call(2, gray, 8 + 256 * 256);
        if (out == null) return null;
        byte[] r = new byte[out.remaining()];
        out.get(r);
        return r;
    }

    /** Changes rows of pixels of a page in place. */
    static boolean look(int look, int width, int height, int first, int rows, byte[] paper, int[] pixels) {
        ByteBuffer in = buffer(20 + paper.length + rows * width * 4);
        in.putInt(look).putInt(width).putInt(height).putInt(first).putInt(rows).put(paper);
        in.asIntBuffer().put(pixels, 0, rows * width);
        ByteBuffer out = call(3, in.array(), rows * width * 4);
        if (out == null) return false;
        out.asIntBuffer().get(pixels, 0, rows * width);
        return true;
    }

    /** What a code says. */
    static final class Code {
        int format;
        String text;
    }

    private static Code code(ByteBuffer out) {
        if (out == null || out.remaining() < 4) return null;
        Code c = new Code();
        c.format = out.get();
        out.position(out.position() + 3);
        StringBuilder text = new StringBuilder();
        while (out.remaining() >= 8) {
            int set = out.getInt(), length = out.getInt();
            if (length < 0 || length > out.remaining()) return null;
            byte[] bytes = new byte[length];
            out.get(bytes);
            text.append(new String(bytes, charset(set)));
        }
        c.text = text.toString();
        return c.text.isEmpty() ? null : c;
    }

    private static Charset charset(int eci) {
        String name = eci == 20 ? "Shift_JIS" : eci == 3 || eci == 1 ? "ISO-8859-1" : eci >= 4 && eci <= 18 && eci != 14
                ? "ISO-8859-" + (eci - 2) : eci >= 21 && eci <= 24 ? "windows-125" + (eci == 24 ? 6 : eci - 21)
                : eci == 25 ? "UTF-16BE" : "UTF-8";
        return Charset.isSupported(name) ? Charset.forName(name) : StandardCharsets.UTF_8;
    }

    /** Reads a picture looked at once, trying everything. */
    static Code read(byte[] gray) {
        return code(call(4, gray, 1 << 16));
    }

    /** Reads a camera frame: {@code frame} holds its number, then the picture. */
    static Code frame(byte[] frame) {
        return code(call(8, frame, 1 << 16));
    }

    static final int TEXT = 0, LINK = 1, WIFI = 2, CONTACT = 3, PHONE = 4, SMS = 5, EMAIL = 6, PLACE = 7, PRODUCT = 8;
    static final int ACTION = 1, SSID = 2, PASSWORD = 3, SECURITY = 4, NAME = 5, NUMBER = 6, MAIL = 7, COMPANY = 8,
            ADDRESS = 9, WEB = 10, NOTE = 11, MESSAGE = 12, SUBJECT = 13, HOST = 14, HIDDEN = 15;

    /** What a text means: a kind and its fields, in order. */
    static final class Meaning {
        int kind;
        final List<int[]> ids = new ArrayList<>();
        final List<String> values = new ArrayList<>();

        String first(int id) {
            for (int i = 0; i < ids.size(); i++) if (ids.get(i)[0] == id) return values.get(i);
            return null;
        }
    }

    static Meaning meaning(int format, String text) {
        Meaning m = new Meaning();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        byte[] in = new byte[bytes.length + 1];
        in[0] = (byte) format;
        System.arraycopy(bytes, 0, in, 1, bytes.length);
        ByteBuffer out = call(5, in, bytes.length * 6 + 1024);
        if (out == null) return m;
        m.kind = out.get();
        while (out.remaining() >= 5) {
            int id = out.get(), length = out.getInt();
            if (length < 0 || length > out.remaining()) break;
            byte[] value = new byte[length];
            out.get(value);
            m.ids.add(new int[]{id});
            m.values.add(new String(value, StandardCharsets.UTF_8));
        }
        return m;
    }

    /** The text of a PDF around its pictures: one piece before each, and one after the last. */
    static List<byte[]> pdf(List<int[]> pages) {
        ByteBuffer in = buffer(4 + pages.size() * 12);
        in.putInt(pages.size());
        for (int[] p : pages) in.putInt(p[0]).putInt(p[1]).putInt(p[2]);
        ByteBuffer out = call(6, in.array(), 1024 + pages.size() * 600);
        if (out == null) return null;
        List<byte[]> pieces = new ArrayList<>();
        for (int n = out.getInt(); n > 0; n--) {
            byte[] piece = new byte[out.getInt()];
            out.get(piece);
            pieces.add(piece);
        }
        return pieces;
    }

    /** A name that can be a file's, or null when nothing is left of it. */
    static String fileName(String typed) {
        String cut = typed.length() > 500 ? typed.substring(0, 500) : typed;
        byte[] in = cut.getBytes(StandardCharsets.UTF_8);
        ByteBuffer out = call(7, in, 512);
        return out == null ? null : new String(out.array(), 0, out.limit(), StandardCharsets.UTF_8);
    }
}
