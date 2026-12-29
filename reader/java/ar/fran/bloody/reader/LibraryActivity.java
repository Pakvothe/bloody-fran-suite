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
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The books, the last one read first and ready to go on. */
public final class LibraryActivity extends BloodyActivity {
    private static final int PICK = 1;
    /** Imports go one at a time and outlive a turn of the phone. */
    private static final ExecutorService IMPORTS = Executors.newSingleThreadExecutor();
    private static int importing;
    private static LibraryActivity front;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pictures = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> covers = new LruCache<String, Bitmap>(3 << 20) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getAllocationByteCount(); }
    };
    private final Set<String> loading = new HashSet<>();

    private Store store;
    private FrameLayout body;
    private ListView list;
    private TextView busy;
    private List<Store.Book> books = new ArrayList<>();
    private String shownAs;
    private int columns = 2;
    private final Adapter adapter = new Adapter();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Store.of(this);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.addView(Ui.bar(this, getString(R.string.app_name), null,
                Ui.iconButton(this, R.drawable.b_add, getString(R.string.open_book), true, v -> pick()),
                Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false, v -> Ui.about(this))));
        busy = Ui.detail(this, getString(R.string.opening));
        busy.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
        busy.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        screen.addView(busy);
        body = new FrameLayout(this);
        screen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        list = new ListView(this) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w), most = Ui.dp(getContext(), 960);
                int inner = Math.min(width, most);
                int fit = Math.max(2, Math.min(7, (inner - Ui.dp(getContext(), 20)) / Ui.dp(getContext(), 112)));
                if (fit != columns) {
                    columns = fit;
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
            for (Store.Book b : shelf) mark.append(b.id).append(b.progress).append('/').append(b.opened).append(';');
            main.post(() -> {
                if (isDestroyed() || mark.toString().equals(shownAs)) return;
                shownAs = mark.toString();
                books = shelf;
                body.removeAllViews();
                if (shelf.isEmpty()) {
                    body.addView(Ui.empty(this, R.drawable.ic_book, getString(R.string.no_books),
                            Ui.primary(this, getString(R.string.open_book), v -> pick())));
                } else {
                    body.addView(list, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
                    adapter.notifyDataSetChanged();
                }
            });
        });
    }

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/epub+zip", "application/pdf", "application/octet-stream"});
        try {
            startActivityForResult(i, PICK);
        } catch (ActivityNotFoundException none) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        Uri uri = data == null ? null : data.getData();
        if (request != PICK || result != RESULT_OK || uri == null) return;
        importing++;
        busy.setVisibility(View.VISIBLE);
        Context app = getApplicationContext();
        Handler ui = main;
        IMPORTS.execute(() -> {
            String id = null;
            int error = 0;
            try {
                id = Importer.take(app, uri, true);
            } catch (Throwable t) {
                error = Problem.of(t);
            }
            Store.Book b = id == null ? null : Store.of(app).book(id);
            int why = error;
            ui.post(() -> {
                importing--;
                LibraryActivity now = front;
                if (now == null) return;
                now.busy.setVisibility(importing > 0 ? View.VISIBLE : View.GONE);
                if (b != null) now.read(b);
                else new Sheet(now, now.getString(R.string.cannot_open)).text(now.getString(why)).show();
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
        new Sheet(this, b.title)
                .row(R.drawable.ic_book, getString(R.string.open), null, () -> read(b))
                .danger(R.drawable.b_delete, getString(R.string.remove), () -> new Sheet(this, getString(R.string.remove_question))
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
            Bitmap image = BitmapFactory.decodeFile(path);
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
        private boolean bar = true;
        private StaticLayout title;

        Cover(Context c) {
            super(c);
            words.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD));
            words.setTextSize(Ui.dp(c, 15));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void show(Store.Book b, boolean withBar) {
            book = b;
            bar = withBar;
            title = null;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (book == null) return;
            int w = getWidth(), h = getHeight();
            float r = Ui.dp(getContext(), 10);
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
            paint.setStyle(Paint.Style.FILL);
        }
    }

    /** The card of the book being read. */
    private final class Head extends FrameLayout {
        private final Cover cover;
        private final TextView title, author, percent;
        private final View done, left;
        private final LinearLayout card;

        Head(Context c) {
            super(c);
            setPadding(Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 8));
            card = new LinearLayout(c);
            card.setBackground(Ui.tile(c));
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
            addView(card, new FrameLayout.LayoutParams(c.getResources().getConfiguration().screenWidthDp > 660 ? most : -1, -2,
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

    /** A row of the shelf. */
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

        void show(int from) {
            for (int i = 0; i < getChildCount(); i++) {
                LinearLayout tile = (LinearLayout) getChildAt(i);
                Store.Book b = from + i < books.size() ? books.get(from + i) : null;
                tile.setVisibility(b == null ? INVISIBLE : VISIBLE);
                if (b == null) continue;
                ((Cover) ((Portrait) tile.getChildAt(0)).getChildAt(0)).show(b, true);
                ((TextView) tile.getChildAt(1)).setText(b.title);
                tile.setContentDescription(b.title + ", " + b.author + ", " + Reading.percentText(b.progress));
                tile.setOnClickListener(v -> read(b));
                tile.setOnLongClickListener(v -> {
                    menu(b);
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

    /** The last book on top, then the rest in rows. */
    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return books.isEmpty() ? 0 : 1 + (books.size() - 1 + columns - 1) / columns; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return i == 0 ? 0 : 1; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (i == 0) {
                Head head = old instanceof Head ? (Head) old : new Head(LibraryActivity.this);
                head.show(books.get(0));
                return head;
            }
            Shelf row = old instanceof Shelf && ((Shelf) old).getChildCount() == columns ? (Shelf) old : new Shelf(LibraryActivity.this, columns);
            row.show(1 + (i - 1) * columns);
            return row;
        }
    }
}
