package ar.fran.bloody.calendar;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Attendees;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import android.provider.CalendarContract.Reminders;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Everything that reads the phone's calendar provider. Call it off the main thread. */
final class Store {
    static final class Calendar {
        long id;
        String name, account, accountType, owner;
        int color, access;
        /** Downloaded to the phone; the one of the account itself. */
        boolean synced, primary;
        /** Visible and downloaded. */
        boolean shown;

        boolean writable() { return access >= Calendars.CAL_ACCESS_CONTRIBUTOR; }
        boolean local() { return CalendarContract.ACCOUNT_TYPE_LOCAL.equals(accountType); }
    }

    private Store() {}

    static boolean canRead(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canWrite(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("calendar", Context.MODE_PRIVATE);
    }

    /** 1 Monday to 7 Sunday: the one chosen in settings, or the one of the language. */
    static int firstDayOfWeek(Context c) {
        int chosen = prefs(c).getInt("first_day", 0);
        if (chosen != 0) return chosen;
        // The phone's own calendar rules, which include the choice made in its regional settings. 1 is Sunday there.
        int first = android.icu.util.Calendar.getInstance().getFirstDayOfWeek();
        // Old Android versions say Sunday for Argentina, where the week starts on Monday. A day chosen in the phone's
        // regional preferences (the "fw" extension of the locale) still wins.
        Locale locale = Locale.getDefault();
        if (first == 1 && "AR".equals(locale.getCountry()) && locale.getUnicodeLocaleType("fw") == null) return 1;
        return first == 1 ? 7 : first - 1;
    }

    /**
     * Shows or hides a calendar, in the provider, where the system's sync and other apps see it. A calendar that was
     * never downloaded stays empty until it is also told to sync.
     */
    static void setShown(Context c, Calendar k, boolean shown) {
        ContentValues v = new ContentValues();
        v.put(Calendars.VISIBLE, shown ? 1 : 0);
        boolean download = shown && !k.synced;
        if (download) v.put(Calendars.SYNC_EVENTS, 1);
        c.getContentResolver().update(ContentUris.withAppendedId(Calendars.CONTENT_URI, k.id), v, null, null);
        k.shown = shown;
        if (download) {
            k.synced = true;
            if (!k.local()) Accounts.sync(new android.accounts.Account(k.account, k.accountType));
        }
    }

    static List<Calendar> calendars(Context c) {
        List<Calendar> out = new ArrayList<>();
        if (!canRead(c)) return out;
        try (Cursor q = c.getContentResolver().query(Calendars.CONTENT_URI, new String[] {Calendars._ID,
                Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.OWNER_ACCOUNT,
                Calendars.CALENDAR_COLOR, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE,
                Calendars.SYNC_EVENTS, Calendars.IS_PRIMARY},
                null, null, Calendars.ACCOUNT_NAME + "," + Calendars.CALENDAR_DISPLAY_NAME)) {
            while (q != null && q.moveToNext()) {
                Calendar k = new Calendar();
                k.id = q.getLong(0);
                k.name = string(q, 1);
                k.account = string(q, 2);
                k.accountType = string(q, 3);
                k.owner = string(q, 4);
                k.color = q.getInt(5) | 0xFF000000;
                k.access = q.getInt(6);
                k.synced = q.getInt(8) != 0;
                k.shown = q.getInt(7) != 0 && k.synced;
                k.primary = q.isNull(9) ? k.owner.equalsIgnoreCase(k.account) : q.getInt(9) != 0;
                out.add(k);
            }
        }
        return out;
    }

    static Calendar calendar(Context c, long id) {
        for (Calendar k : calendars(c)) if (k.id == id) return k;
        return null;
    }

    /** Occurrences in the shown calendars that touch the local days {@code from} to {@code to}, by start time. */
    static List<Event> events(Context c, long from, long to) {
        List<Event> out = new ArrayList<>();
        StringBuilder ids = new StringBuilder();
        for (Calendar k : calendars(c)) {
            if (k.shown) ids.append(ids.length() == 0 ? "" : ",").append(k.id);
        }
        if (ids.length() == 0) return out;
        ZoneId zone = ZoneId.systemDefault();
        // A day of margin on each side: all-day events are in UTC, not in local time.
        Uri.Builder uri = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(uri, startOf(from - 1, zone));
        ContentUris.appendId(uri, startOf(to + 2, zone));
        try (Cursor q = c.getContentResolver().query(uri.build(), new String[] {Instances.EVENT_ID, Instances.BEGIN,
                Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.DISPLAY_COLOR, Instances.CALENDAR_ID,
                Instances.EVENT_LOCATION, Instances.SELF_ATTENDEE_STATUS},
                Instances.CALENDAR_ID + " IN (" + ids + ") AND (" + Instances.STATUS + " IS NULL OR "
                        + Instances.STATUS + "!=" + Events.STATUS_CANCELED + ")",
                null, Instances.BEGIN + "," + Instances.END + " DESC," + Instances.TITLE)) {
            while (q != null && q.moveToNext()) {
                Event e = new Event(q.getLong(0), q.getLong(6), q.getLong(1), q.getLong(2), q.getInt(4) != 0,
                        q.getString(3), q.getString(7), q.getInt(5), q.getInt(8), zone);
                if (e.endDay >= from && e.startDay <= to) out.add(e);
            }
        }
        return out;
    }

    static long startOf(long day, ZoneId zone) {
        return LocalDate.ofEpochDay(day).atStartOfDay(zone).toInstant().toEpochMilli();
    }

    /** One event row, enough to show it, edit it and delete it. */
    static final class Details {
        long id, calendarId, dtstart, dtend, originalId, originalTime;
        boolean allDay, hasOriginal;
        String title, location, description, rrule, rdate, duration, zone, syncId, organizer;
        int color, selfStatus, status;

        boolean repeats() { return !empty(rrule) || !empty(rdate); }

        /** Length in milliseconds. */
        long length() {
            if (!repeats() && dtend > 0) return dtend - dtstart;
            return Durations.millis(duration, allDay ? Event.DAY_MS : 3_600_000L);
        }
    }

    static Details details(Context c, long id) {
        ContentResolver r = c.getContentResolver();
        try (Cursor q = r.query(ContentUris.withAppendedId(Events.CONTENT_URI, id), new String[] {Events.CALENDAR_ID,
                Events.DTSTART, Events.DTEND, Events.ORIGINAL_ID, Events.ORIGINAL_INSTANCE_TIME, Events.ALL_DAY,
                Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.RRULE, Events.RDATE, Events.DURATION,
                Events.EVENT_TIMEZONE, Events._SYNC_ID, Events.ORGANIZER, Events.DISPLAY_COLOR,
                Events.SELF_ATTENDEE_STATUS, Events.STATUS, Events.DELETED}, null, null, null)) {
            if (q == null || !q.moveToFirst() || q.getInt(18) != 0) return null;
            Details d = new Details();
            d.id = id;
            d.calendarId = q.getLong(0);
            d.dtstart = q.getLong(1);
            d.dtend = q.getLong(2);
            d.hasOriginal = !q.isNull(3);
            d.originalId = q.getLong(3);
            d.originalTime = q.getLong(4);
            d.allDay = q.getInt(5) != 0;
            d.title = string(q, 6);
            d.location = string(q, 7);
            d.description = string(q, 8);
            d.rrule = q.getString(9);
            d.rdate = q.getString(10);
            d.duration = q.getString(11);
            d.zone = q.getString(12);
            d.syncId = q.getString(13);
            d.organizer = string(q, 14);
            d.color = q.getInt(15) | 0xFF000000;
            d.selfStatus = q.getInt(16);
            d.status = q.getInt(17);
            return d;
        }
    }

    static final class Guest {
        long id;
        String name, email;
        int status, relationship;
    }

    static List<Guest> guests(Context c, long eventId) {
        List<Guest> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(Attendees.CONTENT_URI, new String[] {Attendees._ID,
                Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_STATUS,
                Attendees.ATTENDEE_RELATIONSHIP}, Attendees.EVENT_ID + "=?", args(eventId), Attendees.ATTENDEE_NAME)) {
            while (q != null && q.moveToNext()) {
                Guest g = new Guest();
                g.id = q.getLong(0);
                g.name = string(q, 1);
                g.email = string(q, 2);
                g.status = q.getInt(3);
                g.relationship = q.getInt(4);
                out.add(g);
            }
        }
        return out;
    }

