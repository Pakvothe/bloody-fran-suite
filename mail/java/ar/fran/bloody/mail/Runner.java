package ar.fran.bloody.mail;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.ConnectivityManager;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Takes what waits on the phone to the server: actions first, in the order they were done, then the outbox. Everything
 * is read from the database, so it goes on after the process has died.
 */
final class Runner {
    private static boolean recovered;

    private Runner() {}

    /** Once per process, before anything new is queued: what was half done when the process died. */
    static synchronized void recover(Context c) {
        if (recovered) return;
        SQLiteDatabase d = Store.db(c);
        d.execSQL("UPDATE ops SET running=0");
        d.execSQL("UPDATE outbox SET state=" + SendFlow.recovered(SendFlow.CONNECTING) + " WHERE state="
                + SendFlow.CONNECTING);
        d.execSQL("UPDATE outbox SET state=" + SendFlow.recovered(SendFlow.DATA) + ", looks=0, nextAt="
                + (System.currentTimeMillis() + 20_000) + " WHERE state=" + SendFlow.DATA);
        for (long id : Store.numbers(d, "SELECT id FROM outbox WHERE state=?", SendFlow.STAGING)) {
            d.update("outbox", Store.values("state", SendFlow.FAILED, "error", c.getString(R.string.error_staging)),
                    "id=?", Store.strings(id));
            Account a = Store.account(c, Store.number(d, "SELECT account FROM outbox WHERE id=?", id));
            if (a != null) Notify.sendFailed(c, a, id, false);
        }
        File[] spills = Link.spill(c).listFiles();
        if (spills != null) for (File f : spills) f.delete();
        recovered = true;
    }

    /** When something of this account is next due, or 0 when nothing waits. */
    static long next(Context c, long account) {
        SQLiteDatabase d = Store.db(c);
        // An account whose password is wrong waits for a new one, not for the clock.
        String who = " AND account NOT IN (SELECT id FROM account WHERE badpass=1)"
                + (account == 0 ? "" : " AND account=" + account);
        // Actions go in order, so the first one decides.
        long op = Store.number(d, "SELECT MIN(t) FROM (SELECT nextAt AS t, MIN(id) FROM ops WHERE 1=1" + who
                + " GROUP BY account)");
        long out = Store.number(d, "SELECT MIN(MAX(nextAt, 1)) FROM outbox WHERE state IN (" + SendFlow.WAITING + ","
                + SendFlow.UNSURE + "," + SendFlow.ACCEPTED + ")" + who);
        return op == 0 ? out : out == 0 ? op : Math.min(op, out);
    }

    /** Does what is due for one account. Failures are kept on the rows; the caller only learns that there was one. */
    static void flush(Context c, long account) throws IOException {
        recover(c);
        Link link = Link.of(account);
        link.lock.lock();
        try {
            Account a = Store.account(c, account);
            // Offline nothing is tried, so no wait grows: the job runs when there is network again.
            if (a == null || Store.badPassword(c, account)
                    || c.getSystemService(ConnectivityManager.class).getActiveNetwork() == null) return;
            IOException first = null;
            try {
                ops(c, a, link);
            } catch (IOException e) {
                first = e;
            }
            try {
                outbox(c, a, link);
            } catch (IOException e) {
                if (first == null) first = e;
            }
            if (first != null) throw first;
        } finally {
            link.lock.unlock();
        }
    }

    // Actions

    private static final class Op {
        long id, mbox, validity, nextAt;
        int tries;
        String kind, uids, mids, arg, ids, prior;
    }

    private static Op firstOp(Context c, long account) {
        try (Cursor q = Store.db(c).rawQuery("SELECT id, mbox, validity, nextAt, tries, kind, uids, mids, arg, ids, "
                + "prior FROM ops WHERE account=? ORDER BY id LIMIT 1", Store.strings(account))) {
            if (!q.moveToFirst()) return null;
            Op o = new Op();
            o.id = q.getLong(0);
            o.mbox = q.getLong(1);
            o.validity = q.getLong(2);
            o.nextAt = q.getLong(3);
            o.tries = q.getInt(4);
            o.kind = q.getString(5);
            o.uids = q.getString(6);
            o.mids = q.getString(7);
            o.arg = q.getString(8);
            o.ids = q.getString(9);
            o.prior = q.getString(10);
            return o;
        }
    }

