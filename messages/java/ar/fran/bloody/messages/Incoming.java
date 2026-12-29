package ar.fran.bloody.messages;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Log;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * What arrives from the network. It is written to a file and synced before anything else, inserted in the provider and
 * only then is the file removed: killed at any point, it is inserted the next time. Nothing here needs the core for
 * an SMS.
 */
final class Incoming {
    private static final byte SMS = 1, PUSH = 2;
    /** Files written by this process: they cannot have been inserted already. */
    private static final Set<String> FRESH = new HashSet<>();

    private Incoming() {}

    private static File spool(Context c) {
        File dir = new File(c.getFilesDir(), "spool");
        dir.mkdirs();
        return dir;
    }

    /** Null when the message is safe on disk (or has nothing in it); if it could not be written, the message itself. */
    static Entry keep(Context c, Intent intent) {
        boolean push = Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(intent.getAction());
        byte[][] pdus;
        if (push) {
            byte[] data = intent.getByteArrayExtra("data");
            if (data == null) return null;
            pdus = new byte[][]{data};
        } else {
            Object[] raw = (Object[]) intent.getSerializableExtra("pdus");
            if (raw == null || raw.length == 0) return null;
            pdus = new byte[raw.length][];
            for (int i = 0; i < raw.length; i++) pdus[i] = (byte[]) raw[i];
        }
        String format = intent.getStringExtra("format");
        int sub = intent.getIntExtra("subscription", -1);
        long now = System.currentTimeMillis();
        String name = now + "-" + System.nanoTime();
        File tmp = new File(spool(c), name + ".tmp");
        try (FileOutputStream file = new FileOutputStream(tmp);
             DataOutputStream out = new DataOutputStream(file)) {
            out.writeByte(push ? PUSH : SMS);
            out.writeInt(sub);
            out.writeLong(now);
            out.writeUTF(format == null ? "3gpp" : format);
            out.writeInt(pdus.length);
            for (byte[] p : pdus) {
                out.writeInt(p.length);
                out.write(p);
            }
            out.flush();
            file.getFD().sync();
            synchronized (FRESH) {
                FRESH.add(name);
            }
            if (tmp.renameTo(new File(spool(c), name))) return null;
        } catch (IOException e) {
            Log.e("messages", "spool", e);
        }
        tmp.delete();
        Entry e = new Entry();
        e.kind = push ? PUSH : SMS;
        e.sub = sub;
        e.received = now;
        e.format = format == null ? "3gpp" : format;
        e.pdus = pdus;
        return e;
    }

    static final class Entry {
        byte kind;
        int sub;
        long received;
        String format;
        byte[][] pdus;
    }

    private static Entry read(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            Entry e = new Entry();
            e.kind = in.readByte();
            e.sub = in.readInt();
            e.received = in.readLong();
            e.format = in.readUTF();
            e.pdus = new byte[Math.min(in.readInt(), 256)][];
            for (int i = 0; i < e.pdus.length; i++) {
                e.pdus[i] = new byte[Math.min(in.readInt(), 1 << 20)];
                in.readFully(e.pdus[i]);
            }
            return e;
        }
    }

    /** The disk did not take the file: straight to the provider, and if that fails too, its text is at least shown. */
    static synchronized void direct(Context c, Entry e) {
        try {
            if (e.kind == PUSH) Mms.pushed(c, e.pdus[0], e.sub, e.received, true);
            else sms(c, e, true);
        } catch (RuntimeException failed) {
            Log.e("messages", "insert", failed);
            if (e.kind == SMS) warn(c, e);
            else Notify.unreadable(c);
        }
    }

    /** Inserts everything waiting. Called on the writing thread. */
    static synchronized void drain(Context c) {
        // Without the role the provider drops what is written: the files wait.
        if (!Store.isDefault(c)) return;
        File[] files = spool(c).listFiles();
        if (files == null) return;
        Arrays.sort(files);
        for (File f : files) {
            boolean fresh;
            synchronized (FRESH) {
                // A file still being written has another name.
                if (f.getName().endsWith(".tmp")) continue;
                // Once only: if something fails after it was inserted, the next try has to look for it first.
                fresh = FRESH.remove(f.getName());
            }
            Entry e;
            try {
                e = read(f);
            } catch (IOException damaged) {
                Log.e("messages", "spool", damaged);
                continue;
            }
            try {
                if (e.kind == PUSH ? Mms.pushed(c, e.pdus[0], e.sub, e.received, fresh) : sms(c, e, fresh)) f.delete();
            } catch (RuntimeException failed) {
                Log.e("messages", "insert", failed);
                if (fresh && e.kind == SMS) warn(c, e);
            }
        }
    }

    private static SmsMessage[] parse(Entry e) {
        SmsMessage[] all = new SmsMessage[e.pdus.length];
        int n = 0;
        for (byte[] p : e.pdus) {
            SmsMessage m = SmsMessage.createFromPdu(p, e.format);
            if (m != null) all[n++] = m;
        }
        return Arrays.copyOf(all, n);
    }

    private static String body(SmsMessage[] parts) {
        StringBuilder body = new StringBuilder();
        for (SmsMessage m : parts) body.append(m.getDisplayMessageBody() == null ? "" : m.getDisplayMessageBody());
        return body.toString();
    }

    private static String sender(SmsMessage m) {
        String a = m.getDisplayOriginatingAddress();
        return a == null || a.trim().isEmpty() ? "Unknown" : a;
    }

    /** The provider refused it (disk full): the text is at least shown, and the file stays for later. */
    private static void warn(Context c, Entry e) {
        SmsMessage[] parts = parse(e);
        if (parts.length > 0) Notify.unsaved(c, sender(parts[0]), body(parts));
    }

    private static boolean sms(Context c, Entry e, boolean fresh) {
        SmsMessage[] parts = parse(e);
        // Nothing readable in it: kept, so that nothing is thrown away.
        if (parts.length == 0) return false;
        SmsMessage first = parts[0];
        String from = sender(first), body = body(parts);
        long sent = first.getTimestampMillis();
        if (!fresh && Store.number(c, Store.SMS, "_id", "type=1 AND address=? AND date_sent=" + sent + " AND body=?",
                from, body) >= 0) return true;
        long thread = Telephony.Threads.getOrCreateThreadId(c, from);
        boolean seen = Notify.isShowing(thread);
        ContentValues v = new ContentValues();
        v.put("thread_id", thread);
        v.put("address", from);
        v.put("body", body);
        v.put("date", e.received);
        v.put("date_sent", sent);
        v.put("read", seen ? 1 : 0);
        v.put("seen", seen ? 1 : 0);
        v.put("sub_id", e.sub);
        v.put("protocol", first.getProtocolIdentifier());
        v.put("service_center", first.getServiceCenterAddress());
        v.put("reply_path_present", first.isReplyPathPresent() ? 1 : 0);
        // A sender may send a new version of a message to replace its last one of the same kind.
        long replaced = !first.isReplace() ? -1 : Store.number(c, Store.SMS, "_id",
                "type=1 AND address=? AND protocol=" + first.getProtocolIdentifier(), from);
        Uri uri = Uri.parse("content://sms/inbox");
        if (replaced >= 0) {
            if (Store.update(c, Uri.withAppendedPath(Store.SMS, Long.toString(replaced)), v, null) != 1) {
                throw new IllegalStateException("not replaced");
            }
        } else if (c.getContentResolver().insert(uri, v) == null) {
            throw new IllegalStateException("not inserted");
        }
        if (!seen && !body.isEmpty()) Notify.message(c, thread, true);
        return true;
    }
}
