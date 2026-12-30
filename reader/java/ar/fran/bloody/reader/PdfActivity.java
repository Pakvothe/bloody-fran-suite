package ar.fran.bloody.reader;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.InputType;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads a PDF with the phone's own engine. A page is drawn once to the width of the screen; zoomed in, only what is in
 * sight is drawn again, once the fingers stop. One thread owns the engine, and it is closed off screen.
 */
public final class PdfActivity extends Reading {
    private static final int MAX_SIDE = 2048;
    private static final float MAX_ZOOM = 5;

    /** A page drawn to fit, and its size in points. */
    private static final class Drawn {
        final Bitmap image;
        final int width, height;

        Drawn(Bitmap image, int width, int height) {
            this.image = image;
            this.width = width;
            this.height = height;
        }
    }

    // Only the worker touches these two.
    private ParcelFileDescriptor file;
    private PdfRenderer renderer;

    private PdfView view;
    private int number, count, restored = -1;
    private boolean started, marked;
    private long markId = -1;
    private String password;
    private LruCache<Integer, Drawn> drawn;
    private volatile int generation;

    private float zoom = 1, panX, panY;
    private Bitmap sharp;
    private List<RectF> found;
    private int foundPage = -1;

    /** Read downwards: how far into {@link #number} is the top of the screen, from 0 to 1. */
    private double inside;
    /** Height over width of the pages near this one, as they are learnt. */
    private final android.util.SparseArray<Float> shapes = new android.util.SparseArray<>();
    private final android.util.SparseIntArray points = new android.util.SparseIntArray();
    private final java.util.Set<Integer> broken = new java.util.HashSet<>();
    private boolean measuring;
    /** The pages drawn in slices of half a screen; what is in sight and a little more. */
    private LruCache<Long, Bitmap> slices;
    private final java.util.LinkedHashSet<Long> asked = new java.util.LinkedHashSet<>();

    @Override protected void onCreate(Bundle state) {
        if (state != null) {
            restored = state.getInt("page", -1);
            inside = state.getDouble("inside");
        }
        super.onCreate(state);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", number);
        out.putDouble("inside", inside);
    }

    @Override View createContent(Context c) { return view = new PdfView(c); }

    @Override void opened() {
        number = restored >= 0 ? restored : book.offset;
        if (restored < 0) inside = book.inside;
        // Never more than the page in sight and one beside it.
        boolean low = getSystemService(android.app.ActivityManager.class).isLowRamDevice();
        drawn = new LruCache<>(low ? 1 : 2);
        wait(book.title);
        openRenderer();
    }

    private void openRenderer() {
        started = true;
        worker.execute(() -> {
            if (renderer != null) {
                main.post(this::ready);
                return;
            }
            try {
                file = Importer.open(this, book);
                ParcelFileDescriptor own = file.dup();
                prefs.rendering(book.id);
                try {
                    renderer = password != null && Build.VERSION.SDK_INT >= 35 ? Api35.open(own, password) : new PdfRenderer(own);
                } catch (IOException | RuntimeException e) {
                    own.close();
                    throw e;
                } finally {
                    prefs.rendered();
                }
                int pages = renderer.getPageCount();
                if (pages == 0) throw new Problem(R.string.error_damaged);
                main.post(() -> {
                    count = pages;
                    ready();
                });
            } catch (SecurityException locked) {
                close();
                main.post(() -> {
                    if (isDestroyed()) return;
                    if (Build.VERSION.SDK_INT >= 35) askPassword();
                    else fail(R.string.error_password_old);
                });
            } catch (Throwable t) {
                close();
                int why = Problem.of(t);
                main.post(() -> {
                    if (!isDestroyed()) fail(why);
                });
            }
        });
    }

    private void askPassword() {
        EditText field = Ui.field(new EditText(this));
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint(R.string.password);
        boolean[] given = {false};
        new Sheet(this, getString(password == null ? R.string.protected_pdf : R.string.wrong_password)).view(field)
                .primary(getString(R.string.open), () -> {
                    given[0] = true;
                    password = field.getText().toString();
                    openRenderer();
                }).keyboard().onClose(() -> main.post(() -> {
                    if (!given[0]) finish();
                })).show();
    }

