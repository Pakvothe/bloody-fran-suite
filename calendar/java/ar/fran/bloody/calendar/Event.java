package ar.fran.bloody.calendar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** One occurrence of an event, with its place in local days. */
final class Event {
    static final long DAY_MS = 86_400_000L;

    final long id, calendarId, begin, end;
    final boolean allDay;
    final String title, location;
    final int color, selfStatus;
    final int startDay, endDay, startMinute, endMinute;

    Event(long id, long calendarId, long begin, long end, boolean allDay, String title, String location, int color,
          int selfStatus, ZoneId zone) {
        this.id = id;
        this.calendarId = calendarId;
        this.begin = begin;
        this.end = Math.max(begin, end);
        this.allDay = allDay;
        this.title = title == null ? "" : title;
        this.location = location == null ? "" : location;
        this.color = color | 0xFF000000;
        this.selfStatus = selfStatus;
        // The last millisecond: an event ending at midnight does not reach the next day.
        long last = this.end > begin ? this.end - 1 : begin;
        if (allDay) {
            // All-day events are dates, stored as UTC midnight: no time zone applies to them.
            startDay = (int) Math.floorDiv(begin, DAY_MS);
            endDay = (int) Math.floorDiv(last, DAY_MS);
            startMinute = 0;
            endMinute = 24 * 60;
        } else {
            ZonedDateTime from = Instant.ofEpochMilli(begin).atZone(zone);
            ZonedDateTime to = Instant.ofEpochMilli(this.end).atZone(zone);
            startDay = (int) from.toLocalDate().toEpochDay();
            endDay = (int) Instant.ofEpochMilli(last).atZone(zone).toLocalDate().toEpochDay();
            startMinute = from.getHour() * 60 + from.getMinute();
            endMinute = to.getHour() * 60 + to.getMinute() + (int) (to.toLocalDate().toEpochDay() - endDay) * 24 * 60;
        }
    }

    boolean on(long day) {
        return day >= startDay && day <= endDay;
    }

    /** When it stops mattering today, as an instant: all-day events last until local midnight. */
    long localEnd(ZoneId zone) {
        return allDay ? LocalDate.ofEpochDay(endDay + 1).atStartOfDay(zone).toInstant().toEpochMilli() : end;
    }
}
