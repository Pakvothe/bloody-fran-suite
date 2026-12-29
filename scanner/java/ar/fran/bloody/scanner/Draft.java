package ar.fran.bloody.scanner;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The document being made. It lives in files, so that a killed process loses nothing: each page has the photo it came
 * from and the straightened picture made from it, and one text file lists them. That file is replaced whole, and a
 * straightened picture gets a new name each time it is made.
 */
final class Draft {
    static final int ORIGINAL = 0, COLOR = 1, GRAY = 2, BLACK = 3;

    static final class Page {
        String id;
        /** Counts the makings of the straightened picture, for its name. */
        int rev;
        /** Whether that picture matches what is asked below. */
        boolean made;
        int look, turns, orientation;
        /** The corners in the upright photo, as fractions of its sides: top left, then clockwise. */
        float[] corners = {0, 0, 1, 0, 1, 1, 0, 1};

        /** What the straightened picture depends on. */
        String recipe() {
            StringBuilder s = new StringBuilder().append(look).append(' ').append(turns).append(' ').append(orientation);
            for (float c : corners) s.append(' ').append(c);
            return s.toString();
        }
    }

    private static final String LIST = "pages.txt";
    final File dir;
    final List<Page> pages = new ArrayList<>();
    /** False when the list could not be read: then nothing is ever deleted or overwritten. */
    private boolean whole = true;

    Draft(File dir) {
        this.dir = dir;
        dir.mkdirs();
        load();
    }

    File photo(Page p) { return new File(dir, p.id + ".photo.jpg"); }

    /** The straightened picture, or where the last one was. */
    File page(Page p) { return new File(dir, p.id + ".page" + p.rev + ".jpg"); }

    boolean made(Page p) { return p.made && page(p).length() > 0; }

    /** After a change of corners, look or turn: the picture has to be made again. */
    void changed(Page p) {
        p.made = false;
        save();
    }

    Page byId(String id) {
        for (Page p : pages) if (p.id.equals(id)) return p;
        return null;
    }

    int indexOf(String id) {
        for (int i = 0; i < pages.size(); i++) if (pages.get(i).id.equals(id)) return i;
        return -1;
    }

    /** A name for a photo not yet in the list. */
    String freshId() {
        long n = System.currentTimeMillis();
        while (new File(dir, "p" + n + ".photo.jpg").exists()) n++;
        return "p" + n;
    }

    void add(Page p, int at) {
        pages.add(Math.max(0, Math.min(at, pages.size())), p);
        save();
    }

    void remove(Page p) {
        if (!pages.remove(p)) return;
        // The list first: a page that is listed always has its photo.
        if (save()) delete(p);
    }

    void move(int from, int to) {
        if (from < 0 || to < 0 || from >= pages.size() || to >= pages.size() || from == to) return;
        pages.add(to, pages.remove(from));
        save();
    }

    /** Takes a finished picture, written beside under another name, as the page's. */
    boolean adopt(Page p, File made) {
        File old = page(p);
        p.rev++;
        if (!made.renameTo(page(p))) {
            p.rev--;
            return false;
        }
        p.made = true;
        if (save()) old.delete();
        return true;
    }

    private void delete(Page p) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) if (f.getName().startsWith(p.id + ".")) f.delete();
    }

    void clear() {
        pages.clear();
        whole = true;
        File[] files = dir.listFiles();
        new File(dir, LIST).delete();
        if (files != null) for (File f : files) f.delete();
    }

    boolean save() {
        if (!whole) return false;
        StringBuilder s = new StringBuilder("scanner 1\n");
        for (Page p : pages) {
            s.append(p.id).append(' ').append(p.rev).append(p.made ? " 1 " : " 0 ").append(p.recipe()).append('\n');
        }
        File next = new File(dir, LIST + ".new");
        try (FileOutputStream out = new FileOutputStream(next)) {
            out.write(s.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (IOException full) {
            next.delete();
            return false;
        }
        return next.renameTo(new File(dir, LIST));
    }

    private void load() {
        File list = new File(dir, LIST);
        if (!list.exists()) {
            sweep();
            return;
        }
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(list), StandardCharsets.UTF_8))) {
            if (!"scanner 1".equals(in.readLine())) throw new IOException("unknown list");
            for (String line; (line = in.readLine()) != null; ) {
                String[] f = line.split(" ");
                if (f.length != 14 || !f[0].matches("p[0-9]+")) throw new IOException("bad line");
                Page p = new Page();
                p.id = f[0];
                p.rev = Integer.parseInt(f[1]);
                p.made = f[2].equals("1");
                p.look = Integer.parseInt(f[3]);
                p.turns = Integer.parseInt(f[4]) & 3;
                p.orientation = Integer.parseInt(f[5]);
                for (int i = 0; i < 8; i++) {
                    float c = Float.parseFloat(f[6 + i]);
                    if (!(c >= 0 && c <= 1)) throw new IOException("bad corner");
                    p.corners[i] = c;
                }
                if (photo(p).length() > 0) pages.add(p);
            }
        } catch (IOException | NumberFormatException damaged) {
            whole = false;
            pages.clear();
            list.renameTo(new File(dir, String.format(Locale.ROOT, "pages.damaged.%d", System.currentTimeMillis())));
            whole = true;
            return;
        }
        sweep();
    }

    /** Removes what a killed process left half done: pictures of no listed page, or of an older making. */
    private void sweep() {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith("pages.")) continue;
            int dot = name.indexOf('.');
            Page p = dot < 0 ? null : byId(name.substring(0, dot));
            // A photo not listed yet may be on its way in: only an old one is left over.
            if (p == null && name.endsWith(".photo.jpg") && System.currentTimeMillis() - f.lastModified() < 60_000) continue;
            if (p == null || !name.equals(p.id + ".photo.jpg") && !name.equals(page(p).getName())) f.delete();
        }
    }
}
