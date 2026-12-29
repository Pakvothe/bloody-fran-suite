package ar.fran.bloody.mail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Random;

/** The rules that need neither a phone nor a server: names, decoding, what to ask after SELECT, the send states. */
public final class PlainTest {
    public static void main(String[] args) throws IOException {
        names();
        codec();
        plan();
        literals();
        records();
        sending();
        System.out.println("PlainTest ok");
    }

    private static void eq(Object a, Object b) {
        if (!java.util.Objects.equals(a, b)) throw new AssertionError("expected " + b + ", got " + a);
    }

    private static void names() {
        eq(Names.safe("../../etc/passwd"), "passwd");
        eq(Names.safe("..\\..\\x.exe"), "x.exe");
        eq(Names.safe(".."), "attachment");
        eq(Names.safe(".profile"), "profile");
        eq(Names.safe(null), "attachment");
        eq(Names.safe("a\u202Egpj.exe\n"), "agpj.exe");
        eq(Names.safe("x".repeat(300) + ".pdf").length(), 100);
        eq(Names.address("a@b.com"), true);
        for (String bad : new String[]{"a@b.com\r\nRCPT TO:<x@y>", "<a@b>", "a b@c", "a@", "@b", "a,b@c", ""}) {
            eq(Names.address(bad), false);
        }
        eq(Names.imapHost("x@GMail.com"), "imap.gmail.com");
        eq(Names.smtpHost("x@example.net"), "smtp.example.net");
        eq(Names.set(Arrays.asList(5L, 1L, 2L, 3L, 9L, 10L, 3L)), "1:3,5,9:10");
        eq(Names.set(new ArrayList<>()), "");
        long a = Names.threadOf("", "", "<1@x>");
        eq(Names.threadOf("<1@x> <2@x>", "<2@x>", "<3@x>"), a);
        eq(Names.threadOf("", "<1@x>", "<2@x>"), a);
    }

