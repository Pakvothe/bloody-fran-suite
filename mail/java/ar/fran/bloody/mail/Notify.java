package ar.fran.bloody.mail;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import ar.fran.bloody.Alerts;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One notification per conversation, grouped by account, in the account's own channel. On a locked phone that hides
 * what is private it says only that there is mail. Opening one gives {@link #ACCOUNT} and {@link #THREAD} extras.
 */
final class Notify {
    static final String ACCOUNT = "account", THREAD = "thread", REPLY = "reply";
    static final String PUSH = "push", PROBLEMS = "problems";

    private Notify() {}

    static NotificationManager manager(Context c) {
        NotificationManager n = c.getSystemService(NotificationManager.class);
        if (n.getNotificationChannel(PROBLEMS) == null) {
            n.createNotificationChannel(new NotificationChannel(PROBLEMS, c.getString(R.string.channel_problems),
                    NotificationManager.IMPORTANCE_DEFAULT));
            NotificationChannel quiet = new NotificationChannel(PUSH, c.getString(R.string.channel_push),
                    NotificationManager.IMPORTANCE_MIN);
            quiet.setShowBadge(false);
            n.createNotificationChannel(quiet);
        }
        return n;
    }

    /** The account's channel, named after it. */
    static String channel(Context c, Account a) {
        String id = "mail" + a.id;
        NotificationManager m = manager(c);
        NotificationChannel there = m.getNotificationChannel(id);
        if (there == null) {
            Alerts.channel(c, id, "none", a.name);
        } else if (!a.name.contentEquals(there.getName())) {
            there.setName(a.name);
            m.createNotificationChannel(there);
        }
        return id;
    }

    private static Notification.Builder builder(Context c, String channel, Account a, int hidden) {
        Notification behind = new Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(c.getString(hidden)).setColor(a.color).build();
        return new Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_stat).setColor(a.color)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(behind).setAutoCancel(true);
    }

    private static PendingIntent open(Context c, long account, long thread) {
        Intent main = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(ACCOUNT, account).setData(Uri.parse("bloodymail://list/" + account));
        if (thread == 0) return PendingIntent.getActivity(c, 0, main, PendingIntent.FLAG_IMMUTABLE);
        Intent talk = new Intent(c, ThreadActivity.class)
                .setData(Uri.parse("bloodymail://thread/" + account + "/" + thread))
                .putExtra(ACCOUNT, account).putExtra(THREAD, thread);
        return PendingIntent.getActivities(c, 0, new Intent[]{main, talk},
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static Notification.Action action(Context c, int icon, int label, String what, long account, String about,
            RemoteInput input) {
        Intent i = new Intent(c, Wake.class).setData(Uri.parse("bloodymail://" + what + "/" + account + "/" + about));
        // The system writes the reply into the intent, so that one has to be mutable.
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (input == null ? PendingIntent.FLAG_IMMUTABLE
                : Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        Notification.Action.Builder b = new Notification.Action.Builder(Icon.createWithResource(c, icon),
                c.getString(label), PendingIntent.getBroadcast(c, 0, i, flags));
        if (input != null) b.addRemoteInput(input);
        if (Build.VERSION.SDK_INT >= 31) b.setAuthenticationRequired(true);
        return b.build();
    }

    private static String tag(long account, long thread) {
        return "t" + account + "/" + thread;
    }

    /** Whether these new rows of the inbox deserve a word: unread, not one's own, and never said before. */
    static void newMail(Context c, Account a, List<Long> added) {
        if (added.isEmpty()) return;
        SQLiteDatabase d = Store.db(c);
        Set<Long> threads = new LinkedHashSet<>();
        d.beginTransaction();
        try (Cursor q = d.rawQuery("SELECT thread, gmid, mid, fromAddr, unread, category, mbox || '/' || uid FROM msg "
                + "WHERE hidden=0 AND id IN " + Store.in(added) + " ORDER BY date", null)) {
            while (q.moveToNext()) {
                String key = q.getLong(1) != 0 ? "g" + q.getLong(1) : !q.getString(2).isEmpty() ? q.getString(2)
                        : q.getString(6);
                boolean fresh = d.insertWithOnConflict("seen", null, Store.values("account", a.id, "key", key, "at",
                        System.currentTimeMillis()), SQLiteDatabase.CONFLICT_IGNORE) != -1;
                String category = q.getString(5);
                boolean wanted = !a.gmail || a.allNotices || category == null || category.equals("primary");
                if (fresh && wanted && q.getInt(4) != 0 && !q.getString(3).equalsIgnoreCase(a.address)) {
                    threads.add(q.getLong(0));
                }
            }
            d.execSQL("DELETE FROM seen WHERE account=" + a.id + " AND rowid NOT IN (SELECT rowid FROM seen WHERE "
                    + "account=" + a.id + " ORDER BY at DESC LIMIT 2000)");
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        // Seen on screen counts as told.
        if (Mail.listOnScreen || threads.isEmpty()) return;
        for (long thread : threads) message(c, a, thread, true);
    }

    private static void message(Context c, Account a, long thread, boolean alert) {
        List<String[]> unread = new ArrayList<>();
        long date = 0, newest = 0;
        boolean elsewhere = false;
        try (Cursor q = Store.db(c).rawQuery("SELECT m.fromName, m.subject, m.snippet, m.date, m.id, m.fromAddr, m.replyTo FROM msg m JOIN "
                + "mbox b ON b.id=m.mbox WHERE b.role='inbox' AND m.account=? AND m.thread=? AND m.unread=1 AND m.hidden=0 "
                + "ORDER BY m.date DESC LIMIT 5", Store.strings(a.id, thread))) {
            while (q.moveToNext()) {
                if (unread.isEmpty()) {
                    date = q.getLong(3);
                    newest = q.getLong(4);
                    elsewhere = !answersSender(q.getString(6), q.getString(5));
                }
                unread.add(0, new String[]{q.getString(0), q.getString(1), q.getString(2)});
            }
        }
        if (unread.isEmpty()) return;
        String[] last = unread.get(unread.size() - 1);
        String subject = last[1].isEmpty() ? c.getString(R.string.no_subject) : last[1];
        Notification.Builder b = builder(c, channel(c, a), a, R.string.new_mail_hidden)
                .setContentIntent(open(c, a.id, thread)).setContentTitle(last[0]).setContentText(subject)
                .setSubText(a.name).setWhen(date).setShowWhen(true).setOnlyAlertOnce(!alert)
                .setCategory(Notification.CATEGORY_EMAIL).setGroup("a" + a.id)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN);
        if (unread.size() == 1) {
            b.setStyle(new Notification.BigTextStyle().bigText(subject + "\n" + last[2]));
        } else {
            Notification.InboxStyle style = new Notification.InboxStyle();
            for (String[] m : unread) style.addLine(m[0] + ": " + (m[2].isEmpty() ? m[1] : m[2]));
            b.setStyle(style);
        }
        b.addAction(action(c, R.drawable.ic_stat, R.string.archive, "archive", a.id, "" + thread, null));
        b.addAction(action(c, R.drawable.b_check, R.string.mark_read, "read", a.id, "" + thread, null));
        // A reply typed here shows no recipient: only when it goes to who the notification names.
        if (!elsewhere) {
            b.addAction(action(c, R.drawable.ic_stat, R.string.reply, "reply", a.id, thread + "/" + newest,
                    new RemoteInput.Builder(REPLY).setLabel(c.getString(R.string.reply)).build()));
        }
        NotificationManager m = manager(c);
        try {
            m.notify(tag(a.id, thread), 1, b.build());
            m.notify("g" + a.id, 2, builder(c, channel(c, a), a, R.string.new_mail_hidden)
                    .setContentIntent(open(c, a.id, 0)).setContentTitle(a.name).setGroup("a" + a.id)
                    .setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).build());
        } catch (RuntimeException e) {
            Log.w("mail", "notification", e);
        }
    }

    /** Whether a reply to this Reply-To, empty or "Name <address>", reaches the sender and nobody else. */
    private static boolean answersSender(String replyTo, String from) {
        if (replyTo == null || replyTo.trim().isEmpty()) return true;
        String one = replyTo.trim();
        int open = one.lastIndexOf('<');
        if (open >= 0) {
            if (!one.endsWith(">") || one.substring(0, open).contains("@") && one.substring(0, open).contains(">")) {
                return false;
            }
            one = one.substring(open + 1, one.length() - 1);
        }
        return one.equalsIgnoreCase(from);
    }

    static void cancel(Context c, long account, long thread) {
        NotificationManager m = manager(c);
        m.cancel(tag(account, thread), 1);
        boolean more = false;
        for (StatusBarNotification n : m.getActiveNotifications()) {
            more |= n.getTag() != null && n.getTag().startsWith("t" + account + "/")
                    && !n.getTag().equals(tag(account, thread));
        }
        if (!more) m.cancel("g" + account, 2);
    }

    /**
     * After a reply typed in it. The system keeps such a notification, waiting, until it is posted again: cancelling it
     * at once would leave it there with its buttons. Not on the main thread.
     */
    static void replied(Context c, long account, long thread) {
        Account a = Store.account(c, account);
        if (a != null) {
            manager(c).notify(tag(account, thread), 1, builder(c, channel(c, a), a, R.string.new_mail_hidden)
                    .setContentTitle(a.name).setGroup("a" + account).setOnlyAlertOnce(true)
                    .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY).build());
            // Posting takes the system a while: a cancel that overtakes it leaves the old one on screen.
            for (int i = 0; i < 25 && !postedPlain(c, tag(account, thread)); i++) android.os.SystemClock.sleep(200);
            // And the shade takes it in after the system has it.
            android.os.SystemClock.sleep(700);
        }
        cancel(c, account, thread);
    }

    private static boolean postedPlain(Context c, String tag) {
        for (StatusBarNotification n : manager(c).getActiveNotifications()) {
            if (tag.equals(n.getTag()) && n.getNotification().actions == null) return true;
        }
        return false;
    }

    /** Takes away what was read or archived elsewhere. */
    static void clean(Context c, long account) {
        for (StatusBarNotification n : manager(c).getActiveNotifications()) {
            String tag = n.getTag();
            if (tag == null || !tag.startsWith("t" + account + "/")) continue;
            long thread = Long.parseLong(tag.substring(tag.indexOf('/') + 1));
            if (Store.number(Store.db(c), "SELECT COUNT(*) FROM msg m JOIN mbox b ON b.id=m.mbox WHERE b.role='inbox' "
                    + "AND m.account=? AND m.thread=? AND m.unread=1 AND m.hidden=0", account, thread) == 0) {
                cancel(c, account, thread);
            }
        }
    }

    static void removed(Context c, long account) {
        NotificationManager m = manager(c);
        for (StatusBarNotification n : m.getActiveNotifications()) {
            String tag = n.getTag();
            if (tag != null && (tag.startsWith("t" + account + "/") || tag.equals("g" + account))) {
                m.cancel(tag, n.getId());
            }
        }
        m.cancel("p" + account, 3);
        m.deleteNotificationChannel("mail" + account);
    }

    private static PendingIntent edit(Context c, long account) {
        Intent i = new Intent(c, AccountActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(ACCOUNT, account).setData(Uri.parse("bloodymail://account/" + account));
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE);
    }

    static void accountError(Context c, Account a, String error) {
        manager(c).notify("p" + a.id, 3, builder(c, PROBLEMS, a, R.string.channel_problems).setContentTitle(a.name)
                .setContentText(error).setStyle(new Notification.BigTextStyle().bigText(error))
                .setContentIntent(edit(c, a.id)).build());
    }

    static void fine(Context c, long account) {
        manager(c).cancel("p" + account, 3);
    }

    static void sendFailed(Context c, Account a, long out, boolean unsure) {
        String subject = Store.string(Store.db(c), "SELECT subject FROM outbox WHERE id=?", out);
        String text = c.getString(unsure ? R.string.send_unsure : R.string.send_failed,
                subject == null || subject.isEmpty() ? c.getString(R.string.no_subject) : subject);
        manager(c).notify("s" + out, 4, builder(c, PROBLEMS, a, R.string.channel_problems).setContentTitle(a.name)
                .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open(c, a.id, 0)).build());
    }

    /** A reply from a notification that could not be sent, and waits among the drafts. */
    static void kept(Context c, long account, String subject) {
        Account a = Store.account(c, account);
        if (a != null) accountError(c, a, c.getString(R.string.send_failed, subject));
    }

    static void sent(Context c, long out) {
        manager(c).cancel("s" + out, 4);
    }

    /** The one that stays while connections are kept open. */
    static Notification push(Context c) {
        manager(c);
        Intent main = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return new Notification.Builder(c, PUSH).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(c.getString(R.string.push_title))
                .setContentIntent(PendingIntent.getActivity(c, 0, main, PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true).setShowWhen(false).build();
    }
}
