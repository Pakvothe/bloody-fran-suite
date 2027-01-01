package ar.fran.bloody.tvlauncher.util;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;

/**
 * Soft shadow pre-baked into a small bitmap and drawn in 9 parts (like a nine-patch).
 * No setElevation or dynamic shadows. Used only when recording nodes, never per frame.
 */
public final class Shadow {
    private final Bitmap bitmap;
    /** Side of each corner in the bitmap (= blur + radius). */
    private final int corner;
    private final int blur;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect(), dst = new Rect();

    public Shadow(float radius, float blur) {
        this.blur = Math.round(blur);
        corner = Math.round(blur + radius);
        bitmap = blurred(radius, blur);
    }

    /** Those of the cards, made ahead of the first frame. Each is taken once. */
    private static final java.util.HashMap<String, Shadow> READY = new java.util.HashMap<>();

    static void preload(float s) {
        for (int blur : new int[] {22, 34}) {
            int w = Math.round(232 * s), h = Math.round(130 * s);
            Shadow made = new Shadow(14 * s, blur * s);
            made.fix(w, h);
            synchronized (READY) {
                READY.put(key(14 * s, blur * s, w, h), made);
            }
        }
    }

    private static String key(float radius, float blur, int w, int h) {
        return radius + " " + blur + " " + w + " " + h;
    }

    /** A shadow for many rectangles of this size. */
    public static Shadow of(float radius, float blur, int w, int h) {
        Shadow made;
        synchronized (READY) {
            made = READY.remove(key(radius, blur, w, h));
        }
        if (made == null) {
            made = new Shadow(radius, blur);
            made.fix(w, h);
        }
        return made;
    }

    private static Bitmap blurred(float radius, float blur) {
        int edge = Math.round(blur), size = Math.round(blur + radius) * 2 + 2;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF000000);
        p.setMaskFilter(new BlurMaskFilter(Math.max(1f, blur / 2f), BlurMaskFilter.Blur.NORMAL));
        new Canvas(bitmap).drawRoundRect(new RectF(edge, edge, size - edge, size - edge), radius, radius, p);
        return bitmap;
    }

    private Bitmap whole;
    private int wholeW, wholeH;

    /** For many rectangles of one size: the nine pieces put together once, so that each shadow is one draw. */
    private void fix(int w, int h) {
        whole = null;
        Bitmap b = Bitmap.createBitmap(w + 2 * blur, h + 2 * blur, Bitmap.Config.ALPHA_8);
        draw(new Canvas(b), blur, blur, blur + w, blur + h, 0, new Paint());
        whole = b;
        wholeW = w;
        wholeH = h;
    }

    public void setColor(int argb) {
        paint.setColorFilter(new PorterDuffColorFilter(argb | 0xFF000000, PorterDuff.Mode.SRC_IN));
        paint.setAlpha(argb >>> 24);
    }

    /** Draws the shadow of a rectangle (left, top, right, bottom) offset dy downwards. */
    public void draw(Canvas c, float l, float t, float r, float b, float dy) {
        draw(c, l, t, r, b, dy, paint);
    }

    private void draw(Canvas c, float l, float t, float r, float b, float dy, Paint paint) {
        int L = Math.round(l) - blur, T = Math.round(t + dy) - blur, R = Math.round(r) + blur, B = Math.round(b + dy) + blur;
        if (whole != null && R - L == wholeW + 2 * blur && B - T == wholeH + 2 * blur) {
            c.drawBitmap(whole, L, T, paint);
            return;
        }
        int n = bitmap.getWidth(), k = corner;
        int[] xs = {0, k, n - k, n}, ys = {0, k, n - k, n};
        int[] dx = {L, L + k, R - k, R}, dyv = {T, T + k, B - k, B};
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++) {
                src.set(xs[j], ys[i], xs[j + 1], ys[i + 1]);
                dst.set(dx[j], dyv[i], dx[j + 1], dyv[i + 1]);
                if (dst.width() > 0 && dst.height() > 0) c.drawBitmap(bitmap, src, dst, paint);
            }
    }
}
