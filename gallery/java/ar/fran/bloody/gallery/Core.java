package ar.fran.bloody.gallery;

import ar.fran.bloody.NativeCore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** The ops of the Blood core, described at the top of gallery.blood. */
final class Core {
    private Core() {}

    static final int HEADER = 0x80000000;

    static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static ByteBuffer call(int op, byte[] in, int capacity) {
        byte[] out = new byte[capacity];
        int n = NativeCore.call(op, in, out);
        return n < 0 ? null : ByteBuffer.wrap(out, 0, n).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int[] ints(ByteBuffer b) {
        int[] r = new int[b == null ? 0 : b.remaining() / 4];
        for (int i = 0; i < r.length; i++) r[i] = b.getInt();
        return r;
    }

    /** Positions of {@code times}, newest first. */
    static int[] newestFirst(long[] times, int n) {
        ByteBuffer in = buffer(n * 8);
        for (int i = 0; i < n; i++) in.putLong(times[i]);
        return ints(call(0, in.array(), n * 4));
    }

    /** Sections and rows of the grid. */
    static final class Rows {
        int[] sectionFirst = new int[0], sectionDate = new int[0], sectionRow = new int[0];
        int[] value = new int[0], top = new int[0];
        int height, items;

        /** The last row that starts at or above y. */
        int rowAt(int y) {
            int i = Arrays.binarySearch(top, y);
            return Math.max(0, i >= 0 ? i : -i - 2);
        }

        int section(int row) {
            int i = Arrays.binarySearch(sectionRow, row);
            return Math.max(0, i >= 0 ? i : -i - 2);
        }

        /** One past the last item of an item row. */
        int end(int row) {
            if (row + 1 >= value.length) return items;
            int next = value[row + 1];
            return next < 0 ? sectionFirst[next & ~HEADER] : next;
        }

        /** The row holding an item. */
        int rowOf(int item) {
            int low = 0, high = value.length - 1;
            while (low < high) {
                int mid = (low + high + 1) >>> 1;
                int v = value[mid];
                // A header starts before the first item of its section.
                boolean before = v < 0 ? sectionFirst[v & ~HEADER] <= item : v <= item;
                if (before) low = mid; else high = mid - 1;
            }
            return low;
        }
    }

    static Rows layout(int columns, int rowHeight, int headerHeight, int[] days, int n) {
        ByteBuffer in = buffer(16 + n * 4);
        in.putInt(columns).putInt(rowHeight).putInt(headerHeight).putInt(n);
        int sections = 0;
        for (int i = 0; i < n; i++) {
            int day = days == null ? 0 : days[i];
            in.putInt(day);
            if (i == 0 || headerHeight > 0 && day != days[i - 1]) sections++;
        }
        Rows r = new Rows();
        // A section has its own 12 bytes, a header row and at most one partly filled row.
        ByteBuffer out = call(1, in.array(), 12 + sections * 28 + (n / columns + 1) * 8);
        if (out == null) return r;
        sections = out.getInt();
        int rows = out.getInt();
        r.height = out.getInt();
        r.items = n;
        r.sectionFirst = new int[sections];
        r.sectionDate = new int[sections];
        r.sectionRow = new int[sections];
        for (int i = 0; i < sections; i++) {
            r.sectionFirst[i] = out.getInt();
            r.sectionDate[i] = out.getInt();
            r.sectionRow[i] = out.getInt();
        }
        r.value = new int[rows];
        r.top = new int[rows];
        for (int i = 0; i < rows; i++) {
            r.value[i] = out.getInt();
            r.top[i] = out.getInt();
        }
        return r;
    }

    static ByteBuffer albums(byte[] in, int albums) {
        return call(2, in, 4 + albums * 16);
    }

    static int[] search(byte[] in, int items) {
        return ints(call(3, in, items * 4));
    }

    /** Scale and offset of a zoomed picture. The same arrays serve every frame. */
    static final class Zoom {
        private final byte[] in = new byte[52], out = new byte[16];
        private final ByteBuffer to = ByteBuffer.wrap(in).order(ByteOrder.LITTLE_ENDIAN);
        private final ByteBuffer from = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        float scale = 1, x, y;
        int edges = 3;

        void reset() {
            scale = 1;
            x = y = 0;
            edges = 3;
        }

        void apply(float vw, float vh, float iw, float ih, float max, float fx, float fy, float factor, float dx, float dy) {
            to.clear();
            to.putFloat(vw).putFloat(vh).putFloat(iw).putFloat(ih).putFloat(max).putFloat(scale).putFloat(x).putFloat(y)
                    .putFloat(fx).putFloat(fy).putFloat(factor).putFloat(dx).putFloat(dy);
            if (NativeCore.call(4, in, out) != 16) return;
            scale = from.getFloat(0);
            x = from.getFloat(4);
            y = from.getFloat(8);
            edges = from.getInt(12);
        }
    }

    static final int CROP_RESET = 16;

    /** Moves the crop rectangle {l, t, r, b} in place. */
    static void crop(float w, float h, float[] box, int handle, float dx, float dy, float aspect, float least) {
        ByteBuffer in = buffer(44);
        in.putFloat(w).putFloat(h).putFloat(box[0]).putFloat(box[1]).putFloat(box[2]).putFloat(box[3])
                .putFloat(dx).putFloat(dy).putFloat(aspect).putFloat(least).putInt(handle);
        ByteBuffer out = call(5, in.array(), 16);
        if (out != null) for (int i = 0; i < 4; i++) box[i] = out.getFloat();
    }

    /** A photo turned on screen: its new EXIF orientation and where a rectangle of it sits in the stored pixels. */
    static final class Turn {
        int exif, mirrored, turns, width, height, left, top, right, bottom;
    }

    static Turn orient(int exif, int turns, int w, int h, int l, int t, int r, int b) {
        ByteBuffer in = buffer(32);
        in.putInt(exif).putInt(turns).putInt(w).putInt(h).putInt(l).putInt(t).putInt(r).putInt(b);
        ByteBuffer out = call(6, in.array(), 36);
        if (out == null) return null;
        Turn o = new Turn();
        o.exif = out.getInt();
        o.mirrored = out.getInt();
        o.turns = out.getInt();
        o.width = out.getInt();
        o.height = out.getInt();
        o.left = out.getInt();
        o.top = out.getInt();
        o.right = out.getInt();
        o.bottom = out.getInt();
        return o;
    }
}
