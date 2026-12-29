package ar.fran.bloody.messages;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * What was written and not sent, one entry per set of people: the provider is not given drafts, as it would reorder the
 * conversations.
 */
final class Drafts {
    private static final String SEP = "\u001f";

    private Drafts() {}

    static final class Draft {
        long date;
        String text = "";
        final List<String> addresses = new ArrayList<>();
        final ArrayList<Uri> attachments = new ArrayList<>();
    }

    private static SharedPreferences all(Context c) {
        return c.getSharedPreferences("drafts", 0);
    }

    private static Draft parse(String s) {
        if (s == null) return null;
        String[] f = s.split(SEP, 4);
        if (f.length != 4) return null;
        Draft d = new Draft();
        d.date = Long.parseLong(f[0]);
        d.addresses.addAll(Arrays.asList(f[1].split(",")));
        for (String u : f[2].split(" ")) if (!u.isEmpty()) d.attachments.add(Uri.parse(u));
        d.text = f[3];
        return d;
    }

    static Draft get(Context c, String key) {
        return parse(all(c).getString(key, null));
    }

    static void set(Context c, String key, List<String> addresses, String text, List<Uri> attachments) {
        if (key.isEmpty()) return;
        SharedPreferences p = all(c);
        if (text.trim().isEmpty() && attachments.isEmpty()) {
            if (p.contains(key)) p.edit().remove(key).apply();
            return;
        }
        Draft old = parse(p.getString(key, null));
        if (old != null && old.text.equals(text) && old.attachments.equals(attachments)) return;
        StringBuilder uris = new StringBuilder();
        for (Uri u : attachments) uris.append(u).append(' ');
        p.edit().putString(key, System.currentTimeMillis() + SEP + String.join(",", addresses) + SEP + uris + SEP + text).apply();
    }

    static List<String> keys(Context c) {
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, ?> e : all(c).getAll().entrySet()) keys.add(e.getKey());
        return keys;
    }
}
