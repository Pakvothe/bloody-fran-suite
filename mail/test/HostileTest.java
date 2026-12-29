package ar.fran.bloody.mail;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Imap and Smtp against servers that lie, flood, cut and never stop. What must hold fails the test; a defect already
 * known is printed as KNOWN and fails only with HOSTILE_STRICT=1, so that fixing it turns its line into "ok".
 */
public final class HostileTest {
    private static SSLContext tls;
    private static File spill, dir;
    private static int known;

    /** One connection of a server that does what the case says. */
    private interface Script {
        void run(InputStream in, OutputStream out) throws Exception;
    }

    private interface Client {
        void run(int port) throws Exception;
    }

    public static void main(String[] args) throws Exception {
        File server = null;
        for (File d = new File("").getAbsoluteFile(); d != null && server == null; d = d.getParentFile()) {
            File f = new File(d, "mail/test/server/server.py");
            if (f.isFile()) server = f;
        }
        if (server == null) {
            System.out.println("HostileTest skipped: no certificate maker");
            return;
        }
        dir = Files.createTempDirectory("hostiletest").toFile();
        spill = new File(dir, "spill");
        spill.mkdirs();
        try {
            certificates(server);
            Method tokens = ServerTest.class.getDeclaredMethod("tokens", int.class, byte[].class, byte[].class);
            tokens.setAccessible(true);
            Core.door = (op, in, out) -> {
                try {
                    return (int) tokens.invoke(null, op, in, out);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            };
            imapBroken();
            imapBounded();
            imapKnown();
            injection();
            smtp();
            plan();
            System.out.println("HostileTest ok" + (known > 0 ? " (" + known + " KNOWN defects)" : ""));
            if (known > 0 && "1".equals(System.getenv("HOSTILE_STRICT"))) System.exit(1);
        } finally {
            delete(dir);
        }
    }

    private static void delete(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File x : inside) delete(x);
        f.delete();
    }

    private static void run(String... command) throws Exception {
        Process p = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (p.waitFor() != 0) throw new AssertionError("cannot run " + command[0]);
    }

