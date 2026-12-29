package ar.fran.bloody.notes;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** A reminder is due, its Done button, or the alarms were lost (restart, update, clock change). */
public final class Receiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        String action = String.valueOf(intent.getAction());
        if (Reminders.DONE.equals(action)) {
            if (intent.getData() != null) Reminders.dismiss(c, intent.getData());
            return;
        }
        Store store = Store.get(c);
        PendingResult pending = goAsync();
        store.async(() -> {
            try {
                if (Reminders.FIRE.equals(action)) {
                    if (intent.getData() != null) store.fire(Long.parseLong(intent.getData().getLastPathSegment()));
                } else {
                    store.reschedule();
                }
            } finally {
                pending.finish();
            }
        });
    }
}
