package ar.fran.bloody.recorder;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/** The operations of the Blood core. The numbers are documented at the top of recorder.blood. */
final class Core {
    private static final int NAME = 0, TIMES = 1, GROUPS = 2, SEARCH = 3, LEVEL = 4, ADTS = 5, ROOM = 6;

    private Core() {}

    private static String run(int op, byte[] in, int capacity) {
        byte[] out = new byte[capacity];
        int n = NativeCore.call(op, in, out);
        return n < 0 ? null : new String(out, 0, n, StandardCharsets.UTF_8);
    }

    private static String run(int op, String in, int capacity) {
        return run(op, in.getBytes(StandardCharsets.UTF_8), capacity);
    }

    /** A safe name none of {@code taken} has; {@code fallback} when nothing of {@code wanted} can be kept. */
    static String name(String wanted, java.util.List<String> taken, String fallback) {
        StringBuilder in = new StringBuilder(oneLine(wanted));
        for (String t : taken) in.append('\n').append(oneLine(t));
        String s = run(NAME, in.toString(), 1024);
        return s != null ? s : fallback;
    }

    private static String oneLine(String s) {
        return s.replace('\n', ' ');
    }

    /** {@code m:ss} or {@code h:mm:ss} for each, in one call. */
    static String[] times(long[] ms) {
        StringBuilder in = new StringBuilder();
        for (long m : ms) in.append(m).append(' ');
        String s = run(TIMES, in.toString(), ms.length * 16 + 16);
        return lines(s, ms.length);
    }

    static String time(long ms) {
        return times(new long[]{ms})[0];
    }

    /** For each day: {@code 0} today, {@code 1} yesterday, {@code 2} this week, or {@code year month}. */
    static String[] groups(long today, int weekStart, long[] days) {
        StringBuilder in = new StringBuilder().append(today).append(' ').append(weekStart);
        for (long d : days) in.append('\n').append(d);
        return lines(run(GROUPS, in.toString(), days.length * 16 + 16), days.length);
    }

    private static String[] lines(String s, int count) {
        String[] all = s == null ? new String[0] : s.split("\n");
        if (all.length == count) return all;
        String[] empty = new String[count];
        java.util.Arrays.fill(empty, "");
        return empty;
    }

    /** Which names hold every word of the query. */
    static java.util.BitSet search(String query, java.util.List<String> names) {
        StringBuilder in = new StringBuilder(oneLine(query));
        for (String n : names) in.append('\n').append(oneLine(n));
        String s = run(SEARCH, in.toString(), names.size() * 12 + 16);
        java.util.BitSet found = new java.util.BitSet(names.size());
        if (s != null) for (String line : s.split("\n")) if (!line.isEmpty()) found.set(Integer.parseInt(line));
        return found;
    }

    static int level(int amplitude) {
        String s = run(LEVEL, Integer.toString(amplitude), 16);
        return s == null ? 0 : Integer.parseInt(s);
    }

    /** {@code consumed blocks rate channels bad} for a piece of an AAC file, or null. */
    static long[] frames(byte[] piece) {
        String s = run(ADTS, piece, 128);
        if (s == null) return null;
        String[] f = s.split(" ");
        long[] n = new long[f.length];
        for (int i = 0; i < f.length; i++) n[i] = Long.parseLong(f[i]);
        return n;
    }

    /** Seconds that can still be recorded. */
    static long room(long free, long used, int bytesPerSecond) {
        String s = run(ROOM, free + " " + used + " " + bytesPerSecond, 32);
        return s == null ? 0 : Long.parseLong(s);
    }
}
