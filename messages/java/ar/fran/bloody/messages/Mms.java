package ar.fran.bloody.messages;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.telephony.SmsManager;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Multimedia messages: the phone moves the packets, the core reads and writes them, and they are kept in the provider.
 * Everything here runs on the writing thread.
 */
final class Mms {
    private static final int OK_STATUS = 128, DOWNLOADING = 1, DOWNLOAD_FAILED = 2;

    private Mms() {}

    static final class Item {
        final String type, name;
        final byte[] data;

        Item(String type, String name, byte[] data) {
            this.type = type;
            this.name = name;
            this.data = data;
        }
    }

    static File file(Context c, String name) {
        File dir = new File(c.getCacheDir(), "mms");
        dir.mkdirs();
        return new File(dir, name);
    }

    private static Uri shared(Context c, String name) {
        return Uri.parse("content://" + c.getPackageName() + ".files/pdu/" + name);
    }

    private static SharedPreferences notes(Context c) {
        return c.getSharedPreferences("mms", 0);
    }

    // Writing a message with its parts and addresses, whole or not at all.

    static long store(Context c, ContentValues pdu, List<Item> items, List<String> from, List<String> to, List<String> cc) {
        // The parts wait under an id no message can have, until the message they belong to exists.
        long temporary = System.currentTimeMillis();
        Uri parts = Uri.parse("content://mms/" + temporary + "/part");
        notes(c).edit().putLong("parts", temporary).commit();
        long id = -1;
        try {
            int seq = 0;
            for (Item item : items) {
                ContentValues v = new ContentValues();
                boolean smil = item.type.equals("application/smil"), words = smil || item.type.equals("text/plain");
                v.put("seq", smil ? -1 : seq++);
                v.put("ct", item.type);
                v.put("name", item.name);
                v.put("cl", item.name);
                v.put("cid", "<" + item.name + ">");
                if (words) {
                    v.put("chset", 106);
                    v.put("text", new String(item.data, StandardCharsets.UTF_8));
                }
                Uri part = c.getContentResolver().insert(parts, v);
                if (part == null) throw new IllegalStateException("part");
                if (!words) {
                    try (OutputStream out = c.getContentResolver().openOutputStream(part)) {
                        out.write(item.data);
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            Uri made = c.getContentResolver().insert(Uri.parse(pdu.getAsInteger("msg_box") == Store.INBOX
                    ? "content://mms/inbox" : "content://mms/outbox"), pdu);
            if (made == null) throw new IllegalStateException("pdu");
            id = Long.parseLong(made.getLastPathSegment());
            notes(c).edit().putLong("id", id).commit();
            if (!items.isEmpty()) Store.update(c, parts, Store.values("mid", id), null);
            addresses(c, id, from, Store.ADDR_FROM);
            addresses(c, id, to, Store.ADDR_TO);
            addresses(c, id, cc, Store.ADDR_CC);
            notes(c).edit().remove("parts").remove("id").commit();
            return id;
        } catch (RuntimeException e) {
            undo(c, temporary, id);
            throw e;
        }
    }

    private static void addresses(Context c, long id, List<String> all, int type) {
        for (String a : all) {
            ContentValues v = new ContentValues();
            v.put("address", a.equals("insert-address-token") ? a : Store.pack(a));
            v.put("charset", 106);
            v.put("type", type);
            if (c.getContentResolver().insert(Uri.parse("content://mms/" + id + "/addr"), v) == null) {
                throw new IllegalStateException("addr");
            }
        }
    }

    private static void undo(Context c, long parts, long id) {
        try {
            if (parts != 0) c.getContentResolver().delete(Uri.parse("content://mms/" + parts + "/part"), null, null);
            if (id > 0) c.getContentResolver().delete(Uri.withAppendedPath(Store.MMS, Long.toString(id)), null, null);
        } catch (RuntimeException e) {
            Log.w("messages", "undo", e);
        }
        notes(c).edit().remove("parts").remove("id").commit();
    }

    // Receiving

    private static List<String> all(List<Core.Record> records, int tag) {
        List<String> out = new ArrayList<>();
        for (Core.Record r : records) if (r.tag == tag) out.add(r.text());
        return out;
    }

    private static String one(List<Core.Record> records, int tag) {
        for (Core.Record r : records) if (r.tag == tag) return r.text();
        return "";
    }

    private static long count(List<Core.Record> records, int tag) {
        String s = one(records, tag);
        return s.isEmpty() ? 0 : Long.parseLong(s);
    }

    /** A packet pushed by the network: a message to download, or news of one that was sent. False: keep it. */
    static boolean pushed(Context c, byte[] packet, int sub, long received, boolean fresh) {
        List<Core.Record> records = Core.decode(packet);
        if (records == null) {
            // The packet waits, and the person knows something came.
            if (fresh) Notify.unreadable(c);
            return false;
        }
        long type = count(records, 1);
        if (type == 134) {
            // Delivery report: the message it names is marked delivered.
            if (count(records, 18) == 129) {
                Store.update(c, Store.MMS, Store.values("st", 129), "m_id=? AND m_type=128", one(records, 12));
            }
            return true;
        }
        if (type != Store.MMS_NOTICE) return true;
        String location = one(records, 3), transaction = one(records, 2);
        if (location.isEmpty()) return true;
        if (Store.number(c, Store.MMS, "_id", "ct_l=? AND tr_id=?", location, transaction) >= 0) return true;
        String from = one(records, 7);
        if (Store.blocked(c, from)) return true;
        if (from.isEmpty()) from = "Unknown";
        long thread = Store.threadFor(c, java.util.Collections.singletonList(from));
        ContentValues v = new ContentValues();
        v.put("thread_id", thread);
        v.put("m_type", Store.MMS_NOTICE);
        v.put("msg_box", Store.INBOX);
        v.put("date", received / 1000);
        v.put("ct_l", location);
        v.put("tr_id", transaction);
        v.put("exp", one(records, 4).isEmpty() ? received / 1000 + count(records, 5) : count(records, 4));
        v.put("m_size", count(records, 6));
        v.put("v", 18);
        v.put("read", 0);
        v.put("seen", 0);
        v.put("sub_id", sub);
        String subject = one(records, 10);
        if (!subject.isEmpty()) {
            v.put("sub", Store.pack(subject));
            v.put("sub_cs", 106);
        }
        long id = store(c, v, new ArrayList<>(), java.util.Collections.singletonList(from), new ArrayList<>(),
                new ArrayList<>());
        download(c, id, false);
        return true;
    }

    /** {@code manual}: asked for by the person, after the first try failed. */
    static void download(Context c, long id, boolean manual) {
        Uri row = Uri.withAppendedPath(Store.MMS, Long.toString(id));
        String location = Store.string(c, row, "ct_l");
        if (location == null) return;
        int sub = (int) Store.number(c, row, "sub_id", null);
        Store.update(c, row, Store.values("st", DOWNLOADING), null);
        notes(c).edit().putLong("dl" + id, System.currentTimeMillis()).commit();
        file(c, "in" + id).delete();
        try {
            Sims.manager(c, sub).downloadMultimediaMessage(c, location, shared(c, "in" + id), null,
                    Results.intent(c, "mmsin/" + id + (manual ? "?manual=1" : "")));
        } catch (RuntimeException e) {
            Log.w("messages", "download", e);
            failDownload(c, id);
        }
    }

    private static void failDownload(Context c, long id) {
        Uri row = Uri.withAppendedPath(Store.MMS, Long.toString(id));
        Store.update(c, row, Store.values("st", DOWNLOAD_FAILED), null);
        long thread = Store.number(c, row, "thread_id", null);
        if (thread >= 0 && !Notify.isShowing(thread)) Notify.failed(c, thread, c.getString(R.string.mms_not_downloaded));
    }

    static void downloaded(Context c, long id, boolean manual, int result) {
        Uri row = Uri.withAppendedPath(Store.MMS, Long.toString(id));
        if (Store.number(c, row, "m_type", null) != Store.MMS_NOTICE) return;
        File f = file(c, "in" + id);
        List<Core.Record> records = null;
        if (result == Activity.RESULT_OK && f.length() > 0 && f.length() < 6 << 20) {
            try {
                records = Core.decode(Files.readAllBytes(f.toPath()));
            } catch (IOException e) {
                Log.w("messages", e);
            }
        }
        if (records == null || count(records, 1) != Store.MMS_GOT
                || count(records, 14) != 0 && count(records, 14) != OK_STATUS) {
            failDownload(c, id);
            return;
        }
        String noticed = Store.string(c, row, "tr_id");
        String messageId = one(records, 12);
        int sub = (int) Store.number(c, row, "sub_id", null);
        long received = Store.number(c, row, "date", null);
        boolean duplicate = !messageId.isEmpty()
                && Store.number(c, Store.MMS, "_id", "m_type=132 AND m_id=?", messageId) >= 0;
        long thread = -1;
        if (!duplicate) {
            List<Item> items = new ArrayList<>();
            String type = "", name = "";
            int charset = 0, n = 0;
            for (Core.Record r : records) {
                if (r.tag == 20) {
                    type = r.text().toLowerCase(java.util.Locale.ROOT);
                    charset = r.charset;
                    name = "";
                } else if (r.tag == 21) {
                    name = r.text();
                } else if (r.tag == 23) {
                    byte[] data = r.value;
                    // The provider keeps words as text, so they are converted once, here.
                    if (type.equals("text/plain") && charset != 0 && charset != 106) {
                        data = new String(data, Core.charset(charset)).getBytes(StandardCharsets.UTF_8);
                    }
                    n++;
                    items.add(new Item(type, name.isEmpty() ? "part" + n : name, data));
                }
            }
            List<String> from = all(records, 7), to = all(records, 8), cc = all(records, 9);
            if (from.isEmpty()) from = Store.mmsAddresses(c, id, Store.ADDR_FROM);
            List<String> others = new ArrayList<>(from);
            // With one addressee, that is this phone: it is a conversation of two.
            if (to.size() + cc.size() > 1) {
                others.addAll(to);
                others.addAll(cc);
            }
            List<Store.Person> people = Store.people(c, others);
            thread = Store.threadFor(c, Store.addresses(people));
            boolean seen = Notify.isShowing(thread);
            ContentValues v = new ContentValues();
            v.put("thread_id", thread);
            v.put("m_type", Store.MMS_GOT);
            v.put("msg_box", Store.INBOX);
            v.put("date", received);
            v.put("date_sent", count(records, 11));
            v.put("m_id", messageId);
            v.put("tr_id", noticed);
            v.put("ct_t", one(records, 15));
            v.put("ct_l", Store.string(c, row, "ct_l"));
            v.put("v", 18);
            v.put("read", seen ? 1 : 0);
            v.put("seen", seen ? 1 : 0);
            v.put("sub_id", sub);
            String subject = one(records, 10);
            if (!subject.isEmpty()) {
                v.put("sub", Store.pack(subject));
                v.put("sub_cs", 106);
            }
            try {
                store(c, v, items, from, to, cc);
            } catch (RuntimeException e) {
                // Nothing half stored, and the notice stays to try again.
                Log.w("messages", "store", e);
                failDownload(c, id);
                return;
            }
        }
        c.getContentResolver().delete(row, null, null);
        f.delete();
        notes(c).edit().remove("dl" + id).apply();
        answer(c, sub, manual, manual && !one(records, 2).isEmpty() ? one(records, 2) : noticed, id);
        if (thread >= 0 && !Notify.isShowing(thread)) Notify.message(c, thread, true);
    }

    /** Tells the network it arrived, so it stops sending it. */
    private static void answer(Context c, int sub, boolean manual, String transaction, long id) {
        if (transaction == null) return;
        Core.Writer w = new Core.Writer().add(1, manual ? "133" : "131").add(2, transaction);
        if (!manual) w.add(18, "129");
        byte[] packet = w.encode();
        if (packet == null) return;
        try (FileOutputStream out = new FileOutputStream(file(c, "ack" + id))) {
            out.write(packet);
            Sims.manager(c, sub).sendMultimediaMessage(c, shared(c, "ack" + id), null, null, null);
        } catch (IOException | RuntimeException e) {
            Log.w("messages", "ack", e);
        }
    }

    // Sending

    static long outgoing(Context c, long thread, List<String> to, List<Item> items, int sub) {
        ContentValues v = new ContentValues();
        long now = System.currentTimeMillis();
        v.put("thread_id", thread);
        v.put("m_type", Store.MMS_SEND);
        v.put("msg_box", Store.OUTBOX);
        v.put("date", now / 1000);
        v.put("tr_id", "T" + Long.toHexString(now));
        v.put("ct_t", "application/vnd.wap.multipart.related");
        v.put("v", 18);
        v.put("read", 1);
        v.put("seen", 1);
        v.put("sub_id", sub);
        v.put("d_rpt", Settings.reports(c) ? 128 : 129);
        return store(c, v, items, java.util.Collections.singletonList("insert-address-token"), to, new ArrayList<>());
    }

    /** Sends a row of the outbox, built from all of it as it is stored. */
    static void dispatch(Context c, long id) {
        Uri row = Uri.withAppendedPath(Store.MMS, Long.toString(id));
        try {
            Core.Writer w = new Core.Writer().add(1, "128").add(2, Store.string(c, row, "tr_id"));
            for (String a : Store.mmsAddresses(c, id, Store.ADDR_TO)) w.add(8, a);
            w.add(17, Store.number(c, row, "d_rpt", null) == 128 ? "1" : "0");
            try (android.database.Cursor q = Store.query(c, Store.PARTS, new String[]{"_id", "ct", "cl", "text"},
                    "mid=" + id, null, "seq, _id")) {
                while (q.moveToNext()) {
                    String type = q.getString(1);
                    if (type.equals("application/smil")) continue;
                    byte[] data = type.equals("text/plain") ? q.getString(3).getBytes(StandardCharsets.UTF_8)
                            : bytes(c, Uri.withAppendedPath(Store.PARTS, q.getString(0)), 5 << 20);
                    w.add(20, type).add(21, q.getString(2)).add(23, data);
                }
            }
            byte[] packet = w.encode();
            if (packet == null) throw new IllegalStateException("encode");
            try (FileOutputStream out = new FileOutputStream(file(c, "out" + id))) {
                out.write(packet);
            }
            int sub = (int) Store.number(c, row, "sub_id", null);
            Sims.manager(c, sub).sendMultimediaMessage(c, shared(c, "out" + id), null, null, Results.intent(c, "mmssent/" + id));
        } catch (IOException | RuntimeException e) {
            Log.w("messages", "send", e);
            fail(c, id, 1000 + SmsManager.MMS_ERROR_UNSPECIFIED);
        }
    }

    private static void fail(Context c, long id, int code) {
        Uri row = Uri.withAppendedPath(Store.MMS, Long.toString(id));
        ContentValues v = Store.values("msg_box", Store.FAILED);
        v.put("resp_st", code);
        Store.update(c, row, v, null);
        long thread = Store.number(c, row, "thread_id", null);
        if (thread >= 0 && !Notify.isShowing(thread)) Notify.failed(c, thread, c.getString(R.string.not_sent));
    }

    /** Only the network's "ok" counts as sent: the phone's success only says the packet got there. */
    static void sent(Context c, long id, int result, byte[] answer) {
        file(c, "out" + id).delete();
        List<Core.Record> records = answer == null ? null : Core.decode(answer);
        int status = records == null ? 0 : (int) count(records, 13);
        if (result == Activity.RESULT_OK && status == OK_STATUS) {
            ContentValues v = Store.values("msg_box", Store.SENT);
            v.put("resp_st", status);
            v.put("m_id", one(records, 12));
            Store.update(c, Uri.withAppendedPath(Store.MMS, Long.toString(id)), v, null);
        } else {
            fail(c, id, result != Activity.RESULT_OK ? 1000 + result : status != 0 ? status : Sender.UNCONFIRMED);
        }
    }

    /** What was left half done by a process that died. */
    static void heal(Context c) {
        SharedPreferences notes = notes(c);
        if (notes.contains("parts")) undo(c, notes.getLong("parts", 0), notes.getLong("id", -1));
        long old = System.currentTimeMillis() - Sender.GIVE_UP;
        try (android.database.Cursor q = Store.query(c, Store.MMS, new String[]{"_id"}, "m_type=130 AND st=" + DOWNLOADING,
                null, null)) {
            while (q != null && q.moveToNext()) {
                long id = q.getLong(0);
                if (notes.getLong("dl" + id, 0) < old) {
                    Store.update(c, Uri.withAppendedPath(Store.MMS, Long.toString(id)), Store.values("st", DOWNLOAD_FAILED), null);
                }
            }
        }
        File[] left = new File(c.getCacheDir(), "mms").listFiles();
        if (left != null) for (File f : left) if (f.lastModified() < old) f.delete();
    }

    /** Whether a message still to download is being downloaded now. */
    static boolean downloading(Context c, Store.Msg m) {
        return m.status == DOWNLOADING && notes(c).getLong("dl" + m.id, 0) > System.currentTimeMillis() - Sender.GIVE_UP;
    }

    static byte[] bytes(Context c, Uri uri, int max) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("closed");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] some = new byte[65536];
            for (int n; (n = in.read(some)) > 0;) {
                out.write(some, 0, n);
                if (out.size() > max) throw new IOException("too big");
            }
            return out.toByteArray();
        }
    }

}
