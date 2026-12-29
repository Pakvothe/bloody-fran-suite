package ar.fran.bloody.mail;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Bringing a mailbox up to date, asking only for what changed. The caller holds the account's lock. */
final class Sync {
    static final int INBOX_KEEP = 500, OTHER_KEEP = 100, BATCH = 50, MORE_ROUNDS = 6, MORE_ENOUGH = 10;
    /** New mail this small or less is brought whole while the connection is open: opening it is then immediate. */
    private static final int AHEAD_BYTES = 150_000, AHEAD_MOST = 5, LONG_PIECE = 32_768;
    static final String[] CATEGORIES = {"primary", "promotions", "social", "updates", "forums"};
    private static final String HEADERS = "BODY.PEEK[HEADER.FIELDS (FROM TO CC BCC REPLY-TO SUBJECT DATE MESSAGE-ID "
            + "IN-REPLY-TO REFERENCES LIST-UNSUBSCRIBE LIST-UNSUBSCRIBE-POST)]";

    private Sync() {}

    // Folders

    /** The mailboxes of the account and what each one is for. */
    static void folders(Context c, Account a, Imap imap) throws IOException {
        List<Imap.Folder> all = imap.list();
        if (all.isEmpty()) return;
        Set<String> names = new HashSet<>(), taken = new HashSet<>();
        for (Imap.Folder f : all) {
            if (f.attributes.contains("\\noselect") || f.attributes.contains("\\nonexistent")) continue;
            String role = role(f);
            if (!role.equals("other") && !taken.add(role)) role = "other";
            names.add(f.name);
            Store.addBox(c, a.id, f.name, role, !role.equals("other") || f.attributes.contains("\\important")
                    || f.name.startsWith("[Gmail]") || f.name.startsWith("[Google Mail]"));
        }
        for (Store.Box b : Store.boxes(c, "account=?", a.id)) {
            if (names.contains(b.name)) continue;
            Store.db(c).delete("msg", "mbox=?", Store.strings(b.id));
            Store.db(c).delete("mbox", "id=?", Store.strings(b.id));
        }
    }

    private static String role(Imap.Folder f) {
        if (f.name.equalsIgnoreCase("INBOX")) return "inbox";
        Set<String> at = f.attributes;
        if (at.contains("\\sent")) return "sent";
        if (at.contains("\\drafts")) return "drafts";
        if (at.contains("\\trash")) return "trash";
        if (at.contains("\\junk")) return "spam";
        if (at.contains("\\all")) return "all";
        if (at.contains("\\archive")) return "archive";
        if (at.contains("\\flagged")) return "flagged";
        // Servers without SPECIAL-USE: the usual names.
        String n = f.name.toLowerCase(Locale.ROOT);
        if (n.startsWith("inbox.") || n.startsWith("inbox/")) n = n.substring(6);
        switch (n) {
            case "sent": case "sent items": case "sent messages": return "sent";
            case "drafts": return "drafts";
            case "trash": case "deleted items": case "deleted messages": return "trash";
            case "junk": case "spam": case "junk e-mail": return "spam";
            case "archive": case "archives": return "archive";
            default: return "other";
        }
    }

    /** The mailbox of a role, listing or creating it when needed. Null when there is none. */
    static Store.Box need(Context c, Account a, Imap imap, String role, String create) throws IOException {
        Store.Box b = Store.role(c, a.id, role);
        if (b == null) {
            folders(c, a, imap);
            b = Store.role(c, a.id, role);
        }
        if (b == null && create != null && !a.gmail) {
            try {
                imap.run("CREATE ", Imap.text(create));
            } catch (Imap.Refused exists) { /* another client made it */ }
            Store.addBox(c, a.id, create, role, true);
            b = Store.role(c, a.id, role);
        }
        return b;
    }

    // One mailbox

    static void inbox(Context c, Account a, Imap imap) throws IOException {
        Store.Box b = Store.role(c, a.id, "inbox");
        if (b == null) {
            folders(c, a, imap);
            b = Store.role(c, a.id, "inbox");
        }
        if (b != null) box(c, a, imap, b);
    }

