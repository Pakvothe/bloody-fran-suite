package ar.fran.bloody.calendar;

/** A repetition rule as the editor shows it; the core reads and writes the text. */
final class Rule {
    static final int DAILY = 0, WEEKLY = 1, MONTHLY = 2, YEARLY = 3;

    int freq = WEEKLY, interval = 1, weekdays, count, weekStart;
    /** As written in the rule: a date, or a UTC date and time. */
    String until = "";

    /** Null when the text is outside the subset the editor handles. */
    static Rule parse(String text) {
        String s = text == null ? null : Core.call(Core.READ_RULE, text);
        if (s == null) return null;
        String[] v = s.split(",", -1);
        Rule r = new Rule();
        r.freq = Integer.parseInt(v[0]);
        r.interval = Integer.parseInt(v[1]);
        r.weekdays = Integer.parseInt(v[2]);
        r.count = Integer.parseInt(v[3]);
        r.until = v[4];
        r.weekStart = Integer.parseInt(v[5]);
        return r;
    }

    String text() {
        return Core.call(Core.WRITE_RULE, freq + "," + interval + "," + weekdays + "," + count + "," + until + "," + weekStart);
    }

    /** The same weekly days after the event moved by {@code days}. */
    void rotate(long days) {
        int by = (int) Math.floorMod(days, 7L);
        weekdays = ((weekdays << by) | (weekdays >> (7 - by))) & 127;
    }
}
