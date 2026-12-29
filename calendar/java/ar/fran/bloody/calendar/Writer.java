package ar.fran.bloody.calendar;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Attendees;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Reminders;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Changes to events, including one, some or all occurrences of a repeating one. Call it off the main thread.
 * Any of these may throw what the provider throws.
 */
final class Writer {
    static final int ONE = 0, FOLLOWING = 1, ALL = 2;

    /** What the editor holds. All-day events keep their dates, with the end date included. */
    static final class Draft {
        long calendarId;
        String title = "", location = "", description = "", zone = ZoneId.systemDefault().getId();
        boolean allDay;
        LocalDateTime start, end;
        /** Null: does not repeat. */
        String rrule;
        final List<int[]> reminders = new ArrayList<>();

        ZoneId zoneId() {
            try {
                return ZoneId.of(zone);
            } catch (RuntimeException e) {
                return ZoneId.systemDefault();
            }
        }

        long begin() {
            if (allDay) return start.toLocalDate().toEpochDay() * Event.DAY_MS;
            return start.atZone(zoneId()).toInstant().toEpochMilli();
        }

        long end_() {
            if (allDay) return (Math.max(start.toLocalDate().toEpochDay(), end.toLocalDate().toEpochDay()) + 1) * Event.DAY_MS;
            return Math.max(begin(), end.atZone(zoneId()).toInstant().toEpochMilli());
        }
    }

    /** A series with occurrences changed or deleted one by one: copying it would lose those changes. */
    static final class CannotMove extends IllegalStateException {}

    private Writer() {}

    /**
     * Whether single occurrences can be changed. The provider ties an exception to its series through the sync id:
     * without one it loses the whole series. Local calendars have no server, so the app can give the event one.
     */
    static boolean canChangeOne(Context c, Store.Details d) {
        if (!Store.empty(d.syncId)) return true;
        Store.Calendar k = Store.calendar(c, d.calendarId);
        return k != null && k.local();
    }

    private static void ensureSyncId(Context c, Store.Details d) {
        if (!Store.empty(d.syncId)) return;
        Store.Calendar k = Store.calendar(c, d.calendarId);
        if (k == null || !k.local()) return;
        ContentValues v = new ContentValues();
        v.put(Events._SYNC_ID, "bloody-" + d.id + "-" + d.dtstart);
        c.getContentResolver().update(asAdapter(ContentUris.withAppendedId(Events.CONTENT_URI, d.id), k), v, null, null);
        d.syncId = v.getAsString(Events._SYNC_ID);
    }

