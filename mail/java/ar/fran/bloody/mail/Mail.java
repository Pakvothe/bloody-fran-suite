package ar.fran.bloody.mail;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the screens use. {@link #accounts}, {@link #list}, {@link #thread}, {@link #labels}, {@link #outbox} and
 * {@link #openDraft} read the database and are called off the main thread; the rest can be called from it.
 */
final class Mail {
    static final int ARCHIVE = 0, TRASH = 1, SPAM = 2, INBOX = 3, READ = 4, UNREAD = 5, STAR = 6, UNSTAR = 7,
            LABEL = 8, UNLABEL = 9;
    /** For {@link #compose}. */
    static final int REPLY = 0, REPLY_ALL = 1, FORWARD = 2;
    static final long UNDO_SEND_MS = 10_000, UNDO_ACT_MS = 7_000;
    private static final int[] COLORS = {0xFFC8202C, 0xFF1F6FEB, 0xFF12805C, 0xFFB35C00, 0xFF7A3FB5, 0xFF00809D};

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Local changes, in the order they were asked for; files are copied apart so a big one delays nothing. */
    private static final ThreadPoolExecutor LOCAL = Link.pool(), STAGE = Link.pool(), OTHER = Link.pool();

    private Mail() {}

    private static void on(ThreadPoolExecutor thread, Runnable r) {
        thread.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                Log.w("mail", e);
            }
        });
    }

    // Watching

    private static final CopyOnWriteArrayList<Runnable> WATCHERS = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean TELLING = new AtomicBoolean();
    private static final Runnable TELL = () -> {
        TELLING.set(false);
        for (Runnable r : WATCHERS) r.run();
    };
    static volatile boolean listOnScreen;

    static void watch(Runnable r) { WATCHERS.addIfAbsent(r); }

    static void unwatch(Runnable r) { WATCHERS.remove(r); }

    /** Saved data changed; the watchers hear it once however many changes came together. */
    static void changed() {
        // Not put off by each new change, or a long sync would never be shown.
        if (TELLING.compareAndSet(false, true)) MAIN.postDelayed(TELL, 80);
    }

    /** The list calls this from onStart and onStop: nothing is notified while it is on screen. */
    static void showing(Context c, boolean list) {
        listOnScreen = list;
        if (!list) return;
        Context app = c.getApplicationContext();
        on(LOCAL, () -> {
            Runner.recover(app);
            schedule(app);
            for (Account a : Store.accounts(app)) {
                Notify.manager(app);
                if (Runner.next(app, a.id) > 0) kick(app, a.id, 0);
            }
        });
    }

    /** Puts the background work the accounts ask for in place: the service, the periodic job, or nothing. */
    static void schedule(Context c) {
        Context app = c.getApplicationContext();
        boolean instant = false;
        int minutes = 0;
        for (Account a : Store.accounts(app)) {
            boolean noIdle = a.notice == Account.INSTANT
                    && Store.number(Store.db(app), "SELECT noidle FROM account WHERE id=?", a.id) != 0;
            instant |= a.notice == Account.INSTANT && !noIdle;
            if (a.notice == Account.MIN15 || noIdle) minutes = 15;
            else if (a.notice == Account.MIN30 && minutes == 0) minutes = 30;
        }
        if (instant) {
            if (!Push.start(app) && minutes == 0) minutes = 15;
        } else {
            Push.stop(app);
        }
        Poll.periodic(app, minutes);
        long next = Runner.next(app, 0);
        if (next > 0) Poll.flush(app, next - System.currentTimeMillis());
    }

    static boolean shouldAskBattery(Context c) {
        boolean instant = false;
        for (Account a : Store.accounts(c)) instant |= a.notice == Account.INSTANT;
        return instant && !c.getSharedPreferences("settings", 0).getBoolean("askedBattery", false)
                && !c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName());
    }

    /** After the screen has explained why ({@code R.string.battery_why}); asked once. */
    static void askBattery(Activity a) {
        a.getSharedPreferences("settings", 0).edit().putBoolean("askedBattery", true).apply();
        try {
            a.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + a.getPackageName())));
        } catch (android.content.ActivityNotFoundException ignored) { /* some phones have no such screen */ }
    }

    // Errors

    static String sentence(Context c, Exception e) {
        if (e instanceof Imap.BadLogin || e instanceof Smtp.BadLogin) return c.getString(R.string.error_password);
        if (e instanceof Imap.Refused || e instanceof Smtp.Refused) {
            return c.getString(R.string.error_server, e.getMessage());
        }
        if (e instanceof javax.net.ssl.SSLException) return c.getString(R.string.error_secure);
        if (e instanceof java.net.UnknownHostException) return c.getString(R.string.error_host);
        return c.getString(R.string.error_network);
    }

    static void badPassword(Context c, Account a) {
        Account now = Store.account(c, a.id);
        if (now == null) return;
        boolean told = Store.badPassword(c, a.id);
        Store.db(c).update("account", Store.values("error", c.getString(R.string.error_password), "badpass", 1),
                "id=?", Store.strings(a.id));
        if (!told) Notify.accountError(c, now, c.getString(R.string.error_password));
        changed();
    }

    // Accounts

    static List<Account> accounts(Context c) { return Store.accounts(c); }

    /** The hosts to show before the person corrects them. */
    static Account guess(String address) {
        Account a = new Account();
        a.address = address.trim();
        a.imapHost = Names.imapHost(a.address);
        a.smtpHost = Names.smtpHost(a.address);
        a.imapPort = 993;
        a.smtpPort = 465;
        return a;
    }

    /** Signs in to both servers before saving anything. Empty hosts and zero ports are guessed. */
    static void add(Context c, String address, String password, String imapHost, int imapPort, String smtpHost,
            int smtpPort, Done<Account> done) {
        Context app = c.getApplicationContext();
        on(OTHER, () -> {
            Account a = guess(address);
            if (imapHost != null && !imapHost.trim().isEmpty()) a.imapHost = imapHost.trim();
            if (smtpHost != null && !smtpHost.trim().isEmpty()) a.smtpHost = smtpHost.trim();
            if (imapPort > 0) a.imapPort = imapPort;
            if (smtpPort > 0) a.smtpPort = smtpPort;
            try {
                if (!Names.address(a.address)) throw new Smtp.Refused(553, app.getString(R.string.error_address));
                for (Account other : Store.accounts(app)) {
                    if (other.address.equalsIgnoreCase(a.address)) {
                        answer(done, null, app.getString(R.string.error_twice));
                        return;
                    }
                }
                // Google shows app passwords in groups of four.
                String secret = a.imapHost.endsWith(".gmail.com") ? password.replaceAll("\\s", "") : password;
                Imap imap = Imap.open(a.imapHost, a.imapPort, a.address, secret, Link.spill(app));
                boolean kept = false;
                try {
                    Smtp.open(a.smtpHost, a.smtpPort, a.address, secret).close();
                    a.gmail = imap.has("X-GM-EXT-1");
                    int count = Store.accounts(app).size();
                    a.color = COLORS[count % COLORS.length];
                    a.name = a.address;
                    a.notice = Account.MIN15;
                    SQLiteDatabase d = Store.db(app);
                    a.id = d.insert("account", null, values(a));
                    try {
                        Vault.put(app, a.id, secret);
                        Sync.folders(app, a, imap);
                    } catch (IOException | RuntimeException e) {
                        Vault.forget(app, a.id);
                        Store.removeAccount(app, a.id);
                        throw e;
                    }
                    LISTED.add(a.id);
                    Link.of(a.id).adopt(a, imap);
                    kept = true;
                } finally {
                    if (!kept) imap.close();
                }
                Notify.channel(app, a);
                schedule(app);
                answer(done, a, null);
                changed();
                refresh(app, a.id, "inbox", null);
            } catch (IOException e) {
                answer(done, null, sentence(app, e));
            } catch (RuntimeException e) {
                Log.w("mail", e.getClass().getSimpleName());
                answer(done, null, app.getString(R.string.error_network));
            }
        });
    }

    /** A new app password for an account that has one that no longer works. */
    static void password(Context c, long id, String password, Done<Account> done) {
        Context app = c.getApplicationContext();
        on(OTHER, () -> {
            Account a = Store.account(app, id);
            if (a == null) return;
            String secret = a.gmail ? password.replaceAll("\\s", "") : password;
            try {
                Imap.open(a.imapHost, a.imapPort, a.address, secret, Link.spill(app)).close();
                Vault.put(app, id, secret);
                Store.error(app, id, null);
                Notify.fine(app, id);
                Link.of(id).forget();
                Store.db(app).update("outbox", Store.values("nextAt", 0), "account=? AND state=?",
                        Store.strings(id, SendFlow.WAITING));
                a.error = null;
                schedule(app);
                kick(app, id, 0);
                answer(done, a, null);
                changed();
            } catch (IOException e) {
                answer(done, null, sentence(app, e));
            }
        });
    }

    private static ContentValues values(Account a) {
        return Store.values("address", a.address, "name", a.name, "imapHost", a.imapHost, "imapPort", a.imapPort,
                "smtpHost", a.smtpHost, "smtpPort", a.smtpPort, "color", a.color, "notice", a.notice, "gmail", a.gmail,
                "allNotices", a.allNotices);
    }

    static void save(Context c, Account a) {
        Context app = c.getApplicationContext();
        ContentValues v = values(a);
        v.remove("address");
        v.remove("gmail");
        // New hosts may offer what the old ones did not.
        v.put("noidle", 0);
        on(LOCAL, () -> {
            Store.db(app).update("account", v, "id=?", Store.strings(a.id));
            Account now = Store.account(app, a.id);
            if (now == null) return;
            Notify.channel(app, now);
            schedule(app);
            changed();
        });
    }

    static void remove(Context c, long id) {
        Context app = c.getApplicationContext();
        on(LOCAL, () -> {
            Link link = Link.of(id);
            Push.forget(id);
            link.lock.lock();
            try {
                SQLiteDatabase d = Store.db(app);
                for (long out : Store.numbers(d, "SELECT id FROM outbox WHERE account=?", id)) {
                    delete(Runner.folder(app, out));
                }
                for (long m : Store.numbers(d, "SELECT id FROM msg WHERE account=?", id)) bodyFile(app, m).delete();
                for (long p : Store.numbers(d, "SELECT id FROM part WHERE message IN (SELECT id FROM msg WHERE "
                        + "account=?)", id)) Parts.cached(app, p).delete();
                Store.removeAccount(app, id);
                Vault.forget(app, id);
                Notify.removed(app, id);
            } finally {
                link.lock.unlock();
            }
            link.forget();
            schedule(app);
            changed();
        });
    }

    private static <T> void answer(Done<T> done, T value, String error) {
        if (done != null) MAIN.post(() -> done.done(value, error));
    }

    /** Waits for what was asked for so far to be on disk; not on the main thread. */
    static void settle() {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        on(LOCAL, done::countDown);
        try {
            done.await(8, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Lists

    private static boolean inboxLike(String box) {
        return box == null || box.equals("inbox") || Arrays.asList(Sync.CATEGORIES).contains(box);
    }

    /** The WHERE of the rows that belong to a list, on {@code msg m JOIN mbox b}. */
    private static String where(Context c, long account, String box, List<String> args) {
        StringBuilder w = new StringBuilder("m.hidden=0");
        if (account != 0) w.append(" AND m.account=").append(account);
        if (inboxLike(box)) {
            w.append(" AND b.role='inbox'");
            if ("primary".equals(box)) w.append(" AND (m.category IS NULL OR m.category='primary')");
            else if (!"inbox".equals(box)) {
                w.append(" AND m.category=?");
                args.add(box);
            }
        } else if (box.equals("starred")) {
            w.append(" AND m.starred=1 AND b.role NOT IN ('trash','spam')");
        } else if (box.equals("archive")) {
            w.append(" AND b.role IN ('all','archive')");
        } else if (box.startsWith("label:")) {
            w.append(" AND b.name=?");
            args.add(box.substring(6));
        } else {
            w.append(" AND b.role=?");
            args.add(box);
        }
        return w.toString();
    }

    /** Whether a message was sent by oneself: by its address, its folder, or Gmail's mark, which knows the other addresses. */
    private static final String MINE = "(b.role='sent' OR m.fromAddr=(SELECT address FROM account WHERE id=m.account) "
            + "COLLATE NOCASE OR instr(char(10) || lower(IFNULL(m.labels, '')), char(10) || '\\sent' || char(10))>0)";
    private static final String COLUMNS = "SELECT m.id, m.account, m.thread, m.gmid, m.mid, m.date, m.unread, m.starred, "
            + "m.files, m.fromName, m.fromAddr, m.subject, m.snippet, m.tos, m.draft, " + MINE + " ",
            ROW = COLUMNS + "FROM msg m JOIN mbox b ON b.id=m.mbox WHERE ";

    static List<Conv> list(Context c, long account, String box, int limit) {
        List<String> args = new ArrayList<>();
        String where = where(c, account, box, args);
        if (account == 0 && inboxLike(box)) {
            long date = floor(c)[0];
            if (date != 0) where += " AND m.date>=" + date;
        }
        List<String> twice = new ArrayList<>(args);
        twice.addAll(args);
        // The conversations first: reading every message to show the newest few takes long in a big mailbox.
        List<Conv> all = group(c, "WITH top AS (SELECT m.account a, m.thread t FROM msg m JOIN mbox b "
                + "ON b.id=m.mbox WHERE " + where + " GROUP BY 1, 2 ORDER BY MAX(m.date) DESC LIMIT " + limit + ") "
                + COLUMNS + "FROM top CROSS JOIN msg m ON m.account=top.a AND m.thread=top.t JOIN mbox b ON b.id=m.mbox "
                + "WHERE " + where + " ORDER BY m.date DESC", twice, box, limit);
        if (inboxLike(box)) whole(c, all);
        if (box.equals("drafts")) {
            try (Cursor q = Store.db(c).rawQuery("SELECT id, account, tos, subject, substr(body, 1, 200), updated FROM outbox WHERE "
                    + "state=" + SendFlow.DRAFT + (account != 0 ? " AND account=" + account : "")
                    + " ORDER BY updated DESC", null)) {
                while (q.moveToNext()) {
                    Conv v = new Conv();
                    v.id = -q.getLong(0);
                    v.account = q.getLong(1);
                    v.who = q.getString(2);
                    v.subject = q.getString(3);
                    v.snippet = q.getString(4);
                    v.date = q.getLong(5);
                    v.count = 1;
                    v.box = box;
                    all.add(v);
                }
            }
            all.sort((x, y) -> Long.compare(y.date, x.date));
        }
        return all;
    }

    private static List<Conv> group(Context c, String sql, List<String> args, String box, int limit) {
        Map<String, Conv> all = new LinkedHashMap<>();
        Map<Conv, LinkedHashSet<String>> who = new HashMap<>();
        Set<String> seen = new HashSet<>();
        boolean sent = "sent".equals(box) || "drafts".equals(box);
        try (Cursor q = Store.db(c).rawQuery(sql, args.toArray(new String[0]))) {
            while (q.moveToNext()) {
                long account = q.getLong(1), gmid = q.getLong(3);
                String key = account + "/" + q.getLong(2);
                Conv v = all.get(key);
                if (v == null) {
                    if (all.size() >= limit) continue;
                    v = new Conv();
                    v.account = account;
                    v.id = q.getLong(2);
                    v.date = q.getLong(5);
                    v.subject = q.getString(11);
                    v.snippet = q.getString(12);
                    v.box = box;
                    all.put(key, v);
                    who.put(v, new LinkedHashSet<>());
                }
                // The same message can be in two mailboxes.
                String mid = q.getString(4);
                if (!seen.add(account + "/" + (gmid != 0 ? "g" + gmid : mid.isEmpty() ? "r" + q.getLong(0) : mid))) {
                    continue;
                }
                v.count++;
                v.unread |= q.getInt(6) != 0;
                v.starred |= q.getInt(7) != 0;
                v.files |= q.getInt(8) != 0;
                String name = q.getString(9);
                if (sent) name = q.getString(13);
                else if (q.getInt(15) != 0) name = c.getString(R.string.me);
                if (!name.isEmpty()) who.get(v).add(name);
            }
        }
        for (Conv v : all.values()) {
            List<String> names = new ArrayList<>(who.get(v));
            Collections.reverse(names);
            v.who = String.join(", ", names);
        }
        return new ArrayList<>(all.values());
    }

    /** Counts one's own replies and what was archived too: a conversation is all of it, not what is in the inbox. */
    private static void whole(Context c, List<Conv> all) {
        if (all.isEmpty()) return;
        Map<String, Conv> by = new HashMap<>();
        List<Long> threads = new ArrayList<>();
        for (Conv v : all) {
            by.put(v.account + "/" + v.id, v);
            threads.add(v.id);
        }
        try (Cursor q = Store.db(c).rawQuery("SELECT m.account, m.thread, COUNT(DISTINCT CASE WHEN m.gmid!=0 THEN "
                + "'g' || m.gmid WHEN m.mid!='' THEN m.mid ELSE 'r' || m.id END), MAX(m.date), " + MINE + ", m.snippet FROM account a CROSS JOIN msg m ON "
                + "m.account=a.id JOIN mbox b ON b.id=m.mbox WHERE m.thread IN " + Store.in(threads) + " AND m.hidden=0 "
                + "AND m.draft=0 AND b.role NOT IN ('trash','spam','drafts') GROUP BY 1, 2", null)) {
            while (q.moveToNext()) {
                Conv v = by.get(q.getLong(0) + "/" + q.getLong(1));
                if (v == null) continue;
                v.count = Math.max(v.count, q.getInt(2));
                // With MAX, the other columns are those of the newest message.
                if (q.getInt(4) != 0) {
                    v.answered = true;
                    v.snippet = q.getString(5);
                }
            }
        }
    }

    static List<Label> labels(Context c, long account) {
        List<Label> all = new ArrayList<>();
        for (Store.Box b : Store.boxes(c, "account=?", account)) {
            if (b.role.equals("inbox")) continue;
            Label l = new Label();
            l.id = b.name;
            String name = Core.text(Core.UTF7, "d" + b.name);
            l.name = name == null ? b.name : name;
            if (l.name.startsWith("[Gmail]/") || l.name.startsWith("[Google Mail]/")) {
                l.name = l.name.substring(l.name.indexOf('/') + 1);
            }
            l.system = b.system;
            all.add(l);
        }
        return all;
    }

    private static final Set<Long> LISTED = Collections.synchronizedSet(new HashSet<>());

    /** Runs over one account or all, one at a time per account; {@code done} hears the first error. */
    private static void each(Context c, long account, AccountWork work, Done<Void> done) {
        each(c, account, false, work, done);
    }

    /** {@code inbox}: the work is looking at the inbox, which an account that waits for mail can do where it waits. */
    private static void each(Context c, long account, boolean inbox, AccountWork work, Done<Void> done) {
        Context app = c.getApplicationContext();
        on(OTHER, () -> {
            Runner.recover(app);
            List<Account> all = new ArrayList<>();
            for (Account a : Store.accounts(app)) if (account == 0 || a.id == account) all.add(a);
            if (all.isEmpty()) {
                answer(done, null, null);
                return;
            }
            AtomicInteger left = new AtomicInteger(all.size());
            String[] first = new String[1];
            for (Account a : all) {
                Link link = Link.of(a.id);
                link.later(() -> {
                    try {
                        SQLiteDatabase d = Store.db(app);
                        d.update("ops", Store.values("nextAt", 0), "account=? AND tries>0", Store.strings(a.id));
                        d.update("outbox", Store.values("nextAt", 0), "account=? AND state=? AND tries>0",
                                Store.strings(a.id, SendFlow.WAITING));
                        try {
                            Runner.flush(app, a.id);
                        } catch (IOException e) {
                            Poll.flush(app, 30_000);
                        }
                        boolean looked = inbox && Push.look(a.id);
                        if (!looked || !LISTED.contains(a.id)) link.use(app, imap -> {
                            // The list of folders rarely changes: what was asked for goes first.
                            boolean known = Store.role(app, a.id, "inbox") != null;
                            if (known && !looked) work.run(a, imap);
                            if (!LISTED.contains(a.id)) {
                                Sync.folders(app, a, imap);
                                LISTED.add(a.id);
                            }
                            if (!known && !looked) work.run(a, imap);
                            return null;
                        });
                    } catch (IOException e) {
                        synchronized (first) {
                            if (first[0] == null) first[0] = sentence(app, e);
                        }
                    } catch (RuntimeException e) {
                        Log.w("mail", e);
                        synchronized (first) {
                            if (first[0] == null) first[0] = app.getString(R.string.error_network);
                        }
                    } finally {
                        if (left.decrementAndGet() == 0) {
                            changed();
                            answer(done, null, first[0]);
                        }
                    }
                });
            }
        });
    }

    private interface AccountWork {
        void run(Account a, Imap imap) throws IOException;
    }

    /** The mailbox behind a list, for this account; null when it has none. */
    private static Store.Box mailbox(Context c, Account a, String box) {
        if (inboxLike(box)) return Store.role(c, a.id, "inbox");
        if (box.startsWith("label:")) {
            List<Store.Box> all = Store.boxes(c, "account=? AND name=?", a.id, box.substring(6));
            return all.isEmpty() ? null : all.get(0);
        }
        if (box.equals("starred")) return Store.role(c, a.id, "flagged");
        if (box.equals("archive")) return Store.role(c, a.id, a.gmail ? "all" : "archive");
        return Store.role(c, a.id, box);
    }

    static void refresh(Context c, long account, String box, Done<Void> done) {
        Context app = c.getApplicationContext();
        each(app, account, inboxLike(box), (a, imap) -> {
            Store.Box b = mailbox(app, a, box);
            if (b != null) Sync.box(app, a, imap, b);
            else if (box.equals("starred")) {
                // No mailbox of starred mail: ask the inbox for what is flagged.
                Sync.inbox(app, a, imap);
                Store.Box inbox = Store.role(app, a.id, "inbox");
                if (inbox != null) fetchMissing(app, a, imap, inbox, imap.search(true, "FLAGGED"), 100);
            }
        }, done);
    }

    /** Older mail; {@code done} hears whether the server has more after it. */
    static void more(Context c, long account, String box, Done<Boolean> done) {
        Context app = c.getApplicationContext();
        String category = Arrays.asList(Sync.CATEGORIES).contains(box) ? box : null;
        on(OTHER, () -> {
            // With all the accounts together, the one whose saved mail ends first is the one that holds the list back.
            long who = account != 0 || !inboxLike(box) ? account : floor(app)[1];
            if (who == 0 && account == 0 && inboxLike(box)) {
                answer(done, false, null);
                return;
            }
            AtomicBoolean left = new AtomicBoolean();
            each(app, who, (a, imap) -> {
                Store.Box b = mailbox(app, a, box);
                if (b != null && Sync.more(app, a, imap, b, a.gmail ? category : null)) left.set(true);
            }, (nothing, error) -> done.done(left.get() || account == 0 && inboxLike(box), error));
        });
    }

    /**
     * With several inboxes in one list: the date down to which all of them are saved, and the account that sets it;
     * zeros when all are whole. Older mail of the others would hide that some is missing in between.
     */
    private static long[] floor(Context c) {
        SQLiteDatabase d = Store.db(c);
        long[] floor = {0, 0};
        for (Store.Box b : Store.boxes(c, "role='inbox' AND uidnext>0 AND low>1")) {
            if (Store.number(d, "SELECT COUNT(*) FROM msg WHERE mbox=? AND uid>=?", b.id, b.low) >= b.state.total) continue;
            long date = Store.number(d, "SELECT date FROM msg WHERE mbox=? AND uid>=? ORDER BY uid LIMIT 1", b.id, b.low);
            if (date > floor[0]) floor = new long[]{date, b.account};
        }
        return floor;
    }

    /** The newest of these UIDs of the selected mailbox that are not saved; gives the row ids of all of them. */
    private static List<Long> fetchMissing(Context c, Account a, Imap imap, Store.Box b, List<Long> uids, int most)
            throws IOException {
        if (uids.isEmpty()) return new ArrayList<>();
        Collections.sort(uids);
        uids = new ArrayList<>(uids.subList(Math.max(0, uids.size() - most), uids.size()));
        SQLiteDatabase d = Store.db(c);
        if (b.state.uidnext == 0) {
            // Rows before the mailbox is synced: note the numbering they belong to.
            Imap.Selected now = imap.select(b.name);
            d.update("mbox", Store.values("uidvalidity", now.uidvalidity, "low", Math.max(1, now.uidnext)), "id=?",
                    Store.strings(b.id));
            b.state.uidvalidity = now.uidvalidity;
        }
        List<Long> missing = new ArrayList<>(uids);
        missing.removeAll(Store.numbers(d, "SELECT uid FROM msg WHERE mbox=? AND uid IN " + Store.in(uids), b.id));
        List<Long> added = new ArrayList<>();
        for (int i = 0; i < missing.size(); i += Sync.BATCH) {
            Sync.fetch(c, a, imap, b, true,
                    Names.set(missing.subList(i, Math.min(missing.size(), i + Sync.BATCH))), added);
        }
        return Store.numbers(d, "SELECT id FROM msg WHERE mbox=? AND uid IN " + Store.in(uids), b.id);
    }

    /** Called back twice: with what the phone has, then with the server's results added. */
    static void search(Context c, long account, String text, Done<List<Conv>> done) {
        Context app = c.getApplicationContext();
        List<Long> found = Collections.synchronizedList(new ArrayList<>());
        on(LOCAL, () -> {
            String like = "%" + Sync.fold(text).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            SQLiteDatabase d = Store.db(app);
            found.addAll(Store.numbers(d, "SELECT m.id FROM msg m JOIN mbox b ON b.id=m.mbox WHERE m.hidden=0 AND "
                    + "b.role NOT IN ('trash','spam') AND m.search LIKE ? ESCAPE '\\'"
                    + (account != 0 ? " AND m.account=" + account : "") + " ORDER BY m.date DESC LIMIT 200", like));
            answer(done, byRows(app, found), null);
            each(app, account, (a, imap) -> {
                List<Store.Box> look = new ArrayList<>();
                for (String role : a.gmail ? new String[]{"all"} : new String[]{"inbox", "sent", "archive"}) {
                    Store.Box b = Store.role(app, a.id, role);
                    if (b != null) look.add(b);
                }
                if (look.isEmpty()) look.add(Store.role(app, a.id, "inbox"));
                for (Store.Box b : look) {
                    if (b == null) continue;
                    Imap.Selected now = imap.select(b.name);
                    if (b.state.uidvalidity != 0 && now.uidvalidity != b.state.uidvalidity) Sync.box(app, a, imap, b);
                    List<Long> uids;
                    if (a.gmail) {
                        uids = imap.search(true, "CHARSET UTF-8 X-GM-RAW ", Imap.text(text));
                    } else {
                        try {
                            uids = imap.search(true, "CHARSET UTF-8 TEXT ", Imap.text(text));
                        } catch (Imap.Refused e) {
                            uids = imap.search(true, "TEXT ", Imap.text(text));
                        }
                    }
                    found.addAll(fetchMissing(app, a, imap, b, uids, 100));
                }
            }, (nothing, error) -> on(LOCAL, () -> answer(done, byRows(app, found), error)));
        });
    }

    private static List<Conv> byRows(Context c, List<Long> ids) {
        List<Long> copy;
        synchronized (ids) {
            copy = new ArrayList<>(ids);
        }
        return group(c, ROW + "m.id IN " + Store.in(copy) + " ORDER BY m.date DESC", new ArrayList<>(), null, 200);
    }

    // One conversation

    private static final Map<String, Long> COMPLETED = new HashMap<>();

    static List<Message> thread(Context c, long account, long thread) {
        if (thread < 0) return draftMessage(c, -thread);
        SQLiteDatabase d = Store.db(c);
        Map<String, Message> all = new LinkedHashMap<>();
        List<Message> binned = new ArrayList<>();
        try (Cursor q = d.rawQuery("SELECT m.id, m.gmid, m.mid, m.fromName, m.fromAddr, m.tos, m.cc, m.replyTo, "
                + "m.subject, m.snippet, m.refs, m.date, m.unread, m.starred, m.draft, m.html, m.unsub, b.role, " + MINE + " FROM "
                + "msg m JOIN mbox b ON b.id=m.mbox WHERE m.account=? AND m.thread=? AND m.hidden=0 ORDER BY "
                + "CASE b.role WHEN 'inbox' THEN 0 WHEN 'sent' THEN 1 WHEN 'all' THEN 3 ELSE 2 END",
                Store.strings(account, thread))) {
            while (q.moveToNext()) {
                Message m = new Message();
                m.id = q.getLong(0);
                m.account = account;
                m.thread = thread;
                m.messageId = q.getString(2);
                m.fromName = q.getString(3);
                m.from = q.getString(4);
                m.to = q.getString(5);
                m.cc = q.getString(6);
                m.replyTo = q.getString(7);
                m.subject = q.getString(8);
                m.snippet = q.getString(9);
                m.references = q.getString(10);
                m.date = q.getLong(11);
                m.unread = q.getInt(12) != 0;
                m.starred = q.getInt(13) != 0;
                m.draft = q.getInt(14) != 0;
                m.html = q.getInt(15) != 0;
                m.unsubscribe = q.getString(16);
                m.bodyReady = bodyFile(c, m.id).exists();
                long gmid = q.getLong(1);
                String key = gmid != 0 ? "g" + gmid : m.messageId.isEmpty() ? "r" + m.id : m.messageId;
                String role = q.getString(17);
                m.mine = q.getInt(18) != 0;
                if (role.equals("trash") || role.equals("spam")) binned.add(m);
                else if (!all.containsKey(key)) all.put(key, m);
                else all.get(key).mine |= m.mine;
            }
        }
        List<Message> list = all.isEmpty() ? binned : new ArrayList<>(all.values());
        list.sort((x, y) -> Long.compare(x.date, y.date));
        for (Message m : list) m.files = files(c, m.id);
        complete(c.getApplicationContext(), account, thread);
        return list;
    }

    private static List<Part> files(Context c, long message) {
        List<Part> all = new ArrayList<>();
        try (Cursor q = Store.db(c).rawQuery("SELECT id, name, mime, size, cid FROM part WHERE message=? AND show=0 "
                + "ORDER BY id", Store.strings(message))) {
            while (q.moveToNext()) {
                Part p = new Part();
                p.id = q.getLong(0);
                p.message = message;
                p.name = q.getString(1);
                p.mime = q.getString(2);
                p.size = q.getLong(3);
                p.cid = q.getString(4);
                all.add(p);
            }
        }
        return all;
    }

    /** Gmail knows the whole conversation, also what was sent or archived: brought once every few minutes. */
    private static void complete(Context c, long account, long thread) {
        Account a = Store.account(c, account);
        if (a == null || !a.gmail) return;
        long now = System.currentTimeMillis();
        synchronized (COMPLETED) {
            Long last = COMPLETED.get(account + "/" + thread);
            if (last != null && now - last < 120_000) return;
            COMPLETED.put(account + "/" + thread, now);
        }
        Link link = Link.of(account);
        // A moment later, so that the text of the message being opened, asked for next, goes before.
        MAIN.postDelayed(() -> link.later(() -> {
            try {
                link.use(c, imap -> {
                    Store.Box all = Store.role(c, account, "all");
                    if (all == null) return null;
                    Imap.Selected s = imap.select(all.name);
                    if (all.state.uidvalidity != 0 && all.state.uidvalidity != s.uidvalidity) return null;
                    long before = Store.number(Store.db(c), "SELECT COUNT(*) FROM msg WHERE mbox=?", all.id);
                    fetchMissing(c, a, imap, all,
                            imap.search(true, "X-GM-THRID " + Long.toUnsignedString(thread)), 100);
                    if (Store.number(Store.db(c), "SELECT COUNT(*) FROM msg WHERE mbox=?", all.id) != before) changed();
                    return null;
                });
            } catch (IOException e) {
                // Offline: what is saved is shown.
                synchronized (COMPLETED) {
                    COMPLETED.remove(account + "/" + thread);
                }
            }
        }), 700);
    }

    /** A reply that has just left is part of its conversation: brought now, so that it is seen there and in the list. */
    static void answered(Context c, long account, long thread) {
        if (thread == 0) return;
        synchronized (COMPLETED) {
            COMPLETED.remove(account + "/" + thread);
        }
        complete(c.getApplicationContext(), account, thread);
    }

    static File bodyFile(Context c, long message) {
        File d = new File(c.getCacheDir(), "bodies");
        d.mkdirs();
        return new File(d, Long.toString(message));
    }

    static void body(Context c, Message message, Done<Body> done) {
        Context app = c.getApplicationContext();
        Link link = Link.of(message.account);
        Runnable read = () -> {
            Body b = readBody(app, message.id);
            answer(done, b, b == null ? app.getString(R.string.error_network) : null);
        };
        on(LOCAL, () -> {
            if (bodyFile(app, message.id).exists()) {
                read.run();
                return;
            }
            link.later(() -> {
                try {
                    link.use(app, imap -> {
                        fetchBody(app, imap, message.id);
                        return null;
                    });
                    changed();
                    read.run();
                } catch (IOException e) {
                    answer(done, null, sentence(app, e));
                }
            });
        });
    }

    private static void fetchBody(Context c, Imap imap, long message) throws IOException {
        SQLiteDatabase d = Store.db(c);
        Store.Box b = Store.box(c, Store.number(d, "SELECT mbox FROM msg WHERE id=?", message));
        if (b == null) throw new IOException("Gone");
        long uid = Store.number(d, "SELECT uid FROM msg WHERE id=?", message);
        Sync.body(c, imap, b, message, uid);
    }

    private static Body readBody(Context c, long message) {
        File f = bodyFile(c, message);
        try {
            byte[] all = java.nio.file.Files.readAllBytes(f.toPath());
            if (all.length == 0) return null;
            f.setLastModified(System.currentTimeMillis());
            Body b = new Body();
            byte[] content = Arrays.copyOfRange(all, 1, all.length);
            if (all[0] == 'h') {
                byte[] safe = Core.run(Core.HTML, content);
                if (safe != null && safe.length > 0) {
                    b.html = true;
                    b.remote = safe[0] == '1';
                    b.text = new String(safe, 1, safe.length - 1, StandardCharsets.UTF_8);
                    return b;
                }
            }
            // HTML that could not be cleaned is shown as plain text, never run.
            b.text = new String(content, StandardCharsets.UTF_8);
            return b;
        } catch (IOException e) {
            return null;
        }
    }

    /** Oldest out until the folder is under {@code most} bytes. */
    static void prune(File folder, long most, File keep) {
        File[] all = folder.listFiles();
        if (all == null) return;
        long total = 0;
        for (File f : all) total += f.length();
        if (total <= most) return;
        Arrays.sort(all, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
        for (File f : all) {
            if (total <= most) break;
            if (f.equals(keep)) continue;
            total -= f.length();
            f.delete();
        }
    }

    static void delete(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File x : inside) delete(x);
        f.delete();
    }

    static void file(Context c, Part part, Done<Uri> done) {
        Context app = c.getApplicationContext();
        on(LOCAL, () -> {
            if (Parts.cached(app, part.id).isFile()) {
                answer(done, Parts.part(app, part.id), null);
                return;
            }
            long account = Store.number(Store.db(app), "SELECT account FROM msg WHERE id=?", part.message);
            Link link = Link.of(account);
            link.later(() -> {
                try {
                    link.use(app, imap -> {
                        download(app, imap, part.id);
                        return null;
                    });
                    answer(done, Parts.part(app, part.id), null);
                } catch (IOException e) {
                    answer(done, null, sentence(app, e));
                }
            });
        });
    }

    private static void download(Context c, Imap imap, long part) throws IOException {
        SQLiteDatabase d = Store.db(c);
        String section, encoding;
        long mbox, uid;
        try (Cursor q = d.rawQuery("SELECT p.section, p.encoding, m.mbox, m.uid FROM part p JOIN msg m ON "
                + "m.id=p.message WHERE p.id=?", Store.strings(part))) {
            if (!q.moveToFirst()) throw new IOException("Gone");
            section = q.getString(0);
            encoding = q.getString(1);
            mbox = q.getLong(2);
            uid = q.getLong(3);
        }
        Store.Box b = Store.box(c, mbox);
        if (b == null || !section.matches("[0-9.]{1,40}")) throw new IOException("Gone");
        if (imap.select(b.name).uidvalidity != b.state.uidvalidity && b.state.uidvalidity != 0) {
            throw new IOException("Changed");
        }
        File to = Parts.cached(c, part), tmp = new File(to.getPath() + ".tmp");
        boolean got = false;
        for (Imap.Fetched f : imap.fetch(true, Long.toString(uid), "(UID BODY.PEEK[" + section + "])")) {
            Object value = f.starting("BODY[");
            if (!(value instanceof byte[])) continue;
            File spilled = f.file(value);
            try (InputStream in = spilled != null ? new FileInputStream(spilled)
                    : new java.io.ByteArrayInputStream((byte[]) value)) {
                Codec.decode(in, encoding, tmp);
                got = true;
            } finally {
                if (spilled != null) spilled.delete();
            }
        }
        if (!got || !tmp.renameTo(to)) throw new IOException("The attachment is no longer there");
        prune(to.getParentFile(), 100L << 20, to);
    }

    // Actions

    private static long lastToken;

    private static synchronized long token() {
        return lastToken = Math.max(System.currentTimeMillis(), lastToken + 1);
    }

    /** Rows with an action still waiting: what the server says about them is old. */
    static Set<Long> pending(Context c, long account) {
        Set<Long> all = new HashSet<>();
        try (Cursor q = Store.db(c).rawQuery("SELECT ids FROM ops WHERE account=?", Store.strings(account))) {
            while (q.moveToNext()) for (String id : q.getString(0).split(",")) all.add(Long.parseLong(id));
        }
        return all;
    }

    private static final class Row {
        long id, mbox, uid, gmid;
        boolean unread, starred;
        String role, box, mid;
    }

    static long act(Context c, List<Conv> conversations, int action, String label) {
        Context app = c.getApplicationContext();
        long token = token();
        List<Conv> all = new ArrayList<>(conversations);
        on(LOCAL, () -> {
            Runner.recover(app);
            Set<Long> accounts = new HashSet<>();
            SQLiteDatabase d = Store.db(app);
            d.beginTransaction();
            try {
                for (Conv v : all) {
                    if (v.id < 0) {
                        if (action == TRASH) discard(app, -v.id);
                        continue;
                    }
                    apply(app, v, action, label, token);
                    accounts.add(v.account);
                    if (action != UNREAD && action != STAR && action != UNSTAR && action != LABEL) {
                        Notify.cancel(app, v.account, v.id);
                    }
                }
                d.setTransactionSuccessful();
            } finally {
                d.endTransaction();
            }
            changed();
            for (long account : accounts) kick(app, account, UNDO_ACT_MS);
        });
        return token;
    }

    private static List<Row> rows(Context c, Conv v) {
        List<Row> all = new ArrayList<>();
        try (Cursor q = Store.db(c).rawQuery("SELECT m.id, m.mbox, m.uid, m.gmid, m.unread, m.starred, b.role, "
                + "b.name, m.mid FROM msg m JOIN mbox b ON b.id=m.mbox WHERE m.account=? AND m.thread=? AND "
                + "m.hidden=0 ORDER BY m.date", Store.strings(v.account, v.id))) {
            while (q.moveToNext()) {
                Row r = new Row();
                r.id = q.getLong(0);
                r.mbox = q.getLong(1);
                r.uid = q.getLong(2);
                r.gmid = q.getLong(3);
                r.unread = q.getInt(4) != 0;
                r.starred = q.getInt(5) != 0;
                r.role = q.getString(6);
                r.box = q.getString(7);
                r.mid = q.getString(8);
                all.add(r);
            }
        }
        return all;
    }

    /** The rows of a conversation that the list it was shown in is about. */
    private static List<Row> source(List<Row> all, String box) {
        List<Row> some = new ArrayList<>();
        for (Row r : all) {
            boolean in;
            if (inboxLike(box)) in = r.role.equals("inbox");
            else if (box.startsWith("label:")) in = r.box.equals(box.substring(6));
            else if (box.equals("starred")) in = r.starred;
            else if (box.equals("archive")) in = r.role.equals("all") || r.role.equals("archive");
            else in = r.role.equals(box);
            if (in) some.add(r);
        }
        if (some.isEmpty() && box == null) {
            for (Row r : all) if (!r.role.equals("trash") && !r.role.equals("spam")) some.add(r);
            if (some.isEmpty()) return all;
        }
        return some;
    }

    private static void apply(Context c, Conv v, int action, String label, long token) {
        Account a = Store.account(c, v.account);
        if (a == null) return;
        List<Row> all = rows(c, v), rows = source(all, v.box);
        if (rows.isEmpty()) return;
        switch (action) {
            case READ: case UNREAD: {
                boolean unread = action == UNREAD;
                List<Row> some = new ArrayList<>();
                if (unread) some.add(rows.get(rows.size() - 1));
                else for (Row r : rows) if (r.unread) some.add(r);
                queue(c, a, some, unread ? "flag-" : "flag+", "\\Seen", token, false);
                mark(c, a, some, "unread", unread);
                break;
            }
            case STAR: case UNSTAR: {
                boolean star = action == STAR;
                List<Row> some = new ArrayList<>();
                if (star) some.add(rows.get(rows.size() - 1));
                else for (Row r : rows) if (r.starred) some.add(r);
                queue(c, a, some, star ? "flag+" : "flag-", "\\Flagged", token, false);
                mark(c, a, some, "starred", star);
                break;
            }
            case ARCHIVE: {
                List<Row> inbox = new ArrayList<>();
                for (Row r : all) if (r.role.equals("inbox")) inbox.add(r);
                if (!inbox.isEmpty()) queue(c, a, inbox, "move", "role:archive", token, true);
                else if (a.gmail) queue(c, a, rows, "label-", "\\Inbox", token, false);
                break;
            }
            case TRASH: case SPAM: {
                String to = action == TRASH ? "trash" : "spam";
                List<Row> some = new ArrayList<>();
                for (Row r : rows) if (!r.role.equals(to)) some.add(r);
                queue(c, a, some, "move", "role:" + to, token, true);
                break;
            }
            case INBOX: {
                List<Row> some = new ArrayList<>();
                for (Row r : rows) if (!r.role.equals("inbox")) some.add(r);
                Store.Box inbox = Store.role(c, a.id, "inbox");
                if (inbox == null) break;
                if (a.gmail && !some.isEmpty() && some.get(0).role.equals("all")) {
                    queue(c, a, some, "label+", "\\Inbox", token, false);
                } else {
                    queue(c, a, some, "move", "name:" + inbox.name, token, true);
                }
                break;
            }
            case LABEL: case UNLABEL: {
                if (label == null) break;
                boolean add = action == LABEL;
                if (a.gmail) {
                    boolean leaves = !add && ("label:" + label).equals(v.box);
                    queue(c, a, rows, add ? "label+" : "label-", label, token, leaves);
                } else if (add) {
                    queue(c, a, rows, "copy", "name:" + label, token, false);
                } else {
                    List<Row> some = new ArrayList<>();
                    for (Row r : all) if (r.box.equals(label)) some.add(r);
                    queue(c, a, some, "move", "role:archive", token, true);
                }
                break;
            }
            default:
        }
    }

    private static void mark(Context c, Account a, List<Row> rows, String column, boolean value) {
        SQLiteDatabase d = Store.db(c);
        for (Row r : rows) {
            d.update("msg", Store.values(column, value), "id=?", Store.strings(r.id));
            if (r.gmid != 0) {
                d.update("msg", Store.values(column, value), "account=? AND gmid=?", Store.strings(a.id, r.gmid));
            }
        }
    }

    /** One queued action per mailbox, with what undo needs; {@code hide} takes the rows off the lists now. */
    private static void queue(Context c, Account a, List<Row> rows, String kind, String arg, long token, boolean hide) {
        Map<Long, List<Row>> boxes = new LinkedHashMap<>();
        for (Row r : rows) boxes.computeIfAbsent(r.mbox, k -> new ArrayList<>()).add(r);
        SQLiteDatabase d = Store.db(c);
        for (Map.Entry<Long, List<Row>> e : boxes.entrySet()) {
            List<Long> uids = new ArrayList<>();
            StringBuilder ids = new StringBuilder(), prior = new StringBuilder(), mids = new StringBuilder();
            for (Row r : e.getValue()) {
                uids.add(r.uid);
                ids.append(ids.length() == 0 ? "" : ",").append(r.id);
                prior.append(r.id).append(':').append(r.unread ? 1 : 0).append(':').append(r.starred ? 1 : 0)
                        .append(' ');
                mids.append(r.mid.replace('\n', ' ')).append('\n');
            }
            Store.Box b = Store.box(c, e.getKey());
            if (b == null) continue;
            long op = d.insert("ops", null, Store.values("token", token, "account", a.id, "mbox", b.id, "validity",
                    b.state.uidvalidity, "kind", kind, "uids", Names.set(uids), "mids", mids.toString(), "arg", arg,
                    "ids", ids.toString(), "prior", prior.toString().trim(), "nextAt",
                    System.currentTimeMillis() + UNDO_ACT_MS));
            if (!hide) continue;
            for (Row r : e.getValue()) {
                d.update("msg", Store.values("hidden", op), "id=?", Store.strings(r.id));
                // Trash and spam take Gmail's message out of every folder; archiving or a label does not.
                if (r.gmid != 0 && (arg.equals("role:trash") || arg.equals("role:spam"))) {
                    d.update("msg", Store.values("hidden", op), "account=? AND gmid=? AND hidden=0",
                            Store.strings(a.id, r.gmid));
                }
            }
        }
    }

    /** Puts the rows of an action back as they were. */
    static void revert(Context c, long op, String prior) {
        SQLiteDatabase d = Store.db(c);
        // Copies of the same message hidden with it come back too.
        d.update("msg", Store.values("hidden", 0), "hidden=? AND hidden<>0", Store.strings(op));
        for (String one : prior.split(" ")) {
            String[] f = one.split(":");
            if (f.length == 3) d.update("msg", Store.values("unread", f[1].equals("1"), "starred", f[2].equals("1")),
                    "id=?", Store.strings(f[0]));
        }
    }

    /** Only what has not gone to the server yet. */
    static void undo(Context c, long token) {
        Context app = c.getApplicationContext();
        on(LOCAL, () -> {
            SQLiteDatabase d = Store.db(app);
            d.beginTransaction();
            try {
                Map<Long, String> ops = new LinkedHashMap<>();
                try (Cursor q = d.rawQuery("SELECT id, prior FROM ops WHERE token=? AND running=0 ORDER BY id DESC",
                        Store.strings(token))) {
                    while (q.moveToNext()) ops.put(q.getLong(0), q.getString(1));
                }
                for (Map.Entry<Long, String> e : ops.entrySet()) {
                    if (d.delete("ops", "id=? AND running=0", Store.strings(e.getKey())) == 1) {
                        revert(app, e.getKey(), e.getValue());
                    }
                }
                d.setTransactionSuccessful();
            } finally {
                d.endTransaction();
            }
            changed();
        });
    }

    // The queue

    private static final Map<Long, Runnable> KICKS = new HashMap<>();

    /** Sends what waits in {@code delay} ms, with a job behind it in case the process does not last. */
    static void kick(Context c, long account, long delay) {
        Context app = c.getApplicationContext();
        Poll.flush(app, delay);
        Runnable r = () -> Link.of(account).later(() -> {
            try {
                Runner.flush(app, account);
            } catch (IOException e) {
                Poll.flush(app, 30_000);
            }
        });
        MAIN.post(() -> {
            Runnable before = KICKS.put(account, r);
            if (before != null) MAIN.removeCallbacks(before);
            MAIN.postDelayed(r, delay + 100);
        });
    }

    // Writing

    private static List<Core.Record> addresses(String typed) {
        if (typed == null || typed.trim().isEmpty()) return new ArrayList<>();
        return Core.records(Core.run(Core.ADDRESSES, typed.getBytes(StandardCharsets.UTF_8)));
    }

    /** Why it cannot be sent, as a sentence, or null. */
    static String problem(Context c, Out out) {
        int valid = 0;
        for (String field : new String[]{out.to, out.cc, out.bcc}) {
            for (Core.Record r : addresses(field)) {
                String v = r.text();
                String address = v.substring(v.indexOf('\0') + 1);
                if (r.tag != 1 || !Names.address(address)) {
                    return c.getString(R.string.error_bad_address, v.replace('\0', ' ').trim());
                }
                valid++;
            }
        }
        return valid == 0 ? c.getString(R.string.error_no_recipient) : null;
    }

    /** Saves a draft on the phone and gives its id, also set in {@code out}. */
    static long draft(Context c, Out out) {
        return stage(c, out, SendFlow.DRAFT);
    }

    /** Queues it, to leave in ten seconds or when there is network. -1 when {@link #problem} says why not. */
    static long send(Context c, Out out) {
        if (problem(c, out) != null) return -1;
        return stage(c, out, SendFlow.STAGING);
    }

    /** A file to attach, as far as its provider told: opened while the screen still may read it. */
    private static final class Source {
        ParcelFileDescriptor file;
        String name, mime;
        /** It came through a pipe, which is not kept waiting: ask again when it is to be copied. */
        boolean again;
    }

    /** One line of a draft's list of files, and where its bytes come from when there is no copy of them yet. */
    private static final class Planned {
        String name, mime, display;
        Uri uri;
        FutureTask<Source> from;

        String line(Source s) {
            String type = s != null && s.mime != null ? s.mime : mime;
            String shown = s != null && s.name != null ? Names.safe(s.name) : display;
            if (type == null || !type.matches("[\\w.+-]+/[\\w.+-]+")) type = "application/octet-stream";
            return name + "\t" + type + "\t" + shown + "\n";
        }
    }

    private static final ThreadPoolExecutor OPEN = Link.pool();
    private static final Map<Uri, FutureTask<Source>> HELD = new java.util.concurrent.ConcurrentHashMap<>();

    private static FutureTask<Source> opening(Context app, Uri uri, boolean ahead) {
        FutureTask<Source> t = new FutureTask<>(() -> {
            Source s = new Source();
            try {
                // Only what a provider lends: a file: path could name this app's own database.
                if (!"content".equals(uri.getScheme())) return s;
                s.mime = app.getContentResolver().getType(uri);
                try (Cursor q = app.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null,
                        null, null)) {
                    if (q != null && q.moveToFirst()) s.name = q.getString(0);
                }
                s.file = app.getContentResolver().openFileDescriptor(uri, "r");
                // What writes into a pipe may give up before anybody reads it.
                if (ahead && s.file != null && s.file.getStatSize() < 0) {
                    close(s);
                    s.file = null;
                    s.again = true;
                }
            } catch (IOException | RuntimeException e) {
                Log.w("mail", e.getClass().getSimpleName());
            }
            return s;
        });
        OPEN.execute(t);
        return t;
    }

    private static Source opened(FutureTask<Source> t) {
        try {
            return t.get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException | java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException e) {
            return null;
        }
    }

    private static void close(Source s) {
        if (s == null || s.file == null) return;
        try {
            s.file.close();
        } catch (IOException ignored) { /* only read from */ }
    }

    /** Opens a file as soon as it is attached, so that saving the draft has nothing to ask of another app. */
    static void hold(Context c, Uri uri) {
        Context app = c.getApplicationContext();
        HELD.computeIfAbsent(uri, u -> opening(app, u, true));
    }

    static void release(List<Uri> uris) {
        for (Uri uri : uris) {
            FutureTask<Source> t = HELD.remove(uri);
            if (t != null) OPEN.execute(() -> close(opened(t)));
        }
    }

    /** The name a source's copy has in a draft: the same source, the same copy. */
    private static String named(Context c, long id, Uri uri) {
        List<String> path = uri.getPathSegments();
        if (path.size() == 3 && path.get(2).matches("[0-9a-f]{32}")
                && uri.equals(Parts.draft(c, id, path.get(2)))) {
            return path.get(2);
        }
        try {
            byte[] sum = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(uri.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 16; i++) s.append(String.format("%02x", sum[i] & 255));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Writes the text and the list of files at once; the files are copied on their own thread. A file is in the list
     * before it is copied, so a message can never be built without one the person attached: it fails instead.
     */
    private static long stage(Context c, Out out, int state) {
        Context app = c.getApplicationContext();
        Runner.recover(app);
        SQLiteDatabase d = Store.db(app);
        ContentValues v = Store.values("account", out.account, "state", state, "tos", out.to, "cc", out.cc, "bcc",
                out.bcc, "subject", out.subject, "body", out.body, "replyTo", out.replyTo, "forward", out.forward,
                "error", null, "updated", System.currentTimeMillis());
        if (out.replyTo != 0 && !out.forward) {
            try (Cursor q = d.rawQuery("SELECT mid, refs, inreply FROM msg WHERE id=?", Store.strings(out.replyTo))) {
                if (q.moveToFirst() && !q.getString(0).isEmpty()) {
                    String before = q.getString(1).isEmpty() ? q.getString(2) : q.getString(1);
                    v.put("inreply", q.getString(0));
                    v.put("refs", (before + " " + q.getString(0)).trim());
                }
            }
        }
        boolean fresh = out.id == 0 || d.update("outbox", v, "id=? AND state IN (?,?,?)",
                Store.strings(out.id, SendFlow.DRAFT, SendFlow.FAILED, SendFlow.HELD)) == 0;
        if (fresh) {
            if (out.id != 0 && Store.number(d, "SELECT id FROM outbox WHERE id=?", out.id) != 0) {
                // Already on its way: nothing is changed or sent twice.
                return out.id;
            }
            out.id = d.insert("outbox", null, v);
        }
        long id = out.id;
        // What was built before an undo is old: "try again" must never send it.
        Runner.eml(app, id).delete();
        Map<String, String[]> had = new HashMap<>();
        String before = Store.string(d, "SELECT files FROM outbox WHERE id=?", id);
        for (String line : (before == null ? "" : before).split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length == 3) had.put(f[0], f);
        }
        List<Planned> plan = new ArrayList<>();
        StringBuilder files = new StringBuilder();
        for (Uri uri : out.files) {
            Planned p = new Planned();
            p.name = named(app, id, uri);
            String[] old = had.get(p.name);
            p.mime = old != null ? old[1] : null;
            p.display = old != null ? old[2] : Names.safe(uri.getLastPathSegment());
            FutureTask<Source> held = HELD.remove(uri);
            if (new File(Runner.folder(app, id), p.name).isFile()) {
                if (held != null) OPEN.execute(() -> close(opened(held)));
            } else {
                Source ready = held != null && held.isDone() ? opened(held) : null;
                p.from = held != null && (ready == null || !ready.again) ? held : opening(app, uri, false);
            }
            p.uri = uri;
            plan.add(p);
            files.append(p.line(p.from != null && p.from.isDone() ? opened(p.from) : null));
        }
        String planned = files.toString();
        d.update("outbox", Store.values("files", planned), "id=?", Store.strings(id));
        // Without attachments and short, it is done at once: nothing is left half way by a process that ends.
        if (state == SendFlow.STAGING && plan.isEmpty() && out.body.length() < 100_000) {
            copy(app, id, plan, planned, state);
        } else {
            // The job keeps the process up while the files are copied.
            if (state == SendFlow.STAGING) Poll.flush(app, 0);
            on(STAGE, () -> copy(app, id, plan, planned, state));
        }
        changed();
        return id;
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private static String random() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    private static void copy(Context c, long id, List<Planned> plan, String planned, int state) {
        SQLiteDatabase d = Store.db(c);
        File folder = Runner.folder(c, id);
        folder.mkdirs();
        StringBuilder files = new StringBuilder();
        boolean failed = false;
        for (Planned p : plan) {
            File to = new File(folder, p.name), tmp = new File(folder, p.name + ".tmp");
            Source s = p.from == null ? null : opened(p.from);
            if (s != null && s.again && !to.isFile()) s = opened(opening(c, p.uri, false));
            if (s != null && s.file != null && !to.isFile()) {
                try (ParcelFileDescriptor in = s.file;
                        InputStream from = new FileInputStream(in.getFileDescriptor());
                        FileOutputStream out = new FileOutputStream(tmp)) {
                    Codec.copy(from, out);
                    out.getFD().sync();
                    if (!tmp.renameTo(to)) throw new IOException("Not kept");
                } catch (IOException e) {
                    tmp.delete();
                }
            } else {
                close(s);
            }
            failed |= !to.isFile();
            files.append(p.line(s));
        }
        // Names and types that came late; not over a list saved since.
        d.update("outbox", Store.values("files", files.toString()), "id=? AND files=?", Store.strings(id, planned));
        // A draft that was deleted meanwhile takes its files with it.
        if (Store.number(d, "SELECT id FROM outbox WHERE id=?", id) == 0) {
            delete(folder);
            return;
        }
        String listed = "\n" + Store.string(d, "SELECT files FROM outbox WHERE id=?", id);
        File[] inside = folder.listFiles();
        if (inside != null) {
            // Only attachments: the built message belongs to the send.
            for (File f : inside) {
                if (f.getName().length() >= 32 && !listed.contains("\n" + f.getName() + "\t")) f.delete();
            }
        }
        if (state == SendFlow.STAGING) {
            if (failed || !build(c, id)) {
                if (d.update("outbox", Store.values("state", SendFlow.FAILED, "error",
                        c.getString(R.string.error_staging)), "id=? AND state=?",
                        Store.strings(id, SendFlow.STAGING)) == 1) {
                    Account a = Store.account(c, Store.number(d, "SELECT account FROM outbox WHERE id=?", id));
                    if (a != null) Notify.sendFailed(c, a, id, false);
                }
            } else {
                d.update("outbox", Store.values("state", SendFlow.WAITING, "nextAt",
                        System.currentTimeMillis() + UNDO_SEND_MS, "tries", 0), "id=? AND state=?",
                        Store.strings(id, SendFlow.STAGING));
                kick(c, Store.number(d, "SELECT account FROM outbox WHERE id=?", id), UNDO_SEND_MS);
            }
        } else if (failed) {
            d.update("outbox", Store.values("error", c.getString(R.string.error_staging)), "id=?", Store.strings(id));
        }
        changed();
    }

    /** The message as it will travel, written once: every try sends the same bytes and the same Message-ID. */
    private static boolean build(Context c, long id) {
        SQLiteDatabase d = Store.db(c);
        try (Cursor q = d.rawQuery("SELECT account, tos, cc, bcc, subject, '', inreply, refs, files FROM outbox "
                + "WHERE id=?", Store.strings(id))) {
            if (!q.moveToFirst()) return false;
            Account a = Store.account(c, q.getLong(0));
            if (a == null) return false;
            String mid = "<" + random() + "@" + Names.domain(a.address) + ">";
            long now = System.currentTimeMillis();
            Core.Writer w = new Core.Writer();
            w.add(1, (a.name == null || a.name.equals(a.address) ? "" : a.name) + "\0" + a.address);
            LinkedHashSet<String> rcpt = new LinkedHashSet<>();
            for (int field = 1; field <= 3; field++) {
                for (Core.Record r : addresses(q.getString(field))) {
                    if (r.tag != 1) return false;
                    w.add(field + 2, r.value);
                    String v = r.text();
                    rcpt.add(v.substring(v.indexOf('\0') + 1));
                }
            }
            w.add(7, q.getString(4));
            w.add(8, Long.toString(now));
            w.add(9, mid);
            if (q.getString(6) != null) w.add(10, q.getString(6));
            if (q.getString(7) != null) w.add(11, q.getString(7));
            w.add(20, longBody(d, id));
            w.add(21, Integer.toString(TimeZone.getDefault().getOffset(now) / 60_000));
            w.add(22, "=_" + random());
            List<File> files = new ArrayList<>();
            String list = q.getString(8);
            for (String line : (list == null ? "" : list).split("\n")) {
                String[] f = line.split("\t", 3);
                if (f.length != 3) continue;
                files.add(new File(Runner.folder(c, id), f[0]));
                w.add(23, f[2] + "\0" + f[1]);
            }
            byte[] made = Core.run(Core.COMPOSE, w.bytes());
            if (made == null || rcpt.isEmpty()) return false;
            File to = Runner.eml(c, id), tmp = new File(to.getPath() + ".tmp");
            try (FileOutputStream file = new FileOutputStream(tmp)) {
                OutputStream out = new java.io.BufferedOutputStream(file);
                for (Core.Record r : Core.records(made)) {
                    if (r.tag == 30) {
                        out.write(r.value);
                    } else if (r.tag == 31) {
                        OutputStream coded = Base64.getMimeEncoder().wrap(new java.io.FilterOutputStream(out) {
                            @Override public void write(byte[] b, int off, int len) throws IOException {
                                out.write(b, off, len);
                            }

                            @Override public void close() { /* the message goes on */ }
                        });
                        Codec.copy(files.get(Integer.parseInt(r.text())), coded);
                        coded.close();
                    }
                }
                out.flush();
                file.getFD().sync();
            }
            if (!tmp.renameTo(to)) return false;
            d.update("outbox", Store.values("mid", mid, "rcpt", String.join("\n", rcpt)), "id=?", Store.strings(id));
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w("mail", "compose " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** Back to being a draft, if it has not left. */
    static boolean unsend(Context c, long id) {
        Runner.recover(c);
        boolean done = Store.db(c).update("outbox", Store.values("state", SendFlow.DRAFT), "id=? AND state IN (?,?,?,?)",
                Store.strings(id, SendFlow.STAGING, SendFlow.WAITING, SendFlow.FAILED, SendFlow.HELD)) == 1;
        if (done) {
            Notify.sent(c, id);
            changed();
        }
        return done;
    }

    /** Sends again one that failed, or one that may already have arrived if the person says so. */
    static void retry(Context c, long id) {
        Runner.recover(c);
        SQLiteDatabase d = Store.db(c);
        if (d.update("outbox", Store.values("state", SendFlow.WAITING, "nextAt", 0, "tries", 0, "looks", 0, "error",
                null), "id=? AND state IN (?,?)", Store.strings(id, SendFlow.FAILED, SendFlow.HELD)) != 1) return;
        Notify.sent(c, id);
        if (!Runner.eml(c, id).isFile()) {
            Context app = c.getApplicationContext();
            d.update("outbox", Store.values("state", SendFlow.STAGING), "id=?", Store.strings(id));
            on(STAGE, () -> {
                if (!build(app, id)) {
                    Store.db(app).update("outbox", Store.values("state", SendFlow.FAILED, "error",
                            app.getString(R.string.error_staging)), "id=?", Store.strings(id));
                } else {
                    Store.db(app).update("outbox", Store.values("state", SendFlow.WAITING), "id=? AND state=?",
                            Store.strings(id, SendFlow.STAGING));
                    kick(app, Store.number(Store.db(app), "SELECT account FROM outbox WHERE id=?", id), 0);
                }
                changed();
            });
        } else {
            kick(c, Store.number(d, "SELECT account FROM outbox WHERE id=?", id), 0);
        }
        changed();
    }

    /** The person knows that a held message did go out: only its copy in Sent may be missing. */
    static void wasSent(Context c, long id) {
        SQLiteDatabase d = Store.db(c);
        if (d.update("outbox", Store.values("state", SendFlow.ACCEPTED, "nextAt", 0, "tries", 0, "error", null),
                "id=? AND state=?", Store.strings(id, SendFlow.HELD)) != 1) return;
        Notify.sent(c, id);
        kick(c, Store.number(d, "SELECT account FROM outbox WHERE id=?", id), 0);
        changed();
    }

    /** Deletes a draft, or a message that failed. Never one that is being sent. */
    static void discard(Context c, long id) {
        if (Store.db(c).delete("outbox", "id=? AND state IN (?,?,?)",
                Store.strings(id, SendFlow.DRAFT, SendFlow.FAILED, SendFlow.HELD)) == 1) {
            delete(Runner.folder(c, id));
            Notify.sent(c, id);
            changed();
        }
    }

    static List<Pending> outbox(Context c) {
        Runner.recover(c);
        List<Pending> all = new ArrayList<>();
        try (Cursor q = Store.db(c).rawQuery("SELECT id, account, tos, subject, error, state FROM outbox WHERE "
                + "state!=" + SendFlow.DRAFT + " ORDER BY id", null)) {
            while (q.moveToNext()) {
                Pending p = new Pending();
                p.id = q.getLong(0);
                p.account = q.getLong(1);
                p.to = q.getString(2);
                p.subject = q.getString(3);
                p.error = q.getString(4);
                p.state = q.getInt(5);
                all.add(p);
            }
        }
        return all;
    }

    /** A text too long to come out of the database in one row is read in pieces. */
    private static String longBody(SQLiteDatabase d, long id) {
        StringBuilder s = new StringBuilder();
        for (int at = 1;; at += 200_000) {
            String piece = Store.string(d, "SELECT substr(body, " + at + ", 200000) FROM outbox WHERE id=?", id);
            if (piece == null || piece.isEmpty()) return s.toString();
            s.append(piece);
        }
    }

    /**
     * A draft to edit, once the copies of its files are done. A file that could not be kept is left out, and
     * {@link #draftError} says which.
     */
    static Out openDraft(Context c, long id) {
        CountDownLatch copied = new CountDownLatch(1);
        on(STAGE, copied::countDown);
        boolean done = false;
        try {
            done = copied.await(2, java.util.concurrent.TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return readDraft(c, id, done);
    }

    private static Out readDraft(Context c, long id, boolean copied) {
        SQLiteDatabase d = Store.db(c);
        try (Cursor q = d.rawQuery("SELECT account, tos, cc, bcc, subject, '', replyTo, forward, files "
                + "FROM outbox WHERE id=?", Store.strings(id))) {
            if (!q.moveToFirst()) return null;
            Out o = new Out();
            o.id = id;
            o.account = q.getLong(0);
            o.to = q.getString(1);
            o.cc = q.getString(2);
            o.bcc = q.getString(3);
            o.subject = q.getString(4);
            o.body = longBody(d, id);
            o.replyTo = q.getLong(6);
            o.forward = q.getInt(7) != 0;
            String files = q.getString(8);
            StringBuilder lost = new StringBuilder();
            for (String line : (files == null ? "" : files).split("\n")) {
                String[] f = line.split("\t", 3);
                if (f.length != 3) continue;
                if (!copied || new File(Runner.folder(c, id), f[0]).isFile()) {
                    o.files.add(Parts.draft(c, id, f[0]));
                } else {
                    lost.append(lost.length() == 0 ? "" : ", ").append(f[2]);
                }
            }
            if (lost.length() > 0) {
                d.update("outbox", Store.values("error", c.getString(R.string.attachment_lost, lost.toString())),
                        "id=?", Store.strings(id));
            }
            return o;
        }
    }

    /** What went wrong with a draft or a message that was not sent, or null. */
    static String draftError(Context c, long id) {
        return Store.string(Store.db(c), "SELECT error FROM outbox WHERE id=?", id);
    }

    private static List<Message> draftMessage(Context c, long id) {
        Out o = readDraft(c, id, false);
        List<Message> all = new ArrayList<>();
        if (o == null) return all;
        Message m = new Message();
        m.id = -id;
        m.account = o.account;
        m.thread = -id;
        m.to = o.to;
        m.cc = o.cc;
        m.subject = o.subject;
        m.snippet = o.body.length() > 200 ? o.body.substring(0, 200) : o.body;
        m.from = m.fromName = m.replyTo = m.messageId = m.references = "";
        m.draft = true;
        all.add(m);
        return all;
    }

    private static String prefixed(String prefix, String subject) {
        return subject.regionMatches(true, 0, prefix, 0, prefix.length()) ? subject : prefix + " " + subject;
    }

    private static final int MOST_QUOTE = 50_000;

    /** A reply or forward ready to edit: recipients, subject, the quoted text and, forwarding, the attachments. */
    static void compose(Context c, Message m, int how, Done<Out> done) {
        Context app = c.getApplicationContext();
        body(app, m, (body, error) -> on(LOCAL, () -> {
            if (body == null) {
                answer(done, null, error);
                return;
            }
            Account a = Store.account(app, m.account);
            if (a == null) return;
            Out o = new Out();
            o.account = m.account;
            o.replyTo = m.id;
            o.forward = how == FORWARD;
            o.subject = prefixed(how == FORWARD ? "Fwd:" : "Re:", m.subject);
            String quoted = Core.text(Core.QUOTE, (body.html ? "h" : "p") + body.text);
            if (quoted == null) quoted = "";
            // A reply carries no more of the past than a person would read.
            if (quoted.length() > MOST_QUOTE) {
                int cut = quoted.lastIndexOf('\n', MOST_QUOTE);
                if (cut < MOST_QUOTE / 2) cut = MOST_QUOTE - (Character.isHighSurrogate(quoted.charAt(MOST_QUOTE - 1)) ? 1 : 0);
                quoted = quoted.substring(0, cut) + "\n> […]";
            }
            String when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(m.date));
            String who = Sync.person(m.fromName, m.from);
            if (how == FORWARD) {
                o.body = "\n\n" + app.getString(R.string.forwarded, who, when, m.subject, m.to) + "\n\n" + quoted;
                List<Part> files = files(app, m.id);
                if (files.isEmpty()) {
                    answer(done, o, null);
                    return;
                }
                Link link = Link.of(m.account);
                link.later(() -> {
                    try {
                        for (Part p : files) {
                            if (!Parts.cached(app, p.id).isFile()) {
                                link.use(app, imap -> {
                                    download(app, imap, p.id);
                                    return null;
                                });
                            }
                            o.files.add(Parts.part(app, p.id));
                        }
                        answer(done, o, null);
                    } catch (IOException e) {
                        answer(done, null, sentence(app, e));
                    }
                });
                return;
            }
            o.body = "\n\n" + app.getString(R.string.wrote, when, who) + "\n" + quoted;
            boolean own = m.mine || m.from.equalsIgnoreCase(a.address);
            o.to = own ? m.to : m.replyTo.isEmpty() ? who : m.replyTo;
            if (how == REPLY_ALL) {
                Set<String> have = new HashSet<>();
                have.add(a.address.toLowerCase(Locale.ROOT));
                if (own) have.add(m.from.toLowerCase(Locale.ROOT));
                for (Core.Record r : addresses(o.to)) have.add(address(r).toLowerCase(Locale.ROOT));
                StringBuilder cc = new StringBuilder();
                for (Core.Record r : addresses(own ? m.cc : m.to + (m.cc.isEmpty() ? "" : ", " + m.cc))) {
                    if (r.tag != 1 || !have.add(address(r).toLowerCase(Locale.ROOT))) continue;
                    String v = r.text();
                    int zero = v.indexOf('\0');
                    cc.append(cc.length() == 0 ? "" : ", ")
                            .append(Sync.person(v.substring(0, Math.max(0, zero)), address(r)));
                }
                o.cc = cc.toString();
            }
            answer(done, o, null);
        }));
    }

    private static String address(Core.Record r) {
        String v = r.text();
        return v.substring(v.indexOf('\0') + 1);
    }
}
