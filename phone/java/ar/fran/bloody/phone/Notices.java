package ar.fran.bloody.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;

/** Every notification. None makes a sound of its own for calls: the system rings. */
final class Notices {
    static final int ONGOING = 1, INCOMING = 2, MISSED = 3;

    private Notices() {}

    static NotificationManager manager(Context c) { return c.getSystemService(NotificationManager.class); }

    static String channel(Context c, String id, int name, int importance) {
        NotificationChannel n = new NotificationChannel(id, c.getString(name), importance);
        if (!id.equals("missed")) {
            n.setSound(null, null);
            n.enableVibration(false);
        }
        n.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager(c).createNotificationChannel(n);
        return id;
    }

    static PendingIntent activity(Context c, int code, Intent i) {
        return PendingIntent.getActivity(c, code, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent broadcast(Context c, String action, int id) {
        return PendingIntent.getBroadcast(c, id, new Intent(c, CallAction.class).setAction(action).putExtra("call", id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Notification.Action action(Context c, int icon, int name, PendingIntent p) {
        return new Notification.Action.Builder(Icon.createWithResource(c, icon), c.getString(name), p).build();
    }

    /** Whether the notification of a ringing call gets to be seen, also with the phone locked. */
    static boolean canRing(Context c) {
        NotificationManager m = manager(c);
        NotificationChannel n = m.getNotificationChannel("incoming");
        return m.areNotificationsEnabled() && (n == null || n.getImportance() >= NotificationManager.IMPORTANCE_HIGH)
                && (Build.VERSION.SDK_INT < 34 || m.canUseFullScreenIntent());
    }

    /** What is said about a call, and what can be done from the notification. */
    static final class Call {
        int id;
        String name, text;
        Uri person;
        boolean ringing, quiet;
        /** When the talk started, or 0. */
        long since;
    }

    /**
     * {@code plain} leaves out Android 12's call style, which is refused unless the notification belongs to a foreground
     * service or takes the whole screen.
     */
    static Notification call(Context c, Call call, boolean plain) {
        boolean loud = call.ringing && !call.quiet;
        String channel = loud ? channel(c, "incoming", R.string.channel_incoming, NotificationManager.IMPORTANCE_HIGH)
                : channel(c, "ongoing", R.string.channel_ongoing, NotificationManager.IMPORTANCE_LOW);
        PendingIntent open = activity(c, 0, new Intent(c, CallActivity.class));
        PendingIntent end = broadcast(c, CallAction.END, call.id);
        PendingIntent answer = activity(c, call.id, new Intent(c, CallActivity.class).putExtra(CallActivity.ANSWER, call.id));
        Notification.Builder b = new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_call)
                .setContentTitle(call.name)
                .setContentText(call.text)
                .setContentIntent(open)
                .setDeleteIntent(broadcast(c, CallAction.REPOST, 0))
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(c.getColor(R.color.action))
                .setOngoing(true)
                .setShowWhen(call.since > 0);
        if (call.since > 0) b.setWhen(call.since).setUsesChronometer(true);
        if (loud) b.setFullScreenIntent(open, true);
        Person.Builder p = new Person.Builder().setName(call.name).setImportant(true);
        if (call.person != null) {
            p.setUri(call.person.toString());
            // Lets Do Not Disturb recognise a favourite.
            b.addPerson(call.person.toString());
        }
        if (Build.VERSION.SDK_INT >= 31 && !plain) {
            b.setStyle(call.ringing ? Notification.CallStyle.forIncomingCall(p.build(), end, answer)
                    : Notification.CallStyle.forOngoingCall(p.build(), end));
        } else {
            b.addAction(action(c, R.drawable.ic_end, call.ringing ? R.string.decline : R.string.end_call, end));
            if (call.ringing) b.addAction(action(c, R.drawable.ic_call, R.string.answer, answer));
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }
}
