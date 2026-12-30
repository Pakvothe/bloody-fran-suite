package ar.fran.bloody.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * The library, where each book was left and its bookmarks. Taking a book off only hides it: its place is kept for the
 * day it comes back. All access goes through one thread.
 */
final class Store extends SQLiteOpenHelper {
    static final int EPUB = 0, PDF = 1;

    static final class Book {
        String id, title = "", author = "", uri = "", file = "", name = "", href = "", snippet = "", collection = "";
        int kind, offset;
        /** {@code inside}: how far into the picture or page at {@code offset}, for the ones taller than the screen. */
        float progress, inside;
        /** {@code flow}: read downwards in one strip instead of by pages. */
        boolean night, shown, flow;
        long opened;
    }

    static final class Bookmark {
        long id;
        String href, label;
        int offset;
        float progress;
    }

    private static Store instance;
    private final ExecutorService thread = Executors.newSingleThreadExecutor();

    static synchronized Store of(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext());
        return instance;
    }

    private Store(Context c) {
        super(c, "library.db", null, 3);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE books(id TEXT PRIMARY KEY, kind INTEGER, title TEXT, author TEXT, uri TEXT, file TEXT, "
                + "name TEXT, href TEXT, offset INTEGER DEFAULT 0, snippet TEXT, progress REAL DEFAULT 0, "
                + "night INTEGER DEFAULT 0, shown INTEGER DEFAULT 1, opened INTEGER, collection TEXT DEFAULT '', "
                + "flow INTEGER DEFAULT 0, inside REAL DEFAULT 0)");
        db.execSQL("CREATE TABLE marks(id INTEGER PRIMARY KEY, book TEXT, href TEXT, offset INTEGER, label TEXT, progress REAL)");
        db.execSQL("CREATE INDEX marks_at ON marks(book, href, offset)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from < 2) db.execSQL("ALTER TABLE books ADD COLUMN collection TEXT DEFAULT ''");
        if (from < 3) {
            db.execSQL("ALTER TABLE books ADD COLUMN flow INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE books ADD COLUMN inside REAL DEFAULT 0");
        }
    }

    /** Runs on the database's thread, in the order asked. */
    void run(Runnable r) { thread.execute(r); }

    /** Waits for what was asked before: for the moment the app goes away. */
    void flush() {
        Future<?> done = thread.submit(() -> {});
        try {
            done.get(2, TimeUnit.SECONDS);
        } catch (Exception late) {
            // The write is still queued; nothing else to do here.
        }
    }

    private static final String COLUMNS = "id, kind, title, author, uri, file, name, href, offset, snippet, progress, night, shown, opened, collection, flow, inside";

    private static Book read(Cursor c) {
        Book b = new Book();
        b.id = c.getString(0);
        b.kind = c.getInt(1);
        b.title = text(c, 2);
        b.author = text(c, 3);
        b.uri = text(c, 4);
        b.file = text(c, 5);
        b.name = text(c, 6);
        b.href = text(c, 7);
        b.offset = c.getInt(8);
        b.snippet = text(c, 9);
        b.progress = c.getFloat(10);
        b.night = c.getInt(11) != 0;
        b.shown = c.getInt(12) != 0;
        b.opened = c.getLong(13);
        b.collection = text(c, 14);
        b.flow = c.getInt(15) != 0;
        b.inside = c.getFloat(16);
        return b;
    }

    private static String text(Cursor c, int i) { return c.isNull(i) ? "" : c.getString(i); }

    Book book(String id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLUMNS + " FROM books WHERE id=?", new String[] {id})) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /** Last read first. */
    List<Book> shelf() {
        List<Book> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLUMNS + " FROM books WHERE shown=1 ORDER BY opened DESC", null)) {
            while (c.moveToNext()) list.add(read(c));
        }
        return list;
    }

    /** Adds a book, or brings one back keeping where it was left. One added to a collection does not count as being read. */
    void add(Book b) {
        ContentValues v = new ContentValues();
        v.put("kind", b.kind);
        v.put("title", b.title);
        v.put("author", b.author);
        v.put("uri", b.uri);
        v.put("file", b.file);
        v.put("name", b.name);
        v.put("shown", 1);
        if (b.collection.isEmpty()) v.put("opened", System.currentTimeMillis());
        else v.put("collection", b.collection);
        SQLiteDatabase db = getWritableDatabase();
        if (db.update("books", v, "id=?", new String[] {b.id}) == 0) {
            v.put("id", b.id);
            if (!v.containsKey("opened")) v.put("opened", 0);
            db.insertOrThrow("books", null, v);
        }
        if (!b.collection.isEmpty()) follow(db, b.id, b.collection);
    }

    void savePlace(String id, String href, int offset, String snippet, float progress, float inside) {
        ContentValues v = new ContentValues();
        v.put("href", href);
        v.put("offset", offset);
        v.put("snippet", snippet);
        v.put("progress", progress);
        v.put("inside", inside);
        v.put("opened", System.currentTimeMillis());
        getWritableDatabase().update("books", v, "id=?", new String[] {id});
    }

    void setNight(String id, boolean night) {
        ContentValues v = new ContentValues();
        v.put("night", night ? 1 : 0);
        getWritableDatabase().update("books", v, "id=?", new String[] {id});
    }

    /** For a book, and with it for the rest of its collection: the chapters of a comic are all read the same way. */
    void setFlow(Book b, boolean flow) {
        ContentValues v = new ContentValues();
        v.put("flow", flow ? 1 : 0);
        getWritableDatabase().update("books", v, "id=? OR (collection<>'' AND collection=?)", new String[] {b.id, b.collection});
    }

    /** A book that comes to a collection read downwards is read downwards too. */
    private static void follow(SQLiteDatabase db, String id, String collection) {
        db.execSQL("UPDATE books SET flow=1 WHERE id=? AND EXISTS(SELECT 1 FROM books WHERE collection=? AND flow=1)",
                new Object[] {id, collection});
    }

    void hide(String id) {
        ContentValues v = new ContentValues();
        v.put("shown", 0);
        v.put("uri", "");
        v.put("file", "");
        getWritableDatabase().update("books", v, "id=?", new String[] {id});
    }

    /** Puts books in a collection, or in none when the name is empty. A collection is only what its books say. */
    void collect(Collection<String> ids, String collection) {
        ContentValues v = new ContentValues();
        v.put("collection", collection);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String id : ids) {
                db.update("books", v, "id=?", new String[] {id});
                if (!collection.isEmpty()) follow(db, id, collection);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** An empty new name undoes the collection; its books stay in the library. */
    void rename(String from, String to) {
        ContentValues v = new ContentValues();
        v.put("collection", to);
        getWritableDatabase().update("books", v, "collection=?", new String[] {from});
    }

    /** Only the bookmarks between two positions of a document: what a page shows. */
    long markBetween(String book, String href, int from, int to) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id FROM marks WHERE book=? AND href=? AND offset>=? AND offset<? LIMIT 1",
                new String[] {book, href, String.valueOf(from), String.valueOf(to)})) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    List<Bookmark> marks(String book) {
        List<Bookmark> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, href, offset, label, progress FROM marks WHERE book=? "
                + "ORDER BY progress, offset", new String[] {book})) {
            while (c.moveToNext()) {
                Bookmark m = new Bookmark();
                m.id = c.getLong(0);
                m.href = c.getString(1);
                m.offset = c.getInt(2);
                m.label = c.getString(3);
                m.progress = c.getFloat(4);
                list.add(m);
            }
        }
        return list;
    }

    void mark(String book, String href, int offset, String label, float progress) {
        ContentValues v = new ContentValues();
        v.put("book", book);
        v.put("href", href);
        v.put("offset", offset);
        v.put("label", label);
        v.put("progress", progress);
        getWritableDatabase().insert("marks", null, v);
    }

    void unmark(long id) { getWritableDatabase().delete("marks", "id=?", new String[] {String.valueOf(id)}); }
}
