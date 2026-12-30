package ar.fran.bloody.recorder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import ar.fran.bloody.Ui;

/** The last few seconds of sound as bars, newest at the right. Drawn only when a level is added. */
final class LevelView extends View {
    private static final int BARS = 64;
    private final int[] levels = new int[BARS];
    private final Paint live = new Paint(Paint.ANTI_ALIAS_FLAG), old = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float bar, step;
    private int at;
    private boolean paused;

    LevelView(Context c) {
        super(c);
        live.setColor(c.getColor(ar.fran.bloody.R.color.accent));
        old.setColor(c.getColor(ar.fran.bloody.R.color.hairline));
        bar = Ui.dp(c, 4);
        step = Ui.dp(c, 7);
        live.setStrokeCap(Paint.Cap.ROUND);
        old.setStrokeCap(Paint.Cap.ROUND);
        live.setStrokeWidth(bar);
        old.setStrokeWidth(bar);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** 0..100. */
    void add(int level) {
        levels[at] = level;
        at = (at + 1) % BARS;
        invalidate();
    }

    void setPaused(boolean p) {
        if (paused == p) return;
        paused = p;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int count = Math.min(BARS, (int) (getWidth() / step));
        float middle = getHeight() / 2f, reach = Math.min(getHeight() / 2f - bar, Ui.dp(getContext(), 80));
        float x = getWidth() - (getWidth() - count * step) / 2 - step / 2;
        for (int i = 0; i < count; i++, x -= step) {
            int level = levels[(at - 1 - i + BARS) % BARS];
            float half = reach * level / 100f;
            half = Math.max(half, 0.5f);
            canvas.drawLine(x, middle - half, x, middle + half, level > 0 && !paused ? live : old);
        }
    }
}