    static void box(Context c, Account a, Imap imap, Store.Box b) throws IOException {
        SQLiteDatabase d = Store.db(c);
        Imap.Selected now = imap.select(b.name);
        SyncPlan plan = SyncPlan.of(b.state, now);
        boolean inbox = b.role.equals("inbox");
        long keep = Math.max(b.keep, inbox ? INBOX_KEEP : OTHER_KEEP), low = b.low;
        List<Long> added = new ArrayList<>();
        long highest = 0;
        int sorted = 0;
        if (plan.reset) d.delete("msg", "mbox=?", Store.strings(b.id));
        if (plan.first) {
            // Newest first, so that the list has something while the rest arrives.
            long floor = Math.max(1, now.exists - keep + 1);
            low = Math.max(1, now.uidnext);
            if (now.exists > BATCH) imap.compress();
            for (long to = now.exists; to >= floor; to -= BATCH) {
                if (to == now.exists - BATCH && inbox && a.gmail && !added.isEmpty()) {
                    // The first screen in its categories, without waiting for the rest.
                    categories(c, imap, b, added);
                    sorted = added.size();
                    Mail.changed();
                }
                fetch(c, a, imap, b, false, Math.max(floor, to - BATCH + 1) + ":" + to, added);
                Mail.changed();
            }
            // The UID where the window starts; older rows that a search left are not part of it.
            List<Long> start = now.exists == 0 ? new ArrayList<>() : imap.search(true, Long.toString(floor));
            // Rows of an earlier attempt may have left the mailbox since.
            if (!plan.reset) gone(c, imap, b, start.isEmpty() ? low : start.get(0), now);
            if (floor == 1) low = 1;
            else if (!start.isEmpty()) low = start.get(0);
        } else {
            int arrived = 0;
            if (plan.fetchNew) {
                long from = Math.max(1, b.state.uidnext);
                List<Long> uids = new ArrayList<>();
                boolean few = now.uidnext > from && now.uidnext - from <= BATCH;
                if (few) {
                    fetch(c, a, imap, b, true, from + ":" + (now.uidnext - 1), added);
                    arrived = added.size();
                }
                // "n:*" also gives the last message when it is older than n.
                else for (long uid : imap.search(true, "UID " + from + ":*")) if (uid >= from) uids.add(uid);
                Collections.sort(uids);
                if (!few) arrived = uids.size();
                for (int i = 0; i < uids.size(); i += BATCH) {
                    List<Long> some = uids.subList(i, Math.min(uids.size(), i + BATCH));
                    fetch(c, a, imap, b, true, Names.set(some), added);
                }
                if (!uids.isEmpty()) highest = uids.get(uids.size() - 1);
            }
            if (plan.fetchFlags && b.state.uidnext > low) flags(c, a, imap, b, low, now);
            if (SyncPlan.gone(b.state, now, arrived)) gone(c, imap, b, low, now);
            if (plan.fetchFlags) older(c, a, imap, b, low);
        }
        if (now.uidnext == 0) {
            highest = Math.max(highest, Store.number(d, "SELECT MAX(uid) FROM msg WHERE mbox=?", b.id));
        }
        if (inbox && a.gmail && added.size() > sorted) categories(c, imap, b, added.subList(sorted, added.size()));
        // Only the newest are kept, plus what was opened and what was asked for with "more".
        List<Long> old = Store.numbers(d, "SELECT id FROM msg WHERE mbox=? AND hidden=0 AND uid>=? "
                + "ORDER BY uid DESC LIMIT -1 OFFSET ?", b.id, low, keep);
        if (!old.isEmpty()) {
            low = Store.number(d, "SELECT MIN(uid) FROM msg WHERE mbox=? AND uid>=? AND id NOT IN " + Store.in(old),
                    b.id, low);
            for (long id : old) if (!Mail.bodyFile(c, id).exists()) d.delete("msg", "id=?", Store.strings(id));
        }
        d.update("mbox", Store.values("uidvalidity", now.uidvalidity, "uidnext", Math.max(1, Math.max(now.uidnext, highest + 1)),
                "modseq", now.modseq, "total", now.exists, "low", low, "keep", keep), "id=?", Store.strings(b.id));
        if (inbox) {
            d.update("account", Store.values("synced", System.currentTimeMillis()), "id=?", Store.strings(a.id));
            if (!plan.first) Notify.newMail(c, a, added);
            Notify.clean(c, a.id);
        }
        Mail.changed();
        if (inbox && !plan.first && added.size() <= AHEAD_MOST) ahead(c, imap, b, added);
        snippets(c, imap, b);
    }

