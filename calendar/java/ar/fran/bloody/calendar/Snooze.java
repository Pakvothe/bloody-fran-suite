package ar.fran.bloody.calendar;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Puts a reminder away for a while and brings it back. Only this app's own notifications reach it. */
public final class Snooze extends BroadcastReceiver {
    static final int MINUTES = 10;
    private static final String AGAIN = "ar.fran.bloody.calendar.AGAIN";

    @Override public void onReceive(Context c, Intent i) {
        int id = i.getIntExtra("id", 0);
        if (AGAIN.equals(i.getAction())) {
            Reminders.show(c, i.getLongExtra("event", 0), i.getLongExtra("begin", 0), i.getLongExtra("end", 0),
                    i.getBooleanExtra("all_day", false), i.getStringExtra("title"), i.getStringExtra("place"));
            return;
        }
        c.getSystemService(NotificationManager.class).cancel(id);
        // Inexact: a few minutes more or less do not matter, the battery does.
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + MINUTES * 60_000L,
                PendingIntent.getBroadcast(c, id, new Intent(i).setAction(AGAIN),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    }
}
