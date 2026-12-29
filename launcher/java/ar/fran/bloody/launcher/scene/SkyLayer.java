package ar.fran.bloody.launcher.scene;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.Shader;

import ar.fran.bloody.launcher.anim.Animator;
import ar.fran.bloody.launcher.data.Config;
import ar.fran.bloody.launcher.util.Theme;

/**
 * The background: the color of the phase with two still, soft orbs, one red glow, or nothing (the system wallpaper shows through
 * the window), plus a veil over the wallpaper.
 */
public final class SkyLayer extends Layer {
    private static final int ORB_TEX = 128;
    private static final int CROSSFADE = 2000;

    private final Animator animator;
    private final RenderNode base = new RenderNode("sky.base");
    private final RenderNode fade = new RenderNode("sky.fade");
    private final RenderNode orbA = new RenderNode("sky.orbA");
    private final RenderNode orbB = new RenderNode("sky.orbB");
    private final RenderNode dim = new RenderNode("sky.dim");
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect orbDst = new Rect();
    private Bitmap texA, texB;
    private Theme theme;
    private int mode = Config.BG_BLOODY;
    /** The glow is out because the open drawer hides all but a trace of it. */
    private boolean covered;
    private float glowA, glowB;
    private float orbPx, bxA, byA, bxB, byB;

    private final Runnable fadeDone = () -> {
        recordBase(base, theme);
        fade.setAlpha(0f);
    };

    public SkyLayer(Animator animator) {
        super("sky");
        this.animator = animator;
        for (RenderNode n : new RenderNode[] {base, fade, orbA, orbB, dim}) n.setHasOverlappingRendering(false);
        fade.setAlpha(0f);
        dim.setAlpha(0f);
    }

    public void setMode(int m) {
        mode = m;
        if (theme != null && w > 0) setTheme(theme, false);
    }

    public void setTheme(Theme t, boolean animate) {
        Theme old = theme;
        theme = t;
        if (w == 0) return;
        texA = orbTexture(texA, t.orbA);
        texB = orbTexture(texB, t.orbB);
        recordOrbs();
        record(dim, w, h, c -> c.drawColor(0xFF000000));
        boolean night = t.phase == ar.fran.bloody.launcher.util.PhaseResolver.NIGHT;
        // At night the orbs are dimmed by their alpha instead of a full screen black layer, which would be drawn every
        // frame. Only the wallpaper, which may be a bright photo, always gets a dark veil: the text is light.
        float veil = mode == Config.BG_WALLPAPER ? (night ? 0.5f : 0.38f) : 0f;
        animator.animate(dim, Animator.ALPHA, veil, animate ? CROSSFADE : 0);
        float orbs = mode != Config.BG_ORBS ? 0f : t.light ? 0.45f : night ? 0.75f : 1f;
        glowA = orbs;
        // The bloody background has one red glow, fainter on light.
        glowB = mode == Config.BG_BLOODY ? (t.light ? 0.2f : 0.45f) : orbs;
        cover(0);
        if (old == null || !animate) {
            recordBase(base, t);
            fade.setAlpha(0f);
        } else {
            recordBase(fade, t);
            fade.setAlpha(0f);
            animator.animate(fade, Animator.ALPHA, 1f, CROSSFADE, fadeDone);
        }
    }

    /** Fades the glow out under the open drawer, and back in: it is a blended pass over most of the screen. */
    public void setCovered(boolean on, int ms) {
        if (covered == on) return;
        covered = on;
        cover(ms);
    }

    private void cover(int ms) {
        animator.animate(orbA, Animator.ALPHA, covered ? 0f : glowA, ms);
        animator.animate(orbB, Animator.ALPHA, covered ? 0f : glowB, ms);
    }

    @Override
    protected void onRestore() {
        if (theme != null) setTheme(theme, false);
    }

    @Override
    protected void onSizeChanged() {
        for (RenderNode n : new RenderNode[] {base, fade, dim}) n.setPosition(0, 0, w, h);
        float big = Math.max(w, h);
        orbPx = big * 0.95f;
        int o = Math.round(orbPx);
        orbA.setPosition(0, 0, o, o);
        orbB.setPosition(0, 0, o, o);
        orbDst.set(0, 0, o, o);
        bxA = w * 0.10f - orbPx / 2; byA = h * 0.12f - orbPx / 2;
        bxB = w * 0.95f - orbPx / 2; byB = h * 0.92f - orbPx / 2;
        if (theme != null) setTheme(theme, false);
        placeOrbs();
    }

    /** The orbs do not move: placed once per size. */
    private void placeOrbs() {
        orbA.setTranslationX(bxA);
        orbA.setTranslationY(byA);
        orbB.setTranslationX(bxB);
        orbB.setTranslationY(byB);
    }

    @Override
    protected void record(RecordingCanvas c) {
        c.drawRenderNode(base);
        c.drawRenderNode(fade);
        c.drawRenderNode(orbA);
        c.drawRenderNode(orbB);
        c.drawRenderNode(dim);
    }

    private void recordBase(RenderNode n, Theme t) {
        if (mode == Config.BG_WALLPAPER) {
            // Explicitly clear, so that the wallpaper shows and nothing is left over.
            record(n, w, h, c -> c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR));
            return;
        }
        int color = t.bg;
        record(n, w, h, c -> c.drawColor(color));
    }

    private void recordOrbs() {
        record(orbA, orbDst.right, orbDst.bottom, c -> c.drawBitmap(texA, null, orbDst, bmp));
        record(orbB, orbDst.right, orbDst.bottom, c -> c.drawBitmap(texB, null, orbDst, bmp));
    }

    /** A 128x128 radial gradient drawn scaled up: it is so soft that the low resolution does not show. */
    private static Bitmap orbTexture(Bitmap reuse, int color) {
        Bitmap b = reuse != null ? reuse : Bitmap.createBitmap(ORB_TEX, ORB_TEX, Bitmap.Config.ARGB_8888);
        b.eraseColor(0);
        int c0 = 0xD0 << 24 | (color & 0xFFFFFF);
        int c1 = 0x50 << 24 | (color & 0xFFFFFF);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = ORB_TEX / 2f;
        p.setShader(new RadialGradient(r, r, r, new int[] {c0, c1, color & 0xFFFFFF}, new float[] {0f, 0.4f, 1f},
            Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(r, r, r, p);
        return b;
    }
}
