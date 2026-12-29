package ar.fran.bloody.notes;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The notes database. Every read and write goes through one thread, so they happen in the order they were asked for;
 * the thread goes away when there is nothing to do.
 */
final class Store extends SQLiteOpenHelper {
    static final int NOTES = 0, ARCHIVE = 1, TRASH = 2;
    private static final long TRASH_DAYS = 30;
    private static final String NAME = "notes.db";

    private static Store instance;
    /** Goes up with every write; only the database thread changes it. */
    private volatile int version;
    private final ExecutorService thread;
    final Context context;

    static synchronized Store get(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext());
        return instance;
    }

    private Store(Context c) {
        // A damaged file is set aside, never deleted as Android does by default: it may be the only copy.
        super(c, NAME, null, 1, db -> {
            String path = db.getPath();
            try { db.close(); } catch (RuntimeException ignored) { /* already unusable */ }
            String aside = path + ".damaged-" + System.currentTimeMillis();
            new File(path).renameTo(new File(aside));
            new File(path + "-journal").renameTo(new File(aside + "-journal"));
        });
        context = c;
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        pool.allowCoreThreadTimeOut(true);
        thread = pool;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, kind INTEGER NOT NULL DEFAULT 0,"
                + " title TEXT NOT NULL DEFAULT '', preview TEXT NOT NULL DEFAULT '',"
                + " color INTEGER NOT NULL DEFAULT 0, pinned INTEGER NOT NULL DEFAULT 0,"
                + " archived INTEGER NOT NULL DEFAULT 0, trashed INTEGER NOT NULL DEFAULT 0,"
                + " created INTEGER NOT NULL, updated INTEGER NOT NULL, remind TEXT NOT NULL DEFAULT '',"
                + " repeat INTEGER NOT NULL DEFAULT 0, next_at INTEGER NOT NULL DEFAULT 0,"
                // Last on purpose: SQLite reads a row in order, and a long text would be in the way of what follows it.
                + " body TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE INDEX notes_list ON notes(trashed, archived, pinned, updated, color)");
        db.execSQL("CREATE INDEX notes_blank ON notes(id) WHERE title = '' AND preview = ''");
        db.execSQL("CREATE INDEX notes_next ON notes(next_at) WHERE next_at > 0");
    }

    /** Version 1. Later versions only add to the schema here, one step per version; rows are never dropped. */
    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {}

    int version() { return version; }

    @Override public SQLiteDatabase getWritableDatabase() {
        version++;
        return super.getWritableDatabase();
    }

    void async(Runnable r) { thread.execute(r); }

    /** Waits for the answer: for single rows, and for saving before the screen goes away. */
    <T> T sync(Callable<T> work) {
        try {
            return thread.submit(work).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    // Everything below runs on the database thread.

    private static final String COLUMNS = "id, kind, body, color, pinned, archived, trashed, created, updated, remind,"
            + " repeat, next_at";

    private static Note read(Cursor c) {
        Note n = new Note();
        n.id = c.getLong(0);
        n.kind = c.getInt(1);
        n.body = c.getString(2);
        n.color = c.getInt(3);
        n.pinned = c.getInt(4) != 0;
        n.archived = c.getInt(5) != 0;
        n.trashed = c.getLong(6);
        n.created = c.getLong(7);
        n.updated = c.getLong(8);
        n.remind = c.getString(9);
        n.repeat = c.getInt(10);
        n.nextAt = c.getLong(11);
        return n;
    }

    Note note(long id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLUMNS + " FROM notes WHERE id = " + id, null)) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    List<Note> all() {
        List<Note> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLUMNS + " FROM notes ORDER BY id", null)) {
            while (c.moveToNext()) out.add(read(c));
        }
        return out;
    }

    private static void putContent(ContentValues v, String body, int kind) {
        v.put("body", body);
        v.put("kind", kind);
        String s = Core.summary(body);
        // The text is saved even if it cannot be summarized.
        if (s == null) s = body.substring(0, Math.min(body.length(), 80)).replace('\n', ' ') + "\n";
        int cut = s.indexOf('\n');
        v.put("title", cut < 0 ? s : s.substring(0, cut));
        v.put("preview", cut < 0 ? "" : s.substring(cut + 1));
    }

    private static ContentValues values(Note n) {
        ContentValues v = new ContentValues();
        putContent(v, n.body, n.kind);
        v.put("color", n.color);
        v.put("pinned", n.pinned ? 1 : 0);
        v.put("archived", n.archived ? 1 : 0);
        v.put("trashed", n.trashed);
        v.put("created", n.created);
        v.put("updated", n.updated);
        v.put("remind", n.remind);
        v.put("repeat", n.repeat);
        v.put("next_at", n.nextAt);
        return v;
    }

    long insert(Note n) {
        n.id = 0;
        n.id = getWritableDatabase().insertOrThrow("notes", null, values(n));
        return n.id;
    }

    /** Writes the text of a note. A note that is new, or was deleted from under the editor, gets a new row. */
    long saveContent(Note n) {
        if (n.id != 0) {
            ContentValues v = new ContentValues();
            putContent(v, n.body, n.kind);
            v.put("updated", n.updated);
            if (getWritableDatabase().update("notes", v, "id = " + n.id, null) == 1) return n.id;
        }
        n.nextAt = 0;
        n.remind = "";
        return insert(n);
    }

    private void set(long id, String column, long value) {
        ContentValues v = new ContentValues();
        v.put(column, value);
        getWritableDatabase().update("notes", v, "id = " + id, null);
    }

    void pin(long id, boolean on) { set(id, "pinned", on ? 1 : 0); }

    void color(long id, int color) { set(id, "color", color); }

    void archive(long id, boolean on) { set(id, "archived", on ? 1 : 0); }

    void trash(long id) {
        set(id, "trashed", System.currentTimeMillis());
        set(id, "next_at", 0);
        Reminders.cancel(context, id);
    }

    void restore(long id) {
        set(id, "trashed", 0);
        Note n = note(id);
        if (n != null && !n.remind.isEmpty()) remind(id, n.remind, n.repeat);
    }

    void delete(long id) {
        Reminders.cancel(context, id);
        getWritableDatabase().delete("notes", "id = " + id, null);
    }

    void emptyTrash() {
        getWritableDatabase().delete("notes", "trashed > 0", null);
    }

    /** Run when the app is opened fresh: old trash goes, and so do notes left empty by a killed editor. */
    void purge() {
        long limit = System.currentTimeMillis() - TRASH_DAYS * 86_400_000L;
        getWritableDatabase().delete("notes", "trashed > 0 AND trashed < " + limit, null);
        // The summary only points at them: what decides is the whole text.
        List<Long> blank = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, body, kind FROM notes WHERE title = '' AND preview = ''", null)) {
            while (c.moveToNext()) if (Note.blank(c.getString(1), c.getInt(2))) blank.add(c.getLong(0));
        }
        for (long id : blank) getWritableDatabase().delete("notes", "id = " + id, null);
    }

    /** Sets or, with an empty {@code when}, removes the reminder. False if that time is already past. */
    boolean remind(long id, String when, int repeat) {
        long at = when.isEmpty() ? 0 : Reminders.next(when, repeat, System.currentTimeMillis());
        ContentValues v = new ContentValues();
        v.put("remind", at == 0 ? "" : when);
        v.put("repeat", at == 0 ? 0 : repeat);
        v.put("next_at", at);
        getWritableDatabase().update("notes", v, "id = " + id, null);
        if (at == 0) Reminders.unset(context, id);
        else Reminders.set(context, id, at);
        return when.isEmpty() || at != 0;
    }

    /** An alarm arrived, or was due while the phone was off: tell, and arm the next one. */
    void fire(long id) {
        Note n = note(id);
        long now = System.currentTimeMillis();
        if (n == null || n.trashed != 0 || n.nextAt == 0 || n.nextAt > now) return;
        Reminders.notify(context, n);
        remind(id, n.repeat == 0 ? "" : n.remind, n.repeat);
    }

    /** After a restart, an update or a clock change every alarm has to be set again. */
    void reschedule() {
        List<Note> due = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, remind, repeat, next_at FROM notes WHERE next_at > 0", null)) {
            while (c.moveToNext()) {
                Note n = new Note();
                n.id = c.getLong(0);
                n.remind = c.getString(1);
                n.repeat = c.getInt(2);
                n.nextAt = c.getLong(3);
                due.add(n);
            }
        }
        long now = System.currentTimeMillis();
        for (Note n : due) {
            if (n.nextAt <= now) {
                fire(n.id);
            } else if (n.repeat == 0 && Reminders.next(n.remind, 0, now) == 0) {
                // The clock moved past it.
                set(n.id, "next_at", now);
                fire(n.id);
            } else {
                remind(n.id, n.remind, n.repeat);
            }
        }
    }

    // List

    static final class Row {
        long id, updated, nextAt;
        int color;
        boolean pinned;
        String title, preview;
        /** The date line of its card, worked out the first time it is shown. */
        String when;
        /** For search results: the matched pieces of {@link #preview}, as pairs of positions. */
        int[] marks;
    }

    /** The colors in use, as a bit set. */
    int colors(int box) {
        int set = 0;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT color FROM notes WHERE " + where(box, 0), null)) {
            while (c.moveToNext()) set |= 1 << c.getInt(0);
        }
        return set;
    }

    private static String where(int box, int color) {
        String w = box == TRASH ? "trashed > 0" : "trashed = 0 AND archived = " + (box == ARCHIVE ? 1 : 0);
        return color == 0 ? w : w + " AND color = " + color;
    }

    /** Titles and previews only; bodies are read, one at a time, only to search them. */
    List<Row> list(int box, int color, String query, List<Row> within, int limit,
                   java.util.function.BooleanSupplier stale) {
        String order = box == TRASH ? "trashed DESC" : "pinned DESC, updated DESC";
        boolean search = !query.isEmpty();
        List<Row> out = new ArrayList<>();
        String where = where(box, color);
        if (within != null) {
            StringBuilder ids = new StringBuilder(where).append(" AND id IN (");
            for (Row r : within) ids.append(r.id).append(',');
            where = ids.append("0)").toString();
        }
        String sql = "SELECT id, title, preview, color, pinned, updated, next_at" + (search ? ", kind, body" : "")
                + " FROM notes WHERE " + where + " ORDER BY " + order + (limit > 0 ? " LIMIT " + limit : "");
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext() && !stale.getAsBoolean()) {
                Row r = new Row();
                r.id = c.getLong(0);
                r.title = c.getString(1);
                r.preview = c.getString(2);
                r.color = c.getInt(3);
                r.pinned = c.getInt(4) != 0;
                r.updated = c.getLong(5);
                r.nextAt = c.getLong(6);
                if (search) {
                    String found = Core.run(Core.SEARCH, c.getInt(7) + "\n" + query + "\n" + c.getString(8));
                    if (found == null) continue;
                    int cut = found.indexOf('\n');
                    String[] at = found.substring(0, cut).split(" ");
                    r.marks = new int[at.length / 2 * 2];
                    for (int i = 0; i < r.marks.length; i++) r.marks[i] = Integer.parseInt(at[i]);
                    r.preview = found.substring(cut + 1);
                }
                out.add(r);
            }
        }
        return out;
    }
}