    /** On the worker. */
    private void close() {
        try {
            if (renderer != null) renderer.close();
            if (file != null) file.close();
        } catch (IOException | RuntimeException ignored) { /* only read from */ }
        renderer = null;
        file = null;
    }

    private void ready() {
        if (isDestroyed() || count == 0) return;
        number = Math.max(0, Math.min(number, count - 1));
        show();
    }

    // Drawing

    private int contentWidth() { return view.getWidth() - view.getPaddingLeft() - view.getPaddingRight(); }
    private int contentHeight() { return view.getHeight() - view.getPaddingTop() - view.getPaddingBottom(); }

    private void show() {
        if (count == 0) return;
        int w = contentWidth(), h = contentHeight();
        if (w <= 0 || h <= 0) return;
        if (flow()) {
            int bytes = Math.max(4 << 20, (int) Math.min(Integer.MAX_VALUE / 2, w * (long) sight() * 11));
            if (slices == null) slices = new LruCache<Long, Bitmap>(bytes) {
                @Override protected int sizeOf(Long key, Bitmap b) { return b.getAllocationByteCount(); }
            };
            else slices.resize(bytes);
            hideMessage();
            view.failed = false;
            measure();
            scroll(0, 0);
        } else {
            render(number, w, h, true);
        }
        place();
    }

    // The strip

    @Override void flowChanged() {
        dropSharp();
        drawn.evictAll();
        dropSlices();
        zoom = 1;
        panX = panY = 0;
        inside = 0;
        show();
    }

    private void dropSlices() {
        if (slices != null) slices.evictAll();
        synchronized (asked) { asked.clear(); }
    }

    /** The height of a page on the screen; negative while it is not known. */
    private float tall(int index) {
        Float shape = index < 0 || index >= count ? null : shapes.get(index);
        return shape == null ? -1 : Math.max(1, contentWidth() * zoom * shape);
    }

    private float pointsWide(int index) { return points.get(index, 1); }

    /** Learns the shape of the pages around, which costs much less than drawing them. */
    private void measure() {
        int low = Math.max(0, number - 8), high = Math.min(count - 1, number + 12), missing = -1;
        for (int i = number; i <= high && missing < 0; i++) if (shapes.get(i) == null) missing = i;
        for (int i = number; i >= low && missing < 0; i--) if (shapes.get(i) == null) missing = i;
        if (missing < 0 || measuring || worker.isShutdown()) return;
        int index = missing;
        measuring = true;
        worker.execute(() -> {
            float shape = 0;
            int[] wide = {1};
            boolean open = renderer != null;
            if (open) {
                prefs.rendering(book.id);
                try (PdfRenderer.Page page = renderer.openPage(index)) {
                    wide[0] = Math.max(1, page.getWidth());
                    shape = Math.max(1, page.getHeight()) / (float) wide[0];
                } catch (RuntimeException badPage) {
                    // Only this page fails.
                } finally {
                    prefs.rendered();
                }
            }
            float found = shape;
            main.post(() -> {
                measuring = false;
                if (isDestroyed() || !open) return;
                if (found == 0) broken.add(index);
                points.put(index, wide[0]);
                shapes.put(index, found == 0 ? 0.5f : found);
                if (flow()) scroll(0, 0);
            });
        });
    }

    @Override void scroll(float dx, float dy) {
        if (count == 0 || !flow() || tall(number) < 0) return;
        float w = contentWidth() * zoom;
        panX = Math.max(Math.min(0, contentWidth() - w), Math.min(0, panX - dx));
        int was = number;
        double at = inside * tall(number);
        // How much there is below, as far as it is known.
        double below = tall(number) - at;
        int last = number;
        while (below < sight() + Math.max(0, dy) && tall(last + 1) > 0) below += tall(++last);
        double room = below - sight();
        at += last == count - 1 ? Math.min(dy, room) : Math.min(dy, Math.max(0, room));
        while (at >= tall(number) && tall(number + 1) > 0) {
            at -= tall(number);
            number++;
        }
        while (at < 0 && tall(number - 1) > 0) {
            number--;
            at += tall(number);
        }
        inside = Math.max(0, at) / tall(number);
        if (number != was) {
            marked = false;
            markId = -1;
        }
        measure();
        view.invalidate();
    }