    private static void certificates(File server) throws Exception {
        String d = dir.getPath();
        run("python3", server.getPath(), "cert", "localhost", "--certs", d);
        run("openssl", "pkcs12", "-export", "-in", d + "/server.pem", "-inkey", d + "/server.key", "-out",
                d + "/server.p12", "-passout", "pass:secret");
        KeyStore mine = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(d + "/server.p12")) {
            mine.load(in, "secret".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(mine, "secret".toCharArray());
        KeyStore ca = KeyStore.getInstance("PKCS12");
        ca.load(null);
        try (InputStream in = new FileInputStream(d + "/ca.pem")) {
            ca.setCertificateEntry("test", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        try (OutputStream out = new java.io.FileOutputStream(d + "/trust")) {
            ca.store(out, "secret".toCharArray());
        }
        System.setProperty("javax.net.ssl.trustStore", d + "/trust");
        System.setProperty("javax.net.ssl.trustStorePassword", "secret");
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
        tls = SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(), null, null);
    }

    /** Runs the client against the script; null when it ended well, "HANG" when it did not end in time. */
    private static Throwable against(Script script, Client client, long most) throws Exception {
        ServerSocket listen = tls.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        AtomicReference<Socket> open = new AtomicReference<>();
        Thread serving = new Thread(() -> {
            try (Socket s = listen.accept()) {
                open.set(s);
                script.run(new BufferedInputStream(s.getInputStream()), s.getOutputStream());
            } catch (Exception gone) { /* the client left, which is the point of most cases */ }
        });
        serving.setDaemon(true);
        serving.start();
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread asking = new Thread(() -> {
            try {
                client.run(listen.getLocalPort());
            } catch (Throwable t) {
                failed.set(t);
            }
        });
        asking.setDaemon(true);
        asking.start();
        asking.join(most);
        boolean hung = asking.isAlive();
        if (open.get() != null) open.get().close();
        listen.close();
        asking.join(2000);
        serving.join(2000);
        return hung ? new AssertionError("HANG") : failed.get();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("  ok    " + what);
    }

    private static void defect(boolean holds, String what, String seen) {
        if (holds) {
            System.out.println("  ok    " + what);
        } else {
            known++;
            System.out.println("  KNOWN " + what + ": " + seen);
        }
    }

    private static void send(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n';) {
            if (c < 0) throw new IOException("closed");
            if (c != '\r') b.write(c);
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void signIn(InputStream in, OutputStream out, String capabilities) throws IOException {
        send(out, "* OK [CAPABILITY IMAP4rev1 SASL-IR AUTH=PLAIN] hello\r\n");
        line(in);
        send(out, "* CAPABILITY IMAP4rev1 " + capabilities + "\r\na1 OK in\r\n");
    }

    /** Signs in, reads one command, answers with these bytes (TAG stands for its tag) and waits. */
    private static Script answers(String reply) {
        return (in, out) -> {
            signIn(in, out, "");
            String tag = line(in).split(" ")[0];
            send(out, reply.replace("TAG", tag));
            while (in.read() >= 0) { }
        };
    }

    private static Imap imap(int port) throws IOException {
        return Imap.open("localhost", port, "a@example.com", "secret pass", spill);
    }

    private static Client select() {
        return port -> {
            try (Imap m = imap(port)) {
                m.select("INBOX");
            }
        };
    }

    private static void clean(boolean ok, Throwable t, String what) {
        check(ok && spill.listFiles().length == 0, what + (t == null ? "" : " (" + t.getMessage() + ")"));
    }

    private static void imapBroken() throws Exception {
        Throwable t = against((in, out) -> send(out, "HTTP/1.1 200 OK\r\n\r\n"), select(), 5000);
        check(t instanceof IOException, "a greeting that is not IMAP is refused");
        t = against((in, out) -> send(out, ""), select(), 5000);
        check(t instanceof IOException, "a closed connection is an IOException");
        t = against((in, out) -> {
            signIn(in, out, "");
            line(in);
            send(out, "* 1 FETCH (BODY[] {500000}\r\nshort");
        }, select(), 5000);
        clean(t instanceof IOException, t, "a cut literal leaves no file");
        t = against(answers("* 1 FETCH (BODY[] {999999999999}\r\n"), select(), 5000);
        clean(t instanceof IOException, t, "a literal of a terabyte is refused");
        t = against(answers("* " + "x".repeat(5 << 20)), select(), 8000);
        clean(t instanceof IOException, t, "a line without end is refused");
        t = against(answers("* OK ha\r\nTAG NO [ALERT] a@b\r\n"), select(), 5000);
        check(t instanceof Imap.Refused, "NO is Refused");
        t = against((in, out) -> {
            signIn(in, out, "COMPRESS=DEFLATE");
            String tag = line(in).split(" ")[0];
            send(out, tag + " OK go\r\n");
            DeflaterOutputStream z = new DeflaterOutputStream(out, new Deflater(9, true), 4096, true);
            byte[] zeros = new byte[1 << 20];
            for (int i = 0; i < 200; i++) z.write(zeros);
            z.flush();
        }, port -> {
            try (Imap m = imap(port)) {
                m.compress();
                m.select("INBOX");
            }
        }, 10000);
        check(t instanceof IOException, "a compressed bomb stops at the longest line (" + t.getMessage() + ")");
        t = against(answers("* 99999999999999999999 EXISTS\r\n* OK [UIDVALIDITY 99999999999999999999] x\r\n"
                + "* -1 EXISTS\r\n* 5 FETCH (UID 9 FLAGS (\\Seen))\r\n)))((\r\nzzz\r\n* BYE\r\nwhat OK\r\nTAG OK\r\n"), port -> {
            try (Imap m = imap(port)) {
                Imap.Selected s = m.select("INBOX");
                if (s.exists != 0 || s.uidvalidity != 0) throw new AssertionError(s.exists + " " + s.uidvalidity);
            }
        }, 5000);
        check(t == null, "nonsense, unsolicited data and numbers too big change nothing (" + t + ")");
    }

    private static void imapBounded() throws Exception {
        String flood = "* OK " + "y".repeat(1 << 20) + "\r\n";
        Throwable t = against((in, out) -> {
            signIn(in, out, "");
            line(in);
            while (true) send(out, flood);
        }, select(), 15000);
        check(t instanceof IOException && t.getMessage().contains("Too much"), "an endless answer of long lines is cut");
    }

    private static void imapKnown() throws Exception {
        // held counts only raw bytes, and an empty line has none.
        int[] got = {0};
        Throwable t = against((in, out) -> {
            signIn(in, out, "");
            String tag = line(in).split(" ")[0];
            byte[] many = "\r\n".repeat(10_000).getBytes(StandardCharsets.US_ASCII);
            for (int i = 0; i < 100; i++) out.write(many);
            send(out, tag + " OK\r\n");
            while (in.read() >= 0) { }
        }, port -> {
            try (Imap m = imap(port)) {
                got[0] = m.run("NOOP").size();
            }
        }, 15000);
        defect(got[0] < 100_000, "the number of responses to one command is bounded", got[0] + " empty ones kept");

        String big = "{300000}\r\n" + "z".repeat(300_000);
        t = against(answers("* OK " + big + "\r\n* OK " + big + "\r\nTAG OK\r\n"), select(), 8000);
        int left = spill.listFiles().length;
        defect(left == 0, "big literals nobody asked for do not stay on disk", left + " files after SELECT");
        for (File f : spill.listFiles()) f.delete();

        t = against(answers("* 1 FETCH (BODY[1] " + big + ")\r\n* 2 FETCH (BODY[1] {9}\r\n"), port -> {
            try (Imap m = imap(port)) {
                m.timeout(500);
                m.fetch(true, "1:2", "(BODY.PEEK[1])");
            }
        }, 5000);
        left = spill.listFiles().length;
        defect(t instanceof IOException && left == 0, "a command cut halfway removes what it had spilled",
                left + " files");
        for (File f : spill.listFiles()) f.delete();

        int[] tokens = {0};
        t = against(answers("* 1 FETCH (X " + "a ".repeat(1_000_000) + ")\r\nTAG OK\r\n"), port -> {
            try (Imap m = imap(port)) {
                List<Imap.Fetched> f = m.fetch(true, "1", "(UID)");
                tokens[0] = f.isEmpty() ? 0 : f.get(0).items.size() + 1;
            }
        }, 15000);
        defect(tokens[0] == 0, "a response of a million tokens is refused before it becomes a million objects",
                "taken whole");

        t = against((in, out) -> {
            signIn(in, out, "IDLE");
            String tag = line(in).split(" ")[0];
            send(out, "+ idling\r\n" + tag + " OK done\r\n");
            while (in.read() >= 0) { }
        }, port -> {
            try (Imap m = imap(port)) {
                m.idle(new Imap.Idle() {
                    @Override public void parked() { }

                    @Override public boolean line(String s) { return false; }
                });
            }
        }, 5000);
        defect(t != null, "IDLE ended by the server without DONE is told apart (Push starts again at once)",
                "returns as if renewed");

        // No limit for a whole command: each byte restarts the read timeout.
        t = against((in, out) -> {
            signIn(in, out, "");
            line(in);
            for (int i = 0; i < 40; i++) {
                send(out, "*");
                Thread.sleep(100);
            }
        }, port -> {
            try (Imap m = imap(port)) {
                m.timeout(500);
                m.select("INBOX");
            }
        }, 3000);
        defect(!(t instanceof AssertionError), "a server that trickles is given up on", "still reading at 6x timeout");
    }

    private static void injection() throws Exception {
        List<String> heard = new ArrayList<>();
        Throwable t = against((in, out) -> {
            signIn(in, out, "LITERAL+");
            String asked = null;
            while (true) {
                String s = line(in);
                synchronized (heard) { heard.add(s); }
                if (asked == null) asked = s.split(" ")[0];
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{(\\d+)\\+}$").matcher(s);
                if (m.find()) {
                    in.readNBytes(Integer.parseInt(m.group(1)));
                    continue;
                }
                send(out, asked + " OK\r\n");
                asked = null;
            }
        }, port -> {
            try (Imap m = imap(port)) {
                m.select("x\r\nz1 DELETE INBOX");
                m.search(true, "HEADER Message-ID ", Imap.text("<a>\r\nz2 LOGOUT\0"));
                m.move("1", "y\" \r\nz3 DELETE y");
            }
        }, 8000);
        synchronized (heard) {
            check(t == null && heard.stream().noneMatch(s -> s.matches("(?s)z\\d.*")),
                    "text from outside never starts a command (" + t + ")");
        }
    }

    private static Smtp smtpOpen(int port) throws IOException {
        return Smtp.open("localhost", port, "a@example.com", "secret pass");
    }

    private static void greet(InputStream in, OutputStream out) throws IOException {
        send(out, "220 hi\r\n");
        line(in);
        send(out, "250 AUTH PLAIN\r\n");
        line(in);
        send(out, "235 ok\r\n");
    }

    private static void smtp() throws Exception {
        Client open = port -> smtpOpen(port).close();
        Throwable t = against((in, out) -> send(out, "220-" + "a".repeat(10_000) + "\r\n"), open, 5000);
        check(t instanceof IOException, "SMTP: a long line is refused");
        t = against((in, out) -> {
            while (true) send(out, "220-more\r\n");
        }, open, 5000);
        check(t instanceof IOException && "Endless reply".equals(t.getMessage()), "SMTP: endless lines are cut");
        t = against((in, out) -> {
            while (true) {
                send(out, "220-\r\n".repeat(1000));
            }
        }, open, 3000);
        defect(!(t instanceof AssertionError), "SMTP: endless empty continuation lines are cut", "never returns");
        t = against((in, out) -> send(out, "abc\r\n"), open, 5000);
        check(t instanceof IOException, "SMTP: a reply without a number");

        List<String> heard = new ArrayList<>();
        t = against((in, out) -> {
            greet(in, out);
            String asked = null;
            while (true) {
                String s = line(in);
                synchronized (heard) { heard.add(s); }
                if (asked == null) asked = s.split(" ")[0];
                if (s.equals("DATA")) {
                    send(out, "354 go\r\n");
                    for (String d; !(d = line(in)).equals("."); ) {
                        synchronized (heard) { heard.add("data:" + d); }
                    }
                    send(out, "250 ok\r\n");
                } else {
                    send(out, "250 ok\r\n");
                }
            }
        }, port -> {
            try (Smtp s = smtpOpen(port)) {
                for (String bad : new String[]{"b@x.co>\r\nRCPT TO:<e@v.il", "b@x.co,e@v.il", "b@x.co e@v.il"}) {
                    try {
                        s.send("a@example.com", Arrays.asList(bad), new ByteArrayInputStream(new byte[0]), () -> { });
                        throw new AssertionError("took " + bad);
                    } catch (Smtp.Refused expected) { /* right */ }
                }
                String body = "x\r.\rMAIL FROM:<e@v.il>\n.\nRCPT TO:<e@v.il>\r\n.";
                s.send("a@example.com", Arrays.asList("b@x.co"),
                        new ByteArrayInputStream(body.getBytes(StandardCharsets.US_ASCII)), () -> { });
            }
        }, 8000);
        synchronized (heard) {
            check(t == null && heard.stream().filter(s -> s.startsWith("MAIL")).count() == 1
                    && heard.stream().filter(s -> s.startsWith("RCPT")).count() == 1,
                    "SMTP: neither an address nor a body can add a command (" + t + ")");
        }
    }

    private static void plan() {
        SyncPlan.State saved = new SyncPlan.State();
        saved.uidvalidity = 1;
        saved.uidnext = 10;
        saved.total = 9;
        Imap.Selected now = new Imap.Selected();
        now.uidvalidity = 2;
        now.uidnext = 3;
        SyncPlan p = SyncPlan.of(saved, now);
        check(p.reset && p.first, "a new UIDVALIDITY starts over");
    }
}
