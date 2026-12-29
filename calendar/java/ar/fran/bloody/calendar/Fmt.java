package ar.fran.bloody.calendar;

import android.content.Context;
import android.text.format.DateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Dates and times in the phone's language and 12 or 24 hour clock. */
final class Fmt {
    private Fmt() {}

    /** Building a formatter costs far more than using it, and lists ask for one on every row. */
    private static final java.util.HashMap<String, DateTimeFormatter> FORMATS = new java.util.HashMap<>();
    private static Locale cached;

    private static String format(String skeleton, java.time.temporal.TemporalAccessor t) {
        DateTimeFormatter f;
        synchronized (FORMATS) {
            Locale locale = Locale.getDefault();
            if (!locale.equals(cached)) {
                FORMATS.clear();
                cached = locale;
            }
            f = FORMATS.get(skeleton);
            if (f == null) {
                f = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale);
                FORMATS.put(skeleton, f);
            }
        }
        return f.format(t);
    }

    static String capital(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.getDefault()) + s.substring(1);
    }

    static String date(long day) {
        return capital(format(day / 366 + 1970 == LocalDate.now().getYear() ? "EEEEdMMMM" : "EEEEdMMMMy",
                LocalDate.ofEpochDay(day)));
    }

    /** The weekday, for headings that show the day number apart; the month only when it is not this one. */
    static String weekdayMonth(long day) {
        LocalDate d = LocalDate.ofEpochDay(day), now = LocalDate.now();
        String name = format("EEEE", d);
        if (d.getYear() == now.getYear() && d.getMonth() == now.getMonth()) return name;
        return name + " · " + format(d.getYear() == now.getYear() ? "LLLL" : "LLLLy", d);
    }

    /** Pixels for a size in the calendar grids, where large system fonts are followed up to 130%. */
    static float gridSp(Context c, float sp) {
        return sp * Math.min(1.3f, c.getResources().getConfiguration().fontScale) * c.getResources().getDisplayMetrics().density;
    }

    static String shortDate(long day) {
        return capital(format("EEEdMMMy", LocalDate.ofEpochDay(day)));
    }

    static String dayMonth(long day) {
        return capital(format("dMMM", LocalDate.ofEpochDay(day)));
    }

    static String month(LocalDate d) {
        return capital(format("MMMMy", d));
    }

    static String weekday(long day) {
        return format("ccc", LocalDate.ofEpochDay(day));
    }

    static String time(Context c, int minuteOfDay) {
        int m = Math.floorMod(minuteOfDay, 24 * 60);
        return format(DateFormat.is24HourFormat(c) ? "Hm" : "hm", java.time.LocalTime.of(m / 60, m % 60));
    }

    /** The label of an hour in the grid, short enough for its margin. */
    static String hour(Context c, int hour) {
        return format(DateFormat.is24HourFormat(c) ? "Hm" : "h", java.time.LocalTime.of(hour, 0));
    }

    static String time(Context c, LocalDateTime t) {
        return time(c, t.getHour() * 60 + t.getMinute());
    }

    /** What an occurrence shows next to its title on one day of a list. */
    static String span(Context c, Event e, long day) {
        if (e.allDay || (day > e.startDay && day < e.endDay)) return c.getString(R.string.all_day);
        if (e.startDay == e.endDay) {
            return e.begin == e.end ? time(c, e.startMinute) : time(c, e.startMinute) + " – " + time(c, e.endMinute);
        }
        return day == e.startDay ? c.getString(R.string.from_time, time(c, e.startMinute))
                : c.getString(R.string.until_time, time(c, e.endMinute));
    }

    /** The full "when" of an occurrence, as the detail screen shows it. */
    static String when(Context c, long begin, long end, boolean allDay) {
        Event e = new Event(0, 0, begin, end, allDay, "", "", 0, 0, ZoneId.systemDefault());
        if (allDay) {
            return e.startDay == e.endDay ? date(e.startDay) : shortDate(e.startDay) + " – " + shortDate(e.endDay);
        }
        LocalDateTime from = LocalDateTime.ofInstant(Instant.ofEpochMilli(begin), ZoneId.systemDefault());
        LocalDateTime to = LocalDateTime.ofInstant(Instant.ofEpochMilli(e.end), ZoneId.systemDefault());
        if (from.toLocalDate().equals(to.toLocalDate())) {
            return date(e.startDay) + "\n" + time(c, from) + (e.end == begin ? "" : " – " + time(c, to));
        }
        return shortDate(e.startDay) + ", " + time(c, from) + " –\n" + shortDate(to.toLocalDate().toEpochDay()) + ", "
                + time(c, to);
    }

    static long today() {
        return LocalDate.now().toEpochDay();
    }

    /** The day a moment falls on, for all-day values (UTC) or local ones. */
    static long dayOf(long millis, boolean allDay) {
        return Instant.ofEpochMilli(millis).atZone(allDay ? ZoneOffset.UTC : ZoneId.systemDefault()).toLocalDate().toEpochDay();
    }
}