    @Override boolean edge(float direction) {
        if (count == 0) return true;
        if (direction < 0) return number == 0 && inside <= 0;
        double below = (1 - inside) * tall(number);
        for (int i = number + 1; i < count && below <= sight() + 1; i++) {
            if (tall(i) < 0) return false;
            below += tall(i);
        }
        return below <= sight() + 1;
    }

    @Override void settled() { place(); }

    /** Rows of a slice, on a page as wide as the screen. */
    private int sliceHeight() { return Math.max(256, sight() / 2); }

    private Bitmap slice(int index, int part) {
        long key = index * 100_000L + part;
        Bitmap ready = slices.get(key);
        if (ready != null) return ready;
        synchronized (asked) {
            if (!asked.add(key)) return null;
            // A fast slide leaves many behind: the oldest are forgotten.
            if (asked.size() > 10) asked.remove(asked.iterator().next());
        }
        int w = contentWidth(), rows = sliceHeight(), g = generation;
        float scale = Math.min(1, MAX_SIDE / (float) w);
        int height = Math.min(rows, Math.max(1, Math.round(w * shapes.get(index)) - part * rows));
        if (worker.isShutdown()) return null;
        worker.execute(() -> {
            synchronized (asked) { if (!asked.contains(key)) return; }
            Bitmap image = null;
            boolean open = g == generation && renderer != null;
            if (open) {
                prefs.rendering(book.id);
                try (PdfRenderer.Page page = renderer.openPage(index)) {
                    image = Bitmap.createBitmap(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
                    image.eraseColor(Color.WHITE);
                    Matrix m = new Matrix();
                    float k = w * scale / Math.max(1, page.getWidth());
                    m.setScale(k, k);
                    m.postTranslate(0, -part * rows * scale);
                    page.render(image, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } catch (RuntimeException | OutOfMemoryError bad) {
                    image = null;
                } finally {
                    prefs.rendered();
                }
            }
            Bitmap result = image;
            main.post(() -> {
                if (isDestroyed()) return;
                // One that cannot be drawn stays asked for, and is not tried at every frame.
                if (result == null && open) return;
                synchronized (asked) { asked.remove(key); }
                if (g != generation || result == null || slices == null) return;
                slices.put(key, result);
                view.invalidate();
            });
        });
        return null;
    }

    private void render(int index, int w, int h, boolean wanted) {
        Drawn have = drawn.get(index);
        if (have != null) {
            if (wanted) arrived(index);
            return;
        }
        int g = generation;
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            if (g != generation || renderer == null || index >= renderer.getPageCount() || drawn.get(index) != null) return;
            Drawn result = null;
            prefs.rendering(book.id);
            try (PdfRenderer.Page page = renderer.openPage(index)) {
                int pw = Math.max(1, page.getWidth()), ph = Math.max(1, page.getHeight());
                // Whatever size the page claims, the bitmap is never much more than the screen.
                float scale = Math.min(w, MAX_SIDE) / (float) pw;
                scale = Math.min(scale, MAX_SIDE / (float) ph);
                scale = Math.min(scale, (float) Math.sqrt(2.0 * w * h / ((double) pw * ph)));
                for (int attempt = 0; attempt < 2 && result == null; attempt++, scale /= 2) {
                    try {
                        Bitmap image = Bitmap.createBitmap(Math.max(1, Math.round(pw * scale)), Math.max(1, Math.round(ph * scale)),
                                Bitmap.Config.ARGB_8888);
                        image.eraseColor(Color.WHITE);
                        page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        result = new Drawn(image, pw, ph);
                    } catch (OutOfMemoryError big) {
                        // Once more, smaller.
                    }
                }
            } catch (RuntimeException badPage) {
                // Only this page fails.
            } finally {
                prefs.rendered();
            }
            Drawn page = result;
            main.post(() -> {
                if (g != generation || isDestroyed()) return;
                if (page != null) drawn.put(index, page);
                if (index == number) {
                    if (page == null) {
                        hideMessage();
                        view.failed = true;
                        view.turned();
                    } else {
                        arrived(index);
                    }
                }
            });
        });
    }

    private void arrived(int index) {
        hideMessage();
        view.failed = false;
        clamp();
        view.turned();
        sharpen();
        // The next page, before it is asked for.
        if (drawn.maxSize() > 1 && index + 1 < count) render(index + 1, contentWidth(), contentHeight(), false);
    }

