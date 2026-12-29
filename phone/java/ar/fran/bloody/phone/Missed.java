package ar.fran.bloody.phone;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.telecom.TelecomManager;

/** The system tells us how many calls were missed, also after a restart; with zero, the notification goes. */
public final class Missed extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent i) {
        if (!TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION.equals(i.getAction())) return;
        Context c = context.getApplicationContext();
        int count = i.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 0);
        String number = i.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER);
        if (count == 0) {
            Notices.manager(c).cancel(Notices.MISSED);
            return;
        }
        PendingResult pending = goAsync();
        Bg.run(() -> {
            try {
                show(c, Math.max(1, count), number);
            } finally {
                pending.finish();
            }
        });
    }

    private static void show(Context c, int count, String number) {
        boolean known = number != null && !number.isEmpty();
        Numbers.Who who = known ? Numbers.who(c, number) : null;
        String name = who != null ? who.name : known ? Numbers.format(number, Numbers.country(c)) : c.getString(R.string.private_number);
        Intent calls = new Intent(Intent.ACTION_VIEW, null, c, MainActivity.class).setType("vnd.android.cursor.dir/calls");
        Notification.Builder b = new Notification.Builder(c,
                Notices.channel(c, "missed", R.string.channel_missed, NotificationManager.IMPORTANCE_DEFAULT))
                .setSmallIcon(R.drawable.ic_missed)
                .setContentTitle(count == 1 ? c.getString(R.string.missed_one) : c.getString(R.string.missed_many, count))
                .setContentText(name)
                .setCategory(Notification.CATEGORY_MISSED_CALL)
                .setColor(c.getColor(R.color.action))
                .setNumber(count)
                .setAutoCancel(true)
                .setContentIntent(Notices.activity(c, 1, calls))
                .setDeleteIntent(Notices.broadcast(c, CallAction.SEEN, 0));
        if (count == 1 && known) {
            b.addAction(Notices.action(c, R.drawable.ic_call, R.string.call_back, Notices.activity(c, 2,
                    new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null), c, CallNow.class))));
            b.addAction(Notices.action(c, R.drawable.ic_message, R.string.message, Notices.activity(c, 3,
                    new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))));
        }
        Notices.manager(c).notify(Notices.MISSED, b.build());
    }
}