    /**
     * The start of messages whose first bytes were all style: a longer piece of the newest ones, a few each time. What
     * still says nothing gets a space, so that it is not asked for again.
     */
    private static void snippets(Context c, Imap imap, Store.Box b) throws IOException {
        SQLiteDatabase d = Store.db(c);
        Map<String, List<Long>> groups = new LinkedHashMap<>();
        Map<Long, String[]> rows = new LinkedHashMap<>();
        try (Cursor q = d.rawQuery("SELECT m.id, m.uid, p.section, p.encoding, p.charset FROM msg m JOIN part p ON "
                + "p.message=m.id AND p.show=1 WHERE m.mbox=? AND m.snippet='' AND m.hidden=0 ORDER BY m.uid DESC LIMIT "
                + BATCH, Store.strings(b.id))) {
            while (q.moveToNext()) {
                if (!q.getString(2).matches("[0-9.]{1,40}")) continue;
                rows.put(q.getLong(1), new String[]{q.getString(0), q.getString(3), q.getString(4)});
                groups.computeIfAbsent(q.getString(2), k -> new ArrayList<>()).add(q.getLong(1));
            }
        }
        if (rows.isEmpty()) return;
        if (rows.size() > 5) imap.compress();
        imap.on(b.name);
        for (Map.Entry<String, List<Long>> g : groups.entrySet()) {
            Map<Long, String> found = new LinkedHashMap<>();
            for (Imap.Fetched f : imap.fetch(true, Names.set(g.getValue()), "(UID BODY.PEEK[" + g.getKey() + "]<0."
                    + LONG_PIECE + ">)")) {
                String[] r = rows.get(f.number("UID"));
                Object value = f.starting("BODY[");
                if (r == null || !(value instanceof byte[])) continue;
                String s = Core.text(Core.SNIPPET, "h" + string(transfer((byte[]) value, r[1]), r[2]));
                if (s != null) found.put(f.number("UID"), s);
            }
            d.beginTransaction();
            try {
                for (long uid : g.getValue()) {
                    String s = found.getOrDefault(uid, "");
                    d.execSQL("UPDATE msg SET snippet=?1, search=search || ' ' || ?2 WHERE id=?3 AND snippet=''",
                            new Object[]{s.isEmpty() ? " " : s, fold(s), rows.get(uid)[0]});
                }
                d.setTransactionSuccessful();
            } finally {
                d.endTransaction();
            }
        }
        Mail.changed();
    }

    private static void ahead(Context c, Imap imap, Store.Box b, List<Long> added) {
        for (long id : Store.numbers(Store.db(c), "SELECT m.id FROM msg m WHERE m.id IN " + Store.in(added)
                + " AND m.unread=1 AND m.hidden=0 AND (m.category IS NULL OR m.category='primary') AND (SELECT p.size FROM "
                + "part p WHERE p.message=m.id AND p.show>0 ORDER BY p.show LIMIT 1) BETWEEN 1 AND " + AHEAD_BYTES)) {
            if (Mail.bodyFile(c, id).exists()) continue;
            Store.Box now = Store.box(c, b.id);
            long uid = Store.number(Store.db(c), "SELECT uid FROM msg WHERE id=?", id);
            if (now == null || uid == 0) continue;
            try {
                body(c, imap, now, id, uid);
            } catch (Imap.Refused e) {
                return;
            } catch (IOException e) {
                // The mail is saved: only the connection, left halfway, is of no more use.
                imap.cut();
                return;
            }
        }
    }

