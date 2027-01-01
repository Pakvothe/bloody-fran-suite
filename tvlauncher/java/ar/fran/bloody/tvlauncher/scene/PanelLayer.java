package ar.fran.bloody.tvlauncher.scene;

import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;

import ar.fran.bloody.tvlauncher.anim.Animator;
import ar.fran.bloody.tvlauncher.theme.Theme;

/**
 * Floating panel on the right: 700 px, 48 px from the edges, radius 28, no blur.
 * Enters and leaves with translationX + alpha (300 ms). The content is the active Panel's node.
 */
public final class PanelLayer extends Layer {
    public static final float WIDTH = 700, MARGIN = 48, RADIUS = 28;
    private static final int MS = 300;

    private final Animator animator;
    private final RenderNode box = new RenderNode("panel.box");
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Panel current;
    private Theme theme;
    private boolean open;
    private final Runnable hidden = () -> {
        if (!open) {
            if (current != null) current.onHidden();
            current = null;
            invalidate();
        }
    };

    public PanelLayer(Animator animator) {
        super("panel");
        this.animator = animator;
        box.setClipToBounds(false);
        box.setHasOverlappingRendering(false);
        box.setAlpha(0f);
    }

    public int panelWidth() {
        return Math.round(WIDTH * s);
    }

    public int panelHeight() {
        return Math.round(h - 2 * MARGIN * s);
    }

    /** Left edge of the panel in screen px: the clock is centered in the space left of it. */
    public float left() {
        return w - (MARGIN + WIDTH) * s;
    }

    public boolean isOpen() {
        return open;
    }

    public Panel current() {
        return current;
    }

    public void setTheme(Theme t) {
        theme = t;
        bg.setColor(t.panel);
        invalidate();
    }

    @Override
    protected void onSizeChanged() {
        int x = Math.round(left()), y = Math.round(MARGIN * s);
        box.setPosition(x, y, x + panelWidth(), y + panelHeight());
    }

    @Override
    protected void onRestore() {
        if (current != null) current.restore();
    }

    @Override
    public void release() {
        super.release();
        box.discardDisplayList();
        if (!open) current = null;
    }

    public void show(Panel p) {
        open = true;
        current = p;
        p.onShow();
        invalidate();
        if (box.getAlpha() == 0f) box.setTranslationX(60 * s);
        animator.animate(box, Animator.TX, 0f, MS);
        animator.animate(box, Animator.ALPHA, 1f, MS);
    }

    /**
     * Warm-up: draws the panel for one nearly invisible frame (0.4% alpha) so glyphs, textures and nodes
     * are ready the first time it opens (measured: 14 slow frames on first use without this).
     */
    public void prewarm(Panel p, Runnable done) {
        if (open) return;
        current = p;
        invalidate();
        box.setTranslationX(0);
        box.setAlpha(0.004f);
        animator.animate(box, Animator.ALPHA, 0f, 120, () -> {
            if (!open) current = null;
            invalidate();
            if (done != null) done.run();
        });
    }

    public void hide() {
        open = false;
        animator.animate(box, Animator.TX, 60 * s, MS);
        animator.animate(box, Animator.ALPHA, 0f, MS, hidden);
    }

    @Override
    protected void record(RecordingCanvas c) {
        if (current == null) return;
        float r = RADIUS * s;
        RecordingCanvas b = box.beginRecording(panelWidth(), panelHeight());
        try {
            b.drawRoundRect(0, 0, panelWidth(), panelHeight(), r, r, bg);
            b.drawRenderNode(current.content);
        } finally {
            box.endRecording();
        }
        c.drawRenderNode(box);
    }
}
