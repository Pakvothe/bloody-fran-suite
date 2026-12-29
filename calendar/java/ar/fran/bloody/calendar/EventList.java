package ar.fran.bloody.calendar;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Rows of a list of events: a heading for each day, a card for each event, and notes or links between them. */
final class EventList extends BaseAdapter {
    static final class Row {
        long day;
        Event event;
        /** A day heading, or a note; with an action it is a link. */
        CharSequence text;
        boolean heading;
        Runnable action;
    }

    private static final int HEADING = 0, EVENT = 1, NOTE = 2;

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
        String date = Fmt.weekdayMonth(day);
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
    @Override public int getViewTypeCount() { return 3; }

    @Override public int getItemViewType(int i) {
        Row r = rows.get(i);
        return r.event != null ? EVENT : r.heading ? HEADING : NOTE;
    }

    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int i) { return rows.get(i).event != null || rows.get(i).action != null; }

    private static final class Holder {
        TextView from, to, title, place, number, label;
        GradientDrawable mark;
    }

    @Override public View getView(int i, View old, ViewGroup parent) {
        Row row = rows.get(i);
        switch (getItemViewType(i)) {
            case HEADING: return heading(row, old);
            case EVENT: return card(row, old);
            default:
                TextView t = old != null ? (TextView) old : Ui.detail(context, "");
                if (old == null) {
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
                    t.setPadding(Ui.dp(context, 16), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 8));
                }
                t.setText(row.text);
                t.setTextColor(context.getColor(row.action != null ? R.color.accent : R.color.dim));
                t.setMinHeight(row.action != null ? Ui.dp(context, 48) : 0);
                return t;
        }
    }

    /** The day of the month, in a red circle when it is today, and the rest of the date. */
    private View heading(Row row, View old) {
        Holder h;
        if (old == null) {
            h = new Holder();
            LinearLayout line = new LinearLayout(context);
            line.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 4));
            h.number = Ui.figure(context, "", 17);
            h.number.setGravity(Gravity.CENTER);
            int size = Ui.dp(context, 34 * Math.max(1, context.getResources().getConfiguration().fontScale));
            line.addView(h.number, new LinearLayout.LayoutParams(size, size));
            h.label = Ui.label(context, "");
            h.label.setPadding(Ui.dp(context, 12), 0, 0, 0);
            line.addView(h.label, new LinearLayout.LayoutParams(0, -2, 1));
            line.setAccessibilityHeading(true);
            line.setTag(h);
            old = line;
        } else {
            h = (Holder) old.getTag();
        }
        boolean today = row.day == Fmt.today();
        String number = Integer.toString(LocalDate.ofEpochDay(row.day).getDayOfMonth());
        h.number.setText(number);
        h.number.setTextColor(context.getColor(today ? R.color.on_accent : R.color.text));
        h.number.setBackground(today ? Ui.shape(context, context.getColor(R.color.action), 999) : null);
        h.label.setText(row.text);
        h.label.setTextColor(context.getColor(today ? R.color.accent : R.color.dim));
        old.setContentDescription(Fmt.date(row.day));
        return old;
    }

    private View card(Row row, View old) {
        Holder h;
        if (old == null) {
            h = new Holder();
            LinearLayout line = new LinearLayout(context);
            line.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(Ui.dp(context, 64));
            GradientDrawable surface = Ui.shape(context, context.getColor(R.color.surface_high), 14);
            if (context.getResources().getBoolean(R.bool.light_bars)) {
                surface.setStroke(Math.max(1, Ui.dp(context, 1)), context.getColor(R.color.hairline));
            }
            // Inset, so that the cards of one day stand apart without spacer rows.
            int side = Ui.dp(context, 12), gap = Ui.dp(context, 3);
            line.setBackground(new InsetDrawable(new RippleDrawable(android.content.res.ColorStateList.valueOf(
                    context.getColor(R.color.ripple)), surface, null), side, gap, side, gap));
            line.setPadding(Ui.dp(context, 24), Ui.dp(context, 12), Ui.dp(context, 24), Ui.dp(context, 12));

            LinearLayout times = new LinearLayout(context);
            times.setOrientation(LinearLayout.VERTICAL);
            times.setMinimumWidth(Ui.dp(context, 68));
            h.from = Ui.figure(context, "", 15);
            h.to = Ui.figure(context, "", 13);
            h.to.setTextColor(context.getColor(R.color.dim));
            times.addView(h.from);
            times.addView(h.to);
            line.addView(times, new LinearLayout.LayoutParams(-2, -2));

            View bar = new View(context);
            h.mark = Ui.shape(context, 0, 999);
            bar.setBackground(h.mark);
            LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(Ui.dp(context, 4), -1);
            b.setMargins(Ui.dp(context, 10), 0, Ui.dp(context, 12), 0);
            line.addView(bar, b);

            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            h.title = Ui.text(context, "", 16, R.color.text);
            h.title.setTypeface(Ui.strong(context));
            h.title.setMaxLines(2);
            h.title.setEllipsize(TextUtils.TruncateAt.END);
            h.place = Ui.detail(context, "");
            h.place.setMaxLines(1);
            h.place.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(h.title);
            texts.addView(h.place);
            line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            line.setTag(h);
            old = line;
        } else {
            h = (Holder) old.getTag();
        }
        Event e = row.event;
        h.mark.setColor(Colors.mark(context, e.color));
        String title = e.title.isEmpty() ? context.getString(R.string.no_title) : e.title;
        h.title.setText(title);
        boolean declined = e.selfStatus == Attendees.ATTENDEE_STATUS_DECLINED;
        h.title.setPaintFlags(declined ? h.title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                : h.title.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        h.place.setText(e.location);
        h.place.setVisibility(e.location.isEmpty() ? View.GONE : View.VISIBLE);
        // Hours lead in the mono face; "all day" is words.
        boolean whole = e.allDay || (row.day > e.startDay && row.day < e.endDay);
        String from, to = "";
        if (whole) {
            from = context.getString(R.string.all_day);
        } else if (row.day > e.startDay) {
            from = "…";
            to = Fmt.time(context, e.endMinute);
        } else {
            from = Fmt.time(context, e.startMinute);
            to = row.day < e.endDay ? "…" : e.end == e.begin ? "" : Fmt.time(context, e.endMinute);
        }
        h.from.setTypeface(whole ? Ui.regular(context) : Ui.mono(context));
        h.from.setTextSize(whole ? 13 : 15);
        h.from.setText(from);
        h.to.setText(to);
        h.to.setVisibility(to.isEmpty() ? View.GONE : View.VISIBLE);
        old.setContentDescription(title + ", " + Fmt.span(context, e, row.day) + (e.location.isEmpty() ? "" : ", " + e.location));
        return old;
    }
}