    private static void ops(Context c, Account a, Link link) throws IOException {
        SQLiteDatabase d = Store.db(c);
        for (Op op; (op = firstOp(c, a.id)) != null && op.nextAt <= System.currentTimeMillis();) {
            // From here on it cannot be undone.
            if (d.update("ops", Store.values("running", 1), "id=? AND running=0", Store.strings(op.id)) != 1) return;
            Op one = op;
            try {
                link.use(c, imap -> {
                    execute(c, a, imap, one);
                    return null;
                });
                d.delete("msg", "hidden=? AND hidden<>0", Store.strings(one.id));
                d.delete("ops", "id=?", Store.strings(one.id));
            } catch (Imap.BadLogin e) {
                d.update("ops", Store.values("running", 0), "id=?", Store.strings(one.id));
                throw e;
            } catch (Imap.Refused e) {
                if (!e.permanent) {
                    retryLater(d, one);
                    throw e;
                }
                Mail.revert(c, one.id, one.prior);
                d.delete("ops", "id=?", Store.strings(one.id));
                Store.error(c, a.id, c.getString(R.string.error_server, e.getMessage()));
            } catch (IOException | RuntimeException e) {
                retryLater(d, one);
                if (e instanceof IOException) throw (IOException) e;
                throw new IOException("Action failed", e);
            }
            Mail.changed();
        }
    }

    private static void retryLater(SQLiteDatabase d, Op op) {
        d.update("ops", Store.values("running", 0, "tries", op.tries + 1, "nextAt",
                System.currentTimeMillis() + SendFlow.delay(op.tries + 1)), "id=?", Store.strings(op.id));
    }

    private static void execute(Context c, Account a, Imap imap, Op op) throws IOException {
        Store.Box from = Store.box(c, op.mbox);
        if (from == null) return;
        Imap.Selected s = imap.select(from.name);
        String uids = op.uids;
        if (s.uidvalidity != op.validity) {
            // The server numbered everything again: find the messages by their Message-ID.
            List<Long> found = new ArrayList<>();
            for (String mid : op.mids.split("\n")) {
                // The search is for a piece of text: anything short of a whole id would find other mails.
                if (mid.matches("<[^<>\\s]+@[^<>\\s]+>")) found.addAll(imap.search(true, "HEADER Message-ID ", Imap.text(mid)));
            }
            uids = Names.set(found);
        }
        if (!uids.matches("[0-9:,]+")) return;
        switch (op.kind) {
            case "flag+": case "flag-":
                // The flag is one of ours, never text from outside.
                imap.run("UID STORE " + uids + " " + op.kind.charAt(4) + "FLAGS.SILENT (" + op.arg + ")");
                break;
            case "label+": case "label-":
                String sign = op.kind.substring(5);
                if (op.arg.equals("\\Inbox")) imap.run("UID STORE " + uids + " " + sign + "X-GM-LABELS.SILENT (\\Inbox)");
                else imap.run("UID STORE " + uids + " " + sign + "X-GM-LABELS.SILENT (", Imap.text(op.arg), ")");
                break;
            default:
                String to = op.arg;
                if (to.startsWith("role:")) {
                    String role = to.substring(5);
                    Store.Box b = Sync.need(c, a, imap, role.equals("archive") && a.gmail ? "all" : role,
                            role.equals("archive") ? "Archive" : role.equals("trash") ? "Trash"
                                    : role.equals("spam") ? "Junk" : null);
                    if (b == null) throw new Imap.Refused(c.getString(R.string.error_folder), true);
                    to = b.name;
                } else {
                    to = to.substring(5);
                }
                // Creating or listing may have changed what is selected.
                if (!from.name.equals(imap.selected())) imap.select(from.name);
                if (op.kind.equals("copy")) imap.run("UID COPY " + uids + " ", Imap.text(to));
                else imap.move(uids, to);
        }
    }

    // Outbox

    static File folder(Context c, long id) {
        return new File(c.getFilesDir(), "out/" + id);
    }

    static File eml(Context c, long id) {
        return new File(folder(c, id), "message.eml");
    }

