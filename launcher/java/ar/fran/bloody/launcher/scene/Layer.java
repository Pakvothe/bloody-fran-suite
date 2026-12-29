package ar.fran.bloody.launcher.scene;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;

/** A RenderNode recorded again only when dirty. Subclasses manage their child nodes. */
public abstract class Layer {
    public final RenderNode node;
    protected int w, h;
    /** dp to real pixels. */
    protected float s = 1f;
    private boolean dirty = true;

    protected Layer(String name) {
        node = new RenderNode(name);
        node.setHasOverlappingRendering(false);
    }

    public void setSize(int w, int h, float density) {
        this.w = w;
        this.h = h;
        s = density;
        node.setPosition(0, 0, w, h);
        onSizeChanged();
        invalidate();
    }

    protected void onSizeChanged() {}

    /**
     * The system discards display lists when it frees the window behind a heavy app, child nodes included: each
     * layer records everything again.
     */
    public void restore() {
        invalidate();
        if (w > 0) onRestore();
    }

    protected void onRestore() {}

    public final void invalidate() {
        dirty = true;
    }

    /** Records the own node if dirty and draws it. Called on every frame of the Stage. */
    public final void draw(Canvas canvas) {
        if (dirty) {
            dirty = false;
            RecordingCanvas c = node.beginRecording(w, h);
            try {
                record(c);
            } finally {
                node.endRecording();
            }
        }
        canvas.drawRenderNode(node);
    }

    protected abstract void record(RecordingCanvas c);

    protected static void record(RenderNode n, int w, int h, Recorder r) {
        RecordingCanvas c = n.beginRecording(w, h);
        try {
            r.record(c);
        } finally {
            n.endRecording();
        }
    }

    protected interface Recorder {
        void record(RecordingCanvas c);
    }
}
