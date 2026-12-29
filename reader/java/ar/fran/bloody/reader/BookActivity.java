package ar.fran.bloody.reader;

import android.content.ActivityNotFoundException;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads an EPUB. One window of one chapter is laid out at a time, plus its neighbor near an edge. The place is a
 * position in the text: only turning a page or jumping moves it, so changing the letters never loses it.
 */
public final class BookActivity extends Reading {
    /** A chapter window ready to show. */
    private static final class Shown {
        final int chapter;
        final Pages pages;

        Shown(int chapter, Pages pages) {
            this.chapter = chapter;
            this.pages = pages;
        }
    }

    private PageView page;
    private ParcelFileDescriptor file;
    private Epub epub;
    private List<Epub.Entry> contents = new ArrayList<>();
    private Pages.Setup setup;
    private Shown shown, ahead, behind;
    /** The place: a chapter and a position in it. */
    private int chapter, anchor;
    private boolean loading, placed;
    /** Set for each new shape of the page; older results are dropped. */
    private volatile int generation;
    /** Where one was before each jump. */
    private final ArrayList<int[]> history = new ArrayList<>();
    private long markId = -1;

    private final Map<String, int[]> sizes = new HashMap<>();
    private final Set<String> decoding = new HashSet<>();
    private final LruCache<String, Bitmap> bitmaps = new LruCache<String, Bitmap>(8 << 20) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getAllocationByteCount(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            int[] flat = state.getIntArray("history");
            if (flat != null) for (int i = 0; i + 1 < flat.length; i += 2) history.add(new int[] {flat[i], flat[i + 1]});
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        int[] flat = new int[history.size() * 2];
        for (int i = 0; i < history.size(); i++) {
            flat[2 * i] = history.get(i)[0];
            flat[2 * i + 1] = history.get(i)[1];
        }
        out.putIntArray("history", flat);
    }

    @Override View createContent(Context c) { return page = new PageView(this); }

    @Override void opened() {
        wait(book.title);
        worker.execute(() -> {
            try {
                file = Importer.open(this, book);
                epub = new Epub(new Zip(Importer.channel(file)));
                main.post(() -> {
                    if (isDestroyed()) return;
                    chapter = Math.max(0, epub.chapterOf(book.href));
                    anchor = book.offset;
                    placed = true;
                    measured();
                    catchBack(canGoBack());
                });
            } catch (Throwable t) {
                int why = Problem.of(t);
                main.post(() -> {
                    if (!isDestroyed()) fail(why);
                });
            }
        });
    }

    // The shape of the page

    int topMargin() { return dp(getResources().getConfiguration().screenHeightDp < 480 ? 16 : 32); }

