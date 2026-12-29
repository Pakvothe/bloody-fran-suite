package ar.fran.bloody.messages;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.util.Log;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Sending, always in this order: a row in the outbox, then the phone, then its answer moves the row. Nothing is ever
 * sent again by itself. Everything here runs on the writing thread.
 */
final class Sender {
    static final int UNCONFIRMED = 999;
    /** After this long without an answer, nobody knows whether it left. */
    static final long GIVE_UP = 10 * 60_000;

    private Sender() {}

    /**
     * One message to these people: an SMS, a group MMS or an MMS with attachments; {@code apart}: an SMS to each.
     * Returns the conversation, or -1 when there are several. Throws without sending anything when it cannot be done.
     */
    static long send(Context c, List<Store.Person> people, String text, List<Uri> attachments, int sub, boolean apart) {
        if (people.isEmpty()) throw new IllegalStateException("nobody");
        List<String> to = Store.addresses(people);
        if (attachments.isEmpty() && (to.size() == 1 || apart)) {
            long thread = -1;
            for (String address : to) {
                thread = Store.threadFor(c, java.util.Collections.singletonList(address));
                dispatch(c, row(c, thread, address, text, sub));
            }
            return to.size() == 1 ? thread : -1;
        }
        // All the packets are made before anything is stored, so a photo that cannot be read sends nothing.
        List<Mms.Item> items = new ArrayList<>();
        if (!text.isEmpty()) items.add(new Mms.Item("text/plain", "text.txt", text.getBytes(StandardCharsets.UTF_8)));
        int room = Photos.limit(c, sub) - 10_000 - text.length() * 3;
        try {
            for (int i = 0; i < attachments.size(); i++) {
                int share = Math.max(20_000, room / (attachments.size() - i));
                Mms.Item item = Photos.item(c, attachments.get(i), "file" + (i + 1), share);
                room -= item.data.length;
                items.add(item);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        long thread = Store.threadFor(c, to);
        Mms.dispatch(c, Mms.outgoing(c, thread, to, items, sub));
        return thread;
    }

    private static long row(Context c, long thread, String address, String text, int sub) {
        ContentValues v = new ContentValues();
        v.put("thread_id", thread);
        v.put("address", address);
        v.put("body", text);
        v.put("date", System.currentTimeMillis());
        v.put("type", Store.OUTBOX);
        v.put("status", -1);
        v.put("read", 1);
        v.put("seen", 1);
        v.put("sub_id", sub);
        Uri made = c.getContentResolver().insert(Store.SMS, v);
        if (made == null) throw new IllegalStateException("not stored");
        return Long.parseLong(made.getLastPathSegment());
    }

    /** Hands a row of the outbox to the phone. */
    private static void dispatch(Context c, long id) {
        Uri row = Uri.withAppendedPath(Store.SMS, Long.toString(id));
        try {
            Store.Msg m = Store.message(c, false, id);
            SmsManager phone = Sims.manager(c, m.sub);
            ArrayList<String> parts = phone.divideMessage(m.body);
            int n = parts.size();
            long attempt = System.currentTimeMillis();
            c.getSharedPreferences("sending", 0).edit().putString(Long.toString(id), attempt + " -").commit();
            boolean report = Settings.reports(c);
            ArrayList<PendingIntent> sent = new ArrayList<>(n), delivered = report ? new ArrayList<>(n) : null;
            for (int i = 0; i < n; i++) {
                sent.add(Results.intent(c, "sent/" + id + "?p=" + i + "&n=" + n + "&a=" + attempt));
                // A report of the last part stands for the message.
                if (report) delivered.add(i < n - 1 ? null : Results.intent(c, "delivered/" + id));
            }
            if (report) Store.update(c, row, Store.values("status", 32), null);
            phone.sendMultipartTextMessage(m.address, null, parts, sent, delivered);
        } catch (RuntimeException e) {
            Log.w("messages", "send", e);
            fail(c, id, SmsManager.RESULT_ERROR_GENERIC_FAILURE);
        }
    }

    private static void fail(Context c, long id, int code) {
        Uri row = Uri.withAppendedPath(Store.SMS, Long.toString(id));
        ContentValues v = Store.values("type", Store.FAILED);
        v.put("error_code", code);
        if (Store.update(c, row, v, null) == 0) return;
        long thread = Store.number(c, row, "thread_id", null);
        if (thread >= 0 && !Notify.isShowing(thread)) Notify.failed(c, thread, c.getString(R.string.not_sent));
    }

    /** The phone's answer for one part of an SMS. */
    static void sent(Context c, long id, int part, int total, long attempt, int result) {
        android.content.SharedPreferences sending = c.getSharedPreferences("sending", 0);
        String[] was = sending.getString(Long.toString(id), "").split(" ");
        // An answer for an earlier try says nothing about this one.
        if (was.length != 2 || !was[0].equals(Long.toString(attempt))) return;
        boolean ok = result == Activity.RESULT_OK;
        String now = Core.run(Core.SENT, total + " " + was[1] + " " + part + " " + (ok ? 1 : 0));
        String[] f = now == null ? new String[]{"-", !ok ? "F" : part == total - 1 ? "S" : "P"} : now.split(" ");
        sending.edit().putString(Long.toString(id), attempt + " " + f[0]).commit();
        Uri row = Uri.withAppendedPath(Store.SMS, Long.toString(id));
        if (f[1].equals("F")) {
            if (!ok) fail(c, id, result);
        } else if (f[1].equals("S")) {
            ContentValues v = Store.values("type", Store.SENT);
            v.put("error_code", 0);
            Store.update(c, row, v, null);
            sending.edit().remove(Long.toString(id)).apply();
        }
    }

    static void delivered(Context c, long id, Intent result) {
        byte[] pdu = result.getByteArrayExtra("pdu");
        if (pdu == null) return;
        String format = result.getStringExtra("format");
        SmsMessage m = SmsMessage.createFromPdu(pdu, format);
        if (m == null) return;
        int raw = m.getStatus();
        // CDMA keeps the outcome in the upper half of the word.
        String status = "3gpp2".equals(format) ? (raw >>> 16 == 2 ? "0" : raw >>> 24 >= 2 ? "64" : "32")
                : Core.run(Core.REPORT, Integer.toString(raw & 255));
        if (status != null) {
            Store.update(c, Uri.withAppendedPath(Store.SMS, Long.toString(id)), Store.values("status", Long.parseLong(status)), null);
        }
    }

    /** The person asked to send a failed message again. The row is claimed first, so two taps send once. */
    static void retry(Context c, boolean mms, long id, int sub, boolean smaller) {
        Uri row = Uri.withAppendedPath(mms ? Store.MMS : Store.SMS, Long.toString(id));
        String box = mms ? "msg_box" : "type";
        ContentValues v = Store.values(box, Store.OUTBOX);
        v.put("date", System.currentTimeMillis() / (mms ? 1000 : 1));
        if (sub >= 0) v.put("sub_id", sub);
        if (Store.update(c, row, v, box + "=" + Store.FAILED) != 1) return;
        if (mms) {
            if (smaller) Photos.shrinkParts(c, id);
            Mms.dispatch(c, id);
        } else {
            dispatch(c, id);
        }
    }

    /** At the start and after events: nothing stays "sending" for ever, and nothing is sent again. */
    static void heal(Context c) {
        if (!Store.isDefault(c)) return;
        Incoming.drain(c);
        Mms.heal(c);
        long old = System.currentTimeMillis() - GIVE_UP;
        ContentValues v = Store.values("type", Store.FAILED);
        v.put("error_code", UNCONFIRMED);
        String sms = "type=" + Store.OUTBOX + " AND date<" + old;
        if (Store.number(c, Store.SMS, "_id", sms) >= 0) Store.update(c, Store.SMS, v, sms);
        String mms = "msg_box=" + Store.OUTBOX + " AND m_type=128 AND date<" + old / 1000;
        if (Store.number(c, Store.MMS, "_id", mms) >= 0) {
            v = Store.values("msg_box", Store.FAILED);
            v.put("resp_st", UNCONFIRMED);
            Store.update(c, Store.MMS, v, mms);
        }
    }
}
