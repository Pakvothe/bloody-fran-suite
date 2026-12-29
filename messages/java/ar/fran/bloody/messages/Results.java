package ar.fran.bloody.messages;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

/** What the phone answers about what was sent or downloaded. */
public final class Results extends BroadcastReceiver {
    /** Mutable: the phone adds the report to it. The component is fixed, so only the phone's words change. */
    static PendingIntent intent(Context c, String path) {
        Intent i = new Intent(c, Results.class).setData(Uri.parse("bm://" + path));
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
    }

    @Override public void onReceive(Context c, Intent intent) {
        Uri u = intent.getData();
        if (u == null) return;
        int result = getResultCode();
        long id = Long.parseLong(u.getLastPathSegment());
        Context app = c.getApplicationContext();
        Io.receive(this, () -> {
            switch (u.getHost()) {
                case "sent":
                    Sender.sent(app, id, Integer.parseInt(u.getQueryParameter("p")), Integer.parseInt(u.getQueryParameter("n")),
                            Long.parseLong(u.getQueryParameter("a")), result);
                    break;
                case "delivered":
                    Sender.delivered(app, id, intent);
                    break;
                case "mmssent":
                    Mms.sent(app, id, result, intent.getByteArrayExtra(android.telephony.SmsManager.EXTRA_MMS_DATA));
                    break;
                case "mmsin":
                    Mms.downloaded(app, id, u.getQueryParameter("manual") != null, result);
                    break;
                default:
                    break;
            }
        });
    }
}
