package ar.fran.bloody.alarm;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import ar.fran.bloody.Ui;

/** Chips side by side, on as many lines as they need. */
final class Flow extends ViewGroup {
    private final int gap;

    Flow(Context c) {
        super(c);
        gap = Ui.dp(c, 4);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        arrange(MeasureSpec.getSize(widthSpec), false);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        arrange(r - l, true);
    }

    private void arrange(int width, boolean place) {
        int x = getPaddingLeft(), y = getPaddingTop(), line = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (!place) v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            if (x + w > width - getPaddingRight() && x > getPaddingLeft()) {
                x = getPaddingLeft();
                y += line + gap;
                line = 0;
            }
            if (place) v.layout(x, y, x + w, y + h);
            x += w + gap;
            line = Math.max(line, h);
        }
        if (!place) setMeasuredDimension(width, y + line + getPaddingBottom());
    }
}
