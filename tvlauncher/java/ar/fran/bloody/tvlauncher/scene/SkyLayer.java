package ar.fran.bloody.tvlauncher.scene;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.Shader;

import ar.fran.bloody.tvlauncher.anim.Animator;
import ar.fran.bloody.tvlauncher.theme.Theme;

/** Sky for the time of day: two-color gradient + 2 soft orbs that move by translation only. */
public final class SkyLayer extends Layer {
    private static final int ORB_TEX = 128;
    private static final float ORB_SIZE = 1200f;
    private static final int CROSSFADE = 2000;

    private final Animator animator;
    private final RenderNode base = new RenderNode("sky.base");
    private final RenderNode fade = new RenderNode("sky.fade");
    private final RenderNode orbA = new RenderNode("sky.orbA");
    private final RenderNode orbB = new RenderNode("sky.orbB");
    private final Paint gradient = new Paint();
    private final Paint orbPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect orbDst = new Rect();
    private Bitmap texA, texB;
    private Theme theme;
    private boolean fading;
    private java.util.concurrent.FutureTask<Bitmap> early;
    private Theme earlyFor;
    private float orbPx, axA, ayA, axB, ayB, bxA, byA, bxB, byB;
    /** Last drawn offset and minimum jump to request another frame. */
    private float drawnAx, drawnAy, drawnBx, drawnBy, minStep;

    private final Runnable fadeDone = () -> {
        recordGradient(base, theme);
        fade.setAlpha(0f);
        fading = false;
        invalidate();
    };

    public SkyLayer(Animator animator) {
        super("sky");
        this.animator = animator;
        for (RenderNode n : new RenderNode[] {base, fade, orbA, orbB}) n.setHasOverlappingRendering(false);
        fade.setAlpha(0f);
    }

    public void setTheme(Theme t, boolean animate) {
        Theme old = theme;
        theme = t;
        if (w == 0) {
            // Made while the system gets the window ready.
            if (t.bloody) {
                early = new java.util.concurrent.FutureTask<>(() -> glow(t));
                earlyFor = t;
                new Thread(early, "glow").start();
            }
            return;
        }
        if (!t.bloody) {
            texA = orbTexture(texA, t.orbA, t.light);
            texB = orbTexture(texB, t.orbB, t.light);
            recordOrbs();
            place();
        }
        fading = old != null && animate;
        invalidate();
        if (old == null || !animate) {
            recordGradient(base, t);
            fade.setAlpha(0f);
        } else {
            recordGradient(fade, t);
            fade.setAlpha(0f);
            animator.animate(fade, Animator.ALPHA, 1f, CROSSFADE, fadeDone);
        }
    }

    @Override
    protected void onRestore() {
        if (theme != null) setTheme(theme, false);
    }

    @Override
    protected void onSizeChanged() {
        base.setPosition(0, 0, w, h);
        fade.setPosition(0, 0, w, h);
        orbPx = ORB_SIZE * s;
        int o = Math.round(orbPx);
        orbA.setPosition(0, 0, o, o);
        orbB.setPosition(0, 0, o, o);
        orbDst.set(0, 0, o, o);
        bxA = w * 0.22f - orbPx / 2; byA = h * 0.28f - orbPx / 2;
        bxB = w * 0.80f - orbPx / 2; byB = h * 0.74f - orbPx / 2;
        axA = 170 * s; ayA = 100 * s;
        axB = 150 * s; ayB = 120 * s;
        minStep = 4 * s;
        if (theme != null) setTheme(theme, false);
        onSlowTick(0);
    }

