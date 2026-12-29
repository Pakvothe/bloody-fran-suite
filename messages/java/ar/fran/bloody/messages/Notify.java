package ar.fran.bloody.messages;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/**
 * One notification per conversation, built from the unread messages in the provider. On the lock screen it says only
 * that there is a message, when the phone is set to hide what is private.
 */
final class Notify {
    static final String MESSAGES = "messages", PROBLEMS = "problems";
    /** The conversation on screen: what arrives there is read, and not announced. */
    static volatile long showing = -1;

    private Notify() {}

    static boolean isShowing(long thread) {
        return thread >= 0 && showing == thread;
    }

    static NotificationManager manager(Context c) {
        NotificationManager n = c.getSystemService(NotificationManager.class);
        if (n.getNotificationChannel(PROBLEMS) == null) {
            n.createNotificationChannel(new NotificationChannel(MESSAGES, c.getString(R.string.channel_messages),
                    NotificationManager.IMPORTANCE_HIGH));
            n.createNotificationChannel(new NotificationChannel(PROBLEMS, c.getString(R.string.channel_problems),
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        return n;
    }

    private static Notification.Builder builder(Context c, String channel) {
        Notification hidden = new Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(c.getString(channel.equals(MESSAGES) ? R.string.new_message_hidden : R.string.channel_problems))
                .setColor(c.getColor(R.color.action)).build();
        return new Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_stat).setColor(c.getColor(R.color.action))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden).setAutoCancel(true);
    }

    /** Opens the conversation, with the list behind it. */
    private static PendingIntent open(Context c, long thread) {
        Intent main = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (thread < 0) return PendingIntent.getActivity(c, 0, main, PendingIntent.FLAG_IMMUTABLE);
        Intent talk = new Intent(c, ThreadActivity.class).setData(Uri.parse("bm://thread/" + thread))
                .putExtra(ThreadActivity.THREAD, thread);
        return PendingIntent.getActivities(c, 0, new Intent[]{main, talk},
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static Notification.Action action(Context c, int icon, int label, String path, String code, RemoteInput input) {
        Intent i = new Intent(c, Actions.class).setData(Uri.parse("bm://" + path));
        if (code != null) i.putExtra(Actions.CODE, code);
        // The reply is written into the intent by the system, so that one has to be mutable.
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (input == null ? PendingIntent.FLAG_IMMUTABLE
                : Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        CharSequence name = code != null ? c.getString(label, code) : c.getString(label);
        Notification.Action.Builder b = new Notification.Action.Builder(Icon.createWithResource(c, icon), name,
                PendingIntent.getBroadcast(c, 0, i, flags));
        if (input != null) b.addRemoteInput(input);
        return b.build();
    }

    /** The unread messages of a conversation; {@code alert}: something new, so it may sound. */
    static void message(Context c, long thread, boolean alert) {
        show(c, thread, alert, false);
    }

    /** After a reply from the notification: the same conversation with the answer in it, silently. */
    static void replied(Context c, long thread) {
        show(c, thread, false, true);
    }

    private static void show(Context c, long thread, boolean alert, boolean withOwn) {
        List<String> addresses = Store.recipients(c, thread);
        boolean group = addresses.size() > 1;
        List<Store.Msg> all = Store.messages(c, thread, Long.MAX_VALUE, 12, group);
        List<Store.Msg> unread = new ArrayList<>();
        for (Store.Msg m : all) if (m.box == Store.INBOX && !m.read || withOwn && m.box != Store.INBOX) unread.add(m);
        if (unread.isEmpty()) return;
        while (unread.size() > 5) unread.remove(0);
        String title;
        Notification.Builder b = builder(c, MESSAGES).setContentIntent(open(c, thread)).setOnlyAlertOnce(!alert)
                .setCategory(Notification.CATEGORY_MESSAGE);
        try {
            title = Store.names(c, addresses);
            Person me = new Person.Builder().setName(c.getString(R.string.me)).build();
            Notification.MessagingStyle style = new Notification.MessagingStyle(me);
            if (group) style.setGroupConversation(true).setConversationTitle(title);
            for (Store.Msg m : unread) {
                Person from = m.box != Store.INBOX ? null
                        : new Person.Builder().setName(group ? Store.name(c, m.address) : title).build();
                style.addMessage(preview(c, m), m.date, from);
            }
            b.setStyle(style);
        } catch (RuntimeException e) {
            // Better a plain notification than none.
            Log.w("messages", "notification", e);
            title = addresses.isEmpty() ? c.getString(R.string.unknown) : addresses.get(0);
        }
        Store.Msg last = unread.get(unread.size() - 1);
        b.setContentTitle(title).setContentText(preview(c, last)).setWhen(last.date).setShowWhen(true);
        String path = Long.toString(thread);
        if (repliable(c, addresses)) {
            b.addAction(action(c, R.drawable.ic_send, R.string.reply, "reply/" + path, null,
                    new RemoteInput.Builder(Actions.REPLY).setLabel(c.getString(R.string.reply)).build()));
        }
        b.addAction(action(c, R.drawable.b_check, R.string.mark_read, "read/" + path, null, null));
        for (int i = unread.size() - 1; i >= 0; i--) {
            String code = unread.get(i).code;
            if (code != null) {
                b.addAction(action(c, R.drawable.ic_copy, R.string.copy_code, "code/" + path, code, null));
                break;
            }
        }
        manager(c).notify("t" + thread, 1, b.build());
    }

    private static boolean repliable(Context c, List<String> addresses) {
        for (Store.Person p : Store.people(c, addresses)) if (p.repliable) return true;
        return false;
    }

    static String preview(Context c, Store.Msg m) {
        if (!m.body.isEmpty()) return m.body;
        if (!m.subject.isEmpty()) return m.subject;
        if (!m.parts.isEmpty() && m.parts.get(0).type.startsWith("image/")) return c.getString(R.string.picture);
        return c.getString(R.string.mms);
    }

    static void failed(Context c, long thread, String text) {
        manager(c).notify("f" + thread, 2, builder(c, PROBLEMS).setContentTitle(Store.names(c, Store.recipients(c, thread)))
                .setContentText(text).setContentIntent(open(c, thread)).build());
    }

    /** A message the provider refused: all of it is shown here. */
    static void unsaved(Context c, String from, String body) {
        manager(c).notify("unsaved", (from + body).hashCode(), builder(c, MESSAGES)
                .setContentTitle(c.getString(R.string.not_saved, from)).setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body)).setContentIntent(open(c, -1)).build());
    }

    /** A multimedia message that cannot be read now. */
    static void unreadable(Context c) {
        manager(c).notify("unreadable", 3, builder(c, MESSAGES).setContentTitle(c.getString(R.string.mms))
                .setContentText(c.getString(R.string.mms_not_read)).setContentIntent(open(c, -1)).build());
    }

    static void cancel(Context c, long thread) {
        manager(c).cancel("t" + thread, 1);
        manager(c).cancel("f" + thread, 2);
    }
}
