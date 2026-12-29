package ar.fran.bloody.reader;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An open book: its package read once, its chapters read one at a time. */
final class Epub {
    private static final int TEXT_LIMIT = 4 << 20, CSS_LIMIT = 1 << 20, HEAD = 32 << 10;
    static final int IMAGE_LIMIT = 32 << 20;

    static final class Entry {
        int depth;
        String title, path, fragment;
    }

    String title = "", author = "", language = "", cover = "";
    boolean rtl;
    /** The documents in reading order, and how much each weighs in the whole. */
    final List<String> spine = new ArrayList<>();
    private long[] before;
    private String nav = "", ncx = "";
    private final Zip zip;
    private final Map<String, byte[]> styles = new LinkedHashMap<>();
    /** The last document read, to serve its other windows. */
    private String loadedPath;
    private byte[] loadedCss, loadedText;

    Epub(Zip zip) throws IOException {
        this.zip = zip;
        for (String drm : new String[] {"META-INF/rights.xml", "META-INF/sinf.xml", "META-INF/license.lcpl"}) {
            if (zip.find(drm) != null) throw new Problem(R.string.error_protected);
        }
        Zip.Entry locks = zip.find("META-INF/encryption.xml");
        if (locks != null && Core.text(Core.PROTECTION, zip.read(locks, TEXT_LIMIT)).equals("protected")) {
            throw new Problem(R.string.error_protected);
        }
        String opf = "";
        Zip.Entry container = zip.find("META-INF/container.xml");
        if (container != null) opf = Core.text(Core.CONTAINER, decoded(zip.read(container, TEXT_LIMIT)));
        if (opf.isEmpty() || zip.find(opf) == null) {
            opf = "";
            for (Zip.Entry e : zip.entries()) {
                if (e.name.endsWith(".opf")) {
                    opf = e.name;
                    break;
                }
            }
        }
        if (opf.isEmpty()) throw new Problem(R.string.error_not_book);
        String records = Core.text(Core.PACKAGE, Core.join(opf + "\n", text(opf)));
        for (String line : records.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length < 2) continue;
            switch (f[0]) {
                case "t": title = f[1]; break;
                case "c": author = f[1]; break;
                case "l": language = f[1]; break;
                case "d": rtl = f[1].equals("rtl"); break;
                case "v": cover = f[1]; break;
                case "n": nav = f[1]; break;
                case "x": ncx = f[1]; break;
                case "s":
                    // A missing document is skipped; only a book with none fails.
                    if (zip.find(f[1]) != null) spine.add(f[1]);
                    break;
                default: break;
            }
        }
        if (spine.isEmpty()) throw new Problem(R.string.error_damaged);
        before = new long[spine.size() + 1];
        for (int i = 0; i < spine.size(); i++) {
            before[i + 1] = before[i] + Math.max(1, Math.min(zip.find(spine.get(i)).size, TEXT_LIMIT));
        }
    }

    /** A file of the book as UTF-8, whatever it was written in. */
    private byte[] text(String path) throws IOException {
        Zip.Entry e = zip.find(path);
        if (e == null) throw new Problem(R.string.error_damaged);
        return decoded(zip.read(e, TEXT_LIMIT));
    }

    private static byte[] decoded(byte[] raw) throws IOException {
        String label = Core.text(Core.ENCODING, raw);
        if (label.equals("utf-8")) return raw;
        Charset charset;
        try {
            charset = label.equals("utf-8-lossy") ? StandardCharsets.UTF_8 : Charset.forName(label);
        } catch (IllegalArgumentException unknown) {
            charset = StandardCharsets.UTF_8;
        }
        return new String(raw, charset).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] css(String path, byte[] xhtml) throws IOException {
        byte[] head = xhtml.length > HEAD ? Arrays.copyOf(xhtml, HEAD) : xhtml;
        // Cutting may split a character: the core wants whole ones.
        head = new String(head, StandardCharsets.UTF_8).replace('�', ' ').getBytes(StandardCharsets.UTF_8);
        List<byte[]> sheets = new ArrayList<>();
        int total = 0;
        for (String sheet : Core.text(Core.STYLESHEETS, Core.join(path + "\n", head)).split("\n")) {
            if (sheet.isEmpty() || zip.find(sheet) == null) continue;
            byte[] s = styles.get(sheet);
            if (s == null) {
                try {
                    s = text(sheet);
                } catch (IOException broken) {
                    // A broken stylesheet costs its looks, not the chapter.
                    continue;
                }
                if (styles.size() >= 8) styles.clear();
                styles.put(sheet, s);
            }
            if (total + s.length > CSS_LIMIT) break;
            total += s.length + 1;
            sheets.add(s);
            sheets.add(new byte[] {'\n'});
        }
        return Core.join("", sheets.toArray(new byte[0][]));
    }

    private void load(int chapter) throws IOException {
        String path = spine.get(chapter);
        if (path.equals(loadedPath)) return;
        byte[] xhtml = text(path);
        loadedCss = css(path, xhtml);
        loadedText = xhtml;
        loadedPath = path;
    }

    /** The window of a chapter that holds {@code position}, or the element {@code id} if it is not empty. */
    synchronized Chapter chapter(int index, int position, String id) throws IOException {
        load(index);
        String header = spine.get(index) + "\n" + Math.max(0, position) + "\n" + id + "\n" + loadedCss.length + "\n";
        Chapter c = Chapter.parse(Core.run(Core.CHAPTER, Core.join(header, loadedCss, loadedText)));
        if (c.language.isEmpty()) c.language = language;
        return c;
    }

    synchronized String search(int index, String query) throws IOException {
        load(index);
        String header = spine.get(index) + "\n" + query.replace('\n', ' ') + "\n\n" + loadedCss.length + "\n";
        return Core.text(Core.SEARCH, Core.join(header, loadedCss, loadedText));
    }

    /** Lets go of the text of the last chapter. */
    synchronized void trim() {
        loadedPath = null;
        loadedCss = loadedText = null;
        styles.clear();
    }

    byte[] image(String path) throws IOException {
        Zip.Entry e = zip.find(path);
        return e == null ? null : zip.read(e, IMAGE_LIMIT);
    }

    /** The table of contents; empty when the book has none. */
    List<Entry> contents() throws IOException {
        List<Entry> list = new ArrayList<>();
        for (String source : new String[] {nav, ncx}) {
            if (source.isEmpty() || zip.find(source) == null) continue;
            String lines = Core.text(Core.CONTENTS, Core.join(source + "\n", text(source)));
            for (String line : lines.split("\n")) {
                String[] f = line.split("\t", -1);
                if (f.length < 4 || chapterOf(f[2]) < 0) continue;
                Entry e = new Entry();
                e.depth = Integer.parseInt(f[0]);
                e.title = f[1];
                e.path = f[2];
                e.fragment = f[3];
                list.add(e);
            }
            if (!list.isEmpty()) break;
        }
        return list;
    }

    private Map<String, Integer> order;

    int chapterOf(String path) {
        if (order == null) {
            order = new java.util.HashMap<>();
            for (int i = spine.size() - 1; i >= 0; i--) order.put(spine.get(i), i);
        }
        Integer i = order.get(path);
        return i == null ? -1 : i;
    }

    /** How far into the book, from 0 to 1. */
    float fraction(int chapter, float inside) {
        double at = before[chapter] + (before[chapter + 1] - before[chapter]) * (double) Math.max(0, Math.min(1, inside));
        return (float) (at / before[spine.size()]);
    }

    int chapterAt(float fraction) {
        long at = (long) (fraction * (double) before[spine.size()]);
        int i = 0;
        while (i < spine.size() - 1 && before[i + 1] <= at) i++;
        return i;
    }

    float inside(int chapter, float fraction) {
        double at = fraction * (double) before[spine.size()] - before[chapter];
        return (float) Math.max(0, Math.min(1, at / (before[chapter + 1] - before[chapter])));
    }
}
