package ar.fran.bloody.calendar;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.CalendarAlerts;
import android.util.Log;

/**
 * Notifications for the reminders the system's provider announces. Off by default, since the phone's own calendar may
 * already notify; while off the receiver is disabled and nothing of the app ever runs for it.
 */
public final class Reminders extends BroadcastReceiver {
    private static final String CHANNEL = "reminders";

    static boolean enabled(Context c) {
        return c.getPackageManager().getComponentEnabledSetting(new ComponentName(c, Reminders.class))
                == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    static void enable(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, Reminders.class),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP);
    }

    /** "10 minutes before"; for all-day events, "the day before at 17:00". */
    static String describe(Context c, int minutes, boolean allDay) {
        Resources r = c.getResources();
        if (minutes < 0) return c.getString(R.string.default_reminder);
        if (allDay && minutes % 1440 != 0) {
            int days = minutes / 1440 + 1;
            return r.getQuantityString(R.plurals.days_before_at, days, days, Fmt.time(c, 1440 - minutes % 1440));
        }
        if (minutes == 0) return c.getString(R.string.at_start);
        if (minutes % 10080 == 0) return r.getQuantityString(R.plurals.weeks_before, minutes / 10080, minutes / 10080);
        if (minutes % 1440 == 0) return r.getQuantityString(R.plurals.days_before, minutes / 1440, minutes / 1440);
        if (minutes % 60 == 0) return r.getQuantityString(R.plurals.hours_before, minutes / 60, minutes / 60);
        return r.getQuantityString(R.plurals.minutes_before, minutes, minutes);
    }

    @Override public void onReceive(Context c, Intent i) {
        if (CalendarContract.ACTION_EVENT_REMINDER.equals(i.getAction())) {
            Uri data = i.getData();
            long alarm = i.getLongExtra(CalendarContract.CalendarAlerts.ALARM_TIME, -1);
            if (alarm < 0 && data != null) {
                try {
                    alarm = ContentUris.parseId(data);
                } catch (RuntimeException ignored) { /* not an alarm time */ }
            }
            if (alarm < 0 || !Store.canRead(c)) return;
            long at = alarm;
            PendingResult result = goAsync();
            Context app = c.getApplicationContext();
            Io.run(() -> {
                try {
                    due(app, at);
                } catch (RuntimeException e) {
                    Log.w("calendar", e);
                } finally {
                    result.finish();
                }
            });
        }
    }

    private static void due(Context c, long alarm) {
        java.util.Set<Long> shown = new java.util.HashSet<>();
        for (Store.Calendar k : Store.calendars(c)) if (k.shown) shown.add(k.id);
        try (Cursor q = c.getContentResolver().query(CalendarAlerts.CONTENT_URI, new String[] {CalendarAlerts.EVENT_ID,
                CalendarAlerts.BEGIN, CalendarAlerts.END, CalendarAlerts.ALL_DAY, CalendarAlerts.TITLE,
                CalendarAlerts.EVENT_LOCATION, CalendarAlerts.CALENDAR_ID, CalendarAlerts.SELF_ATTENDEE_STATUS},
                CalendarAlerts.ALARM_TIME + "=?", Store.args(alarm), null)) {
            while (q != null && q.moveToNext()) {
                if (!shown.contains(q.getLong(6))
                        || q.getInt(7) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue;
                show(c, q.getLong(0), q.getLong(1), q.getLong(2), q.getInt(3) != 0, q.getString(4), q.getString(5));
            }
        }
    }

    static void show(Context c, long event, long begin, long end, boolean allDay, String title, String place) {
        NotificationManager n = c.getSystemService(NotificationManager.class);
        n.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.reminders),
                NotificationManager.IMPORTANCE_HIGH));
        int id = Long.hashCode(event * 31 + begin);
        Intent open = new Intent(c, DetailActivity.class)
                .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end);
        Intent snooze = new Intent(c, Snooze.class).putExtra("id", id).putExtra("event", event)
                .putExtra("begin", begin).putExtra("end", end).putExtra("all_day", allDay).putExtra("title", title)
                .putExtra("place", place);
        Event e = new Event(event, 0, begin, end, allDay, title, place, 0, 0, java.time.ZoneId.systemDefault());
        String when = Fmt.dayMonth(e.startDay) + " · " + Fmt.span(c, e, e.startDay);
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_event)
                .setContentTitle(e.title.isEmpty() ? c.getString(R.string.no_title) : e.title)
                .setContentText(e.location.isEmpty() ? when : when + " · " + e.location)
                .setWhen(begin).setShowWhen(false)
                .setCategory(Notification.CATEGORY_EVENT)
                .setAutoCancel(true)
                .setColor(c.getColor(R.color.accent))
                .setContentIntent(PendingIntent.getActivity(c, id, open,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(new Notification.Action.Builder(null, c.getString(R.string.snooze, Snooze.MINUTES),
                        PendingIntent.getBroadcast(c, id, snooze,
                                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        n.notify(id, b.build());
    }
}