    private static Uri asAdapter(Uri uri, Store.Calendar k) {
        return uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, k.account)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, k.accountType).build();
    }

    /**
     * Removes an event row. A synced one is only marked, for its server to hear about it; a local calendar has nobody
     * to clear those marks, so there the row goes for good.
     */
    private static void remove(Context c, long id, Store.Calendar k) {
        Uri uri = ContentUris.withAppendedId(Events.CONTENT_URI, id);
        c.getContentResolver().delete(k != null && k.local() ? asAdapter(uri, k) : uri, null, null);
    }

    private static ContentValues values(Draft e) {
        ContentValues v = new ContentValues();
        v.put(Events.TITLE, e.title);
        v.put(Events.EVENT_LOCATION, e.location);
        v.put(Events.DESCRIPTION, e.description);
        v.put(Events.ALL_DAY, e.allDay ? 1 : 0);
        v.put(Events.EVENT_TIMEZONE, e.allDay ? "UTC" : e.zone);
        return v;
    }

    /** A repeating event has a duration and a single one an end; the provider refuses both. */
    private static void putTimes(ContentValues v, long begin, long end, boolean allDay, String rrule) {
        v.put(Events.DTSTART, begin);
        if (rrule == null) {
            v.put(Events.DTEND, end);
            v.putNull(Events.DURATION);
            v.putNull(Events.RRULE);
        } else {
            v.putNull(Events.DTEND);
            v.put(Events.DURATION, duration(end - begin, allDay));
            v.put(Events.RRULE, rrule);
        }
    }

    private static String duration(long millis, boolean allDay) {
        return allDay ? "P" + Math.max(1, millis / Event.DAY_MS) + "D" : "P" + millis / 1000 + "S";
    }

    static long insert(Context c, Draft e) {
        ContentValues v = values(e);
        v.put(Events.CALENDAR_ID, e.calendarId);
        putTimes(v, e.begin(), e.end_(), e.allDay, e.rrule);
        if (e.rrule == null) {
            // Empty columns are for updates only.
            v.remove(Events.DURATION);
            v.remove(Events.RRULE);
        } else {
            v.remove(Events.DTEND);
        }
        Uri uri = c.getContentResolver().insert(Events.CONTENT_URI, v);
        if (uri == null) throw new IllegalStateException("insert refused");
        long id = ContentUris.parseId(uri);
        setReminders(c, id, e.reminders);
        return id;
    }

    static void setReminders(Context c, long eventId, List<int[]> reminders) {
        ContentResolver r = c.getContentResolver();
        r.delete(Reminders.CONTENT_URI, Reminders.EVENT_ID + "=?", Store.args(eventId));
        for (int[] m : reminders) {
            ContentValues v = new ContentValues();
            v.put(Reminders.EVENT_ID, eventId);
            v.put(Reminders.MINUTES, m[0]);
            v.put(Reminders.METHOD, m[1]);
            r.insert(Reminders.CONTENT_URI, v);
        }
    }

    /**
     * Saves {@code e} over the occurrence that starts at {@code begin} of the event {@code d}.
     * {@code ruleChanged} says the person picked the repetition again, so it is taken as it is.
     */
    static long update(Context c, Store.Details d, long begin, Draft e, int scope, boolean ruleChanged) {
        ContentResolver r = c.getContentResolver();
        boolean remindersChanged = !same(Store.reminders(c, d.id), e.reminders);
        if (!d.repeats()) {
            ContentValues v = values(e);
            putTimes(v, e.begin(), e.end_(), e.allDay, d.hasOriginal ? null : e.rrule);
            if (!d.hasOriginal) v.put(Events.CALENDAR_ID, e.calendarId);
            // Only the sync adapter may move a synced event; the others keep their calendar.
            if (e.calendarId == d.calendarId) v.remove(Events.CALENDAR_ID);
            else if (!d.hasOriginal) return move(c, d, e);
            r.update(ContentUris.withAppendedId(Events.CONTENT_URI, d.id), v, null, null);
            if (remindersChanged) setReminders(c, d.id, e.reminders);
            return d.id;
        }
        if (scope == ONE) {
            ensureSyncId(c, d);
            ContentValues v = values(e);
            v.put(Events.ORIGINAL_INSTANCE_TIME, begin);
            v.put(Events.DTSTART, e.begin());
            v.put(Events.DURATION, duration(e.end_() - e.begin(), e.allDay));
            Uri uri = r.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, d.id), v);
            if (uri == null) throw new IllegalStateException("exception refused");
            long id = ContentUris.parseId(uri);
            setReminders(c, id, e.reminders);
            return id;
        }
        if (scope == FOLLOWING && begin > d.dtstart) return split(c, d, begin, e, ruleChanged);
        // Every occurrence: the series moves by as much as this one did, keeping the new time of day.
        ZoneId zone = d.allDay ? ZoneOffset.UTC : zoneOf(d.zone);
        LocalDate first = Instant.ofEpochMilli(d.dtstart).atZone(zone).toLocalDate();
        // In the zone the event had: read in another one, a late event would seem to be on the next day.
        LocalDate occurrence = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate();
        long days = ChronoUnit.DAYS.between(occurrence, e.start.toLocalDate());
        LocalDateTime start = first.plusDays(days).atTime(e.start.toLocalTime());
        long dtstart = e.allDay ? start.toLocalDate().toEpochDay() * Event.DAY_MS
                : start.atZone(e.zoneId()).toInstant().toEpochMilli();
        String rule = e.rrule;
        if (!ruleChanged && days != 0) rule = rotated(rule, days);
        if (e.calendarId != d.calendarId) {
            // The copy has to start where the series does, not at the occurrence that was open.
            if (!Store.empty(d.rdate) || !exceptions(c, d.id, Long.MIN_VALUE).isEmpty()) throw new CannotMove();
            e.end = start.plus(Duration.between(e.start, e.end));
            e.start = start;
            e.rrule = rule;
            return move(c, d, e);
        }
        ContentValues v = values(e);
        putTimes(v, dtstart, dtstart + (e.end_() - e.begin()), e.allDay, rule);
        r.update(ContentUris.withAppendedId(Events.CONTENT_URI, d.id), v, null, null);
        if (remindersChanged) setReminders(c, d.id, e.reminders);
        // Changed and deleted occurrences follow the series, or they would come back as duplicates.
        long shift = dtstart - d.dtstart;
        if (shift != 0) {
            for (long[] x : exceptions(c, d.id, Long.MIN_VALUE)) {
                ContentValues moved = new ContentValues();
                moved.put(Events.ORIGINAL_INSTANCE_TIME, x[1] + shift);
                r.update(ContentUris.withAppendedId(Events.CONTENT_URI, x[0]), moved, null, null);
            }
        }
        return d.id;
    }

    private static boolean same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (a.get(i)[0] != b.get(i)[0] || a.get(i)[1] != b.get(i)[1]) return false;
        return true;
    }

    private static String rotated(String rrule, long days) {
        Rule rule = Rule.parse(rrule);
        if (rule == null || rule.weekdays == 0) return rrule;
        rule.rotate(days);
        return rule.text();
    }

    static ZoneId zoneOf(String id) {
        try {
            return ZoneId.of(id);
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    /** A new event in the other calendar and the old one deleted, guests included. */
    private static long move(Context c, Store.Details d, Draft e) {
        long id = insert(c, e);
        copyGuests(c, d.id, id);
        delete(c, d, d.dtstart, ALL);
        return id;
    }

    private static void copyGuests(Context c, long from, long to) {
        for (Store.Guest g : Store.guests(c, from)) {
            ContentValues v = new ContentValues();
            v.put(Attendees.EVENT_ID, to);
            v.put(Attendees.ATTENDEE_NAME, g.name);
            v.put(Attendees.ATTENDEE_EMAIL, g.email);
            v.put(Attendees.ATTENDEE_STATUS, g.status);
            v.put(Attendees.ATTENDEE_RELATIONSHIP, g.relationship);
            v.put(Attendees.ATTENDEE_TYPE, Attendees.TYPE_REQUIRED);
            c.getContentResolver().insert(Attendees.CONTENT_URI, v);
        }
    }

    /** Exception events of a series from {@code since} on: {@code {id, original time, status}}. */
    private static List<long[]> exceptions(Context c, long eventId, long since) {
        List<long[]> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(Events.CONTENT_URI,
                new String[] {Events._ID, Events.ORIGINAL_INSTANCE_TIME, Events.STATUS},
                Events.ORIGINAL_ID + "=? AND " + Events.DELETED + "=0", Store.args(eventId), null)) {
            while (q != null && q.moveToNext()) {
                if (q.getLong(1) >= since) out.add(new long[] {q.getLong(0), q.getLong(1), q.getInt(2)});
            }
        }
        return out;
    }

    /** Ends the series just before {@code begin}; returns the rule for what was left after it, or "". */
    private static String truncate(Context c, Store.Details d, long begin) {
        ZoneId zone = d.allDay ? ZoneOffset.UTC : zoneOf(d.zone);
        LocalDate day = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate();
        String until = d.allDay ? day.minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE)
                : utc(begin - 1000);
        long first = Instant.ofEpochMilli(d.dtstart).atZone(zone).toLocalDate().toEpochDay();
        String before = Core.call(Core.COUNT_BEFORE, d.rrule + "\t" + first + "\t" + day.toEpochDay());
        if (before == null) before = Long.toString(occurrences(c, d, begin));
        String split = Core.call(Core.SPLIT_RULE, d.rrule + "\t" + until + "\t" + before);
        if (split == null) throw new IllegalStateException("unreadable rule");
        String[] parts = split.split("\t", -1);
        ContentValues v = new ContentValues();
        putTimes(v, d.dtstart, d.dtstart + d.length(), d.allDay, parts[0]);
        v.put(Events.ALL_DAY, d.allDay ? 1 : 0);
        v.put(Events.EVENT_TIMEZONE, d.zone);
        c.getContentResolver().update(ContentUris.withAppendedId(Events.CONTENT_URI, d.id), v, null, null);
        return parts[1];
    }

    static String utc(long millis) {
        return DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.US)
                .format(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC));
    }

    /** For rules the core does not count: what the provider expands, plus the occurrences changed by hand. */
    private static long occurrences(Context c, Store.Details d, long begin) {
        long n = 0;
        Uri.Builder uri = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(uri, d.dtstart);
        ContentUris.appendId(uri, begin - 1);
        try (Cursor q = c.getContentResolver().query(uri.build(), new String[] {CalendarContract.Instances.BEGIN},
                CalendarContract.Instances.EVENT_ID + "=?", Store.args(d.id), null)) {
            while (q != null && q.moveToNext()) if (q.getLong(0) < begin) n++;
        }
        for (long[] x : exceptions(c, d.id, Long.MIN_VALUE)) if (x[1] < begin) n++;
        return n;
    }

    private static long split(Context c, Store.Details d, long begin, Draft e, boolean ruleChanged) {
        if (d.rrule == null) throw new IllegalStateException("no rule to split");
        List<long[]> later = exceptions(c, d.id, begin);
        if (!later.isEmpty()) ensureSyncId(c, d);
        String rest = truncate(c, d, begin);
        ZoneId zone = d.allDay ? ZoneOffset.UTC : zoneOf(d.zone);
        long days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(begin).atZone(zone).toLocalDate(), e.start.toLocalDate());
        if (!ruleChanged) e.rrule = rest.isEmpty() ? null : days == 0 ? rest : rotated(rest, days);
        long id;
        try {
            id = insert(c, e);
        } catch (RuntimeException x) {
            // Without its second half the series must not stay cut.
            ContentValues v = new ContentValues();
            putTimes(v, d.dtstart, d.dtstart + d.length(), d.allDay, d.rrule);
            v.put(Events.ALL_DAY, d.allDay ? 1 : 0);
            v.put(Events.EVENT_TIMEZONE, d.zone);
            c.getContentResolver().update(ContentUris.withAppendedId(Events.CONTENT_URI, d.id), v, null, null);
            throw x;
        }
        copyGuests(c, d.id, id);
        if (!later.isEmpty() && e.rrule != null) {
            // Occurrences changed by hand stay as they are, so the new series must not repeat them.
            Store.Details next = Store.details(c, id);
            ensureSyncId(c, next);
            if (!Store.empty(next.syncId)) {
                long shift = e.begin() - begin;
                for (long[] x : later) {
                    ContentValues v = new ContentValues();
                    v.put(Events.ORIGINAL_INSTANCE_TIME, x[1] + shift);
                    v.put(Events.STATUS, Events.STATUS_CANCELED);
                    c.getContentResolver().insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, id), v);
                }
            }
        }
        return id;
    }

    static void delete(Context c, Store.Details d, long begin, int scope) {
        ContentResolver r = c.getContentResolver();
        Uri event = ContentUris.withAppendedId(Events.CONTENT_URI, d.id);
        if (d.hasOriginal) {
            // Deleting the row would bring the original occurrence back.
            ContentValues v = new ContentValues();
            v.put(Events.STATUS, Events.STATUS_CANCELED);
            r.update(event, v, null, null);
        } else if (d.repeats() && scope == ONE) {
            ensureSyncId(c, d);
            ContentValues v = new ContentValues();
            v.put(Events.ORIGINAL_INSTANCE_TIME, begin);
            v.put(Events.STATUS, Events.STATUS_CANCELED);
            if (r.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, d.id), v) == null) {
                throw new IllegalStateException("exception refused");
            }
        } else if (d.repeats() && scope == FOLLOWING && begin > d.dtstart && d.rrule != null) {
            List<long[]> later = exceptions(c, d.id, begin);
            truncate(c, d, begin);
            Store.Calendar k = Store.calendar(c, d.calendarId);
            for (long[] x : later) remove(c, x[0], k);
        } else {
            Store.Calendar k = Store.calendar(c, d.calendarId);
            for (long[] x : exceptions(c, d.id, Long.MIN_VALUE)) remove(c, x[0], k);
            remove(c, d.id, k);
        }
    }

    /** Answers an invitation: the whole event, or one occurrence of a repeating one. */
    static void answer(Context c, Store.Details d, long begin, long guestId, int status, boolean onlyThis) {
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        if (onlyThis && d.repeats()) {
            ensureSyncId(c, d);
            v.put(Events.ORIGINAL_INSTANCE_TIME, begin);
            v.put(Events.SELF_ATTENDEE_STATUS, status);
            if (r.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, d.id), v) == null) {
                throw new IllegalStateException("exception refused");
            }
        } else {
            v.put(Attendees.ATTENDEE_STATUS, status);
            r.update(ContentUris.withAppendedId(Attendees.CONTENT_URI, guestId), v, null, null);
        }
    }
}
