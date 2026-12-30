package ar.fran.bloody.reader;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** The books, the last one read first and ready to go on; those of a collection share a shelf, in order. */
public final class LibraryActivity extends BloodyActivity {
    private static final int PICK = 1;
    /** Imports go one at a time and outlive a turn of the phone. */
    private static final ExecutorService IMPORTS = Executors.newSingleThreadExecutor();
    private static int importing;
    private static LibraryActivity front;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pictures = Executors.newSingleThreadExecutor();
    /** Counted in covers, and always more than the screen shows: otherwise they push each other out and load for ever. */
    private final LruCache<String, Bitmap> covers = new LruCache<>(24);
    private final Set<String> loading = new HashSet<>();

    private Store store;
    private FrameLayout top, body;
    private TextView add;
    private ListView list;
    private TextView busy;
    private List<Store.Book> books = new ArrayList<>();
    /** The books of each collection in the order of their titles; the collection read last goes first. */
    private Map<String, List<Store.Book>> collections = new LinkedHashMap<>();
    private List<Row> rows = new ArrayList<>();
    /** The collection on the screen; null is the whole library. */
    private String collection;
    /** Picking books for {@link #collection}, which may not exist yet. */
    private boolean choosing;
    private final Set<String> chosen = new LinkedHashSet<>();
    /** Where the files being picked go; empty for no collection. */
    private String target = "";
    private int libraryAt, libraryOffset;
    private String shownAs;
    private int columns = 2;
    private final Adapter adapter = new Adapter();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Store.of(this);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        top = new FrameLayout(this);
        screen.addView(top);
        busy = Ui.detail(this, getString(R.string.opening));
        busy.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
        busy.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        screen.addView(busy);
        body = new FrameLayout(this);
        screen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        add = Ui.primary(this, "", v -> addChosen());
        LinearLayout.LayoutParams foot = new LinearLayout.LayoutParams(-1, -2);
        foot.setMargins(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 16));
        screen.addView(add, foot);
        list = new ListView(this) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w), most = Ui.dp(getContext(), 960);
                int inner = Math.min(width, most);
                int fit = Math.max(2, Math.min(7, (inner - Ui.dp(getContext(), 20)) / Ui.dp(getContext(), 112)));
                covers.resize((fit + 1) * (MeasureSpec.getSize(h) / Ui.dp(getContext(), 160) + 2));
                if (fit != columns) {
                    columns = fit;
                    arrange();
                    adapter.notifyDataSetChanged();
                }
                super.onMeasure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY), h);
            }
        };
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), Ui.dp(this, 16));
        list.setAdapter(adapter);
        setScreen(screen);
        if (state != null) {
            collection = state.getString("collection");
            choosing = state.getBoolean("choosing");
            target = state.getString("target", "");
            chosen.addAll(state.getStringArrayList("chosen"));
        }
        bar();

        Prefs prefs = new Prefs(this);
        if (prefs.rendering() != null) {
            // Drawing a page stopped the app: stay here instead of doing it again.
            prefs.rendered();
            prefs.reading(null);
            Toast.makeText(this, R.string.error_crashed, Toast.LENGTH_LONG).show();
        } else if (prefs.reading() != null && Intent.ACTION_MAIN.equals(getIntent().getAction())) {
            String id = prefs.reading();
            store.run(() -> {
                Store.Book b = store.book(id);
                if (b != null && b.shown) main.post(() -> read(b));
                else prefs.reading(null);
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("collection", collection);
        state.putBoolean("choosing", choosing);
        state.putString("target", target);
        state.putStringArrayList("chosen", new ArrayList<>(chosen));
    }

    @Override protected void onStart() {
        super.onStart();
        front = this;
    }

    @Override protected void onStop() {
        super.onStop();
        if (front == this) front = null;
    }

    @Override protected void onResume() {
        super.onResume();
        busy.setVisibility(importing > 0 ? View.VISIBLE : View.GONE);
        reload();
    }

    private void reload() {
        store.run(() -> {
            List<Store.Book> shelf = store.shelf();
            StringBuilder mark = new StringBuilder();
            for (Store.Book b : shelf) mark.append(b.id).append(b.progress).append('/').append(b.opened).append(b.collection).append(';');
            Map<String, List<Store.Book>> groups = group(shelf);
            main.post(() -> {
                if (isDestroyed() || mark.toString().equals(shownAs)) return;
                shownAs = mark.toString();
                books = shelf;
                collections = groups;
                // Its last book left it, or it was undone.
                if (collection != null && !choosing && !groups.containsKey(collection)) collection = null;
                show();
            });
        });
    }

    private static Map<String, List<Store.Book>> group(List<Store.Book> shelf) {
        Map<String, List<Store.Book>> groups = new LinkedHashMap<>();
        for (Store.Book b : shelf) if (!b.collection.isEmpty()) groups.computeIfAbsent(b.collection, k -> new ArrayList<>()).add(b);
        for (Map.Entry<String, List<Store.Book>> e : groups.entrySet()) e.setValue(ordered(e.getValue()));
        return groups;
    }

    /** By title and then by file name, which is often the only one with the number of the volume. */
    private static List<Store.Book> ordered(List<Store.Book> some) {
        if (some.size() < 2) return some;
        StringBuilder names = new StringBuilder();
        for (Store.Book b : some) names.append((b.title + '\u0001' + b.name).replace('\n', ' ')).append('\n');
        try {
            List<Store.Book> sorted = new ArrayList<>(some.size());
            for (String line : Core.text(Core.ORDER, names.toString().getBytes(StandardCharsets.UTF_8)).split("\n")) {
                sorted.add(some.get(Integer.parseInt(line)));
            }
            return sorted;
        } catch (IOException tooMuch) {
            return some;
        }
    }

    private List<Store.Book> loose() {
        List<Store.Book> loose = new ArrayList<>();
        for (Store.Book b : books) if (b.collection.isEmpty()) loose.add(b);
        return loose;
    }

    private void bar() {
        top.removeAllViews();
        View open = Ui.iconButton(this, R.drawable.b_add, getString(R.string.open_book), true, v -> pick(choosing ? collection : ""));
        if (collection == null) {
            top.addView(Ui.bar(this, getString(R.string.app_name), null, open,
                    Ui.iconButton(this, R.drawable.ic_shelf, getString(R.string.collection_new), false, v -> create(null)),
                    Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false, v -> Ui.about(this))));
        } else if (choosing) {
            top.addView(Ui.bar(this, collection, v -> onBack(), open));
        } else {
            top.addView(Ui.bar(this, collection, v -> onBack(),
                    Ui.iconButton(this, R.drawable.b_add, getString(R.string.add_books), true, v -> choose(collection)),
                    Ui.iconButton(this, R.drawable.b_edit, getString(R.string.collection_edit), false, v -> edit())));
        }
        add.setVisibility(choosing && !chosen.isEmpty() ? View.VISIBLE : View.GONE);
        add.setText(getString(R.string.add) + " (" + chosen.size() + ")");
        catchBack(collection != null);
    }

    /** Draws what is known now, without asking the database. */
    private void show() {
        bar();
        arrange();
        body.removeAllViews();
        if (books.isEmpty()) {
            body.addView(Ui.empty(this, R.drawable.ic_book, getString(R.string.no_books),
                    Ui.primary(this, getString(R.string.open_book), v -> pick(choosing ? collection : ""))));
        } else {
            body.addView(list, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
            adapter.notifyDataSetChanged();
        }
    }

    private void arrange() {
        rows = new ArrayList<>();
        if (books.isEmpty()) return;
        if (choosing) {
            rows.add(new Row(Row.LABEL, getString(R.string.collection_choose), Collections.emptyList()));
            shelve(ordered(loose()));
            return;
        }
        if (collection != null) {
            shelve(collections.getOrDefault(collection, Collections.emptyList()));
            return;
        }
        Store.Book last = books.get(0).opened > 0 ? books.get(0) : null;
        // The collection being read and its book are one card: apart, the same cover would be there twice.
        String current = last == null ? "" : last.collection;
        if (!current.isEmpty()) rows.add(new Row(Row.CURRENT, current, collections.get(current)));
        else if (last != null) rows.add(new Row(Row.HEAD, null, Collections.singletonList(last)));
        for (Map.Entry<String, List<Store.Book>> e : collections.entrySet()) {
            if (e.getKey().equals(current)) continue;
            rows.add(new Row(Row.COLLECTION, e.getKey(), e.getValue()));
        }
        List<Store.Book> loose = loose();
        loose.remove(last);
        if (!collections.isEmpty() && !loose.isEmpty()) rows.add(new Row(Row.LABEL, getString(R.string.other_books), loose));
        shelve(loose);
    }

    private void shelve(List<Store.Book> some) {
        for (int i = 0; i < some.size(); i += columns) {
            rows.add(new Row(Row.SHELF, null, some.subList(i, Math.min(some.size(), i + columns))));
        }
    }

    /** Closer together than loose books: they are one thing. */
    private int standing() { return columns + 1; }

    /** As many of a collection as fit on its shelf: from the one being read, or from the first. */
    private List<Store.Book> inSight(List<Store.Book> all) {
        int at = 0;
        long latest = 0;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).progress > 0 && all.get(i).opened > latest) {
                latest = all.get(i).opened;
                at = i;
            }
        }
        return shelfFrom(all, at);
    }

    /** The volumes after the one being read; near the end, also some of the ones before. */
    private List<Store.Book> following(List<Store.Book> all, Store.Book now) {
        List<Store.Book> others = new ArrayList<>(all);
        int at = Math.max(0, others.indexOf(now));
        others.remove(now);
        return shelfFrom(others, at);
    }

    private List<Store.Book> shelfFrom(List<Store.Book> all, int at) {
        at = Math.max(0, Math.min(at, all.size() - standing()));
        return all.subList(at, Math.min(all.size(), at + standing()));
    }

    private void enter(String name) {
        libraryAt = list.getFirstVisiblePosition();
        libraryOffset = list.getChildCount() > 0 ? list.getChildAt(0).getTop() - list.getPaddingTop() : 0;
        collection = name;
        show();
        list.setSelection(0);
    }

    @Override protected void onBack() {
        boolean was = choosing;
        choosing = false;
        chosen.clear();
        if (!was || !collections.containsKey(collection)) collection = null;
        show();
        if (collection == null) list.setSelectionFromTop(libraryAt, libraryOffset);
        else list.setSelection(0);
    }

    /** The books that are in no collection yet, to pick from; straight to the files when there are none. */
    private void choose(String name) {
        if (loose().isEmpty()) {
            pick(name);
            return;
        }
        chosen.clear();
        choosing = true;
        if (collection == null) enter(name);
        else {
            show();
            list.setSelection(0);
        }
    }

    private void addChosen() {
        List<String> ids = new ArrayList<>(chosen);
        choosing = false;
        chosen.clear();
        collect(ids, collection);
    }

    private void collect(List<String> ids, String name) {
        store.run(() -> store.collect(ids, name));
        reload();
    }

    private void toggle(Store.Book b) {
        if (!chosen.remove(b.id)) chosen.add(b.id);
        bar();
        adapter.notifyDataSetChanged();
    }

    /** The collection already called like that, whatever its capitals. */
    private String existing(String name) {
        for (String c : collections.keySet()) if (c.equalsIgnoreCase(name)) return c;
        return null;
    }

    private void name(int title, String now, int action, Consumer<String> done) {
        EditText field = Ui.field(new EditText(this));
        field.setHint(R.string.collection_name);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(60)});
        field.setText(now);
        field.setSelection(field.length());
        new Sheet(this, getString(title)).view(field).primary(getString(action), () -> {
            String name = field.getText().toString().trim();
            if (!name.isEmpty()) done.accept(name);
        }).keyboard().show();
        field.requestFocus();
    }

    /** With a book, the collection starts with it; without one, its books are picked next. */
    private void create(Store.Book first) {
        name(R.string.collection_new, "", first == null ? R.string.collection_choose : R.string.add, name -> {
            String same = existing(name);
            String real = same == null ? name : same;
            if (first == null) choose(real);
            else collect(Collections.singletonList(first.id), real);
        });
    }

    private void edit() {
        String old = collection;
        new Sheet(this, old)
                .row(R.drawable.b_edit, getString(R.string.rename), null, () -> name(R.string.rename, old, R.string.save, name -> {
                    if (name.equals(old)) return;
                    String same = existing(name);
                    // Two collections would become one, with no way back.
                    if (same != null && !same.equals(old)) {
                        Toast.makeText(this, R.string.collection_taken, Toast.LENGTH_LONG).show();
                        return;
                    }
                    collection = name;
                    store.run(() -> store.rename(old, name));
                    reload();
                }))
                .danger(R.drawable.b_delete, getString(R.string.collection_undo), () -> new Sheet(this, getString(R.string.collection_undo_question))
                        .text(getString(R.string.collection_undo_detail))
                        .primary(getString(R.string.collection_undo), () -> {
                            store.run(() -> store.rename(old, ""));
                            reload();
                        }).show())
                .show();
    }

    private void collections(Store.Book b) {
        Sheet sheet = new Sheet(this, getString(b.collection.isEmpty() ? R.string.collection_add : R.string.collection_move));
        for (String name : collections.keySet()) {
            sheet.option(name, name.equals(b.collection), () -> collect(Collections.singletonList(b.id), name));
        }
        sheet.row(R.drawable.b_add, getString(R.string.collection_new), null, () -> create(b)).show();
    }

    private void pick(String into) {
        target = into;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/epub+zip", "application/pdf", "application/octet-stream"});
        try {
            startActivityForResult(i, PICK);
        } catch (ActivityNotFoundException none) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        String into = target;
        if (!into.isEmpty()) {
            choosing = false;
            chosen.clear();
            bar();
        }
        // Several at once, or for a collection: they go to the shelf and none is opened.
        boolean open = uris.size() == 1 && into.isEmpty();
        importing++;
        busy.setVisibility(View.VISIBLE);
        Context app = getApplicationContext();
        Handler ui = main;
        IMPORTS.execute(() -> {
            String id = null;
            int error = 0, failed = 0;
            for (Uri uri : uris) {
                try {
                    id = Importer.take(app, uri, true, into);
                } catch (Throwable t) {
                    error = Problem.of(t);
                    failed++;
                }
            }
            Store.Book b = !open || id == null ? null : Store.of(app).book(id);
            int why = error, lost = failed;
            ui.post(() -> {
                importing--;
                LibraryActivity now = front;
                if (now == null) return;
                now.busy.setVisibility(importing > 0 ? View.VISIBLE : View.GONE);
                if (b != null) now.read(b);
                else if (lost > 0) new Sheet(now, uris.size() == 1 ? now.getString(R.string.cannot_open)
                        : now.getResources().getQuantityString(R.plurals.not_opened, lost, lost)).text(now.getString(why)).show();
                if (!into.isEmpty() && now.collection == null && lost < uris.size()) now.collection = into;
                now.shownAs = null;
                now.reload();
            });
        });
    }

    static Intent reader(Context c, Store.Book b) {
        return new Intent(c, b.kind == Store.PDF ? PdfActivity.class : BookActivity.class).putExtra("id", b.id);
    }

    private void read(Store.Book b) {
        if (!isDestroyed()) startActivity(reader(this, b));
    }

    private void menu(Store.Book b) {
        boolean in = !b.collection.isEmpty();
        Sheet sheet = new Sheet(this, b.title)
                .row(R.drawable.ic_book, getString(R.string.open), null, () -> read(b))
                .row(R.drawable.ic_shelf, getString(in ? R.string.collection_move : R.string.collection_add), b.collection, () -> collections(b));
        if (in) sheet.row(R.drawable.b_close, getString(R.string.collection_out), null, () -> collect(Collections.singletonList(b.id), ""));
        sheet.danger(R.drawable.b_delete, getString(R.string.remove), () -> new Sheet(this, getString(R.string.remove_question))
                        .text(getString(b.file.isEmpty() ? R.string.remove_linked : R.string.remove_copied))
                        .primary(getString(R.string.remove), () -> store.run(() -> {
                            Importer.remove(getApplicationContext(), b);
                            main.post(() -> {
                                shownAs = null;
                                reload();
                            });
                        })).show())
                .show();
    }

    private Bitmap cover(Store.Book b) {
        Bitmap ready = covers.get(b.id);
        if (ready != null || !loading.add(b.id)) return ready;
        String path = Importer.cover(this, b.id).getPath();
        pictures.execute(() -> {
            BitmapFactory.Options half = new BitmapFactory.Options();
            half.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap image = BitmapFactory.decodeFile(path, half);
            main.post(() -> {
                // A book with no cover stays in the set and is not looked for again.
                if (image == null || isDestroyed()) return;
                loading.remove(b.id);
                covers.put(b.id, image);
                adapter.notifyDataSetChanged();
            });
        });
        return null;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        covers.evictAll();
        loading.clear();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        pictures.shutdownNow();
    }

    /** A cover, or the title on a card when the book has none, with how far one got along its foot. */
    private final class Cover extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final TextPaint words = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Path round = new Path();
        private final RectF box = new RectF(), source = new RectF();
        private Store.Book book;
        private final int radius;
        private boolean bar = true, picked;
        private StaticLayout title;

        Cover(Context c) { this(c, 10); }

        Cover(Context c, int radius) {
            super(c);
            this.radius = radius;
            words.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD));
            words.setTextSize(Ui.dp(c, 15));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void show(Store.Book b, boolean withBar) {
            book = b;
            bar = withBar;
            picked = choosing && chosen.contains(b.id);
            title = null;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (book == null) return;
            int w = getWidth(), h = getHeight();
            float r = Ui.dp(getContext(), radius);
            box.set(0, 0, w, h);
            round.rewind();
            round.addRoundRect(box, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(round);
            Bitmap image = cover(book);
            if (image != null) {
                // Fills the card, trimming what sticks out.
                float k = Math.max(w / (float) image.getWidth(), h / (float) image.getHeight());
                float iw = image.getWidth() * k, ih = image.getHeight() * k;
                source.set((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2);
                // Opaque: the colour used last is the see-through one of the edge.
                paint.setColor(0xFF000000);
                canvas.drawBitmap(image, null, source, paint);
            } else {
                paint.setColor(getColor(R.color.surface_high));
                canvas.drawRect(box, paint);
                // A spine, so it reads as a book.
                paint.setColor(getColor(R.color.tint));
                canvas.drawRect(0, 0, Ui.dp(getContext(), 6), h, paint);
                words.setColor(getColor(R.color.text));
                int room = w - Ui.dp(getContext(), 24);
                if (title == null && room > 0) {
                    title = StaticLayout.Builder.obtain(book.title, 0, book.title.length(), words, room)
                            .setMaxLines(Math.max(1, (h - Ui.dp(getContext(), 24)) / (int) (words.getFontSpacing() + 1)))
                            .setEllipsize(TextUtils.TruncateAt.END).setAlignment(Layout.Alignment.ALIGN_CENTER).build();
                }
                if (title != null) {
                    canvas.translate(Ui.dp(getContext(), 14), (h - title.getHeight()) / 2f);
                    title.draw(canvas);
                    canvas.translate(-Ui.dp(getContext(), 14), -(h - title.getHeight()) / 2f);
                }
            }
            if (bar && book.progress > 0) {
                float thick = Ui.dp(getContext(), 4);
                paint.setColor(0x99000000);
                canvas.drawRect(0, h - thick, w, h, paint);
                paint.setColor(getColor(R.color.action));
                canvas.drawRect(0, h - thick, w * book.progress, h, paint);
            }
            canvas.restore();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(getContext(), 1));
            paint.setColor(getColor(R.color.card_line));
            canvas.drawRoundRect(box, r, r, paint);
            if (picked) {
                float edge = Ui.dp(getContext(), 3);
                paint.setStrokeWidth(edge);
                paint.setColor(getColor(R.color.action));
                box.inset(edge / 2, edge / 2);
                canvas.drawRoundRect(box, r, r, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            if (picked) {
                int size = Ui.dp(getContext(), 32), gap = Ui.dp(getContext(), 8), in = Ui.dp(getContext(), 4);
                canvas.drawCircle(w - gap - size / 2f, gap + size / 2f, size / 2f, paint);
                android.graphics.drawable.Drawable check = Ui.icon(getContext(), R.drawable.b_check, R.color.on_accent, 24);
                canvas.translate(w - gap - size + in, gap + in);
                check.draw(canvas);
            }
        }
    }

    /** The card of the book being read. */
    private final class Head extends FrameLayout {
        private final Cover cover;
        private final TextView title, author, percent;
        private final View done, left;
        private final LinearLayout card;

        /** {@code inside}: part of the card of its collection, which already has a background. */
        Head(Context c, boolean inside) {
            super(c);
            card = new LinearLayout(c);
            if (inside) {
                card.setBackground(Ui.round(c, 0, 14));
            } else {
                setPadding(Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 8));
                card.setBackground(Ui.tile(c));
            }
            card.setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16));
            cover = new Cover(c);
            boolean narrow = c.getResources().getConfiguration().screenWidthDp < 360;
            card.addView(cover, new LinearLayout.LayoutParams(Ui.dp(c, narrow ? 76 : 96), Ui.dp(c, narrow ? 114 : 144)));
            LinearLayout column = new LinearLayout(c);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(Ui.dp(c, 16), 0, 0, 0);
            TextView label = Ui.label(c, c.getString(R.string.continue_reading));
            label.setTextColor(c.getColor(R.color.accent));
            column.addView(label);
            title = Ui.title(c, "");
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(0, Ui.dp(c, 4), 0, 0);
            column.addView(title);
            author = Ui.detail(c, "");
            author.setMaxLines(1);
            author.setEllipsize(TextUtils.TruncateAt.END);
            column.addView(author);
            column.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1));
            percent = Ui.figure(c, "", 28);
            percent.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4));
            column.addView(percent);
            LinearLayout bar = new LinearLayout(c);
            bar.setBackground(Ui.shape(c, c.getColor(R.color.hairline), 999));
            done = new View(c);
            done.setBackground(Ui.shape(c, c.getColor(R.color.action), 999));
            left = new View(c);
            bar.addView(done, new LinearLayout.LayoutParams(0, -1, 0));
            bar.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            column.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(c, 4)));
            // As tall as the cover, and taller when large letters need it.
            column.setMinimumHeight(Ui.dp(c, narrow ? 114 : 144));
            card.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
            card.setFocusable(true);
            int most = Ui.dp(c, 640);
            addView(card, new FrameLayout.LayoutParams(c.getResources().getConfiguration().screenWidthDp > 660 && !inside ? most : -1, -2,
                    Gravity.CENTER_HORIZONTAL));
        }

        void show(Store.Book b) {
            cover.show(b, false);
            title.setText(b.title);
            author.setText(b.author);
            author.setVisibility(b.author.isEmpty() ? GONE : VISIBLE);
            percent.setText(Reading.percentText(b.progress));
            ((LinearLayout.LayoutParams) done.getLayoutParams()).weight = b.progress;
            ((LinearLayout.LayoutParams) left.getLayoutParams()).weight = 1 - b.progress;
            done.requestLayout();
            card.setContentDescription(getString(R.string.continue_reading) + ", " + b.title + ", " + b.author + ", "
                    + Reading.percentText(b.progress));
            card.setOnClickListener(v -> read(b));
            card.setOnLongClickListener(v -> {
                menu(b);
                return true;
            });
        }
    }

    /** One row of the list. */
    private static final class Row {
        static final int HEAD = 0, SHELF = 1, COLLECTION = 2, LABEL = 3, CURRENT = 4;
        final int type;
        final String name;
        final List<Store.Book> books;

        Row(int type, String name, List<Store.Book> books) {
            this.type = type;
            this.name = name;
            this.books = books;
        }
    }

    /** A collection: its name, and its books standing side by side on a board. The name opens it whole. */
    private final class Case extends FrameLayout {
        private final TextView name, count;
        private final LinearLayout head, books;
        private final View board;
        private final Head now;

        Case(Context c, int n, boolean current) {
            super(c);
            setPadding(Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 8));
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.tile(c));
            card.setClipToOutline(true);
            now = current ? new Head(c, true) : null;
            if (current) card.addView(now);
            head = Ui.row(c, 0, "", "-", v -> {});
            ViewGroup texts = (ViewGroup) head.getChildAt(0);
            name = (TextView) texts.getChildAt(0);
            name.setTypeface(Ui.strong(c));
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            count = (TextView) texts.getChildAt(1);
            android.widget.ImageView next = new android.widget.ImageView(c);
            next.setImageDrawable(Ui.icon(c, R.drawable.b_next, R.color.text_dim, 24));
            head.addView(next);
            card.addView(head);
            books = new LinearLayout(c);
            books.setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), 0);
            for (int i = 0; i < n; i++) {
                Portrait book = new Portrait(c, new Cover(c, 4));
                book.setFocusable(true);
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
                l.setMargins(Ui.dp(c, 3), 0, Ui.dp(c, 3), 0);
                books.addView(book, l);
            }
            card.addView(books);
            board = new View(c);
            board.setBackgroundColor(c.getColor(R.color.hairline));
            card.addView(board, new LinearLayout.LayoutParams(-1, Ui.dp(c, 10)));
            addView(card);
        }

        void show(Row r) {
            name.setText(r.name);
            count.setText(getResources().getQuantityString(R.plurals.books, r.books.size(), r.books.size()));
            head.setOnClickListener(v -> enter(r.name));
            Store.Book last = LibraryActivity.this.books.get(0);
            if (now != null) now.show(last);
            List<Store.Book> seen = now == null ? inSight(r.books) : following(r.books, last);
            books.setVisibility(seen.isEmpty() ? GONE : VISIBLE);
            board.setVisibility(books.getVisibility());
            for (int i = 0; i < books.getChildCount(); i++) {
                View book = books.getChildAt(i);
                Store.Book b = i < seen.size() ? seen.get(i) : null;
                book.setVisibility(b == null ? INVISIBLE : VISIBLE);
                if (b == null) continue;
                ((Cover) ((Portrait) book).getChildAt(0)).show(b, true);
                book.setContentDescription(b.title + ", " + b.author + ", " + Reading.percentText(b.progress));
                book.setOnClickListener(v -> read(b));
                book.setOnLongClickListener(v -> {
                    menu(b);
                    return true;
                });
            }
        }

        int size() { return books.getChildCount(); }
    }

    private View label(Row r) {
        TextView t = Ui.label(this, r.name);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 4));
        return t;
    }

    /** A row of books. */
    private final class Shelf extends LinearLayout {
        Shelf(Context c, int n) {
            super(c);
            setBaselineAligned(false);
            for (int i = 0; i < n; i++) {
                LinearLayout tile = new LinearLayout(c);
                tile.setOrientation(VERTICAL);
                tile.setPadding(Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 8));
                Cover cover = new Cover(c);
                tile.addView(new Portrait(c, cover));
                TextView name = Ui.text(c, "", 14, R.color.text);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setPadding(0, Ui.dp(c, 8), 0, 0);
                name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                tile.addView(name);
                tile.setFocusable(true);
                addView(tile, new LayoutParams(0, -2, 1));
            }
        }

        void show(List<Store.Book> books) {
            for (int i = 0; i < getChildCount(); i++) {
                LinearLayout tile = (LinearLayout) getChildAt(i);
                Store.Book b = i < books.size() ? books.get(i) : null;
                tile.setVisibility(b == null ? INVISIBLE : VISIBLE);
                if (b == null) continue;
                ((Cover) ((Portrait) tile.getChildAt(0)).getChildAt(0)).show(b, true);
                ((TextView) tile.getChildAt(1)).setText(b.title);
                tile.setContentDescription(b.title + ", " + b.author + ", " + Reading.percentText(b.progress));
                tile.setSelected(choosing && chosen.contains(b.id));
                tile.setOnClickListener(v -> {
                    if (choosing) toggle(b);
                    else read(b);
                });
                tile.setOnLongClickListener(v -> {
                    if (choosing) toggle(b);
                    else menu(b);
                    return true;
                });
            }
        }
    }

    /** Keeps a cover two by three at whatever width it gets. */
    private static final class Portrait extends FrameLayout {
        Portrait(Context c, View child) {
            super(c);
            addView(child);
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 3 / 2, MeasureSpec.EXACTLY));
        }
    }

    /** What {@link #arrange} laid out. */
    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 5; }
        @Override public int getItemViewType(int i) { return rows.get(i).type; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Row r = rows.get(i);
            if (r.type == Row.COLLECTION || r.type == Row.CURRENT) {
                Case shelf = old instanceof Case && ((Case) old).size() == standing() ? (Case) old : new Case(LibraryActivity.this, standing(), r.type == Row.CURRENT);
                shelf.show(r);
                return shelf;
            }
            if (r.type == Row.LABEL) return label(r);
            if (r.type == Row.HEAD) {
                Head head = old instanceof Head ? (Head) old : new Head(LibraryActivity.this, false);
                head.show(r.books.get(0));
                return head;
            }
            Shelf row = old instanceof Shelf && ((Shelf) old).getChildCount() == columns ? (Shelf) old : new Shelf(LibraryActivity.this, columns);
            row.show(r.books);
            return row;
        }
    }
}
