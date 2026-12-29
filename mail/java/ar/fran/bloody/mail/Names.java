package ar.fran.bloody.mail;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Small rules about text that comes from strangers. */
final class Names {
    private Names() {}

    /** A file name to show and to suggest, without folders, control or direction characters, or a leading dot. */
    static String safe(String name) {
        if (name == null) name = "";
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < name.length();) {
            int c = name.codePointAt(i);
            i += Character.charCount(c);
            int type = Character.getType(c);
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR) continue;
            s.appendCodePoint(":*?\"<>|".indexOf(c) >= 0 ? '_' : c);
        }
        while (s.length() > 0 && (s.charAt(0) == '.' || s.charAt(0) == ' ')) s.deleteCharAt(0);
        if (s.length() > 100) {
            int dot = s.lastIndexOf(".");
            String end = dot > 0 && s.length() - dot <= 16 ? s.substring(dot) : "";
            int keep = 100 - end.length();
            if (Character.isHighSurrogate(s.charAt(keep - 1))) keep--;
            return s.substring(0, keep) + end;
        }
        return s.length() == 0 ? "attachment" : s.toString();
    }

    /** Whether it can be written in an SMTP command as one mailbox. */
    static boolean address(String a) {
        if (a == null || a.length() > 254) return false;
        int at = a.lastIndexOf('@');
        if (at < 1 || at == a.length() - 1) return false;
        for (int i = 0; i < a.length(); i++) {
            char c = a.charAt(i);
            if (c <= ' ' || c == 127 || c == '<' || c == '>' || c == ',' || c == ';') return false;
        }
        return true;
    }

    static boolean gmailDomain(String address) {
        String d = domain(address);
        return d.equals("gmail.com") || d.equals("googlemail.com");
    }

    static String domain(String address) {
        return address.substring(address.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
    }

    static String imapHost(String address) {
        return gmailDomain(address) ? "imap.gmail.com" : "imap." + domain(address);
    }

    static String smtpHost(String address) {
        return gmailDomain(address) ? "smtp.gmail.com" : "smtp." + domain(address);
    }

    /** A positive number for a conversation where the server has none: the first message of the chain names it. */
    static long threadOf(String references, String inReplyTo, String messageId) {
        String root = first(references);
        if (root.isEmpty()) root = first(inReplyTo);
        if (root.isEmpty()) root = first(messageId);
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < root.length(); i++) h = (h ^ root.charAt(i)) * 0x100000001b3L;
        h &= Long.MAX_VALUE;
        return h == 0 ? 1 : h;
    }

    static String first(String ids) {
        if (ids == null) return "";
        String s = ids.trim();
        int space = s.indexOf(' ');
        return space < 0 ? s : s.substring(0, space);
    }

    /** "1:4,9,11:12": the shortest way to name a set of UIDs. */
    static String set(List<Long> ids) {
        List<Long> sorted = new ArrayList<>(ids);
        Collections.sort(sorted);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < sorted.size();) {
            long from = sorted.get(i), to = from;
            while (++i < sorted.size() && sorted.get(i) <= to + 1) to = sorted.get(i);
            if (s.length() > 0) s.append(',');
            s.append(from);
            if (to != from) s.append(':').append(to);
        }
        return s.toString();
    }
}