    /** {@code {minutes, method}} of each reminder. */
    static List<int[]> reminders(Context c, long eventId) {
        List<int[]> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(Reminders.CONTENT_URI,
                new String[] {Reminders.MINUTES, Reminders.METHOD}, Reminders.EVENT_ID + "=?", args(eventId),
                Reminders.MINUTES)) {
            while (q != null && q.moveToNext()) out.add(new int[] {q.getInt(0), q.getInt(1)});
        }
        return out;
    }

    /** The values of the extended properties, where some servers put the meeting link. */
    static String extended(Context c, long eventId) {
        StringBuilder out = new StringBuilder();
        try (Cursor q = c.getContentResolver().query(CalendarContract.ExtendedProperties.CONTENT_URI,
                new String[] {CalendarContract.ExtendedProperties.VALUE},
                CalendarContract.ExtendedProperties.EVENT_ID + "=?", args(eventId), null)) {
            while (q != null && q.moveToNext()) out.append(string(q, 0)).append(' ');
        } catch (RuntimeException ignored) { /* some providers keep it to sync adapters */ }
        return out.toString();
    }

    static String[] args(long id) {
        return new String[] {Long.toString(id)};
    }

    static String string(Cursor q, int column) {
        String s = q.getString(column);
        return s == null ? "" : s;
    }

    static boolean empty(String s) {
        return s == null || s.isEmpty();
    }
}
