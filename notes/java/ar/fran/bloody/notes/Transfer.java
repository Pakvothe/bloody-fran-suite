package ar.fran.bloody.notes;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.widget.Toast;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Every note to a ZIP of Markdown files and back, through the places the system file picker offers. */
final class Transfer {
    private static final int MAX_FILES = 20_000;
    private static final long MAX_TOTAL_CHARS = 20_000_000;

    private Transfer() {}

    static void export(Activity a, Uri to) {
        Context c = a.getApplicationContext();
        Store store = Store.get(c);
        new Thread(() -> {
            File ready = new File(c.getCacheDir(), "export.zip");
            try {
                List<Note> notes = store.sync(store::all);
                // Built whole first, so a failure halfway does not leave half an archive at the destination.
                try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(ready))) {
                    write(zip, notes);
                }
                try (OutputStream out = c.getContentResolver().openOutputStream(to, "wt")) {
                    Files.copy(ready.toPath(), out);
                }
                say(a, c.getResources().getQuantityString(R.plurals.exported, notes.size(), notes.size()));
            } catch (IOException | RuntimeException e) {
                android.util.Log.e("notes", "export failed", e);
                say(a, c.getString(R.string.export_failed));
            } finally {
                ready.delete();
            }
        }).start();
    }

    private static void write(ZipOutputStream zip, List<Note> notes) throws IOException {
        Set<String> used = new HashSet<>();
        for (Note n : notes) {
            String summary = Core.run(Core.SUMMARY, n.body);
            String name = Core.run(Core.FILE_NAME, summary == null ? "" : summary.split("\n", 2)[0]);
            if (name == null) name = "note";
            String folder = n.trashed != 0 ? "Trash/" : n.archived ? "Archive/" : "";
            String path = folder + name + ".md";
            for (int i = 2; !used.add(path.toLowerCase(Locale.ROOT)); i++) path = folder + name + " (" + i + ").md";
            String meta = n.created + "\t" + n.updated + "\t" + (n.pinned ? 1 : 0) + "\t" + (n.archived ? 1 : 0) + "\t"
                    + n.trashed + "\t" + n.color + "\t" + n.repeat + "\t" + n.remind + "\t" + n.kind;
            String file = Core.run(Core.EXPORT, meta + "\n" + n.body);
            // Never leave a note out: without the header it is still the text.
            if (file == null) file = n.body;
            ZipEntry entry = new ZipEntry(path);
            entry.setTime(n.updated);
            zip.putNextEntry(entry);
            zip.write(file.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    static void load(Activity a, Uri from, Runnable after) {
        Context c = a.getApplicationContext();
        Store store = Store.get(c);
        new Thread(() -> {
            try {
                List<Note> notes = new ArrayList<>();
                int skipped = read(c, from, notes);
                int added = store.sync(() -> insert(store, notes));
                String done = c.getResources().getQuantityString(R.plurals.imported, added, added);
                if (skipped > 0) done += "\n" + c.getResources().getQuantityString(R.plurals.skipped, skipped, skipped);
                say(a, done);
                a.runOnUiThread(after);
            } catch (IOException | RuntimeException e) {
                android.util.Log.e("notes", "import failed", e);
                say(a, c.getString(R.string.import_failed));
            }
        }).start();
    }

    /** Fills {@code into} from a ZIP or from a single text file; returns how many files were too big or unreadable. */
    private static int read(Context c, Uri from, List<Note> into) throws IOException {
        int skipped = 0;
        long total = 0;
        try (InputStream raw = c.getContentResolver().openInputStream(from)) {
            BufferedInputStream in = new BufferedInputStream(raw);
            in.mark(2);
            boolean zipped = in.read() == 'P' && in.read() == 'K';
            in.reset();
            ZipInputStream zip = zipped ? new ZipInputStream(in) : null;
            while (true) {
                long time = 0;
                if (zipped) {
                    ZipEntry entry = zip.getNextEntry();
                    if (entry == null) break;
                    String name = entry.getName().toLowerCase(Locale.ROOT);
                    if (entry.isDirectory() || !(name.endsWith(".md") || name.endsWith(".txt") || name.endsWith(".markdown"))) continue;
                    time = Math.max(0, entry.getTime());
                }
                byte[] bytes = bounded(zipped ? zip : in, Note.MAX_CHARS * 3);
                if (bytes == null || into.size() >= MAX_FILES) {
                    skipped++;
                } else {
                    Note n = parse(new String(bytes, StandardCharsets.UTF_8), time);
                    if (n == null || n.body.length() > Note.MAX_CHARS || total + n.body.length() > MAX_TOTAL_CHARS) {
                        skipped++;
                    } else if (!Note.blank(n.body, n.kind)) {
                        total += n.body.length();
                        into.add(n);
                    }
                }
                if (!zipped) break;
            }
        }
        return skipped;
    }

    private static byte[] bounded(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (int n = in.read(block); n >= 0; n = in.read(block)) {
            if (out.size() + n > max) return null;
            out.write(block, 0, n);
        }
        return out.toByteArray();
    }

    private static Note parse(String file, long time) {
        // Binary files are not notes.
        if (file.indexOf('\0') >= 0) return null;
        String s = Core.run(Core.IMPORT, file);
        if (s == null) return null;
        int cut = s.indexOf('\n');
        String[] m = s.substring(0, cut).split("\t", -1);
        if (m.length != 9) return null;
        try {
            Note n = new Note();
            n.created = Long.parseLong(m[0]);
            n.updated = Long.parseLong(m[1]);
            n.pinned = !m[2].equals("0");
            n.archived = !m[3].equals("0");
            n.trashed = Long.parseLong(m[4]);
            n.color = (int) Math.max(0, Math.min(Long.parseLong(m[5]), Views.COLORS.length - 1));
            n.repeat = (int) Math.max(0, Math.min(Long.parseLong(m[6]), 2));
            n.remind = Reminders.parse(m[7]) != null ? m[7] : "";
            n.kind = m[8].equals("1") ? Note.LIST : Note.TEXT;
            n.body = s.substring(cut + 1);
            // The date inside the ZIP is stable, so importing twice finds the same note.
            if (n.created <= 0) n.created = time;
            if (n.updated <= 0) n.updated = n.created;
            return n;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** All or nothing, leaving out the notes that are already here. Runs on the database thread. */
    private static int insert(Store store, List<Note> notes) {
        SQLiteDatabase db = store.getWritableDatabase();
        List<Note> added = new ArrayList<>();
        long now = System.currentTimeMillis();
        db.beginTransaction();
        try {
            for (Note n : notes) {
                boolean dated = n.created > 0;
                String[] args = dated ? new String[]{n.body, String.valueOf(n.created)} : new String[]{n.body};
                try (Cursor c = db.rawQuery("SELECT 1 FROM notes WHERE body = ?" + (dated ? " AND created = ?" : "")
                        + " LIMIT 1", args)) {
                    if (c.moveToFirst()) continue;
                }
                if (!dated) n.created = n.updated = now;
                store.insert(n);
                added.add(n);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        for (Note n : added) {
            if (n.trashed == 0 && !n.remind.isEmpty()) store.remind(n.id, n.remind, n.repeat);
        }
        return added.size();
    }

    private static void say(Activity a, String message) {
        a.runOnUiThread(() -> Toast.makeText(a.getApplicationContext(), message, Toast.LENGTH_LONG).show());
    }
}