    /** Where the page is on the screen, inside the padding. */
    private RectF rect(Drawn d, RectF out) {
        float w = contentWidth() * zoom, h = w * d.height / d.width;
        float x = w <= contentWidth() ? (contentWidth() - w) / 2 : panX;
        float y = h <= contentHeight() ? (contentHeight() - h) / 2 : panY;
        out.set(x, y, x + w, y + h);
        return out;
    }

    private void clamp() {
        Drawn d = drawn.get(number);
        if (d == null) return;
        float w = contentWidth() * zoom, h = w * d.height / d.width;
        panX = Math.max(Math.min(0, contentWidth() - w), Math.min(0, panX));
        panY = Math.max(Math.min(0, contentHeight() - h), Math.min(0, panY));
    }

    private void dropSharp() {
        generation++;
        sharp = null;
    }

    /** When the fingers are still: what is in sight, drawn at its real size. */
    private void sharpen() {
        Drawn d = drawn.get(number);
        if (d == null || contentWidth() <= 0) return;
        RectF at = rect(d, new RectF());
        if (at.width() <= d.image.getWidth() * 1.05f) return;
        int w = Math.min(contentWidth(), MAX_SIDE), h = Math.min(contentHeight(), MAX_SIDE), index = number, g = generation;
        worker.execute(() -> {
            if (g != generation || renderer == null) return;
            Bitmap image = null;
            prefs.rendering(book.id);
            try (PdfRenderer.Page page = renderer.openPage(index)) {
                image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Paint white = new Paint();
                white.setColor(Color.WHITE);
                new Canvas(image).drawRect(at, white);
                Matrix m = new Matrix();
                float scale = at.width() / Math.max(1, page.getWidth());
                m.setScale(scale, scale);
                m.postTranslate(at.left, at.top);
                page.render(image, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            } catch (RuntimeException | OutOfMemoryError keepSoft) {
                image = null;
            } finally {
                prefs.rendered();
            }
            Bitmap result = image;
            main.post(() -> {
                if (g != generation || isDestroyed() || result == null) return;
                sharp = result;
                view.invalidate();
            });
        });
    }

    // Moving

    private void place() {
        float f = progress(), deep = flow() ? (float) inside : 0;
        Store.Book b = book;
        int index = number;
        store.run(() -> {
            store.savePlace(b.id, "", index, "", f, deep);
            long mark = store.markBetween(b.id, "", index, index + 1);
            main.post(() -> {
                if (isDestroyed() || number != index) return;
                markId = mark;
                marked = mark >= 0;
                view.invalidate();
                refresh();
            });
        });
        refresh();
    }

    private void go(int index) {
        if (count == 0) return;
        int next = Math.max(0, Math.min(count - 1, index));
        if (flow()) {
            number = next;
            inside = 0;
            marked = false;
            markId = -1;
            measure();
            scroll(0, 0);
            view.turned();
            place();
            return;
        }
        if (next == number) return;
        number = next;
        dropSharp();
        zoom = 1;
        panX = panY = 0;
        marked = false;
        markId = -1;
        render(number, contentWidth(), contentHeight(), true);
        view.turned();
        place();
    }

    @Override void turn(int direction) {
        if (flow()) glide(direction);
        else go(number + direction);
    }

    @Override float progress() {
        if (count > 0 && flow()) return tall(number) > 0 && edge(1) ? 1 : (float) ((number + inside) / count);
        return count == 0 ? book == null ? 0 : book.progress : (number + 1f) / count;
    }

    @Override void jumpTo(float fraction) { go(Math.round(fraction * count) - 1); }

    @Override String where() { return count == 0 ? "" : getString(R.string.page_of, number + 1, count); }

    @Override boolean marked() { return marked; }

    @Override void toggleMark() {
        if (count == 0) return;
        Store.Book b = book;
        long existing = markId;
        int index = number;
        String label = getString(R.string.page_n, index + 1);
        float f = progress();
        marked = existing < 0;
        view.invalidate();
        store.run(() -> {
            if (existing >= 0) store.unmark(existing);
            else store.mark(b.id, "", index, label, f);
            long mark = store.markBetween(b.id, "", index, index + 1);
            main.post(() -> {
                if (!isDestroyed() && number == index) markId = mark;
            });
        });
    }

    @Override void openContents() { lists(0); }

    private void lists(int tab) {
        if (count == 0) return;
        LinearLayout body = openOverlay(book.title);
        CharSequence[] names = {getString(R.string.pages), getString(R.string.bookmarks)};
        LinearLayout tabs = Ui.segments(this, names, tab, this::lists);
        tabs.setPadding(dp(16), 0, dp(16), dp(8));
        body.addView(tabs);
        if (tab == 0) {
            ListView list = list();
            list.setAdapter(new Rows(count, (i, row) -> row.set(getString(R.string.page_n, i + 1), null, 0, i == number)));
            list.setOnItemClickListener((a, v, i, id) -> {
                closeOverlay();
                go(i);
            });
            list.setSelection(Math.max(0, number - 2));
            body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            return;
        }
        Store.Book b = book;
        store.run(() -> {
            List<Store.Bookmark> marks = store.marks(b.id);
            main.post(() -> {
                if (isDestroyed() || !overlayOpen() || body.getParent() == null) return;
                if (marks.isEmpty()) {
                    body.addView(Ui.empty(this, R.drawable.ic_mark, getString(R.string.no_bookmarks), null), new LinearLayout.LayoutParams(-1, 0, 1));
                    return;
                }
                ListView list = list();
                list.setAdapter(new Rows(marks.size(), (i, row) -> row.set(marks.get(i).label, percentText(marks.get(i).progress), 0, false)));
                list.setOnItemClickListener((a, v, i, id) -> {
                    closeOverlay();
                    go(marks.get(i).offset);
                });
                list.setOnItemLongClickListener((a, v, i, id) -> {
                    Store.Bookmark m = marks.get(i);
                    new Sheet(this, m.label).danger(R.drawable.b_delete, getString(R.string.bookmark_remove), () -> {
                        store.run(() -> store.unmark(m.id));
                        closeOverlay();
                        lists(1);
                        place();
                    }).show();
                    return true;
                });
                body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            });
        });
    }

    @Override void openSettings() {
        if (book == null) return;
        Sheet s = new Sheet(this, getString(R.string.reading_settings));
        flowSetting(s);
        s.view(label(R.string.night_pdf));
        s.view(Ui.segments(this, new CharSequence[] {getString(R.string.on), getString(R.string.off)}, book.night ? 0 : 1, i -> {
            book.night = i == 0;
            Store.Book b = book;
            boolean night = b.night;
            store.run(() -> store.setNight(b.id, night));
            view.invalidate();
        }));
        commonSettings(s);
        s.show();
    }

    @Override void repaint() { view.invalidate(); }

    // Search: only where the phone's engine can.

    @Override int searchUnits() { return Build.VERSION.SDK_INT >= 35 ? count : 0; }

    @Override List<Hit> searchIn(int unit, String query) {
        if (Build.VERSION.SDK_INT < 35 || renderer == null) return new ArrayList<>();
        return Api35.search(renderer, unit, query, getString(R.string.page_n, unit + 1), (unit + 1f) / count);
    }

    @Override void openHit(Hit h) {
        found = h.boxes;
        foundPage = h.unit;
        go(h.unit);
        view.invalidate();
        // The match a little under the top; its page may be much taller than the screen.
        if (flow() && tall(h.unit) > 0 && h.boxes != null && !h.boxes.isEmpty()) {
            scroll(0, Math.max(0, h.boxes.get(0).top / pointsWide(h.unit) * contentWidth() * zoom - sight() / 4f));
            place();
        }
    }

    /** Android 15: passwords and search. Apart so that older phones never see these classes. */
    private static final class Api35 {
        static PdfRenderer open(ParcelFileDescriptor fd, String password) throws IOException {
            return new PdfRenderer(fd, new android.graphics.pdf.LoadParams.Builder().setPassword(password).build());
        }

        static List<Hit> search(PdfRenderer renderer, int unit, String query, String name, float place) {
            List<Hit> found = new ArrayList<>();
            try (PdfRenderer.Page page = renderer.openPage(unit)) {
                for (android.graphics.pdf.models.PageMatchBounds match : page.searchText(query)) {
                    Hit h = new Hit();
                    h.unit = unit;
                    h.text = name;
                    h.place = place;
                    h.boxes = new ArrayList<>(match.getBounds());
                    found.add(h);
                }
            }
            return found;
        }
    }

    // Pinch, pan and double tap

    private ScaleGestureDetector pinch;
    private float lastX, lastY, downX, downY;
    private boolean panning, pinched;
    private long lastTap;
    private final Runnable showControls = () -> showBars(true);

    @Override boolean turnsBySwipe() { return zoom <= 1.01f; }

    @Override boolean touchFirst(View v, MotionEvent e) {
        if (pinch == null) {
            pinch = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    zoomTo(zoom * d.getScaleFactor(), d.getFocusX() - view.getPaddingLeft(), d.getFocusY() - view.getPaddingTop());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
        }
        pinch.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                panning = pinched = false;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                pinched = true;
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (pinched) return true;
                if (flow()) return false;
                Drawn d = drawn.get(number);
                if (d == null) return false;
                float dx = e.getX() - lastX, dy = e.getY() - lastY;
                if (!panning) {
                    float tx = Math.abs(e.getX() - downX), ty = Math.abs(e.getY() - downY);
                    int slop = ViewConfiguration.get(this).getScaledTouchSlop();
                    boolean tall = rect(d, new RectF()).height() > contentHeight() + 1;
                    // The left edge stays for brightness while the page is not zoomed.
                    boolean edge = downX < dp(56) && prefs.edgeBrightness() && zoom <= 1.01f;
                    panning = zoom > 1.01f ? Math.max(tx, ty) > slop : tall && !edge && ty > slop && ty > tx;
                    if (!panning) return false;
                    dropSharp();
                }
                panX += dx;
                panY += dy;
                lastX = e.getX();
                lastY = e.getY();
                clamp();
                view.invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (panning || pinched) {
                    if (!flow()) sharpen();
                    return true;
                }
                return false;
            default:
                return pinched;
        }
    }

