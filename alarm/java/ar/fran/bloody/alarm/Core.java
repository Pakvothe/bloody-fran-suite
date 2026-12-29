package ar.fran.bloody.alarm;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/** Text in, text out to the Blood core; the ops are listed at the top of alarm.blood. */
final class Core {
    static final int LOAD = 1, NEXT = 2, UNTIL = 3, LEFT = 4, RUN = 5, SHOW = 6, LAPS = 7, SEARCH = 8;

    private Core() {}

    /** Null when the core refused the input. */
    static String run(int op, String in) {
        byte[] bytes = in.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[bytes.length * 2 + 256];
        int n = NativeCore.call(op, bytes, out);
        return n < 0 ? null : new String(out, 0, n, StandardCharsets.UTF_8);
    }

    static long[] numbers(int op, String in) {
        String r = run(op, in);
        if (r == null) return null;
        String[] parts = r.split(" ");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = Long.parseLong(parts[i]);
        return out;
    }

    /** A countdown (rounded up) as {@code 1:05:00}. */
    static String countdown(long ms) {
        return run(SHOW, "0 " + Math.max(0, ms));
    }

    /** Stopwatch time as {@code 05:00.42}. */
    static String stopwatch(long ms) {
        return run(SHOW, "1 " + Math.max(0, ms));
    }
}
