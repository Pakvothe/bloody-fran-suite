package ar.fran.bloody.scanner;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;

/** The unfinished document: it survives being read again, and loses nothing to a half written or damaged file. */
public final class DraftTest {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("draft").toFile();
        try {
            run(dir);
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
        System.out.println("DraftTest: ok");
    }

    private static void run(File dir) throws IOException {
        Draft d = new Draft(dir);
        Draft.Page a = page(d, "p1"), b = page(d, "p2");
        d.add(a, 0);
        d.add(b, 1);
        a.look = Draft.BLACK;
        a.turns = 3;
        a.orientation = 90;
        a.corners = new float[]{0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.8f, 0.05f, 0.85f};
        d.changed(a);
        check(!d.made(a));
        write(new File(dir, "p1.next.jpg"));
        check(d.adopt(a, new File(dir, "p1.next.jpg")) && d.made(a));

        Draft again = new Draft(dir);
        check(again.pages.size() == 2);
        Draft.Page read = again.byId("p1");
        check(read.recipe().equals(a.recipe()) && again.made(read) && !again.made(again.byId("p2")));

        // Changed: the old picture stays until the new one is there.
        read.turns = 0;
        again.changed(read);
        check(!again.made(read) && again.page(read).exists());
        File old = again.page(read);
        write(new File(dir, "p1.next.jpg"));
        check(again.adopt(read, new File(dir, "p1.next.jpg")) && !old.exists() && again.made(read));

        // A process killed in the middle leaves a half made picture: it goes, the pages stay.
        write(new File(dir, "p2.next.jpg"));
        write(new File(dir, "pages.txt.new"));
        check(new Draft(dir).pages.size() == 2 && !new File(dir, "p2.next.jpg").exists());

        again.move(0, 1);
        check(new Draft(dir).pages.get(1).id.equals("p1"));
        again.remove(again.byId("p2"));
        check(!new File(dir, "p2.photo.jpg").exists() && new Draft(dir).pages.size() == 1);

        // A damaged list is put aside and no photo is deleted because of it.
        write(new File(dir, "pages.txt"));
        Draft damaged = new Draft(dir);
        check(damaged.pages.isEmpty() && new File(dir, "p1.photo.jpg").exists());
        check(dir.list((f, name) -> name.startsWith("pages.damaged.")).length == 1);

        damaged.clear();
        check(dir.list().length == 0);
    }

    private static Draft.Page page(Draft d, String id) throws IOException {
        Draft.Page p = new Draft.Page();
        p.id = id;
        write(d.photo(p));
        return p;
    }

    private static void write(File f) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(1);
        }
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError(new Throwable().getStackTrace()[1].toString());
    }
}
