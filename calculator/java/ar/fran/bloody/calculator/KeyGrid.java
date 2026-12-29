package ar.fran.bloody.calculator;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Equal cells, filled in reading order. */
final class KeyGrid extends ViewGroup {
    private final int columns, gap;

    KeyGrid(Context c, int columns, int gap) {
        super(c);
        this.columns = columns;
        this.gap = gap;
    }

    private int rows() { return (getChildCount() + columns - 1) / columns; }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h);
        setMeasuredDimension(width, height);
        int cw = MeasureSpec.makeMeasureSpec(Math.max(0, width / columns - gap), MeasureSpec.EXACTLY);
        int ch = MeasureSpec.makeMeasureSpec(Math.max(0, height / Math.max(1, rows()) - gap), MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(cw, ch);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int x = (r - l) * (i % columns) / columns + gap / 2, y = (b - t) * (i / columns) / rows() + gap / 2;
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
        }
    }
}
