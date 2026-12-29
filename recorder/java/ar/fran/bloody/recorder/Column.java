package ar.fran.bloody.recorder;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import ar.fran.bloody.Ui;

/** Centers its child and keeps it from stretching across a tablet. */
final class Column extends ViewGroup {
    private final int max;

    private Column(Context c, int maxDp) {
        super(c);
        max = Ui.dp(c, maxDp);
    }

    static Column wrap(Context c, View child, int maxDp) {
        Column column = new Column(c, maxDp);
        column.addView(child);
        return column;
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h);
        int inner = Math.min(width - getPaddingLeft() - getPaddingRight(), max);
        getChildAt(0).measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height - getPaddingTop() - getPaddingBottom(), MeasureSpec.EXACTLY));
        setMeasuredDimension(width, height);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        View child = getChildAt(0);
        int left = getPaddingLeft() + (r - l - getPaddingLeft() - getPaddingRight() - child.getMeasuredWidth()) / 2;
        child.layout(left, getPaddingTop(), left + child.getMeasuredWidth(), getPaddingTop() + child.getMeasuredHeight());
    }
}
