package ar.fran.bloody.messages;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.BlockedNumberContract;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.os.SystemClock;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;

/** Everything read from and written to the system's message provider, the only place where messages are kept. */
final class Store {
    static final Uri SMS = Uri.parse("content://sms"), MMS = Uri.parse("content://mms"),
            PARTS = Uri.parse("content://mms/part"), ALL = Uri.parse("content://mms-sms/");
    private static final Uri THREADS = Uri.parse("content://mms-sms/conversations?simple=true"),
            ADDRESSES = Uri.parse("content://mms-sms/canonical-addresses");
    /** Folders, the same numbers for SMS (`type`) and MMS (`msg_box`). */
    static final int INBOX = 1, SENT = 2, DRAFT = 3, OUTBOX = 4, FAILED = 5, QUEUED = 6;
    /** MMS packet types kept as messages: sent, waiting for download, downloaded. */
    static final int MMS_SEND = 128, MMS_NOTICE = 130, MMS_GOT = 132;
    static final int ADDR_FROM = 137, ADDR_TO = 151, ADDR_CC = 130;
    private static final String MMS_KINDS = "m_type IN (128,130,132)";

    private Store() {}

    static boolean isDefault(Context c) {
        return c.getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_SMS);
    }

    static boolean can(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static Cursor query(Context c, Uri uri, String[] columns, String where, String[] args, String order) {
        try {
            return c.getContentResolver().query(uri, columns, where, args, order);
        } catch (RuntimeException e) {
            // Phone makers change these tables.
            Log.w("messages", uri.toString(), e);
            return null;
        }
    }

    static long number(Context c, Uri uri, String column, String where, String... args) {
        try (Cursor q = query(c, uri, new String[]{column}, where, args, null)) {
            return q != null && q.moveToFirst() ? q.getLong(0) : -1;
        }
    }

    static String string(Context c, Uri uri, String column) {
        try (Cursor q = query(c, uri, new String[]{column}, null, null, null)) {
            return q != null && q.moveToFirst() ? q.getString(0) : null;
        }
    }

    static int update(Context c, Uri uri, ContentValues v, String where, String... args) {
        return c.getContentResolver().update(uri, v, where, args.length == 0 ? null : args);
    }

    static ContentValues values(String column, Object value) {
        ContentValues v = new ContentValues();
        if (value instanceof String) v.put(column, (String) value);
        else v.put(column, ((Number) value).longValue());
        return v;
    }

    static String in(List<Long> ids) {
        StringBuilder s = new StringBuilder("(");
        for (int i = 0; i < ids.size(); i++) s.append(i == 0 ? "" : ",").append(ids.get(i).longValue());
        return s.append(')').toString();
    }

    /** MMS keeps subjects and addresses as bytes read in Latin-1, with their real charset beside them. */
    static String unpack(String s, int charset) {
        if (s == null || charset == 0) return s;
        return new String(s.getBytes(StandardCharsets.ISO_8859_1), Core.charset(charset));
    }

    static String pack(String s) {
        return new String(s.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    }

    // People

    /** Someone in a conversation: the address as it is used to send, and what identifies it however it is written. */
    static final class Person {
        final String address, key;
        final boolean repliable;

        Person(String address, String key, boolean repliable) {
            this.address = address;
            this.key = key;
            this.repliable = repliable;
        }
    }

    /** The other people of a conversation: cleaned, without repeats or the own numbers, in a fixed order. */
    static List<Person> people(Context c, List<String> addresses) {
        StringBuilder in = new StringBuilder(String.join(",", ownNumbers(c)));
        for (String a : addresses) in.append('\n').append(a.replace('\n', ' '));
        String out = Core.run(Core.PEOPLE, in.toString());
        List<Person> all = new ArrayList<>();
        if (out == null) {
            for (String a : addresses) all.add(new Person(a, a, true));
            return all;
        }
        for (String line : out.split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length == 3) all.add(new Person(f[2], f[1], f[0].equals("1")));
        }
        return all;
    }

    static List<String> addresses(List<Person> people) {
        List<String> all = new ArrayList<>();
        for (Person p : people) all.add(p.address);
        return all;
    }

    /** What identifies a set of people, for drafts and the SIM chosen. */
    static String key(List<Person> people) {
        StringBuilder s = new StringBuilder();
        for (Person p : people) s.append(s.length() == 0 ? "" : ",").append(p.key);
        return s.toString();
    }

    private static volatile Set<String> own;
    private static volatile long ownRead;

    /** Kept for a moment: a list asks once for every conversation. */
    static Set<String> ownNumbers(Context c) {
        Set<String> kept = own;
        if (kept != null && SystemClock.uptimeMillis() - ownRead < 2000) return kept;
        Set<String> all = new LinkedHashSet<>();
        String typed = c.getSharedPreferences("settings", 0).getString("own", "");
        if (!typed.isEmpty()) all.add(typed);
        if (can(c, Manifest.permission.READ_PHONE_NUMBERS) || can(c, Manifest.permission.READ_PHONE_STATE)) {
            try {
                for (android.telephony.SubscriptionInfo s : Sims.active(c)) {
                    String n = s.getNumber();
                    if (n != null && !n.isEmpty()) all.add(n);
                }
            } catch (SecurityException e) {
                Log.w("messages", e);
            }
        }
        own = all;
        ownRead = SystemClock.uptimeMillis();
        return all;
    }

    static final class Contact {
        final String name, photo;
        final Uri uri;

        Contact(String name, String photo, Uri uri) {
            this.name = name;
            this.photo = photo;
            this.uri = uri;
        }
    }

    private static final Contact NOBODY = new Contact(null, null, null);
    private static final Map<String, Contact> CONTACTS = new ConcurrentHashMap<>();

    static void forgetContacts() {
        CONTACTS.clear();
        tails = null;
    }

    /** The last seven digits of every number in the contacts, which is what the system matches a number by. */
    private static volatile Set<String> tails;

    /**
     * False when no contact can have this number, known without asking: with hundreds of conversations, one question
     * each to the contacts took seconds.
     */
    private static boolean mayBeKnown(Context c, String address) {
        StringBuilder digits = digits(address);
        if (digits.length() < 7) return true;
        Set<String> all = tails;
        if (all == null) {
            try (Cursor q = query(c, ContactsContract.CommonDataKinds.Phone.CONTENT_URI, new String[]{"data1"},
                    null, null, null)) {
                if (q == null) return true;
                all = new HashSet<>();
                while (q.moveToNext()) {
                    StringBuilder d = digits(q.getString(0));
                    if (d.length() >= 7) all.add(d.substring(d.length() - 7));
                }
            }
            tails = all;
        }
        return all.contains(digits.substring(digits.length() - 7));
    }

    private static StringBuilder digits(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; s != null && i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') out.append(ch);
        }
        return out;
    }

    /** The contact of an address; its name is null when there is none. */
    static Contact contact(Context c, String address) {
        Contact known = CONTACTS.get(address);
        if (known != null) return known;
        if (!can(c, Manifest.permission.READ_CONTACTS) || address.isEmpty()) return NOBODY;
        Contact found = NOBODY;
        boolean email = address.indexOf('@') >= 0;
        if (!email && !mayBeKnown(c, address)) {
            CONTACTS.put(address, NOBODY);
            return NOBODY;
        }
        Uri uri = Uri.withAppendedPath(email ? ContactsContract.CommonDataKinds.Email.CONTENT_LOOKUP_URI
                : ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address));
        String id = email ? ContactsContract.Data.CONTACT_ID : ContactsContract.PhoneLookup._ID;
        try (Cursor q = query(c, uri, new String[]{id, "lookup", "display_name", "photo_thumb_uri"}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                found = new Contact(q.getString(2), q.getString(3),
                        ContactsContract.Contacts.getLookupUri(q.getLong(0), q.getString(1)));
            }
        }
        CONTACTS.put(address, found);
        return found;
    }

    static String name(Context c, String address) {
        Contact k = contact(c, address);
        return k.name != null ? k.name : address;
    }

    static String names(Context c, List<String> addresses) {
        StringBuilder s = new StringBuilder();
        for (String a : addresses) {
            String n = name(c, a);
            // In a group, first names are enough.
            if (addresses.size() > 1 && !n.equals(a) && n.indexOf(' ') > 0) n = n.substring(0, n.indexOf(' '));
            s.append(s.length() == 0 ? "" : ", ").append(n);
        }
        return s.length() == 0 ? c.getString(R.string.unknown) : s.toString();
    }

    // Conversations

    static final class Thread {
        long id, date;
        int count, unread;
        boolean attachment;
        String snippet = "";
        List<String> addresses = new ArrayList<>();
    }

    private static Map<String, String> canonical(Context c) {
        Map<String, String> all = new HashMap<>();
        try (Cursor q = query(c, ADDRESSES, null, null, null, null)) {
            if (q == null) return all;
            int id = q.getColumnIndex("_id"), address = q.getColumnIndex("address");
            while (q.moveToNext()) all.put(q.getString(id), q.getString(address));
        }
        return all;
    }

    private static List<String> resolve(Map<String, String> all, String ids) {
        List<String> out = new ArrayList<>();
        if (ids == null) return out;
        for (String id : ids.split(" ")) {
            String a = all.get(id);
            if (a != null) out.add(a);
        }
        return out;
    }

    /** Every conversation with something in it, newest first. */
    static List<Thread> threads(Context c) {
        List<Thread> all = new ArrayList<>();
        Map<Long, Thread> byId = new HashMap<>();
        Map<String, String> names = canonical(c);
        try (Cursor q = query(c, THREADS, new String[]{"_id", "date", "message_count", "recipient_ids", "snippet",
                "snippet_cs", "has_attachment"}, null, null, "date DESC")) {
            if (q == null) return all;
            while (q.moveToNext()) {
                if (q.getInt(2) <= 0) continue;
                Thread t = new Thread();
                t.id = q.getLong(0);
                t.date = q.getLong(1);
                t.count = q.getInt(2);
                t.addresses = resolve(names, q.getString(3));
                String s = unpack(q.getString(4), q.getInt(5));
                t.snippet = s == null ? "" : s;
                t.attachment = q.getInt(6) != 0;
                all.add(t);
                byId.put(t.id, t);
            }
        }
        countUnread(c, SMS, "read=0 AND type=1", byId);
        countUnread(c, MMS, "read=0 AND msg_box=1 AND " + MMS_KINDS, byId);
        return all;
    }

    private static void countUnread(Context c, Uri uri, String where, Map<Long, Thread> into) {
        try (Cursor q = query(c, uri, new String[]{"thread_id"}, where, null, null)) {
            if (q == null) return;
            while (q.moveToNext()) {
                Thread t = into.get(q.getLong(0));
                if (t != null) t.unread++;
            }
        }
    }

    static List<String> recipients(Context c, long thread) {
        try (Cursor q = query(c, THREADS, new String[]{"recipient_ids"}, "_id=" + thread, null, null)) {
            if (q != null && q.moveToFirst()) return resolve(canonical(c), q.getString(0));
        }
        return new ArrayList<>();
    }

    static long threadFor(Context c, List<String> addresses) {
        return Telephony.Threads.getOrCreateThreadId(c, new LinkedHashSet<>(addresses));
    }

    // Messages

    static final class Part {
        long id;
        String type = "", name = "", text;
    }

    static final class Msg {
        boolean mms, read, header;
        long id, thread, date, sent, size, expiry;
        int box, status, error, sub = -1, kind;
        String address = "", body = "", subject = "", code;
        final List<Part> parts = new ArrayList<>(0);

        String ref() { return (mms ? "m" : "s") + id; }

        Uri uri() { return Uri.withAppendedPath(mms ? MMS : SMS, Long.toString(id)); }
    }

    private static final String[] SMS_COLUMNS = {"_id", "thread_id", "address", "body", "date", "date_sent", "type",
            "status", "error_code", "sub_id", "read"};
    private static final String[] MMS_COLUMNS = {"_id", "thread_id", "date", "date_sent", "msg_box", "m_type", "sub",
            "sub_cs", "sub_id", "read", "st", "resp_st", "m_size", "exp"};

    static Msg sms(Cursor q) {
        Msg m = new Msg();
        m.id = q.getLong(0);
        m.thread = q.getLong(1);
        m.address = q.getString(2) == null ? "" : q.getString(2);
        m.body = q.getString(3) == null ? "" : q.getString(3);
        m.date = q.getLong(4);
        m.sent = q.getLong(5);
        m.box = q.getInt(6);
        m.status = q.getInt(7);
        m.error = q.getInt(8);
        m.sub = q.isNull(9) ? -1 : q.getInt(9);
        m.read = q.getInt(10) != 0;
        return m;
    }

    private static Msg mms(Cursor q) {
        Msg m = new Msg();
        m.mms = true;
        m.id = q.getLong(0);
        m.thread = q.getLong(1);
        // MMS dates are in seconds.
        m.date = q.getLong(2) * 1000;
        m.sent = q.getLong(3) * 1000;
        m.box = q.getInt(4);
        m.kind = q.getInt(5);
        String subject = unpack(q.getString(6), q.getInt(7));
        m.subject = subject == null ? "" : subject;
        m.sub = q.isNull(8) ? -1 : q.getInt(8);
        m.read = q.getInt(9) != 0;
        m.status = q.getInt(10);
        m.error = q.getInt(11);
        m.size = q.getLong(12);
        m.expiry = q.getLong(13) * 1000;
        return m;
    }

    private static void readSms(Context c, String where, String[] args, String order, List<Msg> into) {
        try (Cursor q = query(c, SMS, SMS_COLUMNS, where, args, order)) {
            while (q != null && q.moveToNext()) into.add(sms(q));
        }
    }

    private static void readMms(Context c, String where, String[] args, String order, List<Msg> into) {
        try (Cursor q = query(c, MMS, MMS_COLUMNS, where, args, order)) {
            while (q != null && q.moveToNext()) into.add(mms(q));
        }
    }

    static Msg message(Context c, boolean mms, long id) {
        List<Msg> one = new ArrayList<>(1);
        if (mms) readMms(c, "_id=" + id, null, null, one);
        else readSms(c, "_id=" + id, null, null, one);
        if (one.isEmpty()) return null;
        fill(c, one, false);
        return one.get(0);
    }

    /**
     * The newest {@code limit} messages of a conversation up to {@code upper} (milliseconds), oldest first. Those that
     * start a day are marked. {@code group}: also who sent each incoming MMS.
     */
    static List<Msg> messages(Context c, long thread, long upper, int limit, boolean group) {
        List<Msg> found = new ArrayList<>();
        readSms(c, "thread_id=" + thread + " AND type!=3 AND date<=" + upper, null, "date DESC, _id DESC LIMIT " + limit, found);
        readMms(c, "thread_id=" + thread + " AND msg_box!=3 AND " + MMS_KINDS + " AND date<=" + upper / 1000, null,
                "date DESC, _id DESC LIMIT " + limit, found);
        TimeZone zone = TimeZone.getDefault();
        Map<String, Msg> byRef = new HashMap<>(found.size() * 2);
        StringBuilder in = new StringBuilder().append(limit).append('\n');
        for (int i = found.size() - 1; i >= 0; i--) {
            Msg m = found.get(i);
            byRef.put(m.ref(), m);
            in.append(m.ref()).append(' ').append(Math.max(0, m.date)).append(' ').append(day(zone, m.date)).append('\n');
        }
        String order = Core.run(Core.TIMELINE, in.toString());
        List<Msg> out = new ArrayList<>(Math.min(found.size(), limit));
        if (order != null) {
            for (String line : order.split("\n")) {
                int space = line.indexOf(' ');
                Msg m = space < 0 ? null : byRef.get(line.substring(0, space));
                if (m == null) continue;
                m.header = line.endsWith("1");
                out.add(m);
            }
        } else {
            found.sort((a, b) -> Long.compare(a.date, b.date));
            out = new ArrayList<>(found.subList(Math.max(0, found.size() - limit), found.size()));
        }
        fill(c, out, group);
        return out;
    }

    private static long day(TimeZone zone, long at) {
        return Math.max(0, (at + zone.getOffset(at)) / 86_400_000L);
    }

    /** The parts of the MMS among them, read with one query, and the code of what came in. */
    private static void fill(Context c, List<Msg> list, boolean group) {
        Map<Long, Msg> mms = new LinkedHashMap<>();
        for (Msg m : list) if (m.mms) mms.put(m.id, m);
        if (!mms.isEmpty()) {
            try (Cursor q = query(c, PARTS, new String[]{"mid", "_id", "ct", "name", "cl", "text"},
                    "mid IN " + in(new ArrayList<>(mms.keySet())), null, "seq, _id")) {
                while (q != null && q.moveToNext()) {
                    Msg m = mms.get(q.getLong(0));
                    Part p = new Part();
                    p.id = q.getLong(1);
                    p.type = q.getString(2) == null ? "" : q.getString(2);
                    p.name = q.getString(3) != null ? q.getString(3) : q.getString(4) != null ? q.getString(4) : "";
                    p.text = q.getString(5);
                    if (m == null || p.type.equals("application/smil")) continue;
                    if (p.type.equals("text/plain")) {
                        if (p.text == null) p.text = readText(c, p.id);
                        m.body = m.body.isEmpty() ? p.text : m.body + "\n" + p.text;
                    } else {
                        m.parts.add(p);
                    }
                }
            }
            for (Msg m : mms.values()) {
                if (group && m.box == INBOX) {
                    List<String> from = mmsAddresses(c, m.id, ADDR_FROM);
                    if (!from.isEmpty()) m.address = from.get(0);
                }
            }
        }
        for (Msg m : list) if (m.box == INBOX) m.code = Core.code(m.body);
    }

    private static String readText(Context c, long part) {
        try (java.io.InputStream in = c.getContentResolver().openInputStream(Uri.withAppendedPath(PARTS, Long.toString(part)))) {
            byte[] all = new byte[65536];
            int n = 0, got;
            while (n < all.length && (got = in.read(all, n, all.length - n)) > 0) n += got;
            return new String(all, 0, n, StandardCharsets.UTF_8);
        } catch (java.io.IOException | RuntimeException e) {
            return "";
        }
    }

    static List<String> mmsAddresses(Context c, long id, int... types) {
        List<String> out = new ArrayList<>();
        try (Cursor q = query(c, Uri.parse("content://mms/" + id + "/addr"), new String[]{"address", "charset", "type"},
                null, null, null)) {
            while (q != null && q.moveToNext()) {
                String a = unpack(q.getString(0), q.getInt(1));
                for (int type : types) {
                    // "insert-address-token" stands for the own number in what is sent.
                    if (q.getInt(2) == type && a != null && !a.equals("insert-address-token")) out.add(a);
                }
            }
        }
        return out;
    }

    /** The date of the newest message that a window around {@code date} has to reach: about 30 newer ones. */
    static long windowTop(Context c, long thread, long date) {
        long top = Long.MAX_VALUE;
        try (Cursor q = query(c, SMS, new String[]{"date"}, "thread_id=" + thread + " AND date>" + date, null,
                "date LIMIT 30")) {
            if (q != null && q.getCount() == 30 && q.moveToLast()) top = q.getLong(0);
        }
        return top;
    }

    static void markRead(Context c, long thread) {
        if (!isDefault(c)) return;
        ContentValues v = values("read", 1);
        v.put("seen", 1);
        String where = "thread_id=" + thread + " AND (read=0 OR seen=0)";
        // Writing rows that do not change would move the conversation in the list on some phones.
        if (number(c, SMS, "_id", where) >= 0) update(c, SMS, v, where);
        if (number(c, MMS, "_id", where) >= 0) update(c, MMS, v, where);
    }

    // Deleting

    /** The messages that a delete would remove, taken when the question is asked: nothing that arrives later goes. */
    static final class Doomed {
        final List<Long> sms = new ArrayList<>(), mms = new ArrayList<>();

        int size() { return sms.size() + mms.size(); }
    }

    static Doomed messagesOf(Context c, long thread) {
        Doomed d = new Doomed();
        ids(c, SMS, "thread_id=" + thread, d.sms);
        ids(c, MMS, "thread_id=" + thread, d.mms);
        return d;
    }

    private static void ids(Context c, Uri uri, String where, List<Long> into) {
        try (Cursor q = query(c, uri, new String[]{"_id"}, where, null, null)) {
            while (q != null && q.moveToNext()) into.add(q.getLong(0));
        }
    }

    static void delete(Context c, Doomed d) {
        for (int i = 0; i < d.sms.size(); i += 500) {
            c.getContentResolver().delete(SMS, "_id IN " + in(d.sms.subList(i, Math.min(d.sms.size(), i + 500))), null);
        }
        for (int i = 0; i < d.mms.size(); i += 500) {
            c.getContentResolver().delete(MMS, "_id IN " + in(d.mms.subList(i, Math.min(d.mms.size(), i + 500))), null);
        }
    }

    // Search

    static final class Hit {
        long thread, date;
        String address = "", text = "";
    }

    /** Messages whose text has {@code query}, newest first, at most 100 of each kind. */
    static List<Hit> search(Context c, String query) {
        String like = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<Hit> all = new ArrayList<>();
        try (Cursor q = query(c, SMS, new String[]{"thread_id", "date", "address", "body"},
                "body LIKE ? ESCAPE '\\' AND type!=3", new String[]{like}, "date DESC LIMIT 100")) {
            while (q != null && q.moveToNext()) {
                Hit h = new Hit();
                h.thread = q.getLong(0);
                h.date = q.getLong(1);
                h.address = q.getString(2) == null ? "" : q.getString(2);
                h.text = q.getString(3);
                all.add(h);
            }
        }
        Map<Long, String> found = new HashMap<>();
        try (Cursor q = query(c, PARTS, new String[]{"mid", "text"}, "ct='text/plain' AND text LIKE ? ESCAPE '\\'",
                new String[]{like}, "_id DESC LIMIT 100")) {
            while (q != null && q.moveToNext()) found.put(q.getLong(0), q.getString(1));
        }
        if (!found.isEmpty()) {
            List<Msg> mms = new ArrayList<>();
            readMms(c, "_id IN " + in(new ArrayList<>(found.keySet())), null, null, mms);
            for (Msg m : mms) {
                Hit h = new Hit();
                h.thread = m.thread;
                h.date = m.date;
                h.text = found.get(m.id);
                List<String> to = recipients(c, m.thread);
                h.address = to.isEmpty() ? "" : to.get(0);
                all.add(h);
            }
        }
        Collections.sort(all, (a, b) -> Long.compare(b.date, a.date));
        return all;
    }

    // Blocking: the system's own list, which the phone applies to calls and SMS without running anything of ours.

    static boolean blocked(Context c, String address) {
        try {
            return !address.isEmpty() && BlockedNumberContract.canCurrentUserBlockNumbers(c)
                    && BlockedNumberContract.isBlocked(c, address);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void block(Context c, String address, boolean on) {
        if (on) {
            c.getContentResolver().insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                    values(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, address));
        } else {
            BlockedNumberContract.unblock(c, address);
        }
    }
}
