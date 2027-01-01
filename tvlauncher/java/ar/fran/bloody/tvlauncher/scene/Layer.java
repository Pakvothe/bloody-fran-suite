package ar.fran.bloody.tvlauncher.scene;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;

/** A RenderNode re-recorded only when dirty. Subclasses manage their child nodes. */
public abstract class Layer {
    public final RenderNode node;
    protected int w, h;
    /** Design px (1080p) → real px. */
    protected float s = 1f;
    private boolean dirty = true;

    protected Layer(String name) {
        node = new RenderNode(name);
        node.setHasOverlappingRendering(false);
    }

    public void setSize(int w, int h) {
        this.w = w;
        this.h = h;
        s = h / 1080f;
        node.setPosition(0, 0, w, h);
        onSizeChanged();
        invalidate();
    }

    protected void onSizeChanged() {}

    /**
     * The system erased the display lists (when releasing the window as a heavy app opens, destroyHardwareResources
     * takes the child nodes too). Each layer records all of its own again.
     */
    public void restore() {
        invalidate();
        if (w > 0) onRestore();
    }

    protected void onRestore() {}

    /** Nobody sees it: gives back what it holds on the GPU. {@link #restore} brings it back. */
    public void release() {
        node.discardDisplayList();
        invalidate();
    }

    public final void invalidate() {
        dirty = true;
    }

    /** Records dirty children and, if needed, its own node. Called on every Stage frame. */
    public final void draw(Canvas canvas) {
        prepare();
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

    /** Hook to re-record child nodes before drawing. */
    protected void prepare() {}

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
