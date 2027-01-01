package ar.fran.bloody.tvlauncher.scene;

import android.graphics.RenderNode;

import ar.fran.bloody.tvlauncher.theme.Theme;

/** Content of a side panel. Each one owns its node and re-records only when it changes. */
public abstract class Panel {
    public final RenderNode content;
    protected int pw, ph;
    protected float s = 1f;
    protected Theme theme;

    protected Panel(String name) {
        content = new RenderNode(name);
        content.setClipToBounds(false);
        content.setHasOverlappingRendering(false);
    }

    public void layout(int pw, int ph, float s) {
        this.pw = pw;
        this.ph = ph;
        this.s = s;
        content.setPosition(0, 0, pw, ph);
        onLayout();
    }

    public void setTheme(Theme t) {
        theme = t;
        onTheme();
    }

    /** Re-records everything (see Layer.restore). */
    public void restore() {
        if (theme != null && pw > 0) onTheme();
    }

    protected abstract void onLayout();

    protected abstract void onTheme();

    /** Called when the panel opens. */
    public void onShow() {}

    /** Called once the panel has finished leaving: release whatever is cheap to re-record. */
    public void onHidden() {}
}
