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

    /** A list with these rows under {@code header}, which may be null. */
    ListView list(Context c, View header) {
        ListView l = new ListView(c);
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
