package ar.fran.bloody.gallery;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Size;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.OverScroller;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The picture on screen and its two neighbours: swipe between them, pinch and double-tap to zoom, drag down to close.
 * Pictures are decoded at screen size; when zoomed, only the visible part is decoded again, sharp.
 */
final class PhotoView extends View {
    interface Listener {
        int count();
        Media get(int position);
        void moved(int position);
        void tapped();
        void play();
        /** How far down the picture is being dragged, 0..1; 1 closes. */
        void dragged(float part);
        void dismiss();
    }

    private static final class Slot {
        int position = -1;
        volatile Media media;
        volatile Drawable drawable;
        boolean loading;
        /** Size of the whole picture as shown, after its orientation. */
        int width, height;
        /** Pieces can be decoded from it. */
        boolean tiled;
    }

    private final Listener listener;
    private final ContentResolver resolver;
    private final boolean lowMemory;
    private final float density;
    private Slot previous = new Slot(), current = new Slot(), next = new Slot();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();

    private final Core.Zoom zoom = new Core.Zoom();
    private float pageX, dragY;
    private static final int NONE = 0, PAN = 1, PAGE = 2, CLOSE = 3;
    private int mode;
    private boolean scaled;
    private ValueAnimator animator;
    private final OverScroller fling;
    private int flingX, flingY;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;

    private Bitmap tile;
    private final Matrix tileMatrix = new Matrix();
    /** The tile's place in the whole picture, and how it is turned. */
    private final RectF tileAt = new RectF();
    private int tileMirrored, tileTurns, tileRequest;
    private BitmapRegionDecoder region;
    private Uri regionUri;
    private int regionExif;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path triangle = new Path();
    private final RectF box = new RectF();

    PhotoView(Context c, Listener listener) {
        super(c);
        this.listener = listener;
        resolver = c.getContentResolver();
        ActivityManager memory = c.getSystemService(ActivityManager.class);
        lowMemory = memory.isLowRamDevice() || memory.getMemoryClass() <= 128;
        density = getResources().getDisplayMetrics().density;
        fling = new OverScroller(c);
        gestures = new GestureDetector(c, new Gestures());
        pinch = new ScaleGestureDetector(c, new Pinch());
        pinch.setQuickScaleEnabled(false);
        setClickable(true);
        setFocusable(true);
    }

    // ---- slots ----

    int position() {
        return current.position;
    }

    Media media() {
        return current.media;
    }

    void show(int position) {
        stopMotion();
        Slot[] old = {previous, current, next};
        previous = slot(position - 1, old);
        current = slot(position, old);
        next = slot(position + 1, old);
        for (Slot s : old) if (s != null) release(s);
        zoom.reset();
        pageX = dragY = 0;
        dropTile();
        load(current);
        load(next);
        load(previous);
        animate(current);
        if (current.media != null) {
            setContentDescription(getContext().getString(current.media.video ? R.string.video : R.string.photo));
        }
        invalidate();
    }

    /** Takes the decoded slot of a position out of {@code old}, or makes an empty one. */
    private Slot slot(int position, Slot[] old) {
        Media m = position >= 0 && position < listener.count() ? listener.get(position) : null;
        if (m != null) {
            for (int i = 0; i < old.length; i++) {
                Slot s = old[i];
                if (s != null && s.media != null && s.media.uri.equals(m.uri)) {
                    old[i] = null;
                    s.position = position;
                    s.media = m;
                    return s;
                }
            }
        }
        Slot s = new Slot();
        s.position = m == null ? -1 : position;
        s.media = m;
        return s;
    }

