package ar.fran.bloody.gallery;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.OverScroller;

import java.util.BitSet;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.TimeZone;

import ar.fran.bloody.Ui;

/**
 * The grid of photos (with a header per day) or of albums. It draws only what is on screen and has no child views;
 * the rows come from the Blood core.
 */
final class PhotoGrid extends View {
    interface Listener {
        void open(int position);
        /** The selection changed; {@code count} 0 ends it. */
        void selected(int count);
    }

    private static final int PHOTO_CELL = 1, ALBUM_CELL = 2;

    private final Listener listener;
    private final Thumbs thumbs;
    private Library library = Library.empty();
    private int[] items = new int[0];
    private Library.Album[] albums;
    private boolean headers = true;
    private Core.Rows rows = new Core.Rows();
    private String[] titles = new String[0], albumNames = new String[0], albumCounts = new String[0];
    /** "1:23" by length in seconds, so that scrolling formats nothing. */
    private final SparseArray<String> durations = new SparseArray<>();
    private final BitSet selection = new BitSet();
    private int selected;
    private boolean selectable = true;

    private final float density;
    private final int gap, margin, between;
    private final android.graphics.drawable.Drawable heart, brokenMark;
    private int columns = 3, cell = 1, rowHeight = 1, headerHeight;
    private float photoCellDp, albumCellDp = 160;
    private int scroll;

    private final OverScroller scroller;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private float pinched = 1;
    private boolean pinching, dragging;
    private float thumbGrab;
    private long lastScroll;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF to = new RectF();
    private final Rect from = new Rect();
    private final Path mark = new Path();
    private final Runnable fade = this::invalidate;

