package ar.fran.bloody.music;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;

/** A list of recycled rows. */
abstract class Rows extends BaseAdapter {
    abstract void bind(RowView row, int i);

    void click(int i) {}

    @Override public Object getItem(int i) {
        return null;
    }

    @Override public long getItemId(int i) {
        return i;
    }

    @Override public View getView(int i, View old, ViewGroup parent) {
        RowView r = old instanceof RowView ? (RowView) old : new RowView(parent.getContext());
        bind(r, i);
        return r;
    }

    /**
     * A list whose quick scrolling handle is there only while the list flies and a moment after. Android gives the
     * whole edge to that handle, seen or not, and there every row has its button.
     */
    static final class Fast extends ListView {
        private boolean quick, touched;
        private final Runnable rest = () -> {
            if (!touched) setFastScrollEnabled(false);
        };

        Fast(Context c) {
            super(c);
        }

        void quick(boolean on) {
            quick = on;
        }

        void moving(int state) {
            if (!quick) return;
            removeCallbacks(rest);
            if (state == OnScrollListener.SCROLL_STATE_FLING) setFastScrollEnabled(true);
            else if (state == OnScrollListener.SCROLL_STATE_IDLE) postDelayed(rest, 1000);
        }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) touched = true;
            boolean taken = super.dispatchTouchEvent(e);
            if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                touched = false;
                if (quick && isFastScrollEnabled()) {
                    removeCallbacks(rest);
                    postDelayed(rest, 1000);
                }
            }
            return taken;
        }
    }

    /** A list with these rows under {@code header}, which may be null. */
    Fast list(Context c, View header) {
        Fast l = new Fast(c);
        l.setDivider(null);
        l.setSelector(new android.graphics.drawable.ColorDrawable(0));
        l.setVerticalFadingEdgeEnabled(false);
        l.setClipToPadding(false);
        l.setPadding(0, 0, 0, ar.fran.bloody.Ui.dp(c, 8));
        if (header != null) l.addHeaderView(header, null, false);
        l.setAdapter(this);
        l.setOnItemClickListener((parent, v, position, id) -> {
            int i = position - l.getHeaderViewsCount();
            if (i >= 0 && i < getCount()) click(i);
        });
        return l;
    }
}
