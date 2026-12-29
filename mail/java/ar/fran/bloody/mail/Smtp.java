package ar.fran.bloody.mail;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/** Sending over implicit TLS. A reply from the server means the outcome is known; an IOException means it may not be. */
final class Smtp implements Closeable {
    static final class Refused extends IOException {
        final int code;

        Refused(int code, String text) {
            super(text);
            this.code = code;
        }

        boolean permanent() { return code >= 500; }
    }

    static final class BadLogin extends IOException {
        BadLogin(String text) { super(text); }
    }

    private static final class Reply {
        int code;
        final List<String> lines = new ArrayList<>();

        String text() {
            String s = code + " " + String.join(" ", lines);
            return s.length() > 200 ? s.substring(0, 200) : s;
        }
    }

    private final Net net;
    private final List<String> extensions = new ArrayList<>();

    private Smtp(Net net) { this.net = net; }

    static Smtp open(String host, int port, String user, String password) throws IOException {
        Smtp s = new Smtp(Net.open(host, port));
        boolean ok = false;
        try {
            s.expect(s.reply(), 220);
            Reply hello = s.expect(s.command("EHLO [127.0.0.1]"), 250);
            for (String l : hello.lines) s.extensions.add(l.toUpperCase(Locale.ROOT));
            s.login(user, password);
            ok = true;
            return s;
        } finally {
            if (!ok) s.net.release();
        }
    }

    private boolean offers(String extension) {
        for (String e : extensions) if (e.equals(extension) || e.startsWith(extension + " ")) return true;
        return false;
    }

    private static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private void login(String user, String password) throws IOException {
        boolean plain = true;
        for (String e : extensions) {
            if (e.startsWith("AUTH") && !e.contains("PLAIN") && e.contains("LOGIN")) plain = false;
        }
        Reply r;
        if (plain) {
            r = command("AUTH PLAIN " + base64("\0" + user + "\0" + password));
        } else {
            r = command("AUTH LOGIN");
            if (r.code == 334) r = command(base64(user));
            if (r.code == 334) r = command(base64(password));
        }
        if (r.code == 535 || r.code == 534 || r.code == 530) throw new BadLogin(r.text());
        expect(r, 235);
    }

    private Reply reply() throws IOException {
        Reply r = new Reply();
        for (int n = 0;; n++) {
            if (n > 100) throw new IOException("Endless reply");
            String line = new String(net.line(4096), StandardCharsets.UTF_8);
            if (line.length() < 3) throw new IOException("Not an SMTP reply");
            try {
                r.code = Integer.parseInt(line.substring(0, 3));
            } catch (NumberFormatException e) {
                throw new IOException("Not an SMTP reply");
            }
            if (line.length() > 4) r.lines.add(line.substring(4));
            if (line.length() == 3 || line.charAt(3) != '-') return r;
        }
    }

    private Reply command(String line) throws IOException {
        net.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        net.flush();
        return reply();
    }

    private Reply expect(Reply r, int code) throws Refused {
        if (r.code != code) throw new Refused(r.code, r.text());
        return r;
    }

    /**
     * Delivers to every recipient or to none. {@code beforeEnd} runs when everything but the closing dot has gone:
     * until it runs the server cannot have accepted the message, afterwards it may have.
     */
    void send(String from, List<String> to, InputStream message, Runnable beforeEnd) throws IOException {
        boolean international = !ascii(from);
        for (String a : to) international |= !ascii(a);
        for (String a : to) if (!Names.address(a)) throw new Refused(553, "Bad address");
        if (!Names.address(from)) throw new Refused(553, "Bad sender");
        if (international && !offers("SMTPUTF8")) throw new Refused(553, "The server cannot take non-ASCII addresses");
        expect(command("MAIL FROM:<" + from + ">" + (international ? " SMTPUTF8" : "")), 250);
        for (String a : to) {
            Reply r = command("RCPT TO:<" + a + ">");
            if (r.code != 250 && r.code != 251) throw new Refused(r.code, a + ": " + r.text());
        }
        expect(command("DATA"), 354);
        data(message);
        net.flush();
        beforeEnd.run();
        Reply end = command(".");
        // Any 2xx is a yes; only a 4xx or 5xx says for sure that the server does not have it.
        if (end.code >= 400) throw new Refused(end.code, end.text());
        if (end.code < 200 || end.code >= 300) throw new IOException("Unclear answer");
    }

    private static boolean ascii(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 0x7E) return false;
        return true;
    }

    /** Dot stuffing, and only CRLF line ends: a bare CR or LF can be read as the end of the message by some servers. */
    private void data(InputStream in) throws IOException {
        byte[] b = new byte[8192], out = new byte[3 * 8192];
        boolean start = true, cr = false;
        for (int n; (n = in.read(b)) > 0;) {
            int o = 0;
            for (int i = 0; i < n; i++) {
                byte c = b[i];
                if (cr && c == '\n') {
                    cr = false;
                    continue;
                }
                cr = c == '\r';
                if (c == '\r' || c == '\n') {
                    out[o++] = '\r';
                    out[o++] = '\n';
                    start = true;
                } else {
                    if (start && c == '.') out[o++] = '.';
                    out[o++] = c;
                    start = false;
                }
            }
            net.write(out, 0, o);
        }
        if (!start) net.write(new byte[]{'\r', '\n'});
    }

    @Override public void close() {
        try {
            net.write("QUIT\r\n".getBytes(StandardCharsets.US_ASCII));
            net.flush();
        } catch (IOException ignored) { /* leaving anyway */ }
        net.release();
    }
}
