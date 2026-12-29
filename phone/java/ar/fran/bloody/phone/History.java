package ar.fran.bloody.phone;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog.Calls;
import android.telecom.TelecomManager;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The system's call history: read in pages, grouped by the core, and deleted only when asked. Never written to. */
final class History {
    static final int PAGE = 100;

    private History() {}

    static final class Entry {
        long id, date, duration, day;
        int type, presentation;
        String number, name, label, photo, sim;

        boolean missed() { return type == Calls.MISSED_TYPE; }
    }

    private static final String[] COLUMNS = {Calls._ID, Calls.NUMBER, Calls.NUMBER_PRESENTATION, Calls.TYPE, Calls.DATE,
            Calls.DURATION, Calls.CACHED_NAME, Calls.CACHED_NUMBER_TYPE, Calls.CACHED_NUMBER_LABEL, Calls.PHONE_ACCOUNT_ID};

    /** Contacts already looked up, so that one number is asked about once. Emptied when contacts change. */
    private static final Map<String, Numbers.Who> known = new HashMap<>();

    static synchronized void forget() { known.clear(); }

    /** Newest first; null without access. */
    static List<Entry> page(Context c, boolean missedOnly, int offset) {
        Uri u = Calls.CONTENT_URI.buildUpon().appendQueryParameter(Calls.LIMIT_PARAM_KEY, String.valueOf(PAGE))
                .appendQueryParameter(Calls.OFFSET_PARAM_KEY, String.valueOf(offset)).build();
        ZoneId zone = ZoneId.systemDefault();
        try (Cursor r = c.getContentResolver().query(u, COLUMNS, missedOnly ? Calls.TYPE + "=" + Calls.MISSED_TYPE : null,
                null, Calls.DATE + " DESC")) {
            if (r == null) return null;
            List<Entry> list = new ArrayList<>(r.getCount());
            while (r.moveToNext()) {
                Entry e = new Entry();
                e.id = r.getLong(0);
                e.number = r.getString(1);
                e.presentation = r.getInt(2);
                // A hidden number is stored empty or as junk: what says it is the presentation.
                if (e.number == null || e.presentation != Calls.PRESENTATION_ALLOWED || e.number.startsWith("-")) e.number = "";
                e.type = r.getInt(3);
                e.date = r.getLong(4);
                e.day = Instant.ofEpochMilli(e.date).atZone(zone).toLocalDate().toEpochDay();
                e.duration = r.getLong(5);
                String name = r.getString(6);
                e.name = name == null || name.trim().isEmpty() ? null : name;
                if (e.name != null) e.label = Numbers.label(c, r.getInt(7), r.getString(8));
                e.sim = r.getString(9);
                list.add(e);
            }
            resolve(c, list);
            return list;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static synchronized void resolve(Context c, List<Entry> list) {
        if (!Dial.has(c, android.Manifest.permission.READ_CONTACTS)) return;
        for (Entry e : list) {
            if (e.number.isEmpty()) continue;
            Numbers.Who w = known.get(e.number);
            if (w == null && !known.containsKey(e.number)) {
                w = Numbers.who(c, e.number);
                if (known.size() > 400) known.clear();
                known.put(e.number, w);
            }
            if (w == null) continue;
            // The name of the contact today, not the one cached when the call was made.
            e.name = w.name;
            e.label = w.label;
            e.photo = w.thumbnail;
        }
    }

    /** Calls of the same number, day, SIM and kind that follow each other go together; newest first. */
    static List<List<Entry>> group(List<Entry> list, String country) {
        List<List<Entry>> groups = new ArrayList<>();
        StringBuilder in = new StringBuilder(country);
        for (Entry e : list) {
            in.append('\n').append(e.number.isEmpty() ? "?" + e.presentation : Core.line(e.number)).append('\t').append(e.day)
                    .append('\t').append(Core.line(e.sim)).append('\t').append(e.type);
        }
        String sizes = list.isEmpty() ? null : Core.call(Core.GROUP, in.toString());
        int at = 0;
        if (sizes != null) {
            for (String s : sizes.split(" ")) {
                int n = Integer.parseInt(s);
                if (at + n > list.size()) break;
                groups.add(new ArrayList<>(list.subList(at, at + n)));
                at += n;
            }
        }
        // Without the core every call is on its own line.
        for (; at < list.size(); at++) groups.add(new ArrayList<>(list.subList(at, at + 1)));
        return groups;
    }

    /** False if something stayed. */
    static boolean delete(Context c, List<Entry> list) {
        try {
            for (int from = 0; from < list.size(); from += 500) {
                StringBuilder in = new StringBuilder(Calls._ID + " IN (");
                for (int i = from; i < Math.min(list.size(), from + 500); i++) {
                    if (i > from) in.append(',');
                    in.append(list.get(i).id);
                }
                c.getContentResolver().delete(Calls.CONTENT_URI, in.append(')').toString(), null);
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean clear(Context c) {
        try {
            c.getContentResolver().delete(Calls.CONTENT_URI, null, null);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The missed calls have been seen: the system's count and ours go to zero. */
    static void seen(Context c) {
        try {
            c.getSystemService(TelecomManager.class).cancelMissedCallsNotification();
        } catch (RuntimeException ignored) { /* not the phone app */ }
        Notices.manager(c).cancel(Notices.MISSED);
        Bg.run(() -> {
            try {
                ContentValues v = new ContentValues();
                v.put(Calls.NEW, 0);
                v.put(Calls.IS_READ, 1);
                c.getContentResolver().update(Calls.CONTENT_URI, v, Calls.NEW + "=1 AND " + Calls.TYPE + "=" + Calls.MISSED_TYPE, null);
            } catch (RuntimeException ignored) { /* not allowed to: the system still has them as new */ }
        });
    }
}