    private static String decoded(String text, String encoding) throws IOException {
        File f = File.createTempFile("codec", null);
        f.deleteOnExit();
        Codec.decode(new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1)), encoding, f);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
    }

    private static void codec() throws IOException {
        eq(decoded("aG9sYQ==", "base64"), "hola");
        eq(decoded("aG9s\r\nYQ", "BASE64"), "hola");
        eq(decoded("aG9sY", "base64"), "hol");
        eq(decoded("aGk=aGk=", "base64"), "hihi");
        eq(decoded("!!!%%%", "base64"), "");
        eq(decoded("a=3Db =\r\nc =ZZ =4", "quoted-printable"), "a=b c =ZZ =4");
        eq(decoded("as is", "7bit"), "as is");
        Random r = new Random(1);
        for (int i = 0; i < 200; i++) {
            byte[] raw = new byte[r.nextInt(40_000)];
            r.nextBytes(raw);
            String s = new String(raw, StandardCharsets.ISO_8859_1);
            eq(decoded(Base64.getMimeEncoder().encodeToString(raw), "base64"), s);
            // Junk never makes it fail.
            decoded(s, "base64");
            decoded(s, "quoted-printable");
        }
    }

    private static Imap.Selected selected(long validity, long next, long modseq, long exists) {
        Imap.Selected s = new Imap.Selected();
        s.uidvalidity = validity;
        s.uidnext = next;
        s.modseq = modseq;
        s.exists = exists;
        return s;
    }

    private static void plan() {
        SyncPlan.State saved = new SyncPlan.State();
        eq(SyncPlan.of(saved, selected(1, 10, 5, 3)).first, true);
        saved.uidvalidity = 1;
        saved.uidnext = 10;
        saved.modseq = 5;
        saved.total = 3;
        SyncPlan same = SyncPlan.of(saved, selected(1, 10, 5, 3));
        eq(same.first || same.fetchNew || same.fetchFlags, false);
        eq(SyncPlan.gone(saved, selected(1, 10, 5, 3), 0), false);
        eq(SyncPlan.gone(saved, selected(1, 10, 5, 2), 0), true);
        eq(SyncPlan.gone(saved, selected(1, 11, 6, 3), 1), true);
        eq(SyncPlan.of(saved, selected(1, 11, 6, 4)).fetchNew, true);
        eq(SyncPlan.of(saved, selected(1, 10, 6, 3)).fetchFlags, true);
        eq(SyncPlan.of(saved, selected(1, 10, 0, 3)).fetchFlags, true);
        SyncPlan other = SyncPlan.of(saved, selected(2, 10, 5, 3));
        eq(other.reset && other.first, true);
    }

    private static void literals() {
        eq(Imap.literalLength("* 1 FETCH (BODY[] {12}".getBytes()), 12L);
        eq(Imap.literalLength("x {0+}".getBytes()), 0L);
        for (String s : new String[]{"{}", "a}", "{x}", "{12345678901234567890}", "12}", ""}) {
            eq(Imap.literalLength(s.getBytes()), -1L);
        }
        eq(Imap.quoted("a\"b\\c"), "\"a\\\"b\\\\c\"");
    }

    private static void records() {
        Core.Writer w = new Core.Writer().add(1, "a").add(20, "ñ");
        List<Core.Record> all = Core.records(w.bytes());
        eq(all.size(), 2);
        eq(all.get(1).text(), "ñ");
        eq(Core.records(new byte[]{1, -1, -1, -1, -1, 0}).size(), 0);
        eq(Core.records(null).size(), 0);
    }

    // The send states, with servers that do what each case needs.

    private static final class World implements SendFlow.Journal, SendFlow.Post, SendFlow.SentBox {
        final List<Integer> saved = new ArrayList<>();
        IOException before, after, looking;
        boolean found;
        int delivered, appended;

        @Override public void save(SendFlow.Item i) { saved.add(i.state); }

        @Override public void deliver(SendFlow.Item i, Runnable beforeEnd) throws IOException {
            if (before != null) throw before;
            beforeEnd.run();
            // The state that says "it may have left" is on disk before the last bytes go.
            eq(saved.get(saved.size() - 1), SendFlow.DATA);
            if (after != null) throw after;
            delivered++;
        }

        @Override public boolean has(SendFlow.Item i) throws IOException {
            if (looking != null) throw looking;
            return found;
        }

        @Override public void append(SendFlow.Item i) { appended++; }
    }

    private static int step(SendFlow.Item it, World w, boolean gmail, long now) throws IOException {
        return SendFlow.step(it, gmail, now, () -> true, w, w, w);
    }

    private static SendFlow.Item waiting() {
        SendFlow.Item it = new SendFlow.Item();
        it.state = SendFlow.WAITING;
        return it;
    }

    private static void sending() throws IOException {
        World w = new World();
        eq(step(waiting(), w, true, 0), SendFlow.DONE);
        eq(w.appended, 0);
        eq(w.saved, Arrays.asList(SendFlow.CONNECTING, SendFlow.DATA, SendFlow.ACCEPTED));
        eq(step(waiting(), w, false, 0), SendFlow.DONE);
        eq(w.appended, 1);

        // Undone first: nothing is sent.
        w = new World();
        eq(SendFlow.step(waiting(), true, 0, () -> false, w, w, w), SendFlow.DRAFT);
        eq(w.delivered, 0);

        // Cut before the dot: try again later.
        w = new World();
        w.before = new IOException("cut");
        SendFlow.Item it = waiting();
        eq(step(it, w, true, 1000), SendFlow.WAITING);
        eq(it.nextAt, 31_000L);

        // A clear no.
        w.before = new Smtp.Refused(550, "no such user");
        eq(step(waiting(), w, true, 0), SendFlow.FAILED);
        w.before = new Smtp.Refused(451, "later");
        eq(step(waiting(), w, true, 0), SendFlow.WAITING);
        w.before = null;
        w.after = new Smtp.Refused(554, "spam");
        eq(step(waiting(), w, true, 0), SendFlow.FAILED);

        // Cut after the dot, Gmail: found in Sent means done, never a second copy.
        w = new World();
        w.after = new IOException("cut");
        it = waiting();
        eq(step(it, w, true, 0), SendFlow.UNSURE);
        w.after = null;
        w.found = true;
        eq(step(it, w, true, it.nextAt), SendFlow.DONE);
        eq(w.delivered, 0);

        // Not found: looked for some minutes, and never sent again without being told to.
        w = new World();
        w.after = new IOException("cut");
        it = waiting();
        step(it, w, true, 0);
        w.after = null;
        eq(step(it, w, true, it.nextAt), SendFlow.UNSURE);
        w.looking = new IOException("offline");
        eq(step(it, w, true, it.nextAt), SendFlow.UNSURE);
        w.looking = null;
        eq(step(it, w, true, it.nextAt), SendFlow.UNSURE);
        eq(step(it, w, true, it.nextAt), SendFlow.UNSURE);
        eq(step(it, w, true, it.nextAt), SendFlow.HELD);
        eq(w.delivered, 0);

        // Elsewhere only the person can say.
        w = new World();
        w.after = new IOException("cut");
        it = waiting();
        step(it, w, false, 0);
        w.after = null;
        eq(step(it, w, false, it.nextAt), SendFlow.HELD);
        eq(SendFlow.due(it, Long.MAX_VALUE), false);

        eq(SendFlow.recovered(SendFlow.CONNECTING), SendFlow.WAITING);
        eq(SendFlow.recovered(SendFlow.DATA), SendFlow.UNSURE);
        eq(SendFlow.recovered(SendFlow.ACCEPTED), SendFlow.ACCEPTED);
        eq(SendFlow.delay(1), 30_000L);
        eq(SendFlow.delay(99), 3_600_000L);
    }
}
