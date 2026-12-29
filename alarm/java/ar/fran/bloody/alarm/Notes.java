package ar.fran.bloody.alarm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.SystemClock;
import java.util.Date;

/** Every notification of the app. */
final class Notes {
    static final String RINGING = "ringing", SHOWN = "ringing_shown";
    private static final String RUNNING = "running", MISSED = "missed", FALLBACK = "fallback";

    private Notes() {}

    static String time(Context c, long instant) {
        return android.text.format.DateFormat.getTimeFormat(c).format(new Date(instant));
    }

    private static boolean made;

    static NotificationManager channels(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        if (made) return m;
        made = true;
        NotificationChannel ringing = new NotificationChannel(RINGING, c.getString(R.string.channel_ringing),
                NotificationManager.IMPORTANCE_HIGH);
        // The service plays the sound, so that it can follow the alarm volume and fall back.
        ringing.setSound(null, null);
        ringing.enableVibration(false);
        m.createNotificationChannel(ringing);
        // For while the ringing screen is in front: no banner over it.
        m.createNotificationChannel(new NotificationChannel(SHOWN, c.getString(R.string.channel_shown),
                NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(RUNNING, c.getString(R.string.channel_running),
                NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(MISSED, c.getString(R.string.channel_missed),
                NotificationManager.IMPORTANCE_DEFAULT));
        return m;
    }

    static Notification.Builder builder(Context c, String channel, CharSequence title, int tab) {
        return new Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(title)
                .setColor(c.getColor(R.color.accent)).setContentIntent(MainActivity.open(c, tab))
                .setVisibility(Notification.VISIBILITY_PUBLIC);
    }

    static Notification.Action action(Context c, int label, String what, int id) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(what).setData(Uri.parse("bloody:" + what + "/" + id))
                .putExtra(Clockwork.EXTRA_ID, id);
        PendingIntent p = PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder((Icon) null, c.getString(label), p).build();
    }

    static void snoozed(Context c, Store.Alarm a) {
        channels(c).notify("snooze", a.id, builder(c, RUNNING,
                c.getString(R.string.snoozed_until, time(c, a.snoozeAt)), MainActivity.ALARMS)
                .setContentText(a.label).setShowWhen(false)
                .addAction(action(c, R.string.dismiss, AlarmReceiver.DISMISS_SNOOZE, a.id)).build());
    }

    static void cancelSnooze(Context c, int id) {
        c.getSystemService(NotificationManager.class).cancel("snooze", id);
    }

    static void missed(Context c, int id, String label, String when) {
        channels(c).notify("missed", id, builder(c, MISSED, c.getString(R.string.missed, when), MainActivity.ALARMS)
                .setContentText(label).setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true).build());
    }

    /** A countdown drawn by the system: it costs nothing while it runs. */
    static void timer(Context c, Store.Timer t) {
        if (!t.running) {
            cancelTimer(c, t.id);
            return;
        }
        String title = t.label.isEmpty() ? c.getString(R.string.timer_of, Core.countdown(t.total)) : t.label;
        channels(c).notify("timer", t.id, builder(c, RUNNING, title, MainActivity.TIMERS)
                .setUsesChronometer(true).setChronometerCountDown(true).setWhen(System.currentTimeMillis() + t.remaining(c))
                .setShowWhen(true).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(action(c, R.string.pause, AlarmReceiver.TIMER_PAUSE, t.id))
                .addAction(action(c, R.string.plus_minute, AlarmReceiver.TIMER_ADD, t.id)).build());
    }

    static void cancelTimer(Context c, int id) {
        c.getSystemService(NotificationManager.class).cancel("timer", id);
    }

    static void stopwatch(Context c) {
        Store.Watch w = Store.get(c).watch;
        if (!w.running) {
            c.getSystemService(NotificationManager.class).cancel("watch", 1);
            return;
        }
        channels(c).notify("watch", 1, builder(c, RUNNING, c.getString(R.string.stopwatch), MainActivity.STOPWATCH)
                .setUsesChronometer(true).setWhen(System.currentTimeMillis() - w.elapsed(c)).setShowWhen(true)
                .setOngoing(true).setOnlyAlertOnce(true)
                .addAction(action(c, R.string.stop, AlarmReceiver.WATCH_STOP, 0)).build());
    }

    /** Last resort when the ringing service cannot start: a notification that rings by itself. */
    static void fallback(Context c, String label) {
        NotificationManager m = channels(c);
        NotificationChannel ch = new NotificationChannel(FALLBACK, c.getString(R.string.channel_fallback),
                NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        ch.enableVibration(true);
        m.createNotificationChannel(ch);
        Notification n = builder(c, FALLBACK, c.getString(R.string.alarm), MainActivity.ALARMS).setContentText(label)
                .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setTimeoutAfter(10 * 60_000).build();
        n.flags |= Notification.FLAG_INSISTENT;
        m.notify("fallback", (int) SystemClock.elapsedRealtime(), n);
    }
}
