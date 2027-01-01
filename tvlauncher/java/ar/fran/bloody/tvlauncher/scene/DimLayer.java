package ar.fran.bloody.tvlauncher.scene;

import android.graphics.RecordingCanvas;

/** Black rectangle with alpha over everything: ambient (OLED) and night. One node, negligible cost. */
public final class DimLayer extends Layer {
    public DimLayer() {
        super("dim");
        node.setAlpha(0f);
    }

    @Override
    protected void record(RecordingCanvas c) {
        c.drawColor(0xFF000000);
    }
}
