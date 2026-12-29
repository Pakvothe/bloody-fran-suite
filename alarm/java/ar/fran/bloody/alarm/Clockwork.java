package ar.fran.bloody.alarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Keeps the system's alarms matching what is saved. Every change to an alarm or a timer goes through here. */
final class Clockwork {
    static final String RING_ALARM = "ar.fran.bloody.alarm.RING_ALARM", RING_TIMER = "ar.fran.bloody.alarm.RING_TIMER";
    static final String EXTRA_ID = "id", EXTRA_DUE = "due";
    /** An alarm found this late after a reboot or a time change still rings; later than this it is reported missed. */
    static final long GRACE = 30 * 60_000;

    private Clockwork() {}

    // Dates

    /**
     * The first ring after {@code now}. Java only converts local time to instants: a time skipped by daylight saving
     * moves forward, and one that happens twice rings the first time.
     */
    static long nextRing(int minute, int mask, long skip, long now, ZoneId zone) {
        ZonedDateTime z = Instant.ofEpochMilli(now).atZone(zone);
        LocalDate date = z.toLocalDate();
        // Look a few hours back: a time the clock jumped over still rings once, late.
        int from = Math.max(-1, z.getHour() * 60 + z.getMinute() - 180);
        for (int i = 0; i < 20; i++) {
            long[] r = Core.numbers(Core.NEXT, date.getYear() + " " + date.getMonthValue() + " " + date.getDayOfMonth()
                    + " " + from + " " + minute + " " + mask + " " + skip);
            if (r == null) break;
            date = LocalDate.ofEpochDay(r[3]);
            long at = date.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone).toInstant().toEpochMilli();
            if (at > now) return at;
            from = 1440;
        }
        // Only if the core fails: the next time the clock shows it, whatever the day, is better than silence.
        ZonedDateTime t = z.toLocalDate().atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone);
        long at = t.toInstant().toEpochMilli();
        return at > now ? at : t.plusDays(1).toInstant().toEpochMilli();
    }

    static long nextRing(Store.Alarm a, long now) {
        return nextRing(a.minute, a.mask, a.skip, now, ZoneId.systemDefault());
    }

    static long epochDay(long instant) {
        return Instant.ofEpochMilli(instant).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay();
    }

    // Registering

    private static PendingIntent wake(Context c, String action, int id, long due, int flag) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(action)
                .setData(Uri.parse("bloody:" + action + "/" + id)).putExtra(EXTRA_ID, id).putExtra(EXTRA_DUE, due)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        return PendingIntent.getBroadcast(c, 0, i, flag | PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean canBeExact(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    private static void register(Context c, long when, PendingIntent ring, int tab) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        long at = Math.max(when, System.currentTimeMillis());
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, MainActivity.open(c, tab)), ring);
        } catch (SecurityException refused) {
            // Exact alarms turned off: late is better than never, and the app shows a warning.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring);
        }
    }

    private static void cancel(Context c, String action, int id) {
        PendingIntent ring = wake(c, action, id, 0, PendingIntent.FLAG_NO_CREATE);
        if (ring != null) c.getSystemService(AlarmManager.class).cancel(ring);
    }

    static void register(Context c, Store.Alarm a) {
        long due = a.due();
        if (due == 0) cancel(c, RING_ALARM, a.id);
        else register(c, due, wake(c, RING_ALARM, a.id, due, PendingIntent.FLAG_UPDATE_CURRENT), MainActivity.ALARMS);
    }

    private static void register(Context c, Store.Timer t) {
        if (!t.running) {
            cancel(c, RING_TIMER, t.id);
            return;
        }
        long end = System.currentTimeMillis() + t.remaining(c);
        register(c, end, wake(c, RING_TIMER, t.id, end, PendingIntent.FLAG_UPDATE_CURRENT), MainActivity.TIMERS);
    }

    // Alarms

    /** After an alarm is created, edited or switched: drops any snooze and computes the next ring. */
    static void set(Context c, Store.Alarm a) {
        a.snoozeAt = 0;
        a.at = a.enabled ? nextRing(a, System.currentTimeMillis()) : 0;
        register(c, a);
        Notes.cancelSnooze(c, a.id);
        Store.get(c).save();
    }

    static void remove(Context c, Store.Alarm a) {
        cancel(c, RING_ALARM, a.id);
        Notes.cancelSnooze(c, a.id);
        Store.get(c).alarms.remove(a);
        Store.get(c).save();
    }

    static void restore(Context c, Store.Alarm a, int position) {
        Store s = Store.get(c);
        if (s.alarm(a.id) != null) a.id = s.newAlarmId();
        s.alarms.add(Math.min(position, s.alarms.size()), a);
        set(c, a);
    }

    /** Whether the next ring of a repeating alarm has been passed over. */
    static boolean skipping(Store.Alarm a) {
        if (!a.enabled || a.mask == 0 || a.skip == 0) return false;
        long plain = nextRing(a.minute, a.mask, 0, System.currentTimeMillis(), ZoneId.systemDefault());
        return epochDay(plain) == a.skip;
    }

    static void skip(Context c, Store.Alarm a, boolean on) {
        a.skip = on ? epochDay(nextRing(a.minute, a.mask, 0, System.currentTimeMillis(), ZoneId.systemDefault())) : 0;
        a.at = a.enabled ? nextRing(a, System.currentTimeMillis()) : 0;
        register(c, a);
        Store.get(c).save();
    }

    static void snooze(Context c, int id) {
        Store.Alarm a = Store.get(c).alarm(id);
        if (a == null) return;
        a.snoozeAt = System.currentTimeMillis() + a.snooze * 60_000L;
        register(c, a);
        Store.get(c).save();
        Notes.snoozed(c, a);
    }

    static void cancelSnooze(Context c, int id) {
        Notes.cancelSnooze(c, id);
        Store.Alarm a = Store.get(c).alarm(id);
        if (a == null) return;
        a.snoozeAt = 0;
        register(c, a);
        Store.get(c).save();
    }

    /** Moves an alarm that just rang, or was missed, to its next time. A one-off switches off. */
    private static void advance(Store.Alarm a, long rang) {
        if (a.mask == 0) {
            a.enabled = false;
            a.at = 0;
        } else {
            a.at = nextRing(a, Math.max(rang, System.currentTimeMillis()));
        }
    }

    /** The system woke us for alarm {@code id}: returns it if it has to ring now. */
    static Store.Alarm fire(Context c, int id, long due) {
        Store.Alarm a = Store.get(c).alarm(id);
        if (a == null) return null;
        boolean snoozed = a.snoozeAt != 0 && due == a.snoozeAt;
        boolean regular = a.enabled && due == a.at;
        if (snoozed) a.snoozeAt = 0;
        if (regular) advance(a, due);
        register(c, a);
        Store.get(c).save();
        if (snoozed) Notes.cancelSnooze(c, id);
        return snoozed || regular ? a : null;
    }

    // Timers

    static void start(Context c, Store.Timer t) {
        if (t.left <= 0) t.left = t.total;
        t.running = true;
        t.endElapsed = SystemClock.elapsedRealtime() + t.left;
        t.endWall = System.currentTimeMillis() + t.left;
        t.boot = Store.bootCount(c);
        changed(c, t);
    }

    static void pause(Context c, Store.Timer t) {
        if (!t.running) return;
        t.left = Math.max(1, t.remaining(c));
        t.running = false;
        changed(c, t);
    }

    static void reset(Context c, Store.Timer t) {
        t.running = false;
        t.left = t.total;
        changed(c, t);
    }

    static void addMinute(Context c, Store.Timer t) {
        if (t.running) {
            t.endElapsed += 60_000;
            t.endWall += 60_000;
        } else {
            t.left += 60_000;
        }
        changed(c, t);
    }

    private static void changed(Context c, Store.Timer t) {
        register(c, t);
        Store.get(c).save();
        Notes.timer(c, t);
    }

    static void remove(Context c, Store.Timer t) {
        t.running = false;
        register(c, t);
        Notes.cancelTimer(c, t.id);
        Store.get(c).timers.remove(t);
        Store.get(c).save();
    }

    /** The system woke us for timer {@code id}: returns it if it has to ring now. */
    static Store.Timer fireTimer(Context c, int id) {
        Store.Timer t = Store.get(c).timer(id);
        if (t == null || !t.running) return null;
        if (t.remaining(c) > 2000) {
            register(c, t);
            return null;
        }
        reset(c, t);
        return t;
    }

    // Stopwatch

    static void toggleWatch(Context c) {
        Store.Watch w = Store.get(c).watch;
        if (w.running) {
            w.acc = w.elapsed(c);
            w.running = false;
        } else {
            anchor(c, w);
            w.running = true;
        }
        Store.get(c).save();
        Notes.stopwatch(c);
    }

    private static void anchor(Context c, Store.Watch w) {
        w.startElapsed = SystemClock.elapsedRealtime();
        w.startWall = System.currentTimeMillis();
        w.boot = Store.bootCount(c);
    }

    // After a reboot, an update or a change of time or zone

    static void rescheduleAll(Context c) {
        Store s = Store.get(c);
        long now = System.currentTimeMillis(), boot = Store.bootCount(c);
        for (Store.Alarm a : s.alarms) {
            if (a.snoozeAt > 0 && now - a.snoozeAt > GRACE) {
                a.snoozeAt = 0;
                Notes.missed(c, a.id, a.label, Notes.time(c, now));
            }
            if (!a.enabled) {
                a.at = 0;
            } else if (a.at > 0 && a.at <= now) {
                // Overdue: keep it so it rings at once, unless it is too old.
                if (now - a.at > GRACE) {
                    Notes.missed(c, a.id, a.label, Notes.time(c, a.at));
                    advance(a, a.at);
                }
            } else {
                a.at = nextRing(a, now);
            }
            register(c, a);
            if (a.snoozeAt > 0) Notes.snoozed(c, a);
        }
        for (Store.Timer t : s.timers) {
            if (t.running) {
                long left = t.remaining(c);
                // Re-anchor: a new boot has a new steady clock, and a new time moves the wall end.
                t.endElapsed = SystemClock.elapsedRealtime() + left;
                t.endWall = now + left;
                t.boot = boot;
                if (left < -GRACE) {
                    t.running = false;
                    t.left = t.total;
                    Notes.missed(c, 1_000_000 + t.id, t.label, Core.countdown(t.total));
                }
            }
            register(c, t);
            Notes.timer(c, t);
        }
        if (s.watch.running) {
            s.watch.acc = s.watch.elapsed(c);
            anchor(c, s.watch);
        }
        Notes.stopwatch(c);
        s.save();
    }
}
