package ar.fran.bloody.notes;

/** One row of the database. */
final class Note {
    static final int TEXT = 0, LIST = 1;
    /** Longer texts would not fit the window SQLite reads rows through. */
    static final int MAX_CHARS = 400_000;

    long id;
    int kind = TEXT;
    String body = "";
    int color;
    boolean pinned, archived;
    /** When it went to the trash; 0 while it is not there. */
    long trashed;
    long created, updated;
    /** `year month day hour minute` in local time, empty without a reminder. */
    String remind = "";
    int repeat;
    /** When the next alarm is due, 0 for none. */
    long nextAt;

    /** True when there is nothing a person would miss. */
    static boolean blank(String body, int kind) {
        if (kind != LIST) return body.trim().isEmpty();
        String s = Core.run(Core.SUMMARY, body);
        return s != null ? s.trim().isEmpty() : body.trim().isEmpty();
    }
}
