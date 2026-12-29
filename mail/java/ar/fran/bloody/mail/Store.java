package ar.fran.bloody.mail;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything saved, in one SQLite database. Commits reach the disk before they return (synchronous FULL): the state of
 * a message being sent has to survive the phone switching off.
 */
final class Store extends SQLiteOpenHelper {
    private static Store instance;

    private Store(Context c) {
        super(c, "mail.db", 1, new SQLiteDatabase.OpenParams.Builder()
                .setOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
                .setSynchronousMode("FULL").build());
    }

    static synchronized SQLiteDatabase db(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext());
        return instance.getWritableDatabase();
    }

    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE account(id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT, name TEXT, imapHost TEXT, "
                + "imapPort INTEGER, smtpHost TEXT, smtpPort INTEGER, color INTEGER, notice INTEGER, gmail INTEGER, "
                + "allNotices INTEGER DEFAULT 0, error TEXT, synced INTEGER DEFAULT 0, listed INTEGER DEFAULT 0, "
                + "noidle INTEGER DEFAULT 0, badpass INTEGER DEFAULT 0)");
        d.execSQL("CREATE TABLE mbox(id INTEGER PRIMARY KEY AUTOINCREMENT, account INTEGER, name TEXT, role TEXT, "
                + "sys INTEGER DEFAULT 0, uidvalidity INTEGER DEFAULT 0, uidnext INTEGER DEFAULT 0, "
                + "modseq INTEGER DEFAULT 0, total INTEGER DEFAULT 0, low INTEGER DEFAULT 0, keep INTEGER DEFAULT 0, "
                + "UNIQUE(account, name))");
        // AUTOINCREMENT: an id names a cached body file, so it is never used twice.
        d.execSQL("CREATE TABLE msg(id INTEGER PRIMARY KEY AUTOINCREMENT, account INTEGER, mbox INTEGER, uid INTEGER, "
                + "thread INTEGER, gmid INTEGER, mid TEXT, inreply TEXT, refs TEXT, fromName TEXT, fromAddr TEXT, "
                + "tos TEXT, cc TEXT, replyTo TEXT, subject TEXT, snippet TEXT, date INTEGER, unread INTEGER, "
                + "starred INTEGER, draft INTEGER, files INTEGER DEFAULT 0, html INTEGER DEFAULT 0, labels TEXT, "
                + "category TEXT, unsub TEXT, hidden INTEGER DEFAULT 0, search TEXT, UNIQUE(mbox, uid))");
        d.execSQL("CREATE INDEX msg_thread ON msg(account, thread)");
        d.execSQL("CREATE INDEX msg_date ON msg(mbox, date)");
        d.execSQL("CREATE INDEX msg_hidden ON msg(hidden) WHERE hidden<>0");
        d.execSQL("CREATE INDEX msg_gmid ON msg(account, gmid)");
        d.execSQL("CREATE TABLE part(id INTEGER PRIMARY KEY AUTOINCREMENT, message INTEGER, section TEXT, name TEXT, "
                + "mime TEXT, charset TEXT, encoding TEXT, size INTEGER, cid TEXT, disposition TEXT, show INTEGER)");
        d.execSQL("CREATE INDEX part_message ON part(message)");
        d.execSQL("CREATE TRIGGER msg_gone AFTER DELETE ON msg BEGIN DELETE FROM part WHERE message = old.id; END");
        // Actions done on the phone and not yet on the server.
        d.execSQL("CREATE TABLE ops(id INTEGER PRIMARY KEY AUTOINCREMENT, token INTEGER, account INTEGER, "
                + "mbox INTEGER, validity INTEGER, kind TEXT, uids TEXT, mids TEXT, arg TEXT, ids TEXT, prior TEXT, "
                + "nextAt INTEGER, tries INTEGER DEFAULT 0, running INTEGER DEFAULT 0)");
        d.execSQL("CREATE TABLE outbox(id INTEGER PRIMARY KEY AUTOINCREMENT, account INTEGER, state INTEGER, "
                + "tries INTEGER DEFAULT 0, looks INTEGER DEFAULT 0, nextAt INTEGER DEFAULT 0, error TEXT, mid TEXT, "
                + "tos TEXT, cc TEXT, bcc TEXT, subject TEXT, body TEXT, replyTo INTEGER, forward INTEGER, "
                + "inreply TEXT, refs TEXT, rcpt TEXT, files TEXT, updated INTEGER)");
        d.execSQL("CREATE TABLE seen(account INTEGER, key TEXT, at INTEGER, UNIQUE(account, key))");
    }

    @Override public void onUpgrade(SQLiteDatabase d, int from, int to) {}

    // Small helpers

    static ContentValues values(Object... pairs) {
        ContentValues v = new ContentValues();
        for (int i = 0; i < pairs.length; i += 2) {
            String k = (String) pairs[i];
            Object o = pairs[i + 1];
            if (o == null) v.putNull(k);
            else if (o instanceof String) v.put(k, (String) o);
            else if (o instanceof Boolean) v.put(k, (Boolean) o ? 1 : 0);
            else v.put(k, ((Number) o).longValue());
        }
        return v;
    }

    static long number(SQLiteDatabase d, String sql, Object... args) {
        try (Cursor q = d.rawQuery(sql, strings(args))) {
            return q.moveToFirst() && !q.isNull(0) ? q.getLong(0) : 0;
        }
    }

    static String string(SQLiteDatabase d, String sql, Object... args) {
        try (Cursor q = d.rawQuery(sql, strings(args))) {
            return q.moveToFirst() ? q.getString(0) : null;
        }
    }

    static List<Long> numbers(SQLiteDatabase d, String sql, Object... args) {
        List<Long> all = new ArrayList<>();
        try (Cursor q = d.rawQuery(sql, strings(args))) {
            while (q.moveToNext()) all.add(q.getLong(0));
        }
        return all;
    }

    static String[] strings(Object... args) {
        String[] s = new String[args.length];
        for (int i = 0; i < args.length; i++) s[i] = String.valueOf(args[i]);
        return s;
    }

    /** "(1,2,3)"; "(-1)" when empty, which matches no row. */
    static String in(List<Long> ids) {
        StringBuilder s = new StringBuilder("(");
        for (Long id : ids) s.append(s.length() == 1 ? "" : ",").append(id.longValue());
        if (ids.isEmpty()) s.append("-1");
        return s.append(')').toString();
    }

    // Accounts

    static List<Account> accounts(Context c) {
        List<Account> all = new ArrayList<>();
        try (Cursor q = db(c).rawQuery("SELECT id, address, name, imapHost, imapPort, smtpHost, smtpPort, color, "
                + "notice, gmail, allNotices, error FROM account ORDER BY id", null)) {
            while (q.moveToNext()) {
                Account a = new Account();
                a.id = q.getLong(0);
                a.address = q.getString(1);
                a.name = q.getString(2);
                a.imapHost = q.getString(3);
                a.imapPort = q.getInt(4);
                a.smtpHost = q.getString(5);
                a.smtpPort = q.getInt(6);
                a.color = q.getInt(7);
                a.notice = q.getInt(8);
                a.gmail = q.getInt(9) != 0;
                a.allNotices = q.getInt(10) != 0;
                a.error = q.getString(11);
                all.add(a);
            }
        }
        return all;
    }

    static Account account(Context c, long id) {
        for (Account a : accounts(c)) if (a.id == id) return a;
        return null;
    }

    static void error(Context c, long account, String error) {
        ContentValues v = values("error", error);
        if (error == null) v.put("badpass", 0);
        db(c).update("account", v, "id=?", strings(account));
    }

    /** The password is wrong: nothing in the background tries it again until a login works. */
    static boolean badPassword(Context c, long account) {
        return number(db(c), "SELECT badpass FROM account WHERE id=?", account) != 0;
    }

    // Mailboxes

    static final class Box {
        long id, account, low, keep;
        String name, role;
        boolean system;
        final SyncPlan.State state = new SyncPlan.State();
    }

    static List<Box> boxes(Context c, String where, Object... args) {
        List<Box> all = new ArrayList<>();
        try (Cursor q = db(c).rawQuery("SELECT id, account, name, role, sys, uidvalidity, uidnext, modseq, total, low, "
                + "keep FROM mbox WHERE " + where + " ORDER BY name", strings(args))) {
            while (q.moveToNext()) {
                Box b = new Box();
                b.id = q.getLong(0);
                b.account = q.getLong(1);
                b.name = q.getString(2);
                b.role = q.getString(3);
                b.system = q.getInt(4) != 0;
                b.state.uidvalidity = q.getLong(5);
                b.state.uidnext = q.getLong(6);
                b.state.modseq = q.getLong(7);
                b.state.total = q.getLong(8);
                b.low = q.getLong(9);
                b.keep = q.getLong(10);
                all.add(b);
            }
        }
        return all;
    }

    static Box box(Context c, long id) {
        List<Box> all = boxes(c, "id=?", id);
        return all.isEmpty() ? null : all.get(0);
    }

    /** The mailbox of a role, or null. The inbox always exists. */
    static Box role(Context c, long account, String role) {
        List<Box> all = boxes(c, "account=? AND role=?", account, role);
        return all.isEmpty() ? null : all.get(0);
    }

    static void addBox(Context c, long account, String name, String role, boolean system) {
        SQLiteDatabase d = db(c);
        d.insertWithOnConflict("mbox", null, values("account", account, "name", name, "role", role, "sys", system),
                SQLiteDatabase.CONFLICT_IGNORE);
        d.update("mbox", values("role", role, "sys", system), "account=? AND name=?", strings(account, name));
    }

    static void removeAccount(Context c, long id) {
        SQLiteDatabase d = db(c);
        d.beginTransaction();
        try {
            for (String table : new String[]{"msg", "mbox", "ops", "outbox", "seen"}) {
                d.delete(table, "account=?", strings(id));
            }
            d.delete("account", "id=?", strings(id));
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }
}