    private void release(Slot s) {
        if (s.drawable instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) s.drawable).stop();
        if (s.drawable != null) s.drawable.setCallback(null);
        s.media = null;
    }

    private void animate(Slot s) {
        for (Slot other : new Slot[] {previous, next}) {
            if (other.drawable instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) other.drawable).stop();
        }
        if (s.drawable instanceof AnimatedImageDrawable) {
            s.drawable.setCallback(this);
            ((AnimatedImageDrawable) s.drawable).start();
        }
    }

    @Override protected boolean verifyDrawable(Drawable who) {
        return who == current.drawable || super.verifyDrawable(who);
    }

    private void load(Slot s) {
        int w = getWidth(), h = getHeight();
        if (s.media == null || s.drawable != null || s.loading || w == 0 || h == 0) return;
        Media m = s.media;
        s.loading = true;
        loader.execute(() -> {
            // Swiped past before its turn came.
            if (s.media == null || !s.media.uri.equals(m.uri) || s.drawable != null) return;
            Drawable d = null;
            int[] full = {0, 0};
            boolean tiled = false;
            try {
                if (!m.video) {
                    d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(resolver, m.uri), (decoder, info, src) -> {
                        full[0] = info.getSize().getWidth();
                        full[1] = info.getSize().getHeight();
                        float fit = Math.min(1f, Math.min(w / (float) full[0], h / (float) full[1]));
                        if (fit < 1) {
                            decoder.setTargetSize(Math.max(1, Math.round(full[0] * fit)), Math.max(1, Math.round(full[1] * fit)));
                        }
                        if (lowMemory) decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM);
                    });
                    tiled = !(d instanceof AnimatedImageDrawable);
                }
            } catch (Exception | OutOfMemoryError e) {
                d = null;
            }
            if (d == null) d = preview(m, w, h);
            Drawable done = d;
            boolean pieces = tiled;
            post(() -> {
                s.loading = false;
                if (s.media == null || !s.media.uri.equals(m.uri) || done == null) return;
                s.drawable = done;
                s.tiled = pieces;
                s.width = full[0] > 0 ? full[0] : done.getIntrinsicWidth();
                s.height = full[1] > 0 ? full[1] : done.getIntrinsicHeight();
                done.setBounds(0, 0, done.getIntrinsicWidth(), done.getIntrinsicHeight());
                if (s == current) animate(s);
                invalidate();
            });
        });
    }

    /** A video's frame, or the preview a RAW or broken picture carries. */
    private Drawable preview(Media m, int w, int h) {
        Bitmap b = null;
        try {
            b = resolver.loadThumbnail(m.uri, new Size(w, h), null);
        } catch (Exception | OutOfMemoryError ignored) {
            try (InputStream in = resolver.openInputStream(m.uri)) {
                if (!m.video) b = new ExifInterface(in).getThumbnailBitmap();
            } catch (Exception ignoredToo) {
                // Nothing to show.
            }
        }
        return b == null ? null : new BitmapDrawable(getResources(), b);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (current.position < 0) return;
        int at = current.position;
        previous.media = current.media = next.media = null;
        previous = new Slot();
        current = new Slot();
        next = new Slot();
        show(at);
    }

    /** Frees every decoded picture. */
    void clear() {
        stopMotion();
        release(previous);
        release(current);
        release(next);
        previous = new Slot();
        current = new Slot();
        next = new Slot();
        dropTile();
        dropRegion();
    }

    /** The decoder belongs to the loading thread. */
    private void dropRegion() {
        if (loader.isShutdown()) return;
        loader.execute(() -> {
            if (region != null) region.recycle();
            region = null;
            regionUri = null;
        });
    }

    /** Keeps only the screen-size picture being looked at. */
    void trim() {
        stopMotion();
        for (Slot s : new Slot[] {previous, next}) {
            release(s);
            s.drawable = null;
        }
        if (current.drawable instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) current.drawable).stop();
        zoom.reset();
        dropTile();
        dropRegion();
    }

    void restore() {
        if (current.position >= 0 && current.position < listener.count()) show(current.position);
    }

    void destroy() {
        clear();
        loader.shutdown();
    }

    // ---- drawing ----

    private float fit(Slot s) {
        return Math.min(getWidth() / (float) s.width, getHeight() / (float) s.height);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        float gap = 16 * density;
        if (previous.media != null && pageX > 0) draw(canvas, previous, pageX - w - gap, false);
        if (next.media != null && pageX < 0) draw(canvas, next, pageX + w + gap, false);
        draw(canvas, current, pageX, true);
    }

    private void draw(Canvas canvas, Slot s, float offset, boolean centre) {
        if (s.media == null) return;
        float cx = getWidth() / 2f + offset, cy = getHeight() / 2f;
        if (s.drawable != null) {
            float shrink = centre ? 1 - Math.min(0.4f, dragY / getHeight()) : 1;
            float scale = fit(s) * (centre ? zoom.scale : 1) * shrink;
            float dw = s.width * scale, dh = s.height * scale;
            float left = cx + (centre ? zoom.x : 0) - dw / 2, top = cy + (centre ? zoom.y + dragY : 0) - dh / 2;
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(dw / s.drawable.getIntrinsicWidth(), dh / s.drawable.getIntrinsicHeight());
            s.drawable.draw(canvas);
            canvas.restore();
            if (centre && tile != null && dragY == 0) {
                box.set(left + tileAt.left * scale, top + tileAt.top * scale,
                        left + tileAt.right * scale, top + tileAt.bottom * scale);
                boolean side = tileTurns % 2 == 1;
                tileMatrix.reset();
                tileMatrix.postTranslate(-tile.getWidth() / 2f, -tile.getHeight() / 2f);
                if (tileMirrored == 1) tileMatrix.postScale(-1, 1);
                tileMatrix.postRotate(90 * tileTurns);
                tileMatrix.postScale(box.width() / (side ? tile.getHeight() : tile.getWidth()),
                        box.height() / (side ? tile.getWidth() : tile.getHeight()));
                tileMatrix.postTranslate(box.centerX(), box.centerY());
                canvas.drawBitmap(tile, tileMatrix, paint);
            }
        }
        if (s.media.video) {
            float y = cy + (centre ? dragY : 0), r = 32 * density;
            paint.setColor(0x99000000);
            canvas.drawCircle(cx, y, r, paint);
            triangle.rewind();
            triangle.moveTo(cx - r * 0.3f, y - r * 0.45f);
            triangle.lineTo(cx + r * 0.5f, y);
            triangle.lineTo(cx - r * 0.3f, y + r * 0.45f);
            triangle.close();
            paint.setColor(0xFFFFFFFF);
            canvas.drawPath(triangle, paint);
        }
    }

    // ---- sharp detail ----

    private void dropTile() {
        tileRequest++;
        if (tile != null) {
            tile = null;
            invalidate();
        }
    }

    private void sharpen() {
        Slot s = current;
        if (s.media == null || s.drawable == null || !s.tiled) return;
        float scale = fit(s) * zoom.scale;
        // The screen-size picture is enough until it gets stretched.
        if (s.drawable.getIntrinsicWidth() >= s.width * scale * 0.9f) return;
        float left = getWidth() / 2f + zoom.x - s.width * scale / 2, top = getHeight() / 2f + zoom.y - s.height * scale / 2;
        Rect seen = new Rect(Math.max(0, (int) (-left / scale)), Math.max(0, (int) (-top / scale)),
                Math.min(s.width, (int) Math.ceil((getWidth() - left) / scale)),
                Math.min(s.height, (int) Math.ceil((getHeight() - top) / scale)));
        if (seen.isEmpty()) return;
        // Between 0.75 and 1.5 decoded pixels per screen pixel.
        int sample = 1;
        while (sample * 2 * scale <= 1.34f) sample *= 2;
        int request = ++tileRequest, step = sample;
        Media m = s.media;
        int fullW = s.width, fullH = s.height;
        loader.execute(() -> {
            if (request != tileRequest) return;
            try {
                if (region == null || !m.uri.equals(regionUri)) {
                    if (region != null) region.recycle();
                    region = null;
                    regionExif = 1;
                    try (InputStream in = resolver.openInputStream(m.uri)) {
                        ExifInterface exif = new ExifInterface(in);
                        // Only JPEG leaves its orientation to whoever reads the pixels.
                        if ("image/jpeg".equals(resolver.getType(m.uri))) {
                            regionExif = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
                        }
                    }
                    // From the file itself: a stream would be copied whole into memory.
                    try (ParcelFileDescriptor f = resolver.openFileDescriptor(m.uri, "r")) {
                        region = BitmapRegionDecoder.newInstance(f.getFileDescriptor(), false);
                    }
                    regionUri = m.uri;
                }
                if (region == null) return;
                Core.Turn t = Core.orient(regionExif, 0, region.getWidth(), region.getHeight(),
                        seen.left, seen.top, seen.right, seen.bottom);
                if (t == null || t.width != fullW || t.height != fullH) return;
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inSampleSize = step;
                if (lowMemory) options.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap piece = region.decodeRegion(new Rect(t.left, t.top, t.right, t.bottom), options);
                post(() -> {
                    if (request != tileRequest || piece == null) return;
                    tile = piece;
                    tileAt.set(seen);
                    tileMirrored = t.mirrored;
                    tileTurns = t.turns;
                    invalidate();
                });
            } catch (Exception | OutOfMemoryError ignored) {
                // Formats without piecewise decoding stay at screen size.
            }
        });
    }

    // ---- gestures ----

    private void stopMotion() {
        if (animator != null) {
            ValueAnimator a = animator;
            animator = null;
            a.end();
        }
        fling.forceFinished(true);
    }

    private void zoomBy(float fx, float fy, float factor, float dx, float dy) {
        Slot s = current;
        if (s.media == null || s.drawable == null || s.media.video) return;
        float max = Math.max(4f, 2f / fit(s));
        zoom.apply(getWidth(), getHeight(), s.width, s.height, Math.min(max, 40), fx, fy, factor, dx, dy);
        invalidate();
    }

    private void animateTo(float from, float to, ValueAnimator.AnimatorUpdateListener step, Runnable end) {
        animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(180);
        animator.addUpdateListener(step);
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                animator = null;
                if (end != null) end.run();
            }
        });
        animator.start();
    }

    /** Slides to the neighbour, or back. */
    private void settle(int direction) {
        Slot to = direction > 0 ? next : previous;
        if (direction != 0 && to.media == null) direction = 0;
        int d = direction;
        float target = -d * (getWidth() + 16 * density);
        animateTo(pageX, target, a -> {
            pageX = (float) a.getAnimatedValue();
            invalidate();
        }, () -> {
            pageX = 0;
            if (d != 0) {
                show(current.position + d);
                listener.moved(current.position);
            }
            invalidate();
        });
    }

    /** For the slideshow. */
    void advance() {
        if (animator != null || mode != NONE) return;
        zoom.reset();
        dropTile();
        if (next.media != null) settle(1);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            stopMotion();
            mode = NONE;
            scaled = false;
        }
        pinch.onTouchEvent(e);
        gestures.onTouchEvent(e);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (mode == PAGE && animator == null) {
                int d = pageX < -getWidth() / 4f ? 1 : pageX > getWidth() / 4f ? -1 : 0;
                settle(d);
            } else if (mode == CLOSE) {
                if (action == MotionEvent.ACTION_UP && dragY > getHeight() / 6f) {
                    listener.dismiss();
                } else {
                    animateTo(dragY, 0, a -> {
                        dragY = (float) a.getAnimatedValue();
                        listener.dragged(dragY / getHeight());
                        invalidate();
                    }, null);
                }
            } else if (fling.isFinished() && animator == null) {
                sharpen();
            }
            mode = NONE;
        }
        return true;
    }

    private final class Pinch extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override public boolean onScaleBegin(ScaleGestureDetector d) {
            if (mode == PAGE || mode == CLOSE) return false;
            mode = PAN;
            scaled = true;
            dropTile();
            return true;
        }

        @Override public boolean onScale(ScaleGestureDetector d) {
            zoomBy(d.getFocusX(), d.getFocusY(), d.getScaleFactor(), 0, 0);
            return true;
        }
    }

    private final class Gestures extends GestureDetector.SimpleOnGestureListener {
        @Override public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
            if (pinch.isInProgress() || current.media == null) return true;
            if (mode == NONE) {
                boolean sideways = Math.abs(dx) > Math.abs(dy);
                if (zoom.scale > 1.01f) {
                    // At an edge of a zoomed picture, pushing further turns the page.
                    boolean over = sideways && ((dx < 0 && (zoom.edges & 1) != 0) || (dx > 0 && (zoom.edges & 2) != 0));
                    mode = over ? PAGE : PAN;
                } else {
                    mode = sideways ? PAGE : dy < 0 ? CLOSE : NONE;
                }
                if (mode == PAGE) dropTile();
            }
            if (mode == PAN) {
                dropTile();
                zoomBy(0, 0, 1, -dx, -dy);
            } else if (mode == PAGE) {
                pageX -= dx;
                Slot to = pageX < 0 ? next : previous;
                if (to.media == null) pageX += dx * 0.7f;
                invalidate();
            } else if (mode == CLOSE) {
                dragY = Math.max(0, dragY - dy);
                listener.dragged(dragY / getHeight());
                invalidate();
            }
            return true;
        }

        @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
            if (scaled) return true;
            if (mode == PAGE && Math.abs(vx) > 300 * density) {
                settle(vx < 0 && pageX < 0 ? 1 : vx > 0 && pageX > 0 ? -1 : 0);
            } else if (mode == CLOSE && vy > 1000 * density) {
                listener.dismiss();
                mode = NONE;
            } else if (mode == PAN) {
                flingX = flingY = 0;
                fling.fling(0, 0, (int) vx, (int) vy, -100000, 100000, -100000, 100000);
                postInvalidateOnAnimation();
            }
            return true;
        }

        @Override public boolean onSingleTapConfirmed(MotionEvent e) {
            tap(e.getX(), e.getY());
            return true;
        }

        @Override public boolean onDoubleTap(MotionEvent e) {
            if (current.media == null || current.media.video) return false;
            dropTile();
            float target = zoom.scale > 1.01f ? 1 : Math.max(2.5f, 1f / fit(current));
            float x = e.getX(), y = e.getY();
            animateTo(zoom.scale, target, a -> zoomBy(x, y, (float) a.getAnimatedValue() / zoom.scale, 0, 0),
                    PhotoView.this::sharpen);
            return true;
        }
    }

    private void tap(float x, float y) {
        if (current.media != null && current.media.video
                && Math.hypot(x - getWidth() / 2f, y - getHeight() / 2f) < 48 * density) listener.play();
        else listener.tapped();
    }

    @Override public void computeScroll() {
        if (!fling.computeScrollOffset()) return;
        float x = zoom.x, y = zoom.y;
        zoomBy(0, 0, 1, fling.getCurrX() - flingX, fling.getCurrY() - flingY);
        flingX = fling.getCurrX();
        flingY = fling.getCurrY();
        if (fling.isFinished() || (zoom.x == x && zoom.y == y)) {
            fling.forceFinished(true);
            sharpen();
        } else {
            postInvalidateOnAnimation();
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        tap(getWidth() / 2f, getHeight() / 2f);
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(true);
        info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }

    @Override public boolean performAccessibilityAction(int action, android.os.Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) settle(1);
        else if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) settle(-1);
        else return super.performAccessibilityAction(action, args);
        return true;
    }
}
