package ar.fran.bloody.files;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** The walks over many folders: search, what takes space, duplicates. Each runs on its own thread until stopped. */
final class Scan extends Thread {
    private static final int MAX_DEPTH = 64, MAX_FOUND = 5000, TOP_FILES = 100, TOP_FOLDERS = 30, FIRST_BYTES = 64 * 1024;

    interface Sink {
        /** Called on the scan thread; {@code rows} is handed over. */
        void rows(Scan from, List<Row> rows, int looked, boolean finished);
    }

    static final int SEARCH = 0, SPACE = 1, DUPLICATES = 2;

    private final int kind;
    private final List<File> roots;
    private final String query;
    private final boolean hidden;
    private final Sink sink;
    private final Words words;
    volatile boolean stop;
    private int looked, found;
    private long told;
    private List<Row> batch = new ArrayList<>();

    /** The texts rows need, so this class never touches the screen. */
    interface Words {
        String biggestFolders();
        String biggestFiles();
        String copies(int n, long size);
        String size(long size);
    }

    Scan(int kind, List<File> roots, String query, boolean hidden, Words words, Sink sink) {
        super("scan");
        this.kind = kind;
        this.roots = roots;
        this.query = query;
        this.hidden = hidden;
        this.words = words;
        this.sink = sink;
        setPriority(Thread.NORM_PRIORITY - 1);
    }

    @Override public void run() {
        try {
            if (kind == SEARCH) search();
            else if (kind == SPACE) space();
            else duplicates();
        } catch (IOException | RuntimeException ignored) {
            // What was found is still shown.
        }
        tell(true);
    }

    private void tell(boolean finished) {
        if (stop) return;
        told = System.nanoTime();
        List<Row> out = batch;
        batch = new ArrayList<>();
        sink.rows(this, out, looked, finished);
    }

    private void tick() {
        if (System.nanoTime() - told > 300_000_000L) tell(false);
    }

    private static boolean under(File f) { return !Ops.isLink(f) && f.isDirectory(); }

    // Search: level by level, so what is close shows first.

    private void search() throws IOException {
        ArrayDeque<File> open = new ArrayDeque<>(roots);
        while (!open.isEmpty() && !stop && found < MAX_FOUND) {
            File dir = open.poll();
            String[] names = dir.list();
            if (names == null) continue;
            Core.Request r = new Core.Request(query.replace('/', ' '));
            List<String> asked = new ArrayList<>(names.length);
            for (String n : names) {
                if (n.equals(Trash.DIR) || !hidden && n.startsWith(".")) continue;
                asked.add(n);
                r.add(n);
                File f = new File(dir, n);
                if (under(f)) open.add(f);
            }
            looked += asked.size();
            for (int i : Core.numbers(r.run(Core.MATCH))) {
                if (stop || found++ >= MAX_FOUND) break;
                File f = new File(dir, asked.get(i));
                batch.add(Row.of(f, Stat.of(f.getPath())));
            }
            tick();
        }
    }

    // What takes space

    /** Keeps only the biggest of what it is given, so memory does not grow with the number of files. */
    private static final class Top {
        private final int keep;
        List<String> paths = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();

        Top(int keep) { this.keep = keep; }

        void add(String path, long size) throws IOException {
            paths.add(path);
            sizes.add(size);
            if (paths.size() >= 4000) rank();
        }

        void rank() throws IOException {
            Core.Request r = new Core.Request(Integer.toString(keep));
            for (long s : sizes) r.add(Long.toString(s));
            List<String> p = new ArrayList<>();
            List<Long> s = new ArrayList<>();
            for (int i : Core.numbers(r.run(Core.BIGGEST))) {
                p.add(paths.get(i));
                s.add(sizes.get(i));
            }
            paths = p;
            sizes = s;
        }
    }

    private void space() throws IOException {
        Top files = new Top(TOP_FILES), folders = new Top(TOP_FOLDERS);
        for (File root : roots) weigh(root, 0, files, folders);
        if (stop) return;
        folders.rank();
        files.rank();
        section(words.biggestFolders(), folders, true);
        section(words.biggestFiles(), files, false);
    }

