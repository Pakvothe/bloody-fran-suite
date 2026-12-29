package ar.fran.bloody.mail;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One IMAP connection, used by one thread at a time (only {@link #done} may come from another). A command is a list of
 * parts: a String is written as it is and must be made only of constants and numbers; everything that came from a
 * person or a server goes through {@link #text}, which quotes it or sends it as a literal.
 */
final class Imap implements Closeable {
    /** The server answered NO or BAD. */
    static class Refused extends IOException {
        final boolean permanent;

        Refused(String text, boolean permanent) {
            super(text);
            this.permanent = permanent;
        }
    }

    /** The server does not take the address and password. */
    static final class BadLogin extends Refused {
        BadLogin(String text) { super(text, true); }
    }

    /** Text from outside, to be sent quoted or as a literal. */
    static final class Text {
        final String value;

        Text(String value) { this.value = value; }
    }

    static Text text(String value) { return new Text(value); }

    /** One response line with its literals, ready for the core; big literals are in files. */
    static final class Response {
        final byte[] raw;
        final Map<String, File> files;

        Response(byte[] raw, Map<String, File> files) {
            this.raw = raw;
            this.files = files;
        }

        String head() {
            return new String(raw, 0, Math.min(raw.length, 2000), StandardCharsets.UTF_8);
        }
    }

    /** What SELECT said. */
    static final class Selected {
        long exists, uidvalidity, uidnext, modseq;
    }

    /** One mailbox of LIST: its raw name (modified UTF-7) and its attributes in lower case. */
    static final class Folder {
        String name;
        final Set<String> attributes = new HashSet<>();
    }

    /** A message of a FETCH: items by their upper case name; values are byte[], List or null. */
    static final class Fetched {
        final Map<String, Object> items = new HashMap<>();
        Map<String, File> files;

        String string(String key) { return str(items.get(key)); }

        long number(String key) { return Imap.number(items.get(key)); }

        Object starting(String prefix) {
            for (Map.Entry<String, Object> e : items.entrySet()) if (e.getKey().startsWith(prefix)) return e.getValue();
            return null;
        }

        /** The file a big literal went to, when the value is one. */
        File file(Object value) {
            return files == null || !(value instanceof byte[]) ? null : files.get(str(value));
        }
    }

    static String str(Object o) {
        return o instanceof byte[] ? new String((byte[]) o, StandardCharsets.UTF_8) : null;
    }

    static long number(Object o) {
        if (o instanceof List && !((List<?>) o).isEmpty()) o = ((List<?>) o).get(0);
        try {
            return o == null ? 0 : Long.parseUnsignedLong(str(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static final int LINE_MOST = 4 << 20, SPILL = 256 << 10, RESPONSE_MOST = 12 << 20;
    private static final long FILE_MOST = 200L << 20, COMMAND_MOST = 256L << 20;
    private static final int TOKENS_MOST = 200_000;

    private final Net net;
    private final File spill;
    private final String nonce;
    private int tag, spilled;
    private long spilledBytes;
    /** The server has said what it can do since this was last put to false. */
    private boolean stated;
    private boolean compressed;
    final Set<String> capabilities = new HashSet<>();
    private String selected;
    private Selected last;
    /** Mail arrived after SELECT, told in the answer to something else: the server will not say it again in IDLE. */
    boolean news;
    private String idling;
    private boolean doneAsked, doneSent;

    private Imap(Net net, File spill) {
        this.net = net;
        this.spill = spill;
        nonce = Long.toHexString(new SecureRandom().nextLong()) + Long.toHexString(new SecureRandom().nextLong());
    }

    /** Connects and signs in; SELECT turns on CONDSTORE. */
    static Imap open(String host, int port, String user, String password, File spill) throws IOException {
        Net net = Net.open(host, port);
        Imap m = new Imap(net, spill);
        boolean ok = false;
        try {
            // Gmail's answer is known: not asking saves a trip on every connection.
            if (host.endsWith(".gmail.com")) java.util.Collections.addAll(m.capabilities, "AUTH=PLAIN", "SASL-IR");
            m.login(user, password);
            ok = true;
            return m;
        } finally {
            if (!ok) m.close();
        }
    }

    /** Before bringing a lot, when the server can: it costs a trip, more than it saves on a few messages. */
    void compress() throws IOException {
        if (compressed || !has("COMPRESS=DEFLATE")) return;
        compressed = true;
        try {
            run("COMPRESS DEFLATE");
            net.compress();
        } catch (Refused ignored) { /* plain is fine */ }
    }

    boolean has(String capability) { return capabilities.contains(capability); }

    private void login(String user, String password) throws IOException {
        Response greeting = read();
        String g = greeting.head().toUpperCase(Locale.ROOT);
        if (!g.startsWith("* OK") && !g.startsWith("* PREAUTH")) throw new IOException("Not an IMAP server");
        capabilities(g);
        if (capabilities.isEmpty()) run("CAPABILITY");
        stated = false;
        try {
            if (has("AUTH=PLAIN") && has("SASL-IR")) {
                byte[] plain = ("\0" + user + "\0" + password).getBytes(StandardCharsets.UTF_8);
                run("AUTHENTICATE PLAIN " + java.util.Base64.getEncoder().encodeToString(plain));
            } else {
                run("LOGIN ", text(user), " ", text(password));
            }
            // What may be done changes once signed in.
            if (!stated) run("CAPABILITY");
        } catch (Refused e) {
            if (!e.permanent) throw e;
            throw new BadLogin(e.getMessage());
        }
    }

    // Only where a server states them: the same words inside a mail's subject must change nothing.
    private static final Pattern CAPABILITY =
            Pattern.compile("^(?:\\* |\\* OK \\[|\\* PREAUTH \\[|OK \\[)CAPABILITY ([^\\]\r\n]*)");

    private void capabilities(String line) {
        Matcher m = CAPABILITY.matcher(line);
        if (!m.find()) return;
        stated = true;
        capabilities.clear();
        for (String s : m.group(1).trim().toUpperCase(Locale.ROOT).split(" +")) capabilities.add(s);
    }

    // Reading

    /** One whole response, its literals included. */
    private Response read() throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream(256);
        Map<String, File> files = null;
        boolean ok = false;
        try {
            while (true) {
                byte[] line = net.line(LINE_MOST);
                long literal = literalLength(line);
                if (all.size() + line.length > RESPONSE_MOST) throw new IOException("Response too long");
                if (literal < 0) {
                    all.write(line);
                    ok = true;
                    return new Response(all.toByteArray(), files);
                }
                if (literal > FILE_MOST || spilledBytes + literal > COMMAND_MOST) throw new IOException("Literal too long");
                if (literal <= SPILL && all.size() + line.length + literal <= RESPONSE_MOST) {
                    all.write(line);
                    all.write('\r');
                    all.write('\n');
                    net.copy(literal, all);
                } else {
                    spilledBytes += literal;
                    // The literal goes to disk and a marker that no server can guess takes its place.
                    String marker = "~spill~" + nonce + "~" + spilled++;
                    File f = new File(spill, "spill-" + marker.substring(7));
                    if (files == null) files = new HashMap<>();
                    files.put(marker, f);
                    try (OutputStream out = new FileOutputStream(f)) {
                        net.copy(literal, out);
                    }
                    all.write(line, 0, new String(line, StandardCharsets.ISO_8859_1).lastIndexOf('{'));
                    all.write(('"' + marker + '"').getBytes(StandardCharsets.US_ASCII));
                }
            }
        } finally {
            if (!ok && files != null) for (File f : files.values()) f.delete();
        }
    }

    /** The n of a line that ends in {n}, or -1. */
    static long literalLength(byte[] line) {
        int n = line.length;
        if (n < 3 || line[n - 1] != '}') return -1;
        int i = n - 2;
        if (line[i] == '+') i--;
        long value = 0, unit = 1;
        int digits = 0;
        for (; i >= 0 && line[i] >= '0' && line[i] <= '9'; i--, digits++) {
            if (digits > 12) return -1;
            value += (line[i] - '0') * unit;
            unit *= 10;
        }
        return digits > 0 && i >= 0 && line[i] == '{' ? value : -1;
    }

    // Writing

    private void ascii(String s) throws IOException { net.write(s.getBytes(StandardCharsets.US_ASCII)); }

    private static boolean quotable(String s) {
        if (s.length() > 900) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < 0x20 || s.charAt(i) > 0x7E) return false;
        return true;
    }

    static String quoted(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Writes a command; literals wait for the server's go ahead unless it takes them straight. */
    private String send(Object... parts) throws IOException {
        String t = "a" + ++tag;
        spilledBytes = 0;
        ascii(t + " ");
        for (Object part : parts) {
            if (part instanceof String) {
                String s = (String) part;
                if (s.indexOf('\r') >= 0 || s.indexOf('\n') >= 0) throw new IOException("Bad command");
                ascii(s);
            } else if (part instanceof Text) {
                String s = ((Text) part).value.replace("\0", "");
                if (quotable(s)) {
                    ascii(quoted(s));
                } else {
                    byte[] b = s.getBytes(StandardCharsets.UTF_8);
                    literal(t, b.length);
                    net.write(b);
                }
            } else {
                File f = (File) part;
                long left = f.length();
                literal(t, left);
                byte[] b = new byte[8192];
                try (InputStream in = new FileInputStream(f)) {
                    for (int n; left > 0 && (n = in.read(b, 0, (int) Math.min(b.length, left))) > 0; left -= n) {
                        net.write(b, 0, n);
                    }
                }
                if (left != 0) throw new IOException("File changed");
            }
        }
        ascii("\r\n");
        net.flush();
        return t;
    }

    private void literal(String t, long length) throws IOException {
        boolean plus = has("LITERAL+") || has("LITERAL-") && length <= 4096;
        ascii("{" + length + (plus ? "+" : "") + "}\r\n");
        if (plus) return;
        net.flush();
        while (true) {
            Response r = read();
            String h = r.head();
            if (h.startsWith("+")) return;
            if (h.startsWith(t + " ")) throw refused(h.substring(t.length() + 1));
            unasked(r);
        }
    }

    private static Refused refused(String status) {
        String s = status.toUpperCase(Locale.ROOT);
        boolean passing = s.contains("[UNAVAILABLE]") || s.contains("[INUSE]") || s.contains("[LIMIT]")
                || s.contains("[SERVERBUG]") || s.contains("THROTTL") || s.contains("TRY AGAIN")
                || s.contains("TOO MANY");
        int space = status.indexOf(' ');
        String said = space < 0 ? status : status.substring(space + 1);
        return new Refused(said.length() > 200 ? said.substring(0, 200) : said, !passing);
    }

    /** Not what was asked for: only news about the session count. */
    private void unasked(Response r) throws IOException {
        delete(r);
        untagged(r);
    }

    private void untagged(Response r) throws IOException {
        String h = r.head().toUpperCase(Locale.ROOT);
        if (h.startsWith("* BYE")) return;
        capabilities(h);
        if (EXISTS.matcher(h).find()) news = true;
    }

    /** Runs one command and gives its untagged responses, without the files of big literals. */
    List<Response> run(Object... parts) throws IOException {
        List<Response> all = gather(parts);
        for (Response r : all) delete(r);
        return all;
    }

    /** The same, and the files are now the caller's; none are left when it throws. */
    private List<Response> gather(Object... parts) throws IOException {
        List<Response> all = new ArrayList<>();
        boolean ok = false;
        try {
            gather(send(parts), all);
            ok = true;
            return all;
        } finally {
            if (!ok) for (Response r : all) delete(r);
        }
    }

    private void gather(String t, List<Response> all) throws IOException {
        long held = 0;
        while (true) {
            Response r = read();
            String h = r.head();
            if (h.startsWith(t + " ")) {
                String status = h.substring(t.length() + 1);
                delete(r);
                if (!status.regionMatches(true, 0, "OK", 0, 2)) throw refused(status);
                capabilities(status.toUpperCase(Locale.ROOT));
                return;
            }
            all.add(r);
            untagged(r);
            // Empty ones take memory too.
            held += r.raw.length + 64;
            if (held > 4L * RESPONSE_MOST) throw new IOException("Too much at once");
        }
    }

    private static void delete(Response r) {
        if (r.files != null) for (File f : r.files.values()) f.delete();
    }

    // Commands

    private static final Pattern EXISTS = Pattern.compile("^\\* (\\d+) EXISTS", Pattern.CASE_INSENSITIVE),
            CODE = Pattern.compile("^\\* OK \\[(UIDVALIDITY|UIDNEXT|HIGHESTMODSEQ) (\\d+)\\]", Pattern.CASE_INSENSITIVE);

    Selected select(String mailbox) throws IOException {
        selected = null;
        Selected s = new Selected();
        for (Response r : run("SELECT ", text(mailbox), has("CONDSTORE") ? " (CONDSTORE)" : "")) {
            String h = r.head();
            Matcher m = EXISTS.matcher(h);
            if (m.find()) s.exists = parse(m.group(1));
            m = CODE.matcher(h);
            if (!m.find()) continue;
            long value = parse(m.group(2));
            String code = m.group(1).toUpperCase(Locale.ROOT);
            if (code.equals("UIDVALIDITY")) s.uidvalidity = value;
            else if (code.equals("UIDNEXT")) s.uidnext = value;
            else s.modseq = value;
        }
        selected = mailbox;
        last = s;
        news = false;
        return s;
    }

    /** Selects unless it already is; the counts may be old, the UIDVALIDITY of an open mailbox never is. */
    Selected on(String mailbox) throws IOException {
        return mailbox.equals(selected) ? last : select(mailbox);
    }

    private static long parse(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    String selected() { return selected; }

    /** The numbers of a SEARCH; {@code parts} follow "UID SEARCH " or "SEARCH ". */
    List<Long> search(boolean uid, Object... parts) throws IOException {
        Object[] all = new Object[parts.length + 1];
        all[0] = uid ? "UID SEARCH " : "SEARCH ";
        System.arraycopy(parts, 0, all, 1, parts.length);
        return numbers(run(all));
    }

    /** Several searches by UID sent together, in one trip. Their texts must be plain, so that none is a literal. */
    List<List<Long>> searches(String range, List<String> texts) throws IOException {
        List<String> tags = new ArrayList<>();
        for (String s : texts) {
            if (!quotable(s)) throw new IOException("Bad command");
            tags.add(send("UID SEARCH " + range, text(s)));
        }
        List<List<Long>> found = new ArrayList<>();
        Refused no = null;
        for (String t : tags) {
            List<Response> all = new ArrayList<>();
            try {
                gather(t, all);
            } catch (Refused e) {
                // The answers of the others are still on their way.
                no = e;
            } finally {
                for (Response r : all) delete(r);
            }
            found.add(numbers(all));
        }
        if (no != null) throw no;
        return found;
    }

    private static List<Long> numbers(List<Response> all) {
        List<Long> found = new ArrayList<>();
        for (Response r : all) {
            String line = new String(r.raw, StandardCharsets.US_ASCII);
            if (!line.regionMatches(true, 0, "* SEARCH", 0, 8)) continue;
            for (String n : line.substring(8).split(" ")) {
                if (n.startsWith("(")) break;
                if (!n.isEmpty() && parse(n) > 0) found.add(parse(n));
            }
        }
        return found;
    }

    private static final Pattern FETCH = Pattern.compile("^\\* \\d+ FETCH ", Pattern.CASE_INSENSITIVE);

    /** FETCH by UID or by sequence number; {@code set} is made of numbers, {@code what} of constants. */
    List<Fetched> fetch(boolean uid, String set, String what) throws IOException {
        List<Fetched> all = new ArrayList<>();
        for (Response r : gather((uid ? "UID FETCH " : "FETCH ") + set + " " + what)) {
            List<Object> tree = FETCH.matcher(r.head()).find() ? tree(r.raw) : new ArrayList<>();
            if (tree.size() < 4 || !(tree.get(3) instanceof List)) {
                delete(r);
                continue;
            }
            List<?> pairs = (List<?>) tree.get(3);
            Fetched f = new Fetched();
            f.files = r.files;
            for (int i = 0; i + 1 < pairs.size(); i += 2) {
                String key = str(pairs.get(i));
                if (key != null) f.items.put(key.toUpperCase(Locale.ROOT), pairs.get(i + 1));
            }
            all.add(f);
        }
        return all;
    }

    /** The tokens of a response as nested lists; one past any honest size is empty. */
    static List<Object> tree(byte[] response) {
        List<Object> root = new ArrayList<>();
        List<List<Object>> open = new ArrayList<>();
        List<Object> now = root;
        List<Core.Record> tokens = Core.records(Core.run(Core.RESPONSE, response), TOKENS_MOST);
        // Cut short it would be read wrong: none of it is used.
        if (tokens.size() >= TOKENS_MOST) return root;
        for (Core.Record t : tokens) {
            if (t.tag == 1 || t.tag == 2) now.add(t.value);
            else if (t.tag == 3) now.add(null);
            else if ((t.tag == 4 || t.tag == 6) && open.size() < 60) {
                List<Object> inner = new ArrayList<>();
                now.add(inner);
                open.add(now);
                now = inner;
            } else if ((t.tag == 5 || t.tag == 7) && !open.isEmpty()) {
                now = open.remove(open.size() - 1);
            }
        }
        return root;
    }

    List<Folder> list() throws IOException {
        List<Folder> all = new ArrayList<>();
        for (Response r : run("LIST \"\" \"*\"")) {
            if (!r.head().regionMatches(true, 0, "* LIST ", 0, 7)) continue;
            List<Object> tree = tree(r.raw);
            if (tree.size() < 5 || !(tree.get(2) instanceof List)) continue;
            Folder f = new Folder();
            for (Object a : (List<?>) tree.get(2)) {
                String s = str(a);
                if (s != null) f.attributes.add(s.toLowerCase(Locale.ROOT));
            }
            f.name = str(tree.get(4));
            if (f.name != null) all.add(f);
        }
        return all;
    }

    /** Moves, as well as the server allows: without UIDPLUS the originals stay marked as deleted. */
    void move(String set, String to) throws IOException {
        if (has("MOVE")) {
            run("UID MOVE " + set + " ", text(to));
            return;
        }
        run("UID COPY " + set + " ", text(to));
        run("UID STORE " + set + " +FLAGS.SILENT (\\Deleted)");
        // A plain EXPUNGE would also remove what another client had marked.
        if (has("UIDPLUS")) run("UID EXPUNGE " + set);
    }

    void append(String mailbox, File message) throws IOException {
        run("APPEND ", text(mailbox), " (\\Seen) ", message);
    }

    // IDLE

    interface Idle {
        /** The server is listening: the caller may sleep. */
        void parked();

        /** An untagged line; true ends the wait. */
        boolean line(String line);
    }

    /** Waits for news until {@link #done} or a line the listener takes. */
    void idle(Idle listener) throws IOException {
        String t;
        synchronized (this) {
            t = send("IDLE");
            idling = t;
            doneAsked = doneSent = false;
        }
        try {
            boolean parked = false;
            while (true) {
                Response r = read();
                delete(r);
                String h = r.head();
                if (h.startsWith(t + " ")) {
                    if (!h.substring(t.length() + 1).regionMatches(true, 0, "OK", 0, 2)) {
                        throw refused(h.substring(t.length() + 1));
                    }
                    // Nobody asked for the end: waiting again at once would never stop.
                    if (!doneSent) throw new IOException("The server does not wait");
                    return;
                }
                if (h.startsWith("+")) {
                    synchronized (this) {
                        parked = true;
                        if (doneAsked) sendDone();
                    }
                    listener.parked();
                } else if (h.regionMatches(true, 0, "* BYE", 0, 5)) {
                    throw new IOException("The server closed the session");
                } else if (listener.line(h)) {
                    if (parked) done();
                    else doneAsked = true;
                }
            }
        } finally {
            synchronized (this) { idling = null; }
        }
    }

    /** Ends a running IDLE; safe from any thread. */
    synchronized void done() throws IOException {
        if (idling == null || doneSent) return;
        doneAsked = true;
        sendDone();
    }

    private void sendDone() throws IOException {
        if (doneSent) return;
        doneSent = true;
        ascii("DONE\r\n");
        net.flush();
    }

    void timeout(int ms) throws IOException { net.timeout(ms); }

    /** Drops the connection from any thread; the one using it gets an IOException. */
    void cut() { net.close(); }

    @Override public void close() {
        net.release();
    }
}
