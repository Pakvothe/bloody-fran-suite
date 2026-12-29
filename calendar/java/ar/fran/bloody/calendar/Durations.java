package ar.fran.bloody.calendar;

/** The durations of repeating events, such as {@code P3600S}, {@code P1D} or {@code PT1H30M}. */
final class Durations {
    private Durations() {}

    static long millis(String text, long missing) {
        if (text == null || text.isEmpty()) return missing;
        long total = 0, number = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                number = Math.min(number * 10 + (c - '0'), 1_000_000_000L);
                continue;
            }
            long unit = c == 'W' ? 604800 : c == 'D' ? 86400 : c == 'H' ? 3600 : c == 'M' ? 60 : c == 'S' ? 1 : 0;
            total += number * unit;
            number = 0;
        }
        return text.startsWith("-") ? missing : total * 1000;
    }
}
