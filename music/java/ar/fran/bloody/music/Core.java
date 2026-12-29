package ar.fran.bloody.music;

import ar.fran.bloody.NativeCore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The ops of the Blood core, described at the top of music.blood. */
final class Core {
    private Core() {}

    /** A request being written. */
    static final class In {
        private ByteBuffer b = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);

        private void room(int n) {
            if (b.remaining() >= n) return;
            ByteBuffer bigger = ByteBuffer.allocate(Math.max(b.capacity() * 2, b.position() + n)).order(ByteOrder.LITTLE_ENDIAN);
            b.flip();
            b = bigger.put(b);
        }

        In num(int v) {
            room(4);
            b.putInt(v);
            return this;
        }

        In wide(long v) {
            room(8);
            b.putLong(v);
            return this;
        }

        In flag(boolean v) {
            room(1);
            b.put((byte) (v ? 1 : 0));
            return this;
        }

        In text(String s) {
            byte[] t = s.getBytes(StandardCharsets.UTF_8);
            int n = Math.min(t.length, 65535);
            // Cut between characters, never inside one.
            while (n > 0 && n < t.length && (t[n] & 0xC0) == 0x80) n--;
            room(2 + n);
            b.putShort((short) n).put(t, 0, n);
            return this;
        }

        In bytes(byte[] t) {
            num(t.length);
            room(t.length);
            b.put(t);
            return this;
        }

        int size() {
            return b.position();
        }

        byte[] done() {
            return Arrays.copyOf(b.array(), b.position());
        }
    }

    /** The answer, or null if the core refused. */
    private static ByteBuffer call(int op, In in, int capacity) {
        byte[] out = new byte[capacity];
        int n = NativeCore.call(op, in.done(), out);
        return n < 0 ? null : ByteBuffer.wrap(out, 0, n).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int[] ints(ByteBuffer b) {
        int[] r = new int[b.getInt()];
        for (int i = 0; i < r.length; i++) r[i] = b.getInt();
        return r;
    }

    private static String text(ByteBuffer b) {
        int n = b.getShort() & 0xFFFF;
        String s = new String(b.array(), b.position(), n, StandardCharsets.UTF_8);
        b.position(b.position() + n);
        return s;
    }

    private static Group[] groups(ByteBuffer b) {
        Group[] g = new Group[b.getInt()];
        for (int i = 0; i < g.length; i++) {
            String key = text(b), name = text(b);
            g[i] = new Group(key, name, ints(b));
        }
        return g;
    }

    /** Fills the orders and groups of a library; false if the core could not. */
    static boolean index(In in, Library into) {
        // Every song is in at most four lists, and each of its groups repeats a key and a name of it.
        ByteBuffer out = call(0, in, 64 + in.size() * 5);
        if (out == null) return false;
        into.byTitle = ints(out);
        into.albums = groups(out);
        into.artists = groups(out);
        into.folders = groups(out);
        into.books = groups(out);
        return true;
    }

    /** Positions of the texts holding every word. */
    static int[] search(String query, byte[] texts, int count) {
        In in = new In().text(query).num(count);
        in.room(texts.length);
        in.b.put(texts);
        ByteBuffer out = call(1, in, 4 + count * 4);
        return out == null ? new int[0] : ints(out);
    }

    static final int SHUFFLE = 0, UNSHUFFLE = 1, PLAY_NEXT = 2, ADD = 3, REMOVE = 4, MOVE = 5;
    static final int NEW = 0x80000000;

    /** The queue after an edit: where each entry comes from (NEW + k for the k-th added one) and its rank. */
    static final class Edit {
        int current;
        int[] from, rank;
    }

    static Edit queue(int action, int a, int b, boolean shuffled, long seed, int current, int[] ranks) {
        In in = new In().num(action).num(a).num(b).num(shuffled ? 1 : 0).wide(seed).num(ranks.length).num(current);
        for (int r : ranks) in.num(r);
        ByteBuffer out = call(2, in, 8 + (ranks.length + Math.max(0, b)) * 8);
        if (out == null) return null;
        Edit e = new Edit();
        int n = out.getInt();
        e.current = out.getInt();
        e.from = new int[n];
        e.rank = new int[n];
        for (int i = 0; i < n; i++) {
            e.from[i] = out.getInt();
            e.rank[i] = out.getInt();
        }
        return e;
    }

    /** The position to play after this one, or -1 to stop. */
    static int step(int count, int current, int repeat, boolean forward, boolean ended) {
        In in = new In().num(count).num(current).num(repeat).num(forward ? 1 : 0).num(ended ? 1 : 0);
        ByteBuffer out = call(3, in, 4);
        return out == null ? -1 : out.getInt();
    }

    /** A place in a book: chapter, position in it, and the time behind and in all. */
    static final class Place {
        int chapter, position;
        long elapsed, total;
    }

    static Place seek(int[] lengths, int chapter, int position, int delta) {
        In in = new In().num(lengths.length).num(chapter).num(position).num(delta);
        for (int d : lengths) in.num(d);
        ByteBuffer out = call(4, in, 24);
        if (out == null) return null;
        Place p = new Place();
        p.chapter = out.getInt();
        p.position = out.getInt();
        p.elapsed = out.getLong();
        p.total = out.getLong();
        return p;
    }

    static String time(long ms) {
        ByteBuffer out = call(5, new In().num((int) Math.max(0, Math.min(ms, Integer.MAX_VALUE))), 16);
        return out == null ? "" : new String(out.array(), 0, out.limit(), StandardCharsets.UTF_8);
    }

    static byte[] exportList(In in) {
        ByteBuffer out = call(6, in, 64 + in.size() * 2);
        return out == null ? null : Arrays.copyOf(out.array(), out.limit());
    }

    /** Positions among {@code paths} of the entries of a playlist file; {@code missing[0]} counts the rest. */
    static int[] importList(byte[] file, String[] paths, int[] missing) {
        In in = new In().bytes(file).num(paths.length);
        for (String p : paths) in.text(p);
        // Each line of the file gives at most one position, and a line takes at least two bytes.
        ByteBuffer out = call(7, in, 8 + file.length * 4);
        if (out == null) return null;
        int[] found = ints(out);
        missing[0] = out.getInt();
        return found;
    }

    static int[] order(String[] names) {
        In in = new In().num(names.length);
        for (String n : names) in.text(n);
        ByteBuffer out = call(8, in, 4 + names.length * 4);
        if (out != null) return ints(out);
        int[] r = new int[names.length];
        for (int i = 0; i < r.length; i++) r[i] = i;
        return r;
    }
}
