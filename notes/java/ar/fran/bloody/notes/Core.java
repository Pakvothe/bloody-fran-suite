package ar.fran.bloody.notes;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/** The operations of the Blood core, as strings. The numbers are documented at the top of notes.blood. */
final class Core {
    static final int SUMMARY = 0, SEARCH = 1, PARSE_LIST = 2, RENDER_LIST = 3, LIST_TO_TEXT = 4, TEXT_TO_LIST = 5,
            NEXT_TIME = 6, FILE_NAME = 7, EXPORT = 8, IMPORT = 9;
    private static final int TOO_SMALL = -5;

    private Core() {}

    /** Enough for a title and preview, a search snippet, a date or a file name. */
    private static final int SMALL = 4096;
    /** More than the first lines of any note. */
    private static final int HEAD = 4000;

    /** The title and preview lines of a text, reading no more of it than they need. */
    static String summary(String body) {
        if (body.length() > HEAD) {
            int end = Character.isHighSurrogate(body.charAt(HEAD - 1)) ? HEAD - 1 : HEAD;
            String s = run(SUMMARY, body.substring(0, end));
            // A very long run of blank lines: look further.
            if (s == null || !s.trim().isEmpty()) return s;
        }
        return run(SUMMARY, body);
    }

    /** Null when the core has nothing to answer or fails: callers keep what they had. */
    static String run(int op, String input) {
        byte[] in = input.getBytes(StandardCharsets.UTF_8);
        // Turning short lines into checklist items is what grows the most.
        boolean small = op == SUMMARY || op == SEARCH || op == NEXT_TIME || op == FILE_NAME;
        for (long size = small ? SMALL : in.length * 2L + 1024; size <= in.length * 16L + SMALL; size *= 4) {
            byte[] out = new byte[(int) Math.min(size, 16 << 20)];
            int n = NativeCore.call(op, in, out);
            if (n >= 0) return new String(out, 0, n, StandardCharsets.UTF_8);
            if (n != TOO_SMALL) break;
        }
        return null;
    }
}