    /**
     * Older mail than what is saved, up to a few batches when a category is being read, since a batch may bring little
     * of it. Gives whether there is more on the server.
     */
    static boolean more(Context c, Account a, Imap imap, Store.Box b, String category) throws IOException {
        if (b.state.uidnext == 0) {
            box(c, a, imap, b);
            return true;
        }
        Imap.Selected now = imap.select(b.name);
        if (now.uidvalidity != b.state.uidvalidity) {
            box(c, a, imap, b);
            return true;
        }
        List<Long> at = imap.search(false, "UID " + b.low + ":*");
        long end = at.isEmpty() ? now.exists : Collections.min(at) - 1;
        // Without a message at or above "low", "n:*" matches the last one, which is older: take from the end.
        if (!at.isEmpty() && imap.search(true, "UID " + b.low + ":*").stream().allMatch(u -> u < b.low)) end = now.exists;
        SQLiteDatabase d = Store.db(c);
        long low = b.low, keep = Math.max(b.keep, b.role.equals("inbox") ? INBOX_KEEP : OTHER_KEEP), found = 0;
        for (int round = 0; end >= 1 && round < MORE_ROUNDS && found < MORE_ENOUGH; round++, end -= BATCH) {
            List<Long> added = new ArrayList<>();
            fetch(c, a, imap, b, false, Math.max(1, end - BATCH + 1) + ":" + end, added);
            if (!added.isEmpty()) {
                if (b.role.equals("inbox") && a.gmail) categories(c, imap, b, added);
                low = Math.min(low, Store.number(d, "SELECT MIN(uid) FROM msg WHERE id IN " + Store.in(added)));
                keep += added.size();
                // After each batch: what came is kept if the next one fails.
                d.update("mbox", Store.values("low", low, "keep", keep), "id=?", Store.strings(b.id));
            }
            Mail.changed();
            found += category == null ? BATCH : Store.number(d, "SELECT COUNT(*) FROM msg WHERE category=? AND id IN "
                    + Store.in(added), category);
        }
        snippets(c, imap, b);
        // From the first one: nothing older is missing.
        if (end < 1) d.update("mbox", Store.values("low", 1), "id=?", Store.strings(b.id));
        return end >= 1;
    }