    /**
     * Back-and-forth cycles of 48 s and 63 s: different periods so no pattern shows.
     * Returns true only if some orb moved at least minStep: on this GPU every frame costs the same
     * however small the change, and a 4 px jump in a soft 1200 px orb is invisible.
     */
    public boolean onSlowTick(long now) {
        double a = (now % 48_000L) / 48_000.0 * 2 * Math.PI;
        double b = (now % 63_000L) / 63_000.0 * 2 * Math.PI;
        float ax = axA * (float) Math.sin(a), ay = ayA * (float) Math.cos(a);
        float bx = axB * (float) Math.cos(b), by = ayB * (float) Math.sin(b);
        if (now != 0 && Math.abs(ax - drawnAx) < minStep && Math.abs(ay - drawnAy) < minStep
            && Math.abs(bx - drawnBx) < minStep && Math.abs(by - drawnBy) < minStep) return false;
        drawnAx = ax; drawnAy = ay; drawnBx = bx; drawnBy = by;
        place();
        return true;
    }

    private void place() {
        if (theme != null && theme.bloody) return;
        float ax = drawnAx, ay = drawnAy, bx = drawnBx, by = drawnBy;
        orbA.setTranslationX(bxA + ax);
        orbA.setTranslationY(byA + ay);
        orbB.setTranslationX(bxB + bx);
        orbB.setTranslationY(byB + by);
    }

    @Override
    protected void record(RecordingCanvas c) {
        c.drawRenderNode(base);
        // A transparent layer the size of the screen still costs: only what shows.
        if (fading) c.drawRenderNode(fade);
        if (theme == null || theme.bloody) return;
        c.drawRenderNode(orbA);
        c.drawRenderNode(orbB);
    }

    /** Bloody: the background and its single glow in the corner, as one small opaque picture. Nothing to blend. */
    private static Bitmap glow(Theme t) {
        int gw = 320, gh = 180;
        Bitmap b = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888);
        b.eraseColor(t.skyTop);
        b.setHasAlpha(false);
        // As strong as the one of the phone's launcher.
        int a = Math.round(t.light ? 0x99 * 0.3f : 0x80 * 0.8f), rgb = t.orbB & 0xFFFFFF;
        Paint p = new Paint(Paint.DITHER_FLAG);
        p.setShader(new RadialGradient(gw * 0.95f, gh * 0.92f, gh * 900 / 1080f, new int[] {a << 24 | rgb, a / 3 << 24 | rgb, rgb},
            new float[] {0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(b).drawPaint(p);
        return b;
    }

    private void recordGradient(RenderNode n, Theme t) {
        if (t.bloody) {
            Bitmap b = null;
            if (early != null) {
                try {
                    if (earlyFor == t) b = early.get();
                } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
                    // Made here instead.
                }
                early = null;
                earlyFor = null;
            }
            if (b == null) b = glow(t);
            Bitmap picture = b;
            record(n, w, h, c -> c.drawBitmap(picture, null, new Rect(0, 0, w, h), orbPaint));
            return;
        }
        gradient.setShader(new LinearGradient(0, 0, 0, h, t.skyTop, t.skyBottom, Shader.TileMode.CLAMP));
        record(n, w, h, c -> {
            c.drawPaint(gradient);
        });
    }

    private void recordOrbs() {
        record(orbA, orbDst.right, orbDst.bottom, c -> c.drawBitmap(texA, null, orbDst, orbPaint));
        record(orbB, orbDst.right, orbDst.bottom, c -> c.drawBitmap(texB, null, orbDst, orbPaint));
    }

    /** 128×128 radial gradient drawn scaled up: being soft, the low resolution does not show. */
    private static Bitmap orbTexture(Bitmap reuse, int color, boolean light) {
        Bitmap b = reuse != null ? reuse : Bitmap.createBitmap(ORB_TEX, ORB_TEX, Bitmap.Config.ARGB_8888);
        b.eraseColor(0);
        int a = light ? 0x99 : 0x80;
        int c0 = (a << 24) | (color & 0xFFFFFF);
        int c1 = (a / 3 << 24) | (color & 0xFFFFFF);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = ORB_TEX / 2f;
        p.setShader(new RadialGradient(r, r, r, new int[] {c0, c1, color & 0xFFFFFF}, new float[] {0f, 0.45f, 1f},
            Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(r, r, r, p);
        return b;
    }
}