    PhotoGrid(Context c, Listener listener) {
        super(c);
        this.listener = listener;
        thumbs = new Thumbs(c, this);
        density = getResources().getDisplayMetrics().density;
        gap = Math.max(1, Ui.dp(c, 2));
        margin = Ui.dp(c, 16);
        between = Ui.dp(c, 12);
        heart = Ui.icon(c, R.drawable.ic_heart_on, R.color.on_accent, 16);
        brokenMark = Ui.icon(c, R.drawable.ic_broken, R.color.dim, 28);
        photoCellDp = c.getSharedPreferences("grid", 0).getFloat("cell", 118);
        title.setTypeface(Ui.strong(c));
        title.setTextSize(sp(15));
        title.setColor(c.getColor(R.color.text));
        small.setTypeface(Ui.mono(c));
        small.setTextSize(sp(13));
        scroller = new OverScroller(c);
        gestures = new GestureDetector(c, new Gestures());
        pinch = new ScaleGestureDetector(c, new Pinch());
        pinch.setQuickScaleEnabled(false);
        setFocusable(true);
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    Thumbs thumbs() {
        return thumbs;
    }

    // ---- content ----

    void showItems(Library library, int[] items, boolean headers, boolean keepPlace) {
        long anchor = keepPlace && albums == null ? firstVisibleId() : -1;
        HashSet<Long> chosen = new HashSet<>();
        if (keepPlace) for (int i : selection()) chosen.add(this.library.id[i]);
        this.library = library;
        this.items = items;
        this.headers = headers;
        albums = null;
        selection.clear();
        if (!chosen.isEmpty()) {
            for (int i = 0; i < items.length; i++) if (chosen.contains(library.id[items[i]])) selection.set(i);
        }
        boolean had = selected > 0;
        selected = selection.cardinality();
        if (had) listener.selected(selected);
        relayout();
        scroll = 0;
        if (anchor >= 0) scrollToId(anchor);
        changed();
    }

    void showAlbums(Library library, Library.Album[] list, boolean keepPlace) {
        this.library = library;
        albums = list;
        items = new int[0];
        clearSelection();
        relayout();
        if (!keepPlace) scroll = 0;
        scroll = clamp(scroll);
        changed();
    }

    private void changed() {
        scroller.forceFinished(true);
        invalidate();
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    int count() {
        return albums != null ? albums.length : items.length;
    }

    /** Index in the library of the item at a position of the grid. */
    int item(int position) {
        return items[position];
    }

    int[] items() {
        return items;
    }

    Library.Album album(int position) {
        return albums[position];
    }

    long firstVisibleId() {
        if (albums != null || items.length == 0 || rows.value.length == 0) return -1;
        int r = rows.rowAt(scroll);
        while (r < rows.value.length && rows.value[r] < 0) r++;
        return r < rows.value.length && scroll > 0 ? library.id[items[rows.value[r]]] : -1;
    }

    /** Asked before the grid had a size: done when it gets one. */
    private long pendingId = -1;

    void scrollToId(long id) {
        if (rows.value.length == 0) {
            pendingId = id;
            return;
        }
        for (int i = 0; i < items.length; i++) {
            if (library.id[items[i]] != id) continue;
            scroll = clamp(rows.top[rows.rowOf(i)]);
            invalidate();
            return;
        }
    }

    /** Scrolls so that a position is on screen, after the viewer moved to it. */
    void reveal(int position) {
        if (position < 0 || position >= count() || rows.value.length == 0) return;
        int top = rows.top[rows.rowOf(position)];
        if (top < scroll) scroll = clamp(top - headerHeight);
        else if (top + rowHeight > scroll + getHeight()) scroll = clamp(top + rowHeight - getHeight());
        invalidate();
    }

    // ---- layout ----

    private void relayout() {
        int width = getWidth();
        if (width == 0) return;
        float dp = width / density;
        if (albums != null) {
            columns = Math.max(2, Math.round(dp / albumCellDp));
            cell = (width - 2 * margin - (columns - 1) * between) / columns;
            headerHeight = 0;
            rowHeight = cell + (int) (title.getFontSpacing() + small.getFontSpacing()) + margin + between / 2;
            rows = Core.layout(columns, rowHeight, 0, null, albums.length);
        } else {
            columns = Math.max(2, Math.min(Math.round(dp / photoCellDp), maxColumns(dp)));
            cell = (width - (columns - 1) * gap) / columns;
            rowHeight = cell + gap;
            headerHeight = headers ? (int) (title.getFontSpacing() + 24 * density) : 0;
            int[] days = new int[items.length];
            for (int i = 0; i < items.length; i++) days[i] = library.day[items[i]];
            rows = Core.layout(columns, rowHeight, headerHeight, days, items.length);
        }
        titles = new String[rows.sectionDate.length];
        int n = albums == null ? 0 : albums.length;
        albumNames = new String[n];
        albumCounts = new String[n];
    }

    private static int maxColumns(float dp) {
        return Math.max(3, (int) (dp / 52));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        long anchor = w != oldW ? firstVisibleId() : -1;
        if (w != oldW) relayout();
        if (anchor < 0) anchor = pendingId;
        if (anchor >= 0 && rows.value.length > 0) {
            pendingId = -1;
            scrollToId(anchor);
        }
        scroll = clamp(scroll);
    }

    private int limit() {
        return Math.max(0, rows.height - getHeight());
    }

    private int clamp(int y) {
        return Math.max(0, Math.min(y, limit()));
    }

    /** Position under a point, or -1. Headers answer -2 - section. */
    private int at(float x, float y) {
        if (rows.value.length == 0) return -1;
        int at = (int) y + scroll;
        if (at >= rows.height) return -1;
        int r = rows.rowAt(at);
        int v = rows.value[r];
        if (v < 0) return -2 - (v & ~Core.HEADER);
        int column = albums != null ? Math.max(0, (int) ((x - margin) / (cell + between))) : (int) (x / (cell + gap));
        int p = v + Math.min(column, columns - 1);
        return p < rows.end(r) ? p : -1;
    }

    private boolean place(int position, RectF into) {
        if (rows.value.length == 0) return false;
        int r = rows.rowOf(position);
        place(position, position - rows.value[r], rows.top[r], into);
        return true;
    }

    private void place(int position, int column, int top, RectF into) {
        float x = albums != null ? margin + column * (cell + between) : column * (cell + gap);
        float y = top - scroll;
        into.set(x, y, x + cell, y + rowHeight - (albums != null ? 0 : gap));
    }

    // ---- selection ----

    void setSelectable(boolean on) {
        selectable = on;
    }

    boolean isSelected(int position) {
        return selection.get(position);
    }

    /** Library indices of the selected items. */
    int[] selection() {
        int[] r = new int[selected];
        int n = 0;
        for (int i = selection.nextSetBit(0); i >= 0 && n < r.length; i = selection.nextSetBit(i + 1)) r[n++] = items[i];
        return r;
    }

    void clearSelection() {
        selection.clear();
        if (selected == 0) return;
        selected = 0;
        invalidate();
        listener.selected(0);
    }

    void selectAll() {
        if (albums != null || !selectable || items.length == 0) return;
        selection.set(0, items.length);
        report();
    }

    private void toggle(int position) {
        selection.flip(position);
        report();
    }

    private void toggleSection(int section) {
        int start = rows.sectionFirst[section];
        int end = section + 1 < rows.sectionFirst.length ? rows.sectionFirst[section + 1] : items.length;
        boolean on = selection.nextClearBit(start) < end;
        selection.set(start, end, on);
        report();
    }

    private void report() {
        selected = selection.cardinality();
        invalidate();
        listener.selected(selected);
    }

    // ---- drawing ----

    private Calendar date(int yyyymmdd) {
        Calendar c = new GregorianCalendar(TimeZone.getDefault());
        c.clear();
        c.set(yyyymmdd / 10000, yyyymmdd / 100 % 100 - 1, yyyymmdd % 100, 12, 0);
        return c;
    }

    private String dayTitle(int section) {
        if (titles[section] != null) return titles[section];
        long when = date(rows.sectionDate[section]).getTimeInMillis();
        if (DateUtils.isToday(when)) return titles[section] = getContext().getString(R.string.today);
        if (DateUtils.isToday(when + DateUtils.DAY_IN_MILLIS)) return titles[section] = getContext().getString(R.string.yesterday);
        return titles[section] = DateUtils.formatDateTime(getContext(), when,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY);
    }

    private String month(int section) {
        Locale l = getResources().getConfiguration().getLocales().get(0);
        return DateFormat.format(DateFormat.getBestDateTimePattern(l, "MMMy"), date(rows.sectionDate[section])).toString();
    }

    static String time(int ms) {
        int s = (ms + 500) / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    @Override protected void onDraw(Canvas canvas) {
        thumbs.begin();
        if (rows.value.length > 0) {
            // Bottom up: the thumbnails asked for last load first, so the top of the screen fills first.
            for (int r = rows.rowAt(scroll + getHeight() - 1), first = rows.rowAt(scroll); r >= first; r--) {
                int v = rows.value[r];
                if (v < 0) {
                    String s = dayTitle(v & ~Core.HEADER);
                    title.setColor(getContext().getColor(R.color.text));
                    canvas.drawText(s, 12 * density, rows.top[r] - scroll + headerHeight - 10 * density, title);
                } else {
                    for (int p = rows.end(r) - 1; p >= v; p--) {
                        place(p, p - v, rows.top[r], to);
                        if (albums != null) drawAlbum(canvas, p);
                        else drawItem(canvas, p);
                    }
                }
            }
        }
        thumbs.end();
        drawScroller(canvas);
    }

    private void picture(Canvas canvas, int index, RectF into, float corner) {
        boolean video = library.video(index);
        Bitmap b = thumbs.get(library.id[index], video, cell);
        if (b == null) {
            paint.setColor(getContext().getColor(R.color.surface_high));
            canvas.drawRoundRect(into, corner, corner, paint);
            if (thumbs.broken(library.id[index])) mark(canvas, brokenMark, into.centerX(), into.centerY());
        } else if (corner == 0) {
            from.set(0, 0, b.getWidth(), b.getHeight());
            canvas.drawBitmap(b, from, into, paint);
        } else {
            canvas.save();
            mark.rewind();
            mark.addRoundRect(into, corner, corner, Path.Direction.CW);
            canvas.clipPath(mark);
            from.set(0, 0, b.getWidth(), b.getHeight());
            canvas.drawBitmap(b, from, into, paint);
            canvas.restore();
        }
    }

    private static void mark(Canvas canvas, android.graphics.drawable.Drawable d, float cx, float cy) {
        canvas.save();
        canvas.translate(cx - d.getBounds().width() / 2f, cy - d.getBounds().height() / 2f);
        d.draw(canvas);
        canvas.restore();
    }

    private void drawItem(Canvas canvas, int p) {
        int i = items[p];
        boolean chosen = selection.get(p);
        if (chosen) {
            paint.setColor(getContext().getColor(R.color.surface_high));
            canvas.drawRect(to, paint);
            to.inset(10 * density, 10 * density);
        }
        picture(canvas, i, to, chosen ? 8 * density : 0);
        float pad = 6 * density;
        if (library.video(i)) {
            int seconds = (library.duration[i] + 500) / 1000;
            String d = durations.get(seconds);
            if (d == null) durations.put(seconds, d = time(library.duration[i]));
            small.setColor(0xFFFFFFFF);
            small.setShadowLayer(3 * density, 0, 0, 0xFF000000);
            float x = to.right - pad - small.measureText(d);
            canvas.drawText(d, x, to.bottom - pad, small);
            triangle(canvas, x - 11 * density, to.bottom - pad - small.getTextSize() * 0.35f, 4.5f * density, 0xFFFFFFFF);
            small.clearShadowLayer();
        }
        if ((library.flags[i] & Library.FAVOURITE) != 0) mark(canvas, heart, to.left + pad + 8 * density, to.bottom - pad - 8 * density);
        if (selected > 0) {
            float cx = to.left + 14 * density, cy = to.top + 14 * density;
            paint.setColor(chosen ? getContext().getColor(R.color.accent) : 0x66000000);
            canvas.drawCircle(cx, cy, 10 * density, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * density);
            paint.setColor(0xFFFFFFFF);
            if (chosen) {
                mark.rewind();
                mark.moveTo(cx - 5 * density, cy);
                mark.lineTo(cx - density, cy + 4 * density);
                mark.lineTo(cx + 5 * density, cy - 3 * density);
                canvas.drawPath(mark, paint);
            } else {
                canvas.drawCircle(cx, cy, 10 * density, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void triangle(Canvas canvas, float x, float y, float r, int color) {
        mark.rewind();
        mark.moveTo(x, y - r);
        mark.lineTo(x + r * 1.5f, y);
        mark.lineTo(x, y + r);
        mark.close();
        paint.setColor(color);
        canvas.drawPath(mark, paint);
    }

    private void drawAlbum(Canvas canvas, int p) {
        Library.Album a = albums[p];
        float x = to.left, y = to.top;
        to.bottom = y + cell;
        picture(canvas, a.first, to, 14 * density);
        float line = y + cell + 8 * density - title.ascent();
        title.setColor(getContext().getColor(R.color.text));
        if (albumNames[p] == null) {
            albumNames[p] = TextUtils.ellipsize(a.name, title, cell, TextUtils.TruncateAt.END).toString();
            albumCounts[p] = String.valueOf(a.count);
        }
        canvas.drawText(albumNames[p], x, line, title);
        small.setColor(getContext().getColor(R.color.text_dim));
        canvas.drawText(albumCounts[p], x, line + title.descent() - small.ascent(), small);
    }

    private float thumbTop() {
        float h = 48 * density;
        return (getHeight() - h) * scroll / (float) Math.max(1, limit());
    }

    private boolean scrollable() {
        return rows.height > getHeight() * 3;
    }

    private void drawScroller(Canvas canvas) {
        long since = System.currentTimeMillis() - lastScroll;
        if (!scrollable() || (!dragging && since > 1500)) return;
        float h = 48 * density, top = thumbTop(), right = getWidth() - 3 * density;
        paint.setColor(getContext().getColor(dragging ? R.color.accent : R.color.text_dim));
        to.set(right - (dragging ? 8 : 5) * density, top, right, top + h);
        canvas.drawRoundRect(to, 4 * density, 4 * density, paint);
        if (dragging && headers && albums == null && rows.sectionDate.length > 0) {
            int row = rows.rowAt(scroll);
            String m = month(rows.section(row));
            float w = title.measureText(m) + 32 * density, bh = title.getFontSpacing() + 20 * density;
            float y = Math.max(8 * density, Math.min(top + h / 2 - bh / 2, getHeight() - bh - 8 * density));
            to.set(getWidth() - 40 * density - w, y, getWidth() - 40 * density, y + bh);
            paint.setColor(getContext().getColor(R.color.accent));
            canvas.drawRoundRect(to, bh / 2, bh / 2, paint);
            title.setColor(getContext().getColor(R.color.on_accent));
            canvas.drawText(m, to.left + 16 * density, to.centerY() - (title.ascent() + title.descent()) / 2, title);
        }
        if (!dragging) {
            removeCallbacks(fade);
            postDelayed(fade, 1600 - since);
        }
    }

    // ---- touch ----

    private void scrollBy(int dy) {
        int next = clamp(scroll + dy);
        if (next == scroll) return;
        scroll = next;
        lastScroll = System.currentTimeMillis();
        invalidate();
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scroll = clamp(scroller.getCurrY());
            lastScroll = System.currentTimeMillis();
            postInvalidateOnAnimation();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pinching = false;
            float top = thumbTop();
            boolean shown = System.currentTimeMillis() - lastScroll < 1500;
            if (scrollable() && shown && e.getX() > getWidth() - 32 * density
                    && e.getY() > top - 16 * density && e.getY() < top + 64 * density) {
                scroller.forceFinished(true);
                dragging = true;
                thumbGrab = e.getY() - top;
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            }
        }
        if (dragging) {
            if (action == MotionEvent.ACTION_MOVE) {
                float part = (e.getY() - thumbGrab) / Math.max(1, getHeight() - 48 * density);
                scrollBy(Math.round(Math.max(0, Math.min(1, part)) * limit()) - scroll);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                lastScroll = System.currentTimeMillis();
                invalidate();
            }
            return true;
        }
        pinch.onTouchEvent(e);
        if (e.getPointerCount() > 1 && !pinching) {
            pinching = true;
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            gestures.onTouchEvent(cancel);
            cancel.recycle();
        }
        if (!pinching) gestures.onTouchEvent(e);
        return true;
    }

    private final class Gestures extends GestureDetector.SimpleOnGestureListener {
        @Override public boolean onDown(MotionEvent e) {
            scroller.forceFinished(true);
            return true;
        }

        @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
            PhotoGrid.this.scrollBy(Math.round(dy));
            return true;
        }

        @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
            scroller.fling(0, scroll, 0, (int) -vy, 0, 0, 0, limit());
            postInvalidateOnAnimation();
            return true;
        }

        @Override public boolean onSingleTapUp(MotionEvent e) {
            tap(at(e.getX(), e.getY()));
            return true;
        }

        @Override public void onLongPress(MotionEvent e) {
            hold(at(e.getX(), e.getY()));
        }
    }

    private void tap(int p) {
        if (p == -1) return;
        if (p < -1) {
            if (selected > 0) toggleSection(-2 - p);
        } else if (selected > 0) {
            toggle(p);
        } else {
            listener.open(p);
        }
    }

    private void hold(int p) {
        if (!selectable || albums != null || p == -1) return;
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        if (p < -1) toggleSection(-2 - p);
        else toggle(p);
    }

    /** Starts a selection without a long press, for pickers. */
    void pick(int position) {
        toggle(position);
    }

    private final class Pinch extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override public boolean onScaleBegin(ScaleGestureDetector d) {
            pinched = 1;
            return albums == null;
        }

        @Override public boolean onScale(ScaleGestureDetector d) {
            pinched *= d.getScaleFactor();
            int next = pinched > 1.25f ? columns - 1 : pinched < 0.8f ? columns + 1 : columns;
            if (next != columns) {
                setColumns(next, d.getFocusX(), d.getFocusY());
                pinched = 1;
            }
            return true;
        }
    }

    private void setColumns(int next, float fx, float fy) {
        float dp = getWidth() / density;
        if (next < 2 || next > maxColumns(dp)) return;
        int p = at(fx, fy);
        photoCellDp = dp / next;
        getContext().getSharedPreferences("grid", 0).edit().putFloat("cell", photoCellDp).apply();
        relayout();
        // The photo under the fingers stays under them.
        if (p >= 0) scroll = clamp(Math.round(rows.top[rows.rowOf(p)] + rowHeight / 2f - fy));
        else scroll = clamp(scroll);
        invalidate();
    }

    // ---- accessibility: every visible cell is a node ----

    private final AccessibilityNodeProvider nodes = new AccessibilityNodeProvider() {
        @Override public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            if (id == HOST_VIEW_ID) {
                AccessibilityNodeInfo host = AccessibilityNodeInfo.obtain(PhotoGrid.this);
                onInitializeAccessibilityNodeInfo(host);
                host.setScrollable(limit() > 0);
                host.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                host.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                if (rows.value.length > 0) {
                    for (int r = rows.rowAt(scroll); r < rows.value.length && rows.top[r] < scroll + getHeight(); r++) {
                        if (rows.value[r] < 0) continue;
                        for (int p = rows.value[r], end = rows.end(r); p < end; p++) host.addChild(PhotoGrid.this, p);
                    }
                }
                return host;
            }
            if (id < 0 || id >= count() || !place(id, to)) return null;
            AccessibilityNodeInfo n = AccessibilityNodeInfo.obtain(PhotoGrid.this, id);
            n.setParent(PhotoGrid.this);
            n.setPackageName(getContext().getPackageName());
            n.setClassName("android.widget.Button");
            n.setContentDescription(describe(id));
            int[] on = new int[2];
            getLocationOnScreen(on);
            Rect b = new Rect((int) to.left, (int) to.top, (int) to.right, (int) to.bottom);
            b.offset(on[0], on[1]);
            n.setBoundsInScreen(b);
            n.setVisibleToUser(true);
            n.setEnabled(true);
            n.setClickable(true);
            n.addAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (albums == null) {
                n.setLongClickable(true);
                n.addAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
                n.setCheckable(selected > 0);
                n.setChecked(selection.get(id));
            }
            return n;
        }

        @Override public boolean performAction(int id, int action, Bundle args) {
            if (id == HOST_VIEW_ID) {
                if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) PhotoGrid.this.scrollBy(getHeight() * 3 / 4);
                else if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) PhotoGrid.this.scrollBy(-getHeight() * 3 / 4);
                else return false;
                return true;
            }
            if (id >= count()) return false;
            if (action == AccessibilityNodeInfo.ACTION_CLICK) tap(id);
            else if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK) hold(id);
            else return false;
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            return true;
        }
    };

    private String describe(int p) {
        if (albums != null) return albums[p].name + ", " + albums[p].count;
        int i = items[p];
        return getContext().getString(library.video(i) ? R.string.video : R.string.photo) + ", "
                + DateUtils.formatDateTime(getContext(), library.time[i],
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_YEAR);
    }

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return nodes;
    }
}
