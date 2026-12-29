package ar.fran.bloody.calendar;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/** The operations of the Blood core; see the top of core/calendar.blood. */
final class Core {
    static final int MONTH_GRID = 0, COLUMNS = 1, ROWS = 2, BY_DAY = 3, READ_RULE = 4, WRITE_RULE = 5,
            SPLIT_RULE = 6, COUNT_BEFORE = 7, VIDEO_LINK = 8, SEARCH = 9;

    private Core() {}

    /** Null when the core refuses the input. */
    static String call(int op, String input) {
        byte[] in = input.getBytes(StandardCharsets.UTF_8);
        // Room for the answer the first time: a second try runs the whole operation again.
        for (int capacity = Math.max(4096, Math.min(1 << 20, in.length)); capacity <= 1 << 20; capacity *= 8) {
            byte[] out = new byte[capacity];
            int n = NativeCore.call(op, in, out);
            if (n >= 0) return new String(out, 0, n, StandardCharsets.UTF_8);
            if (n != -5) return null;
        }
        return null;
    }

    /** Lists such as {@code 1,2;3,4} as numbers. */
    static int[][] table(String s) {
        if (s == null || s.isEmpty()) return new int[0][];
        String[] rows = s.split(";");
        int[][] out = new int[rows.length][];
        for (int i = 0; i < rows.length; i++) {
            String[] cells = rows[i].split(",");
            out[i] = new int[cells.length];
            for (int j = 0; j < cells.length; j++) out[i][j] = Integer.parseInt(cells[j]);
        }
        return out;
    }
}
