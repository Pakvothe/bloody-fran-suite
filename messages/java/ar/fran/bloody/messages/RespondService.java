package ar.fran.bloody.messages;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import java.util.Collections;
import java.util.List;

/** "Decline with a message": the dialer asks for one SMS. It stops as soon as it is handed over. */
public final class RespondService extends Service {
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Uri to = intent == null ? null : intent.getData();
        CharSequence text = intent == null ? null : intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (to == null || text == null || text.length() == 0 || !Store.isDefault(this)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        List<String> addresses = ComposeActivity.recipients(to.getSchemeSpecificPart());
        Io.write(() -> {
            try {
                for (String address : addresses) {
                    List<Store.Person> one = Store.people(this, Collections.singletonList(address));
                    Sender.send(this, one, text.toString(), Collections.emptyList(), Sims.headless(this, Store.key(one), -1), false);
                }
            } finally {
                Io.MAIN.post(() -> stopSelf(startId));
            }
        });
        // Never run again with the same message.
        return START_NOT_STICKY;
    }
}
