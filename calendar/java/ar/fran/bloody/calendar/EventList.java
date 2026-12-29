package ar.fran.bloody.calendar;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.provider.CalendarContract.Attendees;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Rows of a list of events: a heading for each day, the events, and notes or links between them. */
final class EventList extends BaseAdapter {
    static final class Row {
        long day;
        Event event;
        /** A day heading, or a note; with an action it is a link. */
        CharSequence text;
        boolean heading;
        Runnable action;
    }

    final List<Row> rows = new ArrayList<>();
    private final Context context;

    EventList(Context c) {
        context = c;
    }

    static Row event(Event e, long day) {
        Row r = new Row();
        r.event = e;
        r.day = day;
        return r;
    }

    static Row note(CharSequence text, long day, Runnable action) {
        Row r = new Row();
        r.text = text;
        r.day = day;
        r.action = action;
        return r;
    }

    /** Adds the days {@code from} to {@code to} that have events, grouped by the core. */
    static List<Row> grouped(Context c, List<Event> events, long from, long to) {
        List<Row> out = new ArrayList<>();
        int count = Math.min(events.size(), 19000);
        StringBuilder in = new StringBuilder().append(from).append(',').append(to);
        for (int i = 0; i < count; i++) {
            Event e = events.get(i);
            in.append(';').append(e.startDay).append(',').append(e.endDay).append(',').append(e.allDay ? 1 : 0)
                    .append(',').append(e.startMinute);
        }
        String days = Core.call(Core.BY_DAY, in.toString());
        if (days == null || days.isEmpty()) return out;
        for (String group : days.split(";")) {
            int colon = group.indexOf(':');
            long day = Long.parseLong(group.substring(0, colon));
            out.add(headingRow(c, day));
            for (String index : group.substring(colon + 1).split(",")) out.add(event(events.get(Integer.parseInt(index)), day));
        }
        return out;
    }

    static Row headingRow(Context c, long day) {
        Row r = new Row();
        r.day = day;
        r.heading = true;
        long today = Fmt.today();
        String date = Fmt.date(day);
        r.text = day == today ? c.getString(R.string.today) + " · " + date
                : day == today + 1 ? c.getString(R.string.tomorrow) + " · " + date : date;
        return r;
    }

    /** The first row of {@code day} or later; the end if there is none. */
    int position(long day) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).day >= day) return i;
        return Math.max(0, rows.size() - 1);
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Object getItem(int i) { return rows.get(i); }
    @Override public long getItemId(int i) { return i; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public int getItemViewType(int i) { return rows.get(i).event == null ? 0 : 1; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int i) { return rows.get(i).event != null || rows.get(i).action != null; }

    private static final class Holder {
        View bar;
        GradientDrawable shape;
        TextView title, detail;
    }

    @Override public View getView(int i, View old, ViewGroup parent) {
        Row row = rows.get(i);
        if (row.event == null) {
            TextView t = old != null ? (TextView) old : Ui.text(context, "", 15, R.color.text_dim);
            if (old == null) {
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            }
            t.setText(row.text);
            t.setTextColor(context.getColor(row.action != null || (row.heading && row.day == Fmt.today())
                    ? R.color.accent : row.heading ? R.color.text : R.color.text_dim));
            t.setTypeface(null, row.heading ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            t.setPadding(Ui.dp(context, 16), Ui.dp(context, row.heading ? 14 : 8), Ui.dp(context, 16), Ui.dp(context, 4));
            t.setMinHeight(row.action != null ? Ui.dp(context, 48) : 0);
            t.setAccessibilityHeading(row.heading);
            return t;
        }
        Holder h;
        if (old == null) {
            h = new Holder();
            LinearLayout line = new LinearLayout(context);
            line.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            line.setPadding(Ui.dp(context, 16), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8));
            line.setMinimumHeight(Ui.dp(context, 56));
            line.setGravity(Gravity.CENTER_VERTICAL);
            h.bar = new View(context);
            h.shape = new GradientDrawable();
            h.shape.setCornerRadius(Ui.dp(context, 3));
            h.bar.setBackground(h.shape);
            line.addView(h.bar, new LinearLayout.LayoutParams(Ui.dp(context, 5), -1));
            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Ui.dp(context, 12), 0, 0, 0);
            h.title = Ui.text(context, "", 16, R.color.text);
            h.title.setMaxLines(2);
            h.title.setEllipsize(TextUtils.TruncateAt.END);
            h.detail = Ui.text(context, "", 13, R.color.text_dim);
            h.detail.setMaxLines(1);
            h.detail.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(h.title);
            texts.addView(h.detail);
            line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            line.setTag(h);
            old = line;
        } else {
            h = (Holder) old.getTag();
        }
        Event e = row.event;
        h.shape.setColor(e.color);
        h.title.setText(e.title.isEmpty() ? context.getString(R.string.no_title) : e.title);
        boolean declined = e.selfStatus == Attendees.ATTENDEE_STATUS_DECLINED;
        h.title.setPaintFlags(declined ? h.title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                : h.title.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        h.detail.setText(e.location.isEmpty() ? Fmt.span(context, e, row.day) : Fmt.span(context, e, row.day) + " · " + e.location);
        return old;
    }
}