    private Pages.Setup setupNow() {
        int w = page.getWidth() - page.getPaddingLeft() - page.getPaddingRight();
        int h = page.getHeight() - page.getPaddingTop() - page.getPaddingBottom();
        if (w <= 0 || h <= 0) return null;
        Pages.Setup s = new Pages.Setup();
        int margin = dp(prefs.margins() == 0 ? 16 : prefs.margins() == 1 ? 26 : 44);
        s.width = Math.max(dp(120), Math.min(w - 2 * margin, dp(600)));
        s.height = Math.max(dp(80), h - topMargin() - dp(44));
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, prefs.size(), getResources().getDisplayMetrics());
        // Huge letters on a narrow screen still leave words whole.
        s.textPx = Math.max(dp(12), Math.min(px, s.width / 12f));
        s.spacing = prefs.spacing() == 0 ? 1.02f : prefs.spacing() == 1 ? 1.2f : 1.45f;
        s.justify = prefs.justify();
        s.sans = prefs.font() == Prefs.SANS;
        s.density1 = Math.round(getResources().getDisplayMetrics().density * 100);
        return s;
    }

    private static boolean same(Pages.Setup a, Pages.Setup b) {
        return a != null && b != null && a.width == b.width && a.height == b.height && a.textPx == b.textPx
                && a.spacing == b.spacing && a.justify == b.justify && a.sans == b.sans;
    }

    /** The view has a size, or its size or the letters changed: the page that holds the place is shown. */
    void measured() {
        if (!placed) return;
        Pages.Setup now = setupNow();
        if (now == null || same(now, setup)) return;
        setup = now;
        generation++;
        ahead = behind = null;
        bitmaps.evictAll();
        Shown old = shown;
        // The text already read is laid out again; nothing else moves.
        if (old != null && old.chapter == chapter && anchor >= old.pages.chapter.from
                && (anchor < old.pages.chapter.to || old.pages.chapter.to == old.pages.chapter.units)) {
            Chapter text = old.pages.chapter;
            int g = generation, at = chapter;
            worker.execute(() -> {
                if (g != generation) return;
                Shown s = new Shown(at, new Pages(text, now, colors, this::size));
                main.post(() -> {
                    if (g == generation && !isDestroyed()) show(s, s.pages.pageOf(anchor), false);
                });
            });
        } else {
            open(chapter, anchor, "", true);
        }
    }

    @Override void repaint() {
        measured();
        page.invalidate();
    }

    // Loading

    /** On the worker. A chapter that cannot be read says why, and the rest of the book still reads. */
    private Shown build(int index, int position, String id, Pages.Setup s) {
        Chapter c;
        try {
            c = epub.chapter(index, position, id);
            return new Shown(index, new Pages(c, s, colors, this::size));
        } catch (Throwable t) {
            c = new Chapter();
            c.failed = true;
            c.text = getString(Problem.of(t)) + "\n";
            c.units = c.to = c.text.length();
            Chapter.Block b = new Chapter.Block();
            b.to = c.text.length() - 1;
            b.size = 100;
            b.align = 2;
            c.blocks.add(b);
            return new Shown(index, new Pages(c, s, colors, this::size));
        }
    }

    private int[] size(String path) {
        int[] known = sizes.get(path);
        if (known != null) return known.length == 0 ? null : known;
        int[] found = null;
        try {
            found = Pages.bounds(epub.image(path));
        } catch (Throwable broken) {
            // Its description is shown instead.
        }
        sizes.put(path, found == null ? new int[0] : found);
        return found;
    }

    private interface Then { void with(Shown s); }

    private void load(int index, int position, String id, Then then) {
        loading = true;
        int g = generation;
        Pages.Setup s = setup;
        worker.execute(() -> {
            if (g != generation) return;
            Shown result = build(index, position, id, s);
            main.post(() -> {
                if (g != generation || isDestroyed()) return;
                loading = false;
                then.with(result);
            });
        });
    }

    /** Goes to a position of a chapter, or to the element {@code id}. */
    private void open(int index, int position, String id, boolean restoring) {
        String snippet = restoring && book.href.equals(epub.spine.get(index)) && position == book.offset ? book.snippet : "";
        load(index, position, id, s -> {
            Chapter c = s.pages.chapter;
            int at = c.anchor >= 0 ? c.anchor : Math.max(0, Math.min(position, c.units));
            // A newer version may count differently: the words say where it was.
            if (!snippet.isEmpty() && !c.snippet(at, snippet.length()).equals(snippet)) at = relocate(c, at, snippet);
            chapter = index;
            anchor = at;
            show(s, s.pages.pageOf(at), false);
        });
    }

    private int relocate(Chapter c, int at, String snippet) {
        try {
            int inside = Math.max(0, Math.min(at - c.from, c.text.length()));
            byte[] in = (inside + "\n" + snippet + "\n" + c.text).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return c.from + Integer.parseInt(Core.text(Core.POSITION, in));
        } catch (IOException | NumberFormatException lost) {
            return at;
        }
    }

    private void show(Shown s, int number, boolean turned) {
        boolean first = shown == null;
        shown = s;
        chapter = s.chapter;
        page.pages = s.pages;
        page.page = Math.max(0, Math.min(number, s.pages.count - 1));
        if (turned) anchor = s.pages.start(page.page);
        hideMessage();
        place();
        if (first) worker.execute(this::readContents);
        main.post(this::prepare);
    }

    /** The footer, the bookmark and the saved place follow the page. */
    private void place() {
        Pages p = shown.pages;
        float f = progress();
        page.percent = p.chapter.failed ? "" : percentText(f);
        page.section = section();
        page.marked = false;
        markId = -1;
        page.turned();
        String href = epub.spine.get(chapter), snippet = p.chapter.snippet(anchor, 32);
        int at = anchor, from = p.start(page.page), to = p.end(page.page) + (page.page + 1 == p.count ? 1 : 0);
        Store.Book b = book;
        int here = chapter;
        store.run(() -> {
            // A chapter that could not be read must not take the place of where one was.
            if (!p.chapter.failed) store.savePlace(b.id, href, at, snippet, f);
            long mark = store.markBetween(b.id, href, from, Math.max(to, from + 1));
            main.post(() -> {
                if (isDestroyed() || chapter != here || anchor != at) return;
                markId = mark;
                page.marked = mark >= 0;
                page.invalidate();
                refresh();
            });
        });
        refresh();
    }

    /** Near an edge of the window, the next one is laid out before it is asked for. */
    private void prepare() {
        Shown s = shown;
        if (s == null || loading || isDestroyed()) return;
        Chapter c = s.pages.chapter;
        if (page.page >= s.pages.count - 2 && ahead == null) {
            if (c.to < c.units) beside(s.chapter, c.to, true);
            else if (s.chapter + 1 < epub.spine.size()) beside(s.chapter + 1, 0, true);
        } else if (page.page < 1 && behind == null) {
            if (c.from > 0) beside(s.chapter, c.from - 1, false);
            else if (s.chapter > 0) beside(s.chapter - 1, Integer.MAX_VALUE, false);
        }
    }

    private void beside(int index, int position, boolean after) {
        int g = generation;
        Pages.Setup s = setup;
        Shown from = shown;
        worker.execute(() -> {
            if (g != generation || from != shown) return;
            Shown result = build(index, position, "", s);
            main.post(() -> {
                if (g != generation || from != shown) return;
                if (after) ahead = result;
                else behind = result;
            });
        });
    }

    // Moving

    @Override void turn(int direction) {
        Shown s = shown;
        if (s == null || loading) return;
        page.findTo = 0;
        int next = page.page + direction;
        if (next >= 0 && next < s.pages.count) {
            show(s, next, true);
            return;
        }
        Chapter c = s.pages.chapter;
        if (direction > 0) {
            boolean more = c.to < c.units;
            if (!more && s.chapter + 1 >= epub.spine.size()) return;
            behind = s;
            Shown ready = ahead;
            ahead = null;
            if (ready != null) show(ready, 0, true);
            else load(more ? s.chapter : s.chapter + 1, more ? c.to : 0, "", r -> show(r, 0, true));
        } else {
            boolean more = c.from > 0;
            if (!more && s.chapter == 0) return;
            ahead = s;
            Shown ready = behind;
            behind = null;
            if (ready != null) show(ready, ready.pages.count - 1, true);
            else load(more ? s.chapter : s.chapter - 1, more ? c.from - 1 : Integer.MAX_VALUE, "",
                    r -> show(r, r.pages.count - 1, true));
        }
    }

    private void jump(int index, int position, String id) {
        if (shown == null || loading) return;
        history.add(new int[] {chapter, anchor});
        if (history.size() > 20) history.remove(0);
        ahead = behind = null;
        open(index, position, id, false);
    }

    @Override boolean canGoBack() { return !history.isEmpty(); }

    @Override boolean goBack() {
        if (history.isEmpty() || loading) return false;
        int[] to = history.remove(history.size() - 1);
        ahead = behind = null;
        page.findTo = 0;
        open(to[0], to[1], "", false);
        catchBack(canGoBack());
        return true;
    }

    @Override boolean rtl() { return epub != null && epub.rtl; }

    @Override float progress() {
        if (shown == null) return book == null ? 0 : book.progress;
        Pages p = shown.pages;
        boolean end = chapter == epub.spine.size() - 1 && page.page == p.count - 1 && p.chapter.to == p.chapter.units;
        return end ? 1 : epub.fraction(chapter, p.chapter.units == 0 ? 0 : anchor / (float) p.chapter.units);
    }

    @Override void jumpTo(float fraction) {
        if (shown == null || loading) return;
        int index = epub.chapterAt(fraction);
        float inside = epub.inside(index, fraction);
        history.add(new int[] {chapter, anchor});
        ahead = behind = null;
        // The length of a chapter is known once it is read.
        load(index, 0, "", s -> open(index, (int) (inside * s.pages.chapter.units), "", false));
    }

    private String section() {
        String name = "";
        for (Epub.Entry e : contents) {
            int at = epub.chapterOf(e.path);
            if (at > chapter) break;
            name = e.title;
        }
        return name.isEmpty() ? book.title : name;
    }

    private void readContents() {
        List<Epub.Entry> list;
        try {
            list = epub.contents();
        } catch (Throwable broken) {
            list = new ArrayList<>();
        }
        if (list.isEmpty()) {
            for (int i = 0; i < epub.spine.size(); i++) {
                Epub.Entry e = new Epub.Entry();
                e.title = getString(R.string.section_n, i + 1);
                e.path = epub.spine.get(i);
                e.fragment = "";
                list.add(e);
            }
        }
        List<Epub.Entry> found = list;
        main.post(() -> {
            if (isDestroyed() || shown == null) return;
            contents = found;
            page.section = section();
            page.invalidate();
            refresh();
        });
    }

    @Override String where() {
        if (shown == null) return "";
        return getString(R.string.page_of, page.page + 1, shown.pages.count) + "\n" + section();
    }

    // Links

    @Override boolean tapAt(float x, float y) {
        if (shown == null || loading) return false;
        int link = shown.pages.linkAt(page.page, x - page.originX, y - page.originY, dp(14));
        Chapter.Link l = shown.pages.chapter.links.get(link);
        if (l == null) return false;
        if (l.external) {
            new Sheet(this, getString(R.string.open_link)).text(l.target).primary(getString(R.string.open), () -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(l.target)));
                } catch (ActivityNotFoundException | SecurityException none) {
                    toast(R.string.no_app);
                }
            }).show();
            return true;
        }
        int hash = l.target.lastIndexOf('#');
        int index = epub.chapterOf(l.target.substring(0, hash));
        if (index < 0) return false;
        jump(index, 0, l.target.substring(hash + 1));
        return true;
    }

    // Bookmarks

    @Override boolean marked() { return page.marked; }

    @Override void toggleMark() {
        if (shown == null || loading) return;
        Store.Book b = book;
        long existing = markId;
        String href = epub.spine.get(chapter);
        int at = shown.pages.start(page.page);
        String label = shown.pages.chapter.snippet(at, 90).replace("￼", "").trim();
        if (label.isEmpty()) label = section();
        String text = label;
        float f = progress();
        int here = anchor;
        page.marked = existing < 0;
        page.invalidate();
        store.run(() -> {
            if (existing >= 0) store.unmark(existing);
            else store.mark(b.id, href, at, text, f);
            long mark = store.markBetween(b.id, href, at, at + 1);
            main.post(() -> {
                if (!isDestroyed() && anchor == here) markId = mark;
            });
        });
    }

    // Contents and bookmarks

    @Override void openContents() { lists(0); }

    private void lists(int tab) {
        if (epub == null || shown == null) return;
        LinearLayout body = openOverlay(book.title);
        CharSequence[] names = {getString(R.string.contents), getString(R.string.bookmarks)};
        LinearLayout tabs = Ui.segments(this, names, tab, this::lists);
        tabs.setPadding(dp(16), 0, dp(16), dp(8));
        body.addView(tabs);
        if (tab == 0) {
            ListView list = list();
            int current = 0;
            for (int i = 0; i < contents.size(); i++) if (epub.chapterOf(contents.get(i).path) <= chapter) current = i;
            int now = current;
            list.setAdapter(new Rows(contents.size(), (i, row) -> {
                Epub.Entry e = contents.get(i);
                row.set(e.title, null, e.depth, i == now);
            }));
            list.setOnItemClickListener((a, v, i, id) -> {
                Epub.Entry e = contents.get(i);
                closeOverlay();
                jump(epub.chapterOf(e.path), 0, e.fragment);
            });
            list.setSelection(Math.max(0, current - 2));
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
                list.setAdapter(new Rows(marks.size(), (i, row) -> {
                    Store.Bookmark m = marks.get(i);
                    row.set(m.label, percentText(m.progress), 0, false);
                }));
                list.setOnItemClickListener((a, v, i, id) -> {
                    Store.Bookmark m = marks.get(i);
                    int index = epub.chapterOf(m.href);
                    closeOverlay();
                    if (index >= 0) jump(index, m.offset, "");
                });
                list.setOnItemLongClickListener((AdapterView<?> a, View v, int i, long id) -> {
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

    // Search

    @Override int searchUnits() { return epub == null || shown == null ? 0 : epub.spine.size(); }

    @Override List<Hit> searchIn(int unit, String query) throws IOException {
        List<Hit> found = new ArrayList<>();
        for (String line : epub.search(unit, query).split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length < 5) continue;
            Hit h = new Hit();
            h.unit = unit;
            h.position = Integer.parseInt(f[0]);
            h.length = Integer.parseInt(f[1]);
            h.place = epub.fraction(unit, 0);
            SpannableString s = new SpannableString("…" + f[2] + f[3] + f[4] + "…");
            s.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 1 + f[2].length(), 1 + f[2].length() + f[3].length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            h.text = s;
            found.add(h);
        }
        return found;
    }

    @Override void openHit(Hit h) {
        page.findFrom = h.position;
        page.findTo = h.position + h.length;
        jump(h.unit, h.position, "");
    }

    // Settings

    @Override void openSettings() {
        Sheet s = new Sheet(this, getString(R.string.reading_settings));
        s.view(label(R.string.font));
        s.view(Ui.segments(this, new CharSequence[] {getString(R.string.serif), getString(R.string.sans)}, prefs.font(), i -> {
            prefs.set("font", i);
            repaint();
        }));
        s.view(label(R.string.text_size));
        s.view(sizeStepper());
        s.view(label(R.string.margins));
        s.view(Ui.segments(this, new CharSequence[] {getString(R.string.narrow), getString(R.string.normal), getString(R.string.wide)},
                prefs.margins(), i -> {
                    prefs.set("margins", i);
                    repaint();
                }));
        s.view(label(R.string.line_spacing));
        s.view(Ui.segments(this, new CharSequence[] {getString(R.string.tight), getString(R.string.normal), getString(R.string.loose)},
                prefs.spacing(), i -> {
                    prefs.set("spacing", i);
                    repaint();
                }));
        s.view(label(R.string.alignment));
        s.view(Ui.segments(this, new CharSequence[] {getString(R.string.justified), getString(R.string.ragged)}, prefs.justify() ? 0 : 1, i -> {
            prefs.set("justify", i == 0);
            repaint();
        }));
        commonSettings(s);
        s.show();
    }

    private View sizeStepper() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView value = Ui.figure(this, String.valueOf(prefs.size()), 28);
        value.setGravity(Gravity.CENTER);
        View less = Ui.iconButton(this, R.drawable.ic_minus, getString(R.string.smaller), true, v -> step(-1, value));
        View more = Ui.iconButton(this, R.drawable.b_add, getString(R.string.larger), true, v -> step(1, value));
        row.addView(less, new LinearLayout.LayoutParams(dp(56), dp(56)));
        row.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(more, new LinearLayout.LayoutParams(dp(56), dp(56)));
        return row;
    }

    private void step(int by, TextView value) {
        int size = Math.max(Prefs.MIN_SIZE, Math.min(Prefs.MAX_SIZE, prefs.size() + by));
        prefs.set("size", size);
        value.setText(String.valueOf(size));
        repaint();
    }

    // Pictures

    /** The bitmap of a picture if it is ready; if not, it is read and the page drawn again. */
    Bitmap bitmap(String path, int width) {
        Bitmap ready = bitmaps.get(path);
        if (ready != null || !decoding.add(path)) return ready;
        worker.execute(() -> {
            Bitmap decoded = null;
            try {
                byte[] data = epub.image(path);
                if (data != null) decoded = Importer.sampled(data, Math.max(1, width));
            } catch (Throwable broken) {
                // Stays as an empty frame.
            }
            Bitmap b = decoded;
            main.post(() -> {
                // A broken one stays in the set and is not tried again.
                if (b == null || isDestroyed()) return;
                decoding.remove(path);
                bitmaps.put(path, b);
                page.invalidate();
            });
        });
        return null;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ahead = behind = null;
            bitmaps.evictAll();
            if (epub != null) worker.execute(epub::trim);
        }
    }

    @Override protected void onDestroy() {
        generation++;
        worker.execute(() -> {
            try {
                if (file != null) file.close();
            } catch (IOException ignored) { /* only read from */ }
        });
        super.onDestroy();
    }
}
