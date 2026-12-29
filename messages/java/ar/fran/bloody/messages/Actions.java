package ar.fran.bloody.messages;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.widget.Toast;
import java.util.Collections;
import java.util.List;

/** The buttons of a notification. */
public final class Actions extends BroadcastReceiver {
    static final String REPLY = "reply", CODE = "code";

    @Override public void onReceive(Context c, Intent intent) {
        if (intent.getData() == null) return;
        String what = intent.getData().getHost();
        long thread = Long.parseLong(intent.getData().getLastPathSegment());
        Context app = c.getApplicationContext();
        if (what.equals("code")) {
            copy(app, intent.getStringExtra(CODE));
            return;
        }
        if (what.equals("read")) {
            Io.receive(this, () -> {
                Store.markRead(app, thread);
                Notify.cancel(app, thread);
            });
            return;
        }
        Bundle input = RemoteInput.getResultsFromIntent(intent);
        CharSequence text = input == null ? null : input.getCharSequence(REPLY);
        if (text == null || text.toString().trim().isEmpty() || !Store.isDefault(app)) return;
        Io.receive(this, () -> {
            try {
                // Whoever is in the conversation now, not who sent the last message.
                List<Store.Person> people = Store.people(app, Store.recipients(app, thread));
                int sub = Sims.headless(app, Store.key(people), thread);
                Sender.send(app, people, text.toString(), Collections.emptyList(), sub, false);
                Store.markRead(app, thread);
                Notify.replied(app, thread);
            } catch (RuntimeException e) {
                Notify.failed(app, thread, app.getString(R.string.not_sent));
                Notify.message(app, thread, false);
            }
        });
    }

    /** Marked as a secret, so the phone does not show it on screen while it is in the clipboard. */
    static void copy(Context c, String code) {
        if (code == null) return;
        ClipData clip = ClipData.newPlainText("", code);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        ClipDescription d = clip.getDescription();
        d.setExtras(extras);
        c.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(c, ar.fran.bloody.R.string.copied, Toast.LENGTH_SHORT).show();
    }
}
