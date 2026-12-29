package ar.fran.bloody;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Build;

/** Notifications that are noticed, and on time. */
public final class Alerts {
    private Alerts() {}

    /**
     * A channel that sounds and vibrates. A channel cannot start to vibrate once it exists, so {@code old}, which did
     * not, is replaced; what the person chose for it is kept.
     */
    public static void channel(Context c, String id, String old, CharSequence name) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        if (m.getNotificationChannel(id) != null) return;
        NotificationChannel before = m.getNotificationChannel(old);
        NotificationChannel n = new NotificationChannel(id, name,
                before == null ? NotificationManager.IMPORTANCE_HIGH : before.getImportance());
        if (before != null) n.setSound(before.getSound(), before.getAudioAttributes());
        n.setVibrationPattern(new long[]{0, 300, 200, 300});
        n.enableVibration(true);
        m.createNotificationChannel(n);
        if (before != null) m.deleteNotificationChannel(old);
    }

    /** Wakes the app at that minute, also while the phone sleeps. */
    public static void at(Context c, long when, PendingIntent what) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, what);
                return;
            }
        } catch (SecurityException refused) { /* late is better than never */ }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, what);
    }
}
