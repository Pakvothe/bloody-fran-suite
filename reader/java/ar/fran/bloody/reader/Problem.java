package ar.fran.bloody.reader;

import java.io.IOException;

/** A book that cannot be shown, and the sentence that says why. */
final class Problem extends IOException {
    final int message;

    Problem(int message) {
        super("book " + message);
        this.message = message;
    }

    /** The sentence for any failure while reading a book. */
    static int of(Throwable t) {
        if (t instanceof Problem) return ((Problem) t).message;
        if (t instanceof Zip.Damaged) {
            int why = ((Zip.Damaged) t).why;
            return why == Zip.Damaged.INCOMPLETE ? R.string.error_incomplete : why == Zip.Damaged.TOO_BIG
                    ? R.string.error_too_big : R.string.error_damaged;
        }
        if (t instanceof OutOfMemoryError) return R.string.error_too_big;
        if (t instanceof java.io.FileNotFoundException || t instanceof SecurityException) return R.string.error_gone;
        return R.string.error_damaged;
    }
}
