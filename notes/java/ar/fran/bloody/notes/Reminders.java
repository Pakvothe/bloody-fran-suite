package ar.fran.bloody.notes;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.util.Calendar;
import java.util.GregorianCalendar;

/** Alarms and notifications. The alarms are inexact on purpose: the phone may group them to save battery. */
final class Reminders {
    static final String FIRE = "ar.fran.bloody.notes.FIRE", DONE = "ar.fran.bloody.notes.DONE";
    private static final String CHANNEL = "reminders";

    private Reminders() {}

    static String wall(Calendar c) {
        return c.get(Calendar.YEAR) + " " + (c.get(Calendar.MONTH) + 1) + " " + c.get(Calendar.DAY_OF_MONTH) + " "
                + c.get(Calendar.HOUR_OF_DAY) + " " + c.get(Calendar.MINUTE);
    }

    /** `year month day hour minute` in the current time zone; null if it is not that. */
    static Calendar parse(String wall) {
        String[] p = wall.split(" ");
        if (p.length != 5) return null;
        try {
            return new GregorianCalendar(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]),
                    Integer.parseInt(p[3]), Integer.parseInt(p[4]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The first time after {@code now} for this reminder, or 0 if there is none. */
    static long next(String wall, int repeat, long now) {
        Calendar from = new GregorianCalendar();
        from.setTimeInMillis(now);
        // Twice, for the hour that happens twice when clocks go back.
        for (int i = 0; i < 3; i++) {
            String out = Core.run(Core.NEXT_TIME, repeat + " " + wall + " " + wall(from));
            Calendar c = out == null ? null : parse(out);
            if (c == null) return 0;
            if (c.getTimeInMillis() > now) return c.getTimeInMillis();
            from = c;
        }
        return 0;
    }

    private static Uri uri(long id) { return Uri.parse("bloodynotes://note/" + id); }

    private static PendingIntent broadcast(Context c, long id, String action) {
        Intent i = new Intent(c, Receiver.class).setAction(action).setData(uri(id));
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void set(Context c, long id, long at) {
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, broadcast(c, id, FIRE));
    }

    static void unset(Context c, long id) {
        c.getSystemService(AlarmManager.class).cancel(broadcast(c, id, FIRE));
    }

    /** For a note that is going away: its alarm and whatever it already showed. */
    static void cancel(Context c, long id) {
        unset(c, id);
        c.getSystemService(NotificationManager.class).cancel(uri(id).toString(), 0);
    }

    static void dismiss(Context c, Uri note) {
        c.getSystemService(NotificationManager.class).cancel(note.toString(), 0);
    }

    static void channel(Context c) {
        c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,
                c.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH));
    }

    static void notify(Context c, Note n) {
        channel(c);
        String s = Core.run(Core.SUMMARY, n.body);
        String[] p = (s == null ? "" : s).split("\n", 2);
        Intent open = new Intent(c, EditorActivity.class).setData(uri(n.id)).putExtra(EditorActivity.ID, n.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        String text = p.length > 1 ? p[1] : "";
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_bell)
                .setColor(c.getColor(R.color.accent))
                .setContentTitle(p.length > 0 && !p[0].isEmpty() ? p[0] : c.getString(R.string.app_name))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, open,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(new Notification.Action.Builder(null, c.getString(R.string.done),
                        broadcast(c, n.id, DONE)).build());
        c.getSystemService(NotificationManager.class).notify(uri(n.id).toString(), 0, b.build());
    }
}
