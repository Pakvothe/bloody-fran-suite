package ar.fran.bloody.messages;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;

/** An SMS or an MMS arrives. Subclasses only give the manifest its two names, each with its own permission. */
public abstract class Deliver extends BroadcastReceiver {
    public static final class Sms extends Deliver {}

    public static final class Push extends Deliver {}

    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(action)
                && !Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(action)) return;
        // Safe on disk before this method returns.
        Incoming.Entry unsafe = Incoming.keep(c, intent);
        Context app = c.getApplicationContext();
        Io.receive(this, () -> {
            if (unsafe != null) Incoming.direct(app, unsafe);
            Sender.heal(app);
        });
    }
}
