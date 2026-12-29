package ar.fran.bloody.notes;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/** The operations of the Blood core, as strings. The numbers are documented at the top of notes.blood. */
final class Core {
    static final int SUMMARY = 0, SEARCH = 1, PARSE_LIST = 2, RENDER_LIST = 3, LIST_TO_TEXT = 4, TEXT_TO_LIST = 5,
            NEXT_TIME = 6, FILE_NAME = 7, EXPORT = 8, IMPORT = 9;
    private static final int TOO_SMALL = -5;

    private Core() {}

    /** Null when the core has nothing to answer or fails: callers keep what they had. */
    static String run(int op, String input) {
        byte[] in = input.getBytes(StandardCharsets.UTF_8);
        // Turning short lines into checklist items is what grows the most.
        for (long size = in.length * 2L + 1024; size <= in.length * 16L + 1024; size *= 4) {
            byte[] out = new byte[(int) Math.min(size, 16 << 20)];
            int n = NativeCore.call(op, in, out);
            if (n >= 0) return new String(out, 0, n, StandardCharsets.UTF_8);
            if (n != TOO_SMALL) break;
        }
        return null;
    }
}
