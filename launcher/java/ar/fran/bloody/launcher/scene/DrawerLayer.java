package ar.fran.bloody.launcher.scene;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ar.fran.bloody.launcher.R;
import ar.fran.bloody.launcher.anim.Animator;
import ar.fran.bloody.launcher.data.AppEntry;
import ar.fran.bloody.launcher.data.Index;
import ar.fran.bloody.launcher.util.Glyphs;
import ar.fran.bloody.launcher.util.Theme;
import ar.fran.bloody.launcher.util.Typography;

/**
 * The drawer: search, the A-Z list with a header per letter, the letter index and a giant letter behind while it is
 * scrubbed. The list is recorded once per change and scrolling only moves its node.
 *
 * Nothing is made until the drawer is first opened, neither the list nor the bitmap of icons, and {@link #release}
 * gives it all back when the system is short of memory.
 */
public final class DrawerLayer extends Layer {
    /** Asks for the icons of these apps in one bitmap; the answer arrives in {@link #setAtlas}. */
    public interface Source {
        void atlas(List<String> keys, int cell, int cols);
    }

    private static final String LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int LETTER_COUNT = 27;

    private final Context context;
    private final Animator animator;
    private final Source source;
    private final RenderNode bg = new RenderNode("drawer.bg");
    private final RenderNode search = new RenderNode("drawer.search");
    private final RenderNode viewport = new RenderNode("drawer.viewport");
    private final RenderNode list = new RenderNode("drawer.list");
    private final RenderNode index = new RenderNode("drawer.index");
    private final RenderNode big = new RenderNode("drawer.big");
    private final Paint label, header, letter, bigPaint, query, fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            iconPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG), stroke = Glyphs.strokePaint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final RectF searchRect = new RectF();

    private List<AppEntry> apps = Collections.emptyList();
    private Map<String, String> renames = Collections.emptyMap();
    private Set<String> hidden = Collections.emptySet();
    private long[] weights = new long[0];
    private Map<String, Integer> dots = Collections.emptyMap();
    private boolean showIcons = true;
    private Theme theme;
    private Index names;

    /** Each row: the app's place in {@link #apps}, or -(letter + 1) for a header; and its top. */
    private int[] rowApp = new int[0];
    private float[] rowY = new float[0];
    private int rows;
    private final float[] letterY = new float[LETTER_COUNT];
    private final boolean[] letterPresent = new boolean[LETTER_COUNT];

    private Bitmap atlas;
    private int atlasCols, atlasCell;
    /** Keys in the order of the atlas cells, and whether an answer is pending. */
    private List<String> atlasKeys = Collections.emptyList();
    private boolean atlasAsked;

    private String q = "";
    private float viewTop, viewBottom, insetTop, insetBottom, content, scroll, x0, indexX;
    private int bigLetter = -1;
    /** The background behind already is the drawer's own color. */
    private boolean backed;
    /** Built; and on screen (or on its way), so that changes must be recorded now rather than at the next opening. */
    private boolean live, shown, stale;

    public DrawerLayer(Context context, Animator animator, Source source) {
        super("drawer");
        this.context = context;
        this.animator = animator;
        this.source = source;
        for (RenderNode n : new RenderNode[] {bg, search, viewport, list, index, big}) n.setHasOverlappingRendering(false);
        viewport.setClipToBounds(true);
        big.setAlpha(0f);
        label = Typography.paint(context, 22, 300, false);
        header = Typography.paint(context, 14, 400, false);
        letter = Typography.paint(context, 12, 400, false);
        letter.setTextAlign(Paint.Align.CENTER);
        bigPaint = Typography.paint(context, 360, 200, false);
        bigPaint.setTextAlign(Paint.Align.RIGHT);
        query = Typography.paint(context, 22, 300, false);
    }

    public void setTheme(Theme t) {
        theme = t;
        label.setColor(t.text);
        header.setColor(t.accent);
        query.setColor(t.text);
        bigPaint.setColor(t.text);
        if (live) recordAll();
    }

    public void setData(List<AppEntry> apps, Map<String, String> renames, Set<String> hidden, boolean showIcons) {
        this.apps = apps;
        this.renames = renames;
        this.hidden = hidden;
        this.showIcons = showIcons;
        names = null;
        if (weights.length != apps.size()) weights = new long[apps.size()];
        List<String> keys = new ArrayList<>(apps.size());
        for (AppEntry e : apps) keys.add(e.key);
        if (!keys.equals(atlasKeys) || !showIcons) {
            atlasKeys = keys;
            dropAtlas();
        }
        if (live) rebuild();
    }

    /** Icons changed under the same names: after an update. */
    public void dropAtlas() {
        // Freed now, not at some later garbage collection: it is megabytes of graphics memory, and until then each new
        // one would add to the last. A list already recorded with it keeps it alive for as long as it is drawn.
        if (atlas != null) atlas.recycle();
        atlas = null;
        atlasAsked = false;
    }

    public void setAtlas(List<String> keys, Bitmap b, int cell, int cols) {
        if (!live || !keys.equals(atlasKeys)) {
            b.recycle();
            return;
        }
        Bitmap old = atlas;
        atlas = b;
        atlasCell = cell;
        atlasCols = cols;
        recordList();
        if (old != null && old != b) old.recycle();
        invalidate();
    }

    /** Use of each app, in the order of the apps: search shows the most used first among equal matches. */
    public void setWeights(long[] w) {
        if (Arrays.equals(w, weights)) return;
        weights = w;
        names = null;
    }

    public void setDots(Map<String, Integer> dots) {
        if (dots.equals(this.dots)) return;
        this.dots = dots;
        if (shown) recordList();
        else stale = true;
    }

    /** Builds what is missing; call before the drawer comes into view. */
    public void open() {
        shown = true;
        if (!live) {
            live = true;
            stale = false;
            rebuild();
        } else if (stale || !list.hasDisplayList()) {
            stale = false;
            recordAll();
        }
        askAtlas();
    }

    public void close() {
        shown = false;
    }

    /**
     * While the open drawer rests over a plain background of the same color, its own full-screen veil changes no pixel:
     * leaving it out saves the GPU one pass over the whole screen in every frame of scrolling.
     */
    public void setBacked(boolean on) {
        if (backed == on) return;
        backed = on;
        bg.setAlpha(on ? 0f : 1f);
    }

    /** Frees the list and the icons; the next opening makes them again. */
    public void release() {
        if (shown || !live) return;
        live = false;
        for (RenderNode n : new RenderNode[] {bg, search, viewport, list, index, big}) n.discardDisplayList();
        dropAtlas();
        names = null;
        rowApp = new int[0];
        rowY = new float[0];
        rows = 0;
        invalidate();
    }

    private void askAtlas() {
        if (!live || !showIcons || atlas != null || atlasAsked || apps.isEmpty() || s <= 0 || w == 0) return;
        atlasAsked = true;
        // Near square, so that hundreds of apps stay within the largest texture a GPU takes.
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(apps.size())));
        source.atlas(atlasKeys, Math.round(44 * s), cols);
    }

    public void setInsets(float top, float bottom) {
        if (top == insetTop && bottom == insetBottom) return;
        insetTop = top;
        insetBottom = bottom;
        if (live) recordAll();
    }

    public void setQuery(String q) {
        this.q = q;
        scroll = 0;
        if (live) rebuild();
    }

    public String query() {
        return q;
    }

    public String name(AppEntry e) {
        String n = renames.get(e.key);
        return n != null ? n : e.label;
    }

    /** The first app of the list: Enter opens it. */
    public AppEntry first() {
        for (int i = 0; i < rows; i++) if (rowApp[i] >= 0) return apps.get(rowApp[i]);
        return null;
    }

    @Override
    protected void onSizeChanged() {
        dropAtlas();
        if (!live) return;
        rebuild();
        askAtlas();
    }

    @Override
    protected void onRestore() {
        if (live && !list.hasDisplayList()) recordAll();
    }

    private Index names() {
        if (names == null) {
            String[] all = new String[apps.size()];
            for (int i = 0; i < all.length; i++) all[i] = name(apps.get(i));
            names = new Index(all, weights);
        }
        return names;
    }

    private void rebuild() {
        // The paints are made before the density is known.
        label.setTextSize(22 * s);
        header.setTextSize(14 * s);
        query.setTextSize(22 * s);
        rows = 0;
        Arrays.fill(letterPresent, false);
        Index n = names();
        int count = n.order.length;
        if (rowApp.length < count + LETTER_COUNT) {
            rowApp = new int[count + LETTER_COUNT];
            rowY = new float[count + LETTER_COUNT];
        }
        boolean all = q.trim().isEmpty();
        float y = 0;
        if (all) {
            int last = -1;
            for (int place = 0; place < count; place++) {
                int i = n.order[place];
                if (hidden.contains(apps.get(i).key)) continue;
                int l = n.letters[place];
                if (l != last) {
                    last = l;
                    letterPresent[l] = true;
                    letterY[l] = y;
                    rowApp[rows] = -(l + 1);
                    rowY[rows++] = y;
                    y += 34 * s;
                }
                rowApp[rows] = i;
                rowY[rows++] = y;
                y += 60 * s;
            }
        } else {
            // Search also finds hidden apps, drawn faint.
            for (int place : n.search(q)) {
                rowApp[rows] = n.order[place];
                rowY[rows++] = y;
                y += 60 * s;
            }
        }
        content = y + 16 * s;
        recordAll();
    }

    // --- Geometry and touches ---

    public boolean inSearch(float x, float y) {
        return searchRect.contains(x, y - node.getTranslationY());
    }

    public boolean inIndex(float x, float y) {
        return x >= indexX - 8 * s && y >= viewTop && y <= viewBottom;
    }

    /** The app under the finger, or null. */
    public AppEntry appAt(float x, float y) {
        if (y < viewTop || y > viewBottom || x > indexX - 8 * s) return null;
        float ly = y - viewTop + scroll;
        for (int i = rows - 1; i >= 0; i--) {
            if (ly >= rowY[i]) return rowApp[i] >= 0 && ly < rowY[i] + 60 * s ? apps.get(rowApp[i]) : null;
        }
        return null;
    }

    public boolean atTop() {
        return scroll <= 0.5f;
    }

    public float maxScroll() {
        return Math.max(0, content - (viewBottom - viewTop));
    }

    public void scrollBy(float dy) {
        setScroll(scroll + dy);
    }

    public void setScroll(float v) {
        scroll = Math.max(0, Math.min(maxScroll(), v));
        list.setTranslationY(-scroll);
    }

    public float scroll() {
        return scroll;
    }

    /** A drag over the index jumps to the letter and shows it huge behind. */
    public void scrub(float y) {
        int n = presentCount();
        if (n == 0) return;
        float t = (y - viewTop) / (viewBottom - viewTop);
        int k = Math.max(0, Math.min(n - 1, (int) (t * n)));
        int l = 0;
        while (l < LETTER_COUNT - 1 && !(letterPresent[l] && k-- == 0)) l++;
        setScroll(letterY[l]);
        if (l != bigLetter) {
            bigLetter = l;
            recordBig();
            recordIndex();
        }
        animator.animate(big, Animator.ALPHA, 0.12f, 120);
    }

    public void scrubEnd() {
        animator.animate(big, Animator.ALPHA, 0f, 400);
    }

    private int presentCount() {
        int n = 0;
        for (boolean b : letterPresent) if (b) n++;
        return n;
    }

    // --- Recording ---

    @Override
    protected void record(RecordingCanvas c) {
        if (!live) return;
        c.drawRenderNode(bg);
        c.drawRenderNode(big);
        c.drawRenderNode(search);
        c.drawRenderNode(viewport);
        c.drawRenderNode(index);
    }

    private void recordAll() {
        if (w == 0 || theme == null) return;
        x0 = (Math.min(w, h) < 360 * s ? 24 : 40) * s;
        indexX = w - 26 * s;
        float sTop = insetTop + 24 * s;
        searchRect.set(x0, sTop, w - x0, sTop + 60 * s);
        viewTop = searchRect.bottom + 12 * s;
        viewBottom = h - insetBottom;
        for (RenderNode n : new RenderNode[] {bg, search, index, big}) n.setPosition(0, 0, w, h);
        record(bg, w, h, c -> c.drawColor(Theme.alpha(theme.bg, 0.94f)));
        recordSearch();
        viewport.setPosition(0, (int) viewTop, w, (int) viewBottom);
        recordList();
        recordIndex();
        recordBig();
        setScroll(scroll);
        invalidate();
    }

    private void recordSearch() {
        record(search, w, h, c -> {
            fill.setColor(theme.fieldBg);
            float r = searchRect.height() / 2;
            c.drawRoundRect(searchRect, r, r, fill);
            stroke.setColor(theme.textSecondary);
            Glyphs.draw(c, Glyphs.SEARCH, searchRect.left + 32 * s, searchRect.centerY(), 22 * s, fill, stroke);
            float tx = searchRect.left + 58 * s, by = searchRect.centerY() + 8 * s;
            if (q.isEmpty()) {
                query.setColor(theme.textSecondary);
                c.drawText(context.getString(R.string.search_apps), tx, by, query);
                query.setColor(theme.text);
            } else {
                c.drawText(q, tx, by, query);
                float cx = tx + query.measureText(q) + 3 * s;
                fill.setColor(theme.accent);
                c.drawRect(cx, by - 22 * s, cx + 2 * s, by + 4 * s, fill);
            }
        });
    }

    private void recordList() {
        if (!live || w == 0 || theme == null) return;
        int lw = w, lh = (int) Math.max(1, content);
        list.setPosition(0, 0, lw, lh);
        float ic = showIcons ? 44 * s : 0;
        record(list, lw, lh, c -> {
            for (int i = 0; i < rows; i++) {
                float y = rowY[i];
                if (rowApp[i] < 0) {
                    int l = -rowApp[i] - 1;
                    c.drawText(LETTERS, l, l + 1, x0, y + 26 * s, header);
                    continue;
                }
                int a = rowApp[i];
                AppEntry e = apps.get(a);
                float x = x0;
                if (ic > 0) {
                    if (atlas != null) {
                        int ax = a % atlasCols * atlasCell, ay = a / atlasCols * atlasCell;
                        src.set(ax, ay, ax + atlasCell, ay + atlasCell);
                        dst.set(x, y + 8 * s, x + ic, y + 8 * s + ic);
                        c.drawBitmap(atlas, src, dst, iconPaint);
                    }
                    x += ic + 16 * s;
                }
                int count = dots.getOrDefault(e.dotKey, 0);
                label.setAlpha(hidden.contains(e.key) ? 120 : 255);
                String shownName = HomeLayer.ellipsize(name(e), label, indexX - 24 * s - x - (count > 0 ? 20 * s : 0));
                c.drawText(shownName, x, y + 38 * s, label);
                label.setAlpha(255);
                if (count > 0) {
                    fill.setColor(theme.dot);
                    c.drawCircle(x + label.measureText(shownName) + 12 * s, y + 24 * s, 4.5f * s, fill);
                }
            }
        });
        record(viewport, w, Math.max(1, (int) (viewBottom - viewTop)), c -> c.drawRenderNode(list));
    }

    private void recordIndex() {
        record(index, w, h, c -> {
            int n = presentCount();
            if (n == 0 || !q.trim().isEmpty()) return;
            float step = (viewBottom - viewTop - 24 * s) / n;
            float y = viewTop + 12 * s + step / 2;
            for (int i = 0; i < LETTER_COUNT; i++) {
                if (!letterPresent[i]) continue;
                boolean on = i == bigLetter;
                letter.setColor(on ? theme.accent : theme.textSecondary);
                letter.setTextSize((on ? 17 : 12) * s);
                c.drawText(LETTERS, i, i + 1, indexX, y + 4 * s, letter);
                y += step;
            }
        });
    }

    private void recordBig() {
        bigPaint.setTextSize(360 * s);
        record(big, w, h, c -> {
            if (bigLetter >= 0) c.drawText(LETTERS, bigLetter, bigLetter + 1, w - 60 * s, viewTop + 340 * s, bigPaint);
        });
    }
}
