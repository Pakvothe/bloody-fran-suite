package ar.fran.bloody.files;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The one list of the app. Rows are recycled and only get texts that are already made. */
final class RowAdapter extends BaseAdapter {
    private final Context context;
    private final Set<String> selected;
    final ArrayList<Row> rows = new ArrayList<>();

    // Made once: binding happens on every frame of a scroll.
    private final ColorStateList accent, dim;

    RowAdapter(Context c, Set<String> selected) {
        context = c;
        this.selected = selected;
        accent = ColorStateList.valueOf(c.getColor(R.color.accent));
        dim = ColorStateList.valueOf(c.getColor(R.color.text_dim));
    }

    void set(List<Row> all) {
        rows.clear();
        rows.addAll(all);
        notifyDataSetChanged();
    }

    /** Looked up the first time a row is shown, then kept in the row. */
    private static int icon(Row r) {
        if (r.icon == 0) r.icon = r.dir ? R.drawable.ic_folder : type(r);
        return r.icon;
    }

    private static int type(Row r) {
        String type = OpenProvider.type(r.name.toLowerCase(Locale.ROOT));
        if (type.startsWith("image/")) return R.drawable.ic_image;
        if (type.startsWith("video/")) return R.drawable.ic_video;
        if (type.startsWith("audio/")) return R.drawable.ic_audio;
        if (type.equals("application/zip")) return R.drawable.ic_zip;
        return R.drawable.ic_file;
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Row getItem(int i) { return rows.get(i); }
    @Override public long getItemId(int i) { return i; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public int getItemViewType(int i) { return rows.get(i).header ? 1 : 0; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int i) { return !rows.get(i).header; }

    private static final class Holder {
        ImageView icon;
        TextView name, sub;
    }

    @Override public View getView(int i, View view, ViewGroup parent) {
        Row row = rows.get(i);
        if (row.header) {
            TextView t = (TextView) view;
            if (t == null) {
                t = Ui.text(context, "", 14, R.color.accent);
                t.setPadding(Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 4));
                t.setAccessibilityHeading(true);
            }
            t.setText(row.name);
            return t;
        }
        Holder h;
        if (view == null) {
            h = new Holder();
            LinearLayout line = new LinearLayout(context);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(Ui.dp(context, 60));
            line.setPadding(Ui.dp(context, 16), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8));
            h.icon = new ImageView(context);
            line.addView(h.icon, Ui.dp(context, 32), Ui.dp(context, 32));
            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Ui.dp(context, 16), 0, 0, 0);
            h.name = Ui.text(context, "", 16, R.color.text);
            h.name.setMaxLines(2);
            h.name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            texts.addView(h.name);
            h.sub = Ui.text(context, "", 13, R.color.text_dim);
            texts.addView(h.sub);
            line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            line.setTag(h);
            view = line;
        } else {
            h = (Holder) view.getTag();
        }
        boolean on = row.file != null && selected.contains(row.file.getPath());
        h.icon.setImageResource(on ? R.drawable.ic_check : icon(row));
        h.icon.setImageTintList(on || row.dir || row.action != null ? accent : dim);
        h.name.setText(row.name);
        h.sub.setText(row.sub);
        h.sub.setVisibility(row.sub.isEmpty() ? View.GONE : View.VISIBLE);
        view.setBackgroundColor(on ? context.getColor(R.color.surface_high) : 0);
        view.setSelected(on);
        return view;
    }
}