    private static void outbox(Context c, Account a, Link link) throws IOException {
        SQLiteDatabase d = Store.db(c);
        List<Long> due = Store.numbers(d, "SELECT id FROM outbox WHERE account=? AND state IN (?,?,?) AND nextAt<=? "
                + "ORDER BY id", a.id, SendFlow.WAITING, SendFlow.UNSURE, SendFlow.ACCEPTED, System.currentTimeMillis());
        IOException failed = null;
        for (long id : due) {
            SendFlow.Item it = item(d, id);
            if (it == null) continue;
            String rcpt = Store.string(d, "SELECT rcpt FROM outbox WHERE id=?", id);
            int state;
            try {
                state = SendFlow.step(it, a.gmail, System.currentTimeMillis(),
                        () -> d.update("outbox", Store.values("state", SendFlow.CONNECTING), "id=? AND state=?",
                                Store.strings(id, SendFlow.WAITING)) == 1,
                        x -> save(d, x),
                        (x, beforeEnd) -> deliver(c, a, x, rcpt, beforeEnd),
                        sentBox(c, a, link));
            } catch (Smtp.BadLogin e) {
                Mail.badPassword(c, a);
                throw e;
            } catch (Imap.BadLogin e) {
                throw e;
            }
            if (state == SendFlow.DONE) {
                long thread = Store.number(d, "SELECT m.thread FROM outbox o JOIN msg m ON m.id=o.replyTo WHERE o.id=?", id);
                d.delete("outbox", "id=?", Store.strings(id));
                Mail.delete(folder(c, id));
                Notify.sent(c, id);
                Mail.answered(c, a.id, thread);
            } else if (state == SendFlow.FAILED || state == SendFlow.HELD) {
                Notify.sendFailed(c, a, id, state == SendFlow.HELD);
            } else if (it.state != SendFlow.DRAFT && it.error != null && failed == null) {
                failed = new IOException(it.error);
            }
            Mail.changed();
        }
        if (failed != null) throw failed;
    }

    private static SendFlow.Item item(SQLiteDatabase d, long id) {
        try (Cursor q = d.rawQuery("SELECT state, tries, looks, nextAt, error, mid FROM outbox WHERE id=?",
                Store.strings(id))) {
            if (!q.moveToFirst()) return null;
            SendFlow.Item it = new SendFlow.Item();
            it.id = id;
            it.state = q.getInt(0);
            it.tries = q.getInt(1);
            it.looks = q.getInt(2);
            it.nextAt = q.getLong(3);
            it.error = q.getString(4);
            it.messageId = q.getString(5);
            return it;
        }
    }

    private static void save(SQLiteDatabase d, SendFlow.Item it) {
        if (d.update("outbox", Store.values("state", it.state, "tries", it.tries, "looks", it.looks, "nextAt",
                it.nextAt, "error", it.error), "id=?", Store.strings(it.id)) != 1) {
            // Without the state on disk nothing may be sent.
            throw new IllegalStateException("Outbox row lost");
        }
    }

    private static void deliver(Context c, Account a, SendFlow.Item it, String rcpt, Runnable beforeEnd)
            throws IOException {
        File message = eml(c, it.id);
        String password = Vault.get(c, a.id);
        if (password == null) throw new Smtp.BadLogin("");
        if (!message.isFile() || rcpt == null || rcpt.isEmpty()) {
            throw new Smtp.Refused(554, c.getString(R.string.error_staging));
        }
        try (Smtp smtp = Smtp.open(a.smtpHost, a.smtpPort, a.address, password);
                InputStream in = new FileInputStream(message)) {
            smtp.send(a.address, java.util.Arrays.asList(rcpt.split("\n")), in, beforeEnd);
        }
    }

    private static SendFlow.SentBox sentBox(Context c, Account a, Link link) {
        return new SendFlow.SentBox() {
            @Override public boolean has(SendFlow.Item it) throws IOException {
                return link.use(c, imap -> {
                    List<Store.Box> look = new ArrayList<>();
                    Store.Box sent = Sync.need(c, a, imap, "sent", null);
                    if (sent != null) look.add(sent);
                    Store.Box all = a.gmail ? Store.role(c, a.id, "all") : null;
                    if (all != null) look.add(all);
                    // With nowhere to look nothing can be known.
                    if (look.isEmpty() && a.gmail) throw new Imap.Refused(c.getString(R.string.error_folder), true);
                    for (Store.Box b : look) {
                        imap.select(b.name);
                        if (!imap.search(true, "HEADER Message-ID ", Imap.text(it.messageId)).isEmpty()) return true;
                    }
                    return false;
                });
            }

            @Override public void append(SendFlow.Item it) throws IOException {
                link.use(c, imap -> {
                    Store.Box sent = Sync.need(c, a, imap, "sent", "Sent");
                    if (sent == null || !eml(c, it.id).isFile()) return null;
                    imap.select(sent.name);
                    if (imap.search(true, "HEADER Message-ID ", Imap.text(it.messageId)).isEmpty()) {
                        imap.append(sent.name, eml(c, it.id));
                    }
                    return null;
                });
            }
        };
    }
}
