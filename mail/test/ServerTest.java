package ar.fran.bloody.mail;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;

/**
 * Imap, Smtp and the send states against the fake server of mail/test/server. The test CA is trusted through the
 * JVM's own setting for authorities: the app has no switch for it. Response tokens come from a small stand-in for the
 * Blood core, which this JVM does not load.
 */
public final class ServerTest {
    private static final String GMAIL = "lucia.ferro@example.com", GPASS = "abcdefghijklmnop",
            PLAIN = "l.ferro@example.net", PPASS = "plain imap password";
    private static int imapPort, smtpPort, controlPort;
    private static File spill;

    public static void main(String[] args) throws Exception {
        File server = null;
        for (File d = new File("").getAbsoluteFile(); d != null && server == null; d = d.getParentFile()) {
            File f = new File(d, "mail/test/server/server.py");
            if (f.isFile()) server = f;
        }
        if (server == null) {
            System.out.println("ServerTest skipped: no fake server");
            return;
        }
        File dir = Files.createTempDirectory("mailtest").toFile();
        spill = new File(dir, "spill");
        spill.mkdirs();
        // Only for the name "localhost", so that the name check can be tried with 127.0.0.1.
        run("python3", server.getPath(), "cert", "localhost", "--certs", dir.getPath());
        Process p = new ProcessBuilder("python3", server.getPath(), "serve", "--certs", dir.getPath(), "--imap-port", "0",
                "--smtp-port", "0", "--control-port", "0").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String ready = out.readLine();
            imapPort = port(ready, "imap");
            smtpPort = port(ready, "smtp");
            controlPort = port(ready, "control");
            trust(new File(dir, "ca.pem"), new File(dir, "trust"));
            Core.door = ServerTest::tokens;
            names();
            reading();
            commands();
            idle();
            sending(GMAIL, GPASS, true);
            sending(PLAIN, PPASS, false);
            System.out.println("ServerTest ok");
        } finally {
            p.destroy();
            p.waitFor();
            for (File f : dir.listFiles()) {
                File[] inside = f.listFiles();
                if (inside != null) for (File x : inside) x.delete();
                f.delete();
            }
            dir.delete();
        }
    }

    private static void run(String... command) throws Exception {
        if (new ProcessBuilder(command).inheritIO().start().waitFor() != 0) throw new AssertionError("cannot run");
    }

    private static int port(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\": (\\d+)").matcher(json);
        if (!m.find()) throw new AssertionError("server said " + json);
        return Integer.parseInt(m.group(1));
    }

    private static void trust(File ca, File store) throws Exception {
        KeyStore k = KeyStore.getInstance("PKCS12");
        k.load(null);
        try (InputStream in = new FileInputStream(ca)) {
            k.setCertificateEntry("test", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        try (OutputStream out = new FileOutputStream(store)) {
            k.store(out, "secret".toCharArray());
        }
        System.setProperty("javax.net.ssl.trustStore", store.getPath());
        System.setProperty("javax.net.ssl.trustStorePassword", "secret");
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
    }

    private static String control(String command) throws IOException {
        try (Socket s = new Socket("127.0.0.1", controlPort)) {
            s.getOutputStream().write((command + "\n").getBytes(StandardCharsets.UTF_8));
            String reply = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
            if (reply == null || !reply.startsWith("OK")) throw new AssertionError(command + ": " + reply);
            return reply;
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static Imap imap(String user, String password) throws IOException {
        Imap m = Imap.open("localhost", imapPort, user, password, spill);
        m.compress();
        return m;
    }

    private static Smtp smtp(String user, String password) throws IOException {
        return Smtp.open("localhost", smtpPort, user, password);
    }

    private static void names() throws IOException {
        // The certificate is good but made out to another name.
        try {
            Imap.open("127.0.0.1", imapPort, GMAIL, GPASS, spill).close();
            throw new AssertionError("IMAP took a certificate for another name");
        } catch (SSLException expected) { /* right */ }
        try {
            Smtp.open("127.0.0.1", smtpPort, GMAIL, GPASS).close();
            throw new AssertionError("SMTP took a certificate for another name");
        } catch (SSLException expected) { /* right */ }
        try {
            imap(GMAIL, "wrong").close();
            throw new AssertionError("wrong password taken");
        } catch (Imap.BadLogin expected) {
            check(!String.valueOf(expected.getMessage()).contains("wrong"), "password in the message");
        }
        try {
            smtp(GMAIL, "wrong").close();
            throw new AssertionError("wrong password taken");
        } catch (Smtp.BadLogin expected) { /* right */ }
    }

    private static void reading() throws IOException {
        try (Imap m = imap(GMAIL, GPASS)) {
            check(m.has("X-GM-EXT-1"), "Gmail");
            Imap.Selected s = m.select("INBOX");
            check(s.exists > 20 && s.uidvalidity > 0 && s.uidnext > s.exists && s.modseq > 0, "SELECT");
            List<Imap.Fetched> all = m.fetch(false, "1:*", "(UID FLAGS INTERNALDATE BODYSTRUCTURE "
                    + "BODY.PEEK[HEADER.FIELDS (FROM SUBJECT)] X-GM-THRID X-GM-MSGID X-GM-LABELS)");
            check(all.size() == s.exists, "all of them, " + all.size());
            for (Imap.Fetched f : all) {
                check(f.number("UID") > 0 && f.items.get("FLAGS") instanceof List && f.number("X-GM-THRID") != 0
                        && f.starting("BODY[HEADER") instanceof byte[] && f.items.get("BODYSTRUCTURE") instanceof List,
                        "items " + f.items.keySet());
            }
            List<Long> big = m.search(true, "HEADER Message-ID ", Imap.text("<special-big@example.com>"));
            check(big.size() == 1, "the big one");
            Imap.Fetched f = m.fetch(true, Long.toString(big.get(0)), "(UID BODY.PEEK[])").get(0);
            Object value = f.starting("BODY[");
            File spilled = f.file(value);
            check(spilled != null && spilled.length() > 2_000_000, "a big literal goes to disk");
            check(f.number("UID") == big.get(0), "what follows the literal is read");
            spilled.delete();
            check(!m.list().isEmpty(), "LIST");

            // Text from outside cannot become a command.
            String evil = "x\"\r\na99 STORE 1:* +FLAGS (\\Deleted)\r\n";
            check(m.search(true, "CHARSET UTF-8 TEXT ", Imap.text(evil)).isEmpty(), "evil search");
            check(m.search(false, "DELETED").isEmpty(), "nothing was marked");
            check(m.search(true, "CHARSET UTF-8 TEXT ", Imap.text("cumple 🎉 ñ")) != null, "non-ASCII literal");
            check(!m.search(true, "X-GM-RAW ", Imap.text("category:primary")).isEmpty(), "category");
            List<List<Long>> each = m.searches("UID 1:* X-GM-RAW ", java.util.Arrays.asList("category:primary",
                    "category:promotions"));
            check(each.get(0).equals(m.search(true, "X-GM-RAW ", Imap.text("category:primary")))
                    && each.get(1).equals(m.search(true, "X-GM-RAW ", Imap.text("category:promotions")))
                    && !each.get(0).equals(each.get(1)), "searches sent together keep their answers apart");

            control("cut-literal " + GMAIL);
            try {
                m.fetch(true, Long.toString(big.get(0)), "(UID BODY.PEEK[])");
                throw new AssertionError("a cut literal was taken");
            } catch (IOException expected) { /* right */ }
            check(spill.listFiles().length == 0, "no half file stays");
        }
    }

    private static void commands() throws IOException {
        try (Imap m = imap(PLAIN, PPASS)) {
            check(!m.has("X-GM-EXT-1"), "plain IMAP");
            Imap.Selected s = m.select("INBOX");
            List<Long> uids = m.search(true, "ALL");
            m.run("UID STORE " + uids.get(0) + " +FLAGS.SILENT (\\Flagged)");
            check(m.search(true, "FLAGGED").contains(uids.get(0)), "STORE");
            List<Imap.Fetched> changed = m.fetch(true, "1:*", "(UID FLAGS) (CHANGEDSINCE " + s.modseq + ")");
            check(changed.size() == 1, "CHANGEDSINCE " + changed.size());
            m.run("CREATE ", Imap.text("Guardado & co \"x\""));
            m.move(Long.toString(uids.get(0)), "Guardado & co \"x\"");
            check(!m.search(true, "ALL").contains(uids.get(0)), "MOVE");
            check(m.select("Guardado & co \"x\"").exists == 1, "a name with quotes");
            try {
                m.select("No such folder");
                throw new AssertionError("selected nothing");
            } catch (Imap.Refused expected) {
                check(expected.permanent, "NO is final");
            }
        }
        try (Imap m = imap(PLAIN, PPASS)) {
            long before = m.select("INBOX").uidvalidity;
            control("uidvalidity " + PLAIN + " INBOX");
            try {
                m.select("INBOX");
            } catch (IOException closed) { /* the server closes who had it selected */ }
            try (Imap again = imap(PLAIN, PPASS)) {
                check(again.select("INBOX").uidvalidity != before, "UIDVALIDITY");
            }
        }
    }

    private static void idle() throws Exception {
        try (Imap m = imap(GMAIL, GPASS)) {
            m.select("INBOX");
            List<String> heard = new ArrayList<>();
            Thread deliver = new Thread(() -> {
                try {
                    control("deliver " + GMAIL + " subject=ahora");
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            });
            m.idle(new Imap.Idle() {
                @Override public void parked() { deliver.start(); }

                @Override public boolean line(String line) {
                    heard.add(line);
                    return line.endsWith("EXISTS");
                }
            });
            deliver.join();
            check(!heard.isEmpty(), "told of the new mail");
            // Ended from another thread, as the renewal alarm does; the connection goes on.
            m.idle(new Imap.Idle() {
                @Override public void parked() {
                    new Thread(() -> {
                        try {
                            m.done();
                        } catch (IOException e) {
                            throw new AssertionError(e);
                        }
                    }).start();
                }

                @Override public boolean line(String line) { return false; }
            });
            check(!m.search(true, "ALL").isEmpty(), "usable after IDLE");
        }
    }

    // Sending, as Runner does it.

    private static final class Mailer implements SendFlow.Journal, SendFlow.Post, SendFlow.SentBox {
        final String user, password, to;
        final byte[] message;

        Mailer(String user, String password, String to, String mid) {
            this.user = user;
            this.password = password;
            this.to = to;
            // A leading dot and bare line ends have to arrive as written, and end nothing.
            message = ("From: <" + user + ">\r\nTo: <" + to + ">\r\nSubject: test\r\nMessage-ID: " + mid
                    + "\r\n\r\nfirst\n.\n..dots\rlast").getBytes(StandardCharsets.UTF_8);
        }

        @Override public void save(SendFlow.Item i) {}

        @Override public void deliver(SendFlow.Item i, Runnable beforeEnd) throws IOException {
            try (Smtp s = smtp(user, password)) {
                s.send(user, Arrays.asList(to), new ByteArrayInputStream(message), beforeEnd);
            }
        }

        private String sent(Imap m) throws IOException {
            for (Imap.Folder f : m.list()) if (f.attributes.contains("\\sent")) return f.name;
            throw new AssertionError("no Sent");
        }

        @Override public boolean has(SendFlow.Item i) throws IOException {
            return copies(i.messageId) > 0;
        }

        int copies(String mid) throws IOException {
            try (Imap m = imap(user, password)) {
                m.select(sent(m));
                return m.search(true, "HEADER Message-ID ", Imap.text(mid)).size();
            }
        }

        @Override public void append(SendFlow.Item i) throws IOException {
            File f = File.createTempFile("eml", null, spill);
            try (Imap m = imap(user, password)) {
                Files.write(f.toPath(), message);
                m.append(sent(m), f);
            } finally {
                f.delete();
            }
        }
    }

    private static int run(Mailer w, SendFlow.Item it, boolean gmail) throws IOException {
        long now = 0;
        for (int i = 0; i < 10; i++) {
            int state = SendFlow.step(it, gmail, Math.max(now, it.nextAt), () -> true, w, w, w);
            if (state == SendFlow.DONE || state == SendFlow.HELD || state == SendFlow.FAILED) return state;
        }
        return it.state;
    }

    private static SendFlow.Item item(String mid) {
        SendFlow.Item it = new SendFlow.Item();
        it.state = SendFlow.WAITING;
        it.messageId = mid;
        return it;
    }

    private static void sending(String user, String password, boolean gmail) throws IOException {
        String kind = gmail ? "g" : "p";
        String mid = "<ok-" + kind + "@test>";
        Mailer w = new Mailer(user, password, GMAIL, mid);
        check(run(w, item(mid), gmail) == SendFlow.DONE, "sent");
        check(w.copies(mid) == 1, "one copy in Sent: " + w.copies(mid));
        // What went through SMTP; elsewhere the Sent copy is our own file, appended as it is.
        if (gmail) try (Imap m = imap(user, password)) {
            for (Imap.Folder f : m.list()) if (f.attributes.contains("\\sent")) m.select(f.name);
            long uid = m.search(true, "HEADER Message-ID ", Imap.text(mid)).get(0);
            Object body = m.fetch(true, Long.toString(uid), "(UID BODY.PEEK[TEXT])").get(0).starting("BODY[");
            String text = Imap.str(body);
            check(text.startsWith("first\r\n.\r\n..dots\r") && text.contains("last"), "dots: " + text.replace("\r", "\\r").replace("\n", "\\n"));
        }

        for (String when : new String[]{"before", "after"}) {
            mid = "<" + when + "-" + kind + "@test>";
            w = new Mailer(user, password, GMAIL, mid);
            control("cut-data " + when + " " + user);
            SendFlow.Item it = item(mid);
            SendFlow.step(it, gmail, 0, () -> true, w, w, w);
            check(it.state == SendFlow.UNSURE, when + ": unsure, not " + it.state);
            int end = run(w, it, gmail);
            // Only Gmail's Sent can tell that it went out; when nothing tells, only the person can say.
            boolean known = gmail && when.equals("after");
            check(end == (known ? SendFlow.DONE : SendFlow.HELD), when + ": " + end);
            check(w.copies(mid) == (known ? 1 : 0), when + ": copies " + w.copies(mid));
        }

        // Any 2xx after the dot is a yes: trying again would send it twice.
        mid = "<odd-" + kind + "@test>";
        w = new Mailer(user, password, "odd@example.com", mid);
        check(run(w, item(mid), gmail) == SendFlow.DONE && w.copies(mid) == 1, "251 is accepted");

        mid = "<reject-" + kind + "@test>";
        w = new Mailer(user, password, "reject@example.com", mid);
        SendFlow.Item it = item(mid);
        check(run(w, it, gmail) == SendFlow.FAILED && it.error.startsWith("reject@"), "550 " + it.error);
        w = new Mailer(user, password, "tempfail@example.com", mid);
        it = item(mid);
        SendFlow.step(it, gmail, 0, () -> true, w, w, w);
        check(it.state == SendFlow.WAITING && it.nextAt > 0, "451 waits");
    }

    // Op 0 of the core, enough of it for these responses.

    private static int tokens(int op, byte[] in, byte[] out) {
        if (op != Core.RESPONSE) return -1;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int i = 0;
        while (i < in.length) {
            byte c = in[i];
            if (c == ' ' || c == '\r' || c == '\n') {
                i++;
            } else if (c == '(' || c == ')' || c == '[' || c == ']') {
                token(o, c == '(' ? 4 : c == ')' ? 5 : c == '[' ? 6 : 7, new byte[0]);
                i++;
            } else if (c == '"') {
                ByteArrayOutputStream s = new ByteArrayOutputStream();
                for (i++; i < in.length && in[i] != '"'; i++) {
                    if (in[i] == '\\') i++;
                    s.write(in[i]);
                }
                i++;
                token(o, 2, s.toByteArray());
            } else if (c == '{') {
                int end = i;
                while (in[end] != '}') end++;
                int n = Integer.parseInt(new String(in, i + 1, end - i - 1).replace("+", ""));
                token(o, 2, Arrays.copyOfRange(in, end + 3, end + 3 + n));
                i = end + 3 + n;
            } else {
                int from = i, open = 0;
                for (; i < in.length; i++) {
                    if (in[i] == '[') open++;
                    else if (in[i] == ']') {
                        if (open == 0) break;
                        open--;
                    } else if (open == 0 && (in[i] == ' ' || in[i] == '(' || in[i] == ')')) break;
                }
                byte[] atom = Arrays.copyOfRange(in, from, i);
                if (new String(atom).equals("NIL")) token(o, 3, new byte[0]);
                else token(o, 1, atom);
            }
        }
        byte[] all = o.toByteArray();
        if (all.length > out.length) return -5;
        System.arraycopy(all, 0, out, 0, all.length);
        return all.length;
    }

    private static void token(ByteArrayOutputStream o, int tag, byte[] value) {
        o.write(tag);
        for (int shift = 24; shift >= 0; shift -= 8) o.write(value.length >>> shift);
        o.write(value, 0, value.length);
    }
}