    private void zoomTo(float to, float focusX, float focusY) {
        if (flow()) {
            if (tall(number) < 0) return;
            // The slices are not drawn again: past this they would only be blurred.
            to = Math.max(1, Math.min(3, to));
            float k = to / zoom;
            zoom = to;
            panX = focusX - (focusX - panX) * k;
            scroll(0, focusY * k - focusY);
            return;
        }
        Drawn d = drawn.get(number);
        if (d == null) return;
        to = Math.max(1, Math.min(MAX_ZOOM, to));
        RectF at = rect(d, new RectF());
        float k = to / zoom;
        zoom = to;
        // What is under the fingers stays there.
        panX = focusX - (focusX - at.left) * k;
        panY = focusY - (focusY - at.top) * k;
        dropSharp();
        clamp();
        view.invalidate();
    }

    /** A double tap in the middle zooms, so a single one there waits a moment; the sides turn at once. */
    @Override void tap(float x, float y, int width) {
        boolean middle = flow() || x >= width / 3f && x <= width * 2 / 3f;
        if (!middle || overlayOpen() || barsShown()) {
            super.tap(x, y, width);
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        main.removeCallbacks(showControls);
        if (now - lastTap < ViewConfiguration.getDoubleTapTimeout()) {
            lastTap = 0;
            zoomTo(zoom > 1.01f ? 1 : 2.5f, x - view.getPaddingLeft(), y - view.getPaddingTop());
            if (!flow()) sharpen();
        } else {
            lastTap = now;
            main.postDelayed(showControls, ViewConfiguration.getDoubleTapTimeout());
        }
    }

    // Off screen nothing is kept.

    @Override protected void onStart() {
        super.onStart();
        if (started && count > 0) {
            worker.execute(() -> {});
            openRenderer();
        }
    }

    @Override protected void onStop() {
        super.onStop();
        main.removeCallbacks(showControls);
        if (count > 0) {
            dropSharp();
            drawn.evictAll();
            dropSlices();
            worker.execute(this::close);
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && drawn != null) {
            sharp = null;
            if (slices != null) slices.trimToSize(slices.maxSize() / 2);
            Drawn current = drawn.get(number);
            drawn.evictAll();
            if (current != null) drawn.put(number, current);
        }
    }

    @Override protected void onDestroy() {
        generation++;
        worker.execute(this::close);
        super.onDestroy();
    }

    private final class PdfView extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint mark = new Paint();
        private final RectF box = new RectF();
        private final ColorMatrixColorFilter inverted = new ColorMatrixColorFilter(new ColorMatrix(new float[] {
                -0.9f, 0, 0, 0, 236, 0, -0.9f, 0, 0, 236, 0, 0, -0.9f, 0, 236, 0, 0, 0, 1, 0}));
        boolean failed;

        PdfView(Context c) {
            super(c);
            setFocusable(true);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { resized(); }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            // Padding changes with no change of size.
            if (changed) resized();
        }

        private void resized() {
            if (count == 0 || drawn == null) return;
            post(() -> {
                dropSharp();
                drawn.evictAll();
                dropSlices();
                zoom = 1;
                panX = panY = 0;
                PdfActivity.this.show();
            });
        }

        @Override public void computeScroll() { frame(); }

        private void strip(Canvas canvas, boolean night) {
            float w = contentWidth() * zoom, y = (float) (-inside * tall(number)), bottom = sight(), k = w / contentWidth();
            canvas.save();
            canvas.translate(getPaddingLeft(), getPaddingTop());
            canvas.clipRect(0, 0, contentWidth(), bottom);
            // Half a screen more than what is in sight is asked for.
            for (int i = number; i < count && tall(i) > 0 && y < bottom * 1.5f; i++) {
                float h = tall(i), step = sliceHeight() * k;
                if (broken.contains(i)) {
                    unreadable(canvas, y + h / 2);
                } else {
                    paint.setColorFilter(night ? inverted : null);
                    for (int part = Math.max(0, (int) (-y / step)); part * step < h && y + part * step < bottom * 1.5f; part++) {
                        Bitmap image = slice(i, part);
                        if (image == null || y + part * step >= bottom) continue;
                        // Whole pixels: no line shows between two slices.
                        box.set(panX, Math.round(y + part * step), panX + w, Math.round(y + Math.min(h, (part + 1) * step)));
                        canvas.drawBitmap(image, null, box, paint);
                    }
                    if (found != null && foundPage == i) {
                        float s = w / pointsWide(i);
                        mark.setColor(colors.mark);
                        for (RectF r : found) canvas.drawRect(panX + r.left * s, y + r.top * s, panX + r.right * s, y + r.bottom * s, mark);
                    }
                }
                y += h;
            }
            if (marked) ribbon(canvas);
            canvas.restore();
        }

        private void unreadable(Canvas canvas, float y) {
            mark.setColor(colors.faint);
            mark.setAntiAlias(true);
            mark.setTextAlign(Paint.Align.CENTER);
            mark.setTextSize(dp(16));
            canvas.drawText(getString(R.string.error_page), contentWidth() / 2f, y, mark);
        }

        private void ribbon(Canvas canvas) {
            mark.setColor(colors.accent);
            float x = contentWidth() - dp(30), y = 0;
            android.graphics.Path ribbon = new android.graphics.Path();
            ribbon.moveTo(x, y);
            ribbon.lineTo(x + dp(14), y);
            ribbon.lineTo(x + dp(14), y + dp(24));
            ribbon.lineTo(x + dp(7), y + dp(18));
            ribbon.lineTo(x, y + dp(24));
            ribbon.close();
            canvas.drawPath(ribbon, mark);
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean night = book != null && book.night;
            canvas.drawColor(night ? 0xFF000000 : colors.paper);
            if (flow()) {
                if (slices != null && count > 0 && contentWidth() > 0) strip(canvas, night);
                return;
            }
            Drawn d = drawn == null ? null : drawn.get(number);
            canvas.save();
            canvas.translate(getPaddingLeft(), getPaddingTop());
            if (d != null) {
                paint.setColorFilter(night ? inverted : null);
                rect(d, box);
                canvas.drawBitmap(d.image, null, box, paint);
                if (sharp != null) canvas.drawBitmap(sharp, 0, 0, paint);
                if (found != null && foundPage == number) {
                    float k = box.width() / d.width;
                    mark.setColor(colors.mark);
                    for (RectF r : found) canvas.drawRect(box.left + r.left * k, box.top + r.top * k, box.left + r.right * k,
                            box.top + r.bottom * k, mark);
                }
            } else if (failed) {
                unreadable(canvas, contentHeight() / 2f);
            }
            if (marked) ribbon(canvas);
            canvas.restore();
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            describe(info, where());
        }

        @Override public boolean performAccessibilityAction(int action, Bundle args) {
            return act(action) || super.performAccessibilityAction(action, args);
        }

        void turned() {
            invalidate();
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }
    }
}
