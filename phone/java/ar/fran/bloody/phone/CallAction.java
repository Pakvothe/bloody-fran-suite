package ar.fran.bloody.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The buttons of the notifications that need no screen. */
public final class CallAction extends BroadcastReceiver {
    static final String END = "end", REPOST = "repost", SEEN = "seen";

    @Override public void onReceive(Context c, Intent i) {
        String action = i.getAction();
        if (SEEN.equals(action)) {
            History.seen(c.getApplicationContext());
            return;
        }
        PhoneService s = PhoneService.running;
        if (s == null) return;
        // A button of a call that is gone does nothing: its number is no longer used.
        if (END.equals(action)) s.end(i.getIntExtra("call", 0));
        else if (REPOST.equals(action)) s.repost();
    }
}