    private static void flags(Context c, Account a, Imap imap, Store.Box b, long low, Imap.Selected now)
            throws IOException {
        SQLiteDatabase d = Store.db(c);
        boolean since = now.modseq > 0 && b.state.modseq > 0 && imap.has("CONDSTORE");
        List<Imap.Fetched> all = imap.fetch(true, low + ":" + (b.state.uidnext - 1),
                (a.gmail ? "(UID FLAGS X-GM-LABELS)" : "(UID FLAGS)")
                        + (since ? " (CHANGEDSINCE " + b.state.modseq + ")" : ""));
        d.beginTransaction();
        try {
            // Read inside the transaction: an action queued meanwhile waits for it, and is not overwritten.
            Set<Long> pending = Mail.pending(c, a.id);
            for (Imap.Fetched f : all) {
                long uid = f.number("UID");
                long id = Store.number(d, "SELECT id FROM msg WHERE mbox=? AND uid=?", b.id, uid);
                // What is waiting to be sent to the server wins over what the server still has.
                if (id == 0 || pending.contains(id) || f.items.get("FLAGS") == null) continue;
                ContentValues v = flagValues(f);
                d.update("msg", v, "id=?", Store.strings(id));
                long gmid = a.gmail ? Store.number(d, "SELECT gmid FROM msg WHERE id=?", id) : 0;
                if (gmid != 0) d.update("msg", v, "account=? AND gmid=? AND id!=?", Store.strings(a.id, gmid, id));
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    private static void gone(Context c, Imap imap, Store.Box b, long low, Imap.Selected now) throws IOException {
        Set<Long> there = now.exists == 0 ? new HashSet<>() : new HashSet<>(imap.search(true, "UID " + low + ":*"));
        SQLiteDatabase d = Store.db(c);
        List<Long> gone = new ArrayList<>();
        try (Cursor q = d.rawQuery("SELECT id, uid FROM msg WHERE mbox=? AND uid>=?", Store.strings(b.id, low))) {
            while (q.moveToNext()) if (!there.contains(q.getLong(1))) gone.add(q.getLong(0));
        }
        if (!gone.isEmpty()) d.delete("msg", "id IN " + Store.in(gone), null);
    }

    /** Saved mail older than the window, found by a search or kept because it was opened: how it is now, or gone. */
    private static void older(Context c, Account a, Imap imap, Store.Box b, long low) throws IOException {
        SQLiteDatabase d = Store.db(c);
        List<Long> uids = Store.numbers(d, "SELECT uid FROM msg WHERE mbox=? AND uid<? AND hidden=0 ORDER BY uid DESC "
                + "LIMIT 200", b.id, low);
        if (uids.isEmpty()) return;
        List<Imap.Fetched> all = imap.fetch(true, Names.set(uids), a.gmail ? "(UID FLAGS X-GM-LABELS)" : "(UID FLAGS)");
        Set<Long> gone = new HashSet<>(uids);
        d.beginTransaction();
        try {
            Set<Long> pending = Mail.pending(c, a.id);
            for (Imap.Fetched f : all) {
                long uid = f.number("UID");
                gone.remove(uid);
                long id = Store.number(d, "SELECT id FROM msg WHERE mbox=? AND uid=?", b.id, uid);
                if (id == 0 || pending.contains(id) || f.items.get("FLAGS") == null) continue;
                d.update("msg", flagValues(f), "id=?", Store.strings(id));
            }
            if (!gone.isEmpty()) {
                d.delete("msg", "mbox=? AND uid IN " + Store.in(new ArrayList<>(gone)), Store.strings(b.id));
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    private static void categories(Context c, Imap imap, Store.Box b, List<Long> added) throws IOException {
        SQLiteDatabase d = Store.db(c);
        List<Long> uids = Store.numbers(d, "SELECT uid FROM msg WHERE id IN " + Store.in(added));
        if (uids.isEmpty()) return;
        String range = "UID " + Collections.min(uids) + ":" + Collections.max(uids) + " X-GM-RAW ";
        List<String> texts = new ArrayList<>();
        for (String category : CATEGORIES) texts.add("category:" + category);
        List<List<Long>> all = imap.searches(range, texts);
        for (int i = 0; i < CATEGORIES.length; i++) {
            String category = CATEGORIES[i];
            List<Long> found = all.get(i);
            if (!found.isEmpty()) {
                d.update("msg", Store.values("category", category), "mbox=? AND uid IN " + Store.in(found),
                        Store.strings(b.id));
            }
        }
    }

    // Messages

    private static final class Shown {
        String section, encoding, charset;
        boolean html;
        long size;
    }

    /** Saves the messages of a set that are not saved yet, with their snippets; adds their row ids. */
    static void fetch(Context c, Account a, Imap imap, Store.Box b, boolean uid, String set, List<Long> added)
            throws IOException {
        List<Imap.Fetched> all = imap.fetch(uid, set, "(UID FLAGS INTERNALDATE BODYSTRUCTURE " + HEADERS
                + (a.gmail ? " X-GM-THRID X-GM-MSGID X-GM-LABELS)" : ")"));
        SQLiteDatabase d = Store.db(c);
        Map<Long, Shown> snippets = new LinkedHashMap<>();
        Map<Long, Long> rows = new LinkedHashMap<>();
        Set<Long> pending = Mail.pending(c, a.id);
        d.beginTransaction();
        try {
            for (Imap.Fetched f : all) {
                long u = f.number("UID");
                if (u == 0 || f.starting("BODY[HEADER") == null) continue;
                long old = Store.number(d, "SELECT id FROM msg WHERE mbox=? AND uid=?", b.id, u);
                if (old != 0) {
                    // Below the window it was saved by a search, or by bringing older mail and being cut.
                    if (u < b.state.uidnext && u >= b.low) continue;
                    // What waits to be sent to the server wins over what the server still has.
                    boolean ours = pending.contains(old)
                            || Store.number(d, "SELECT hidden FROM msg WHERE id=?", old) != 0;
                    if (!ours && f.items.get("FLAGS") != null) {
                        d.update("msg", flagValues(f), "id=?", Store.strings(old));
                    }
                    // Saved by a sync that was cut before it finished: its text, category and notice may be missing.
                    if (ours || Store.number(d, "SELECT id FROM msg WHERE id=? AND snippet!=''", old) != 0) {
                        added.add(old);
                        continue;
                    }
                    d.delete("msg", "id=?", Store.strings(old));
                }
                Shown shown = new Shown();
                long id = insert(d, a, b, f, u, shown);
                added.add(id);
                if (shown.section != null) {
                    snippets.put(u, shown);
                    rows.put(u, id);
                }
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        // Who and what about are worth showing before the snippets.
        if (!rows.isEmpty()) Mail.changed();
        // One FETCH for all the messages whose text is in the same section.
        Map<String, List<Long>> groups = new LinkedHashMap<>();
        for (Map.Entry<Long, Shown> e : snippets.entrySet()) {
            String key = e.getValue().section + "]<0." + (e.getValue().html ? 4096 : 1536) + ">";
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(e.getKey());
        }
        for (Map.Entry<String, List<Long>> g : groups.entrySet()) {
            List<Imap.Fetched> texts = imap.fetch(true, Names.set(g.getValue()), "(UID BODY.PEEK[" + g.getKey() + ")");
            d.beginTransaction();
            try {
                for (Imap.Fetched f : texts) {
                    long u = f.number("UID");
                    Shown s = snippets.get(u);
                    Object value = f.starting("BODY[");
                    if (s == null || !(value instanceof byte[])) continue;
                    String text = string(transfer((byte[]) value, s.encoding), s.charset);
                    String snippet = Core.text(Core.SNIPPET, (s.html ? "h" : "p") + text);
                    if (snippet == null) continue;
                    d.execSQL("UPDATE msg SET snippet=?1, search=search || ' ' || ?2 WHERE id=?3",
                            new Object[]{snippet, fold(snippet), rows.get(u)});
                }
                d.setTransactionSuccessful();
            } finally {
                d.endTransaction();
            }
        }
    }

    static String fold(String s) {
        String f = Core.text(Core.FOLD, s);
        return f == null ? s.toLowerCase(Locale.ROOT) : f;
    }

    static byte[] transfer(byte[] bytes, String encoding) {
        if (!"base64".equalsIgnoreCase(encoding) && !"quoted-printable".equalsIgnoreCase(encoding)) return bytes;
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        byte[] head = (encoding.toLowerCase(Locale.ROOT) + "\0").getBytes(StandardCharsets.US_ASCII);
        in.write(head, 0, head.length);
        in.write(bytes, 0, bytes.length);
        byte[] out = Core.run(Core.TRANSFER, in.toByteArray());
        return out == null ? bytes : out;
    }

    static String string(byte[] bytes, String charset) {
        Charset set = StandardCharsets.UTF_8;
        try {
            if (charset != null && !charset.isEmpty() && !charset.equalsIgnoreCase("us-ascii")) {
                set = Charset.forName(charset);
            }
        } catch (IllegalArgumentException unknown) { /* UTF-8 */ }
        return new String(bytes, set);
    }

    private static ContentValues flagValues(Imap.Fetched f) {
        boolean seen = false, flagged = false, draft = false;
        Object flags = f.items.get("FLAGS");
        if (flags instanceof List) {
            for (Object o : (List<?>) flags) {
                String s = Imap.str(o);
                if ("\\Seen".equalsIgnoreCase(s)) seen = true;
                if ("\\Flagged".equalsIgnoreCase(s)) flagged = true;
                if ("\\Draft".equalsIgnoreCase(s)) draft = true;
            }
        }
        ContentValues v = Store.values("unread", !seen, "starred", flagged, "draft", draft);
        Object labels = f.items.get("X-GM-LABELS");
        if (labels instanceof List) {
            StringBuilder s = new StringBuilder();
            for (Object o : (List<?>) labels) s.append(Imap.str(o)).append('\n');
            v.put("labels", s.toString());
        }
        return v;
    }

    /** A value of a header record; unknown charsets come with their raw bytes. */
    private static String header(Core.Record r) {
        if (r.tag < 64) return r.text();
        int zero = 0;
        while (zero < r.value.length && r.value[zero] != 0) zero++;
        if (zero == r.value.length) return r.text();
        String charset = new String(r.value, 0, zero, StandardCharsets.US_ASCII);
        return string(java.util.Arrays.copyOfRange(r.value, zero + 1, r.value.length), charset);
    }

    /** "Name &lt;address&gt;", quoted when the name would otherwise split the list. */
    static String person(String name, String address) {
        if (name.isEmpty() || name.equals(address)) {
            // A server may put two where one belongs: kept together, it is an address nobody can send to.
            return address.indexOf(',') >= 0 || address.indexOf(';') >= 0 ? "<" + address + ">" : address;
        }
        if (name.matches("(?s).*[,;:<>\"@()\\[\\]\\\\].*")) name = Imap.quoted(name);
        return name + " <" + address + ">";
    }

    private static long internalDate(String s) {
        if (s == null) return 0;
        SimpleDateFormat f = new SimpleDateFormat("d-MMM-yyyy HH:mm:ss Z", Locale.US);
        Date date = f.parse(s.trim(), new ParsePosition(0));
        return date == null ? 0 : date.getTime();
    }

    /** The header block; an enormous one was put in a file, and its first megabyte is enough. */
    private static byte[] headers(Imap.Fetched f) {
        Object raw = f.starting("BODY[HEADER");
        File big = f.file(raw);
        if (big == null) return raw instanceof byte[] ? (byte[]) raw : new byte[0];
        byte[] first = new byte[(int) Math.min(big.length(), 1 << 20)];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(big))) {
            in.readFully(first);
            return first;
        } catch (IOException e) {
            return new byte[0];
        } finally {
            big.delete();
        }
    }

    private static long insert(SQLiteDatabase d, Account a, Store.Box b, Imap.Fetched f, long uid, Shown shown) {
        String fromName = "", from = "", subject = "", mid = "", inreply = "", refs = "", unsub = null;
        StringBuilder to = new StringBuilder(), cc = new StringBuilder(), reply = new StringBuilder();
        long date = internalDate(f.string("INTERNALDATE"));
        for (Core.Record r : Core.records(Core.run(Core.HEADERS, headers(f)))) {
            String v = header(r);
            int tag = r.tag & 63;
            if (tag == 1) fromName = v;
            else if (tag == 2) from = v;
            else if (tag >= 3 && tag <= 6) {
                int zero = v.indexOf('\0');
                String one = zero < 0 ? v : person(v.substring(0, zero), v.substring(zero + 1));
                StringBuilder list = tag == 3 ? to : tag == 4 ? cc : tag == 6 ? reply : null;
                if (list != null) list.append(list.length() == 0 ? "" : ", ").append(one);
            } else if (tag == 7) subject = v;
            else if (tag == 8 && date == 0) date = Imap.number(v.getBytes(StandardCharsets.US_ASCII));
            else if (tag == 9) mid = v;
            else if (tag == 10) inreply = v;
            else if (tag == 11) refs = v;
            else if (tag == 12) unsub = v;
        }
        if (fromName.isEmpty()) fromName = from;
        Object thrid = f.items.get("X-GM-THRID");
        long gmid = a.gmail ? f.number("X-GM-MSGID") : 0;
        long thread = a.gmail && thrid != null ? Imap.number(thrid)
                : Names.threadOf(refs, inreply, mid.isEmpty() ? b.id + "/" + uid : mid);

        Object structure = f.items.get("BODYSTRUCTURE");
        StringBuilder text = new StringBuilder();
        if (structure instanceof List) write(text, structure, 0);
        List<String[]> parts = new ArrayList<>();
        String[] now = null;
        for (Core.Record r : Core.records(text.length() == 0 ? null
                : Core.run(Core.STRUCTURE, text.toString().getBytes(StandardCharsets.UTF_8)))) {
            if (r.tag == 1) parts.add(now = new String[]{"", "", "", "", "", "", "", "", ""});
            // A name in a charset the core does not know comes as tag + 64, like in headers.
            if (now != null && (r.tag & 63) >= 1 && (r.tag & 63) <= 9) now[(r.tag & 63) - 1] = header(r);
        }
        boolean html = false, files = false;
        Shown plain = null, rich = null;
        List<String[]> attached = new ArrayList<>();
        for (String[] p : parts) {
            if (p[8].equals("1") || p[8].equals("2")) {
                Shown s = new Shown();
                s.section = p[0];
                s.charset = p[2];
                s.encoding = p[3];
                s.size = Imap.number(p[4].getBytes(StandardCharsets.US_ASCII));
                s.html = p[8].equals("1");
                if (s.html) rich = s;
                else plain = s;
                html |= s.html;
            } else if (p[7].equalsIgnoreCase("attachment") || !p[5].isEmpty() || !p[1].startsWith("text/")) {
                attached.add(p);
                files |= p[6].isEmpty() || p[7].equalsIgnoreCase("attachment");
            }
        }
        Shown best = plain != null ? plain : rich;
        // Only digits and dots go into a command.
        if (best != null && best.section.matches("[0-9.]{1,40}")) {
            shown.section = best.section;
            shown.charset = best.charset;
            shown.encoding = best.encoding;
            shown.html = best.html;
        }

        ContentValues v = flagValues(f);
        v.putAll(Store.values("account", a.id, "mbox", b.id, "uid", uid, "thread", thread, "gmid", gmid, "mid", mid,
                "inreply", inreply, "refs", refs, "fromName", fromName, "fromAddr", from, "tos", to.toString(), "cc",
                cc.toString(), "replyTo", reply.toString(), "subject", subject, "snippet", "", "date", date, "files",
                files, "html", html, "unsub", unsub, "search", fold(fromName + " " + from + " " + subject)));
        long id = d.insert("msg", null, v);
        for (String[] p : attached) {
            long size = Imap.number(p[4].getBytes(StandardCharsets.US_ASCII));
            if (p[3].equalsIgnoreCase("base64")) size = size / 4 * 3;
            d.insert("part", null, Store.values("message", id, "section", p[0], "name", Names.safe(p[5]), "mime",
                    p[1], "charset", p[2], "encoding", p[3], "size", size, "cid", p[6].isEmpty() ? null : p[6],
                    "disposition", p[7], "show", 0));
        }
        // The text parts too, to fetch the body later without asking for the structure again.
        for (Shown s : new Shown[]{plain, rich}) {
            if (s == null) continue;
            d.insert("part", null, Store.values("message", id, "section", s.section, "name", "", "mime",
                    s.html ? "text/html" : "text/plain", "charset", s.charset, "encoding", s.encoding, "size", s.size,
                    "cid", null, "disposition", "", "show", s.html ? 1 : 2));
        }
        return id;
    }

    /** The structure back as the text the core reads. */
    private static void write(StringBuilder s, Object o, int depth) {
        if (s.length() > 100_000) return;
        if (o == null) {
            s.append("NIL");
        } else if (o instanceof List) {
            s.append('(');
            if (depth < 50) {
                boolean first = true;
                for (Object item : (List<?>) o) {
                    if (!first) s.append(' ');
                    first = false;
                    write(s, item, depth + 1);
                }
            }
            s.append(')');
        } else {
            String v = Imap.str(o);
            // Numbers and NIL stay bare; everything else is quoted, which reads the same.
            if (v.matches("\\d+")) s.append(v);
            else s.append(Imap.quoted(v.replace('\r', ' ').replace('\n', ' ')));
        }
    }

    /** The whole text of a message into its file: one byte, 'h' or 'p', and UTF-8. */
    static void body(Context c, Imap imap, Store.Box b, long id, long uid) throws IOException {
        String section = null, encoding = "", charset = "";
        boolean html = false;
        try (Cursor q = Store.db(c).rawQuery("SELECT section, encoding, charset, show FROM part WHERE message=? AND "
                + "show>0 ORDER BY show", Store.strings(id))) {
            if (q.moveToFirst()) {
                section = q.getString(0);
                encoding = q.getString(1);
                charset = q.getString(2);
                html = q.getInt(3) == 1;
            }
        }
        String text = "";
        if (section != null && section.matches("[0-9.]{1,40}")) {
            Imap.Selected s = imap.on(b.name);
            if (s.uidvalidity != b.state.uidvalidity) throw new IOException("Changed");
            List<Imap.Fetched> got = imap.fetch(true, Long.toString(uid), "(UID BODY.PEEK[" + section + "]<0.2000000>)");
            byte[] bytes = null;
            for (Imap.Fetched f : got) {
                Object value = f.starting("BODY[");
                if (!(value instanceof byte[])) continue;
                File spilled = f.file(value);
                if (spilled != null) {
                    bytes = java.nio.file.Files.readAllBytes(spilled.toPath());
                    spilled.delete();
                } else {
                    bytes = (byte[]) value;
                }
            }
            if (bytes == null) throw new IOException("The message is no longer there");
            text = string(transfer(bytes, encoding), charset);
        }
        File to = Mail.bodyFile(c, id), tmp = new File(to.getPath() + ".tmp");
        try (java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
            out.write(html ? 'h' : 'p');
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(to)) throw new IOException("Cannot save");
        Mail.prune(to.getParentFile(), 20L << 20, to);
    }
}
