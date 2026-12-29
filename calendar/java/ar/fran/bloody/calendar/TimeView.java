package ar.fran.bloody.calendar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.provider.CalendarContract.Attendees;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** One day or a week over an hour grid, with a row on top for what lasts all day. */
final class TimeView extends LinearLayout {
    Consumer<Event> onEvent;
    Consumer<LocalDateTime> onSlot;
    Consumer<Long> onDay;

    private final LinearLayout names;
    private final Block allDay;
    private final ScrollView allDayScroll, scroll;
    private final Block grid;
    private final int gutter, hour;
    private long first;
    private int days = 1;
    private boolean scrolled;
    /** Chips of the period before, to be used again: a busy week has dozens. */
    private final java.util.ArrayDeque<TextView> spare = new java.util.ArrayDeque<>();

    TimeView(Context c) {
        super(c);
        setOrientation(VERTICAL);
        float scale = c.getResources().getConfiguration().fontScale;
        gutter = Ui.dp(c, 44 * Math.max(1, scale));
        hour = Ui.dp(c, 52 * Math.max(1, scale));
        names = new LinearLayout(c);
        names.setPadding(gutter, 0, 0, 0);
        addView(names, new LayoutParams(-1, -2));
        allDay = new Block(c, false);
        allDayScroll = new ScrollView(c) {
            @Override protected void onMeasure(int w, int h) {
                // A few rows; the rest scrolls.
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(Ui.dp(getContext(), 92), MeasureSpec.AT_MOST));
            }
        };
        allDayScroll.addView(allDay);
        addView(allDayScroll, new LayoutParams(-1, -2));
        View line = new View(c);
        line.setBackgroundColor(c.getColor(R.color.surface_high));
        addView(line, new LayoutParams(-1, Ui.dp(c, 1)));
        grid = new Block(c, true);
        scroll = new ScrollView(c);
        scroll.addView(grid);
        addView(scroll, new LayoutParams(-1, 0, 1));
    }

    int scrollPosition() {
        return scroll.getScrollY();
    }

    void restoreScroll(int y) {
        if (y < 0) return;
        scrolled = true;
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    /** Redraws the line of the current time. */
    void tick() {
        grid.invalidate();
    }

    void show(long firstDay, int count, List<Event> events) {
        first = firstDay;
        days = count;
        keep(allDay);
        keep(grid);
        long today = Fmt.today();
        for (int i = 0; i < days; i++) {
            long day = first + i;
            String number = Integer.toString(java.time.LocalDate.ofEpochDay(day).getDayOfMonth());
            // The mode does not change within one view, so the names are made once.
            if (names.getChildCount() <= i) {
                TextView t = Ui.button(getContext(), "", 13, R.color.text, 0, null, v -> onDay.accept((Long) v.getTag()));
                if (days > 1) {
                    t.setMinWidth(0);
                    t.setMaxLines(2);
                }
                names.addView(t, new LayoutParams(0, -2, 1));
            }
            TextView t = (TextView) names.getChildAt(i);
            t.setText(days == 1 ? Fmt.date(day) : Fmt.weekday(day) + "\n" + number);
            t.setTextColor(getContext().getColor(day == today ? R.color.accent : R.color.text));
            t.setContentDescription(Fmt.date(day));
            t.setTag(day);
        }
        top(events);
        for (int i = 0; i < days; i++) column(i, events);
        allDayScroll.setVisibility(allDay.getChildCount() == 0 ? GONE : VISIBLE);
        if (!scrolled) {
            scrolled = true;
            int from = today >= first && today < first + days ? Math.max(0, LocalTime.now().getHour() - 1) : 8;
            scroll.post(() -> scroll.scrollTo(0, from * hour));
        }
        grid.invalidate();
    }

    private void keep(ViewGroup from) {
        for (int i = 0; i < from.getChildCount() && spare.size() < 200; i++) spare.add((TextView) from.getChildAt(i));
        from.removeAllViews();
    }

    /** All-day events and those of a day or more. */
    private static boolean onTop(Event e) {
        return e.allDay || e.end - e.begin >= Event.DAY_MS;
    }

    private void top(List<Event> events) {
        List<Event> here = new ArrayList<>();
        StringBuilder in = new StringBuilder();
        for (Event e : events) {
            if (!onTop(e) || e.endDay < first || e.startDay >= first + days || here.size() >= 100) continue;
            here.add(e);
            in.append(in.length() == 0 ? "" : ";").append(Math.max(0, e.startDay - first)).append(',')
                    .append(Math.min(days - 1, e.endDay - first));
        }
        String rows = Core.call(Core.ROWS, in.toString());
        if (here.isEmpty() || rows == null) return;
        String[] row = rows.split(";");
        for (int i = 0; i < here.size(); i++) {
            Event e = here.get(i);
            Place p = new Place();
            p.from = (int) Math.max(0, e.startDay - first);
            p.to = (int) Math.min(days - 1, e.endDay - first) + 1;
            p.top = Integer.parseInt(row[i]);
            TextView chip = chip(e, Fmt.span(getContext(), e, Math.max(first, e.startDay)));
            chip.setText(e.title.isEmpty() ? getContext().getString(R.string.no_title) : e.title);
            chip.setSingleLine(true);
            p.event = e;
            allDay.add(chip, p);
        }
    }

    private void column(int i, List<Event> events) {
        long day = first + i;
        List<Event> here = new ArrayList<>();
        List<int[]> times = new ArrayList<>();
        StringBuilder in = new StringBuilder();
        for (Event e : events) {
            if (onTop(e) || !e.on(day) || here.size() >= 500) continue;
            int from = day == e.startDay ? e.startMinute : 0;
            int to = day == e.endDay ? Math.min(24 * 60, e.endMinute) : 24 * 60;
            here.add(e);
            times.add(new int[] {from, Math.max(from, to)});
            in.append(in.length() == 0 ? "" : ";").append(from).append(',').append(to);
        }
        if (here.isEmpty()) return;
        int[][] slots = Core.table(Core.call(Core.COLUMNS, in.toString()));
        for (int n = 0; n < slots.length; n++) {
            Event e = here.get(n);
            Place p = new Place();
            p.day = i;
            p.from = slots[n][0];
            p.of = slots[n][1];
            p.to = slots[n][0] + slots[n][2];
            p.top = times.get(n)[0];
            p.bottom = Math.min(24 * 60, Math.max(times.get(n)[1], p.top + 30));
            p.event = e;
            grid.add(chip(e, Fmt.span(getContext(), e, day)), p);
        }
    }

    private TextView chip(Event e, String time) {
        String title = e.title.isEmpty() ? getContext().getString(R.string.no_title) : e.title;
        TextView t = spare.poll();
        if (t == null) {
            t = new TextView(getContext());
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.TOP);
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(Ui.dp(getContext(), 4));
            t.setBackground(new RippleDrawable(ColorStateList.valueOf(getContext().getColor(R.color.ripple)), shape, null));
            t.setOnClickListener(v -> onEvent.accept((Event) ((Place) v.getTag()).event));
        }
        t.setSingleLine(false);
        t.setMaxLines(Integer.MAX_VALUE);
        t.setText(e.location.isEmpty() ? title : title + "\n" + e.location);
        t.setContentDescription(title + ", " + time);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, days == 1 ? 13 : 10);
        boolean declined = e.selfStatus == Attendees.ATTENDEE_STATUS_DECLINED;
        t.setPaintFlags(declined ? t.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                : t.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        t.setTextColor(MonthView.on(e.color));
        ((GradientDrawable) ((RippleDrawable) t.getBackground()).getDrawable(0)).setColor(e.color);
        int pad = Ui.dp(getContext(), days == 1 ? 4 : 2);
        t.setPadding(pad, 0, pad, 0);
        return t;
    }

    /** Where a chip goes: columns {@code from} to {@code to}; {@code top} is a row, or minutes in the grid. */
    private static final class Place {
        int day, from, to, of, top, bottom;
        Event event;
    }

    private final class Block extends ViewGroup {
        private final boolean hours;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downX, downY;
        private final int row;
        private final String[] labels = new String[24];

        Block(Context c, boolean hours) {
            super(c);
            this.hours = hours;
            row = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22, c.getResources().getDisplayMetrics()));
            setWillNotDraw(false);
            if (hours) {
                for (int i = 1; i < 24; i++) labels[i] = Fmt.hour(c, i);
                setFocusable(true);
                setContentDescription(c.getString(R.string.hour_grid));
                setOnClickListener(v -> tapped());
            }
        }

        void add(View v, Place p) {
            v.setTag(p);
            addView(v);
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w), height = hours ? 24 * hour : 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                Place p = (Place) v.getTag();
                int cw, ch;
                if (hours) {
                    float column = (width - gutter) / (float) days;
                    cw = (int) (column * (p.to - p.from) / p.of);
                    ch = (p.bottom - p.top) * hour / 60;
                } else {
                    cw = (width - gutter) * (p.to - p.from) / days;
                    ch = row;
                    height = Math.max(height, (p.top + 1) * (row + Ui.dp(getContext(), 2)));
                }
                v.measure(MeasureSpec.makeMeasureSpec(Math.max(0, cw - Ui.dp(getContext(), 1)), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.max(0, ch - Ui.dp(getContext(), 1)), MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(width, height);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            float column = (r - l - gutter) / (float) days;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                Place p = (Place) v.getTag();
                int x = hours ? (int) (gutter + column * p.day + column * p.from / p.of) : (int) (gutter + column * p.from);
                int y = hours ? p.top * hour / 60 : p.top * (row + Ui.dp(getContext(), 2));
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            }
        }

        @Override protected void onDraw(Canvas c) {
            if (!hours) return;
            paint.setColor(getContext().getColor(R.color.surface_high));
            float column = (getWidth() - gutter) / (float) days;
            for (int i = 0; i < 24; i++) c.drawRect(gutter, i * hour, getWidth(), i * hour + 1, paint);
            for (int i = 0; i < days; i++) c.drawRect(gutter + i * column, 0, gutter + i * column + 1, getHeight(), paint);
            paint.setColor(getContext().getColor(R.color.text_dim));
            paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10, getResources().getDisplayMetrics()));
            for (int i = 1; i < 24; i++) c.drawText(labels[i], Ui.dp(getContext(), 4), i * hour + paint.getTextSize() / 3, paint);
        }

        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            long today = Fmt.today();
            if (!hours || today < first || today >= first + days) return;
            float column = (getWidth() - gutter) / (float) days, x = gutter + (today - first) * column;
            LocalTime now = LocalTime.now();
            float y = (now.getHour() * 60 + now.getMinute()) * hour / 60f;
            paint.setColor(getContext().getColor(R.color.accent));
            c.drawRect(x, y - Ui.dp(getContext(), 1), x + column, y + Ui.dp(getContext(), 1), paint);
            c.drawCircle(x, y, Ui.dp(getContext(), 4), paint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (hours && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = e.getX();
                downY = e.getY();
            }
            return super.onTouchEvent(e);
        }

        /** A tap on an empty hour starts an event there. */
        private void tapped() {
            if (downX < gutter) return;
            int day = Math.min(days - 1, (int) ((downX - gutter) * days / (getWidth() - gutter)));
            int at = Math.max(0, Math.min(23, (int) (downY / hour)));
            onSlot.accept(java.time.LocalDate.ofEpochDay(first + day).atTime(at, 0));
        }
    }
}