    private long weigh(File dir, int depth, Top files, Top folders) throws IOException {
        String[] names = dir.list();
        if (names == null || depth > MAX_DEPTH) return 0;
        long sum = 0;
        for (String n : names) {
            if (stop) return sum;
            File f = new File(dir, n);
            Stat s = Stat.of(f.getPath());
            if (s.link) continue;
            looked++;
            if (s.dir) {
                sum += weigh(f, depth + 1, files, folders);
            } else {
                sum += s.size;
                files.add(f.getPath(), s.size);
            }
        }
        if (depth > 0) folders.add(dir.getPath(), sum);
        tick();
        return sum;
    }

    private void section(String title, Top top, boolean dir) {
        if (top.paths.isEmpty()) return;
        batch.add(Row.header(title));
        for (int i = 0; i < top.paths.size(); i++) {
            File f = new File(top.paths.get(i));
            Row row = Row.of(f, Stat.of(f.getPath()));
            row.dir = dir;
            row.size = top.sizes.get(i);
            batch.add(row);
        }
    }

    // Duplicates: same size, then same first bytes, then same everything.

    private static final class Candidate {
        String path;
        long size;
        String key;
    }

    private void collect(File dir, int depth, List<Candidate> out) {
        String[] names = dir.list();
        if (names == null || depth > MAX_DEPTH) return;
        for (String n : names) {
            if (stop) return;
            // Hidden files and other apps' folders are caches: not the user's copies to clean.
            if (n.startsWith(".") && !hidden || n.equals(Trash.DIR) || depth == 0 && n.equals("Android")) continue;
            File f = new File(dir, n);
            Stat s = Stat.of(f.getPath());
            if (s.link) continue;
            looked++;
            if (s.dir) {
                collect(f, depth + 1, out);
            } else if (s.size > 0) {
                Candidate c = new Candidate();
                c.path = f.getPath();
                c.size = s.size;
                c.key = Long.toString(s.size);
                out.add(c);
            }
        }
        tick();
    }

    private static List<List<Candidate>> group(List<Candidate> all) throws IOException {
        Core.Request r = new Core.Request("");
        for (Candidate c : all) r.add(c.key);
        List<List<Candidate>> out = new ArrayList<>();
        String answer = r.run(Core.DUPLICATES);
        if (answer.isEmpty()) return out;
        for (String g : answer.split(";")) {
            List<Candidate> group = new ArrayList<>();
            for (int i : Core.numbers(g)) group.add(all.get(i));
            out.add(group);
        }
        return out;
    }

    /** Keeps the candidates that still have a twin after adding a hash of up to {@code limit} bytes to their key. */
    private List<Candidate> narrow(List<List<Candidate>> groups, long limit) {
        List<Candidate> out = new ArrayList<>();
        byte[] buffer = new byte[FIRST_BYTES];
        for (List<Candidate> group : groups) {
            for (Candidate c : group) {
                if (stop) return out;
                // Small files were already read whole.
                if (limit == FIRST_BYTES || c.size > FIRST_BYTES) {
                    String hash = hash(c.path, limit, buffer);
                    if (hash == null) continue;
                    c.key = c.size + ":" + hash;
                }
                out.add(c);
                tick();
            }
        }
        return out;
    }

    private String hash(String path, long limit, byte[] buffer) {
        try (InputStream in = new FileInputStream(path)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            long left = limit;
            for (int n; left > 0 && !stop && (n = in.read(buffer, 0, (int) Math.min(left, buffer.length))) > 0; left -= n)
                d.update(buffer, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte b : d.digest()) s.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            return s.toString();
        } catch (IOException | NoSuchAlgorithmException e) {
            return null;
        }
    }

    private void duplicates() throws IOException {
        List<Candidate> all = new ArrayList<>();
        for (File root : roots) collect(root, 0, all);
        if (stop) return;
        all = narrow(group(all), FIRST_BYTES);
        if (stop) return;
        all = narrow(group(all), Long.MAX_VALUE);
        if (stop) return;
        for (List<Candidate> group : group(all)) {
            batch.add(Row.header(words.copies(group.size(), group.get(0).size)));
            for (Candidate c : group) {
                File f = new File(c.path);
                batch.add(Row.of(f, Stat.of(c.path)));
            }
        }
    }
}
