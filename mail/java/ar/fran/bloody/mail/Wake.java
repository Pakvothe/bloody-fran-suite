package ar.fran.bloody.mail;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import java.util.Collections;
import java.util.List;

/** The phone starting, the app being updated, the renewal alarm and the buttons of notifications. Not exported. */
public final class Wake extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        Uri data = intent.getData();
        if (data != null && "renew".equals(data.getHost())) {
            Push.renew();
            return;
        }
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction());
        if (!boot && data == null) return;
        Bundle typed = RemoteInput.getResultsFromIntent(intent);
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                Context app = c.getApplicationContext();
                Runner.recover(app);
                if (boot) {
                    Mail.schedule(app);
                } else {
                    act(app, data, typed == null ? null : typed.getCharSequence(Notify.REPLY));
                    // The process may go as soon as this ends.
                    Mail.settle();
                }
            } catch (RuntimeException e) {
                Log.w("mail", e);
            } finally {
                pending.finish();
            }
        }, "wake").start();
    }

    private static void act(Context c, Uri data, CharSequence reply) {
        List<String> path = data.getPathSegments();
        if (path.size() < 2) return;
        long account = Long.parseLong(path.get(0)), thread = Long.parseLong(path.get(1));
        Conv v = new Conv();
        v.account = account;
        v.id = thread;
        v.box = "inbox";
        String what = data.getHost();
        if ("archive".equals(what)) {
            Mail.act(c, Collections.singletonList(v), Mail.ARCHIVE, null);
        } else if ("read".equals(what)) {
            Mail.act(c, Collections.singletonList(v), Mail.READ, null);
        } else if ("reply".equals(what) && path.size() == 3 && reply != null && reply.toString().trim().length() > 0) {
            // The message that was on screen: the newest of the conversation may be somebody else's.
            try (Cursor q = Store.db(c).rawQuery("SELECT id, fromName, fromAddr, replyTo, subject FROM msg WHERE "
                    + "id=? AND account=? AND thread=?", Store.strings(Long.parseLong(path.get(2)), account, thread))) {
                if (!q.moveToFirst()) return;
                Out o = new Out();
                o.account = account;
                o.replyTo = q.getLong(0);
                o.to = q.getString(3).isEmpty() ? Sync.person(q.getString(1), q.getString(2)) : q.getString(3);
                String subject = q.getString(4);
                o.subject = subject.regionMatches(true, 0, "Re:", 0, 3) ? subject : "Re: " + subject;
                o.body = reply.toString();
                if (Mail.send(c, o) < 0) {
                    // Kept as a draft rather than lost.
                    Mail.draft(c, o);
                    Notify.kept(c, account, o.subject);
                }
            }
            Mail.act(c, Collections.singletonList(v), Mail.READ, null);
            // Marking it read takes the notification away: that has to be over before it is posted again.
            Mail.settle();
            Notify.replied(c, account, thread);
        }
    }
}
