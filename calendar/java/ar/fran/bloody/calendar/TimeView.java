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
        float scale = Math.min(1.3f, c.getResources().getConfiguration().fontScale);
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
        line.setBackgroundColor(c.getColor(R.color.hairline));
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
            if (names.getChildCount() <= i) names.addView(name(), new LayoutParams(0, -2, 1));
            LinearLayout cell = (LinearLayout) names.getChildAt(i);
            TextView weekday = (TextView) cell.getChildAt(0), dot = (TextView) cell.getChildAt(1);
            weekday.setText(days == 1 ? Fmt.weekdayMonth(day) : Fmt.weekday(day));
            weekday.setTextColor(getContext().getColor(day == today ? R.color.accent : R.color.dim));
            dot.setText(number);
            dot.setTextColor(getContext().getColor(day == today ? R.color.on_accent : R.color.text));
            dot.setBackground(day == today ? Ui.shape(getContext(), getContext().getColor(R.color.action), 999) : null);
            cell.setContentDescription(Fmt.date(day));
            cell.setTag(day);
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

    /** A day's name over its number. */
    private LinearLayout name() {
        Context c = getContext();
        LinearLayout cell = new LinearLayout(c);
        cell.setOrientation(VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setMinimumHeight(Ui.dp(c, 56));
        cell.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4));
        cell.setBackground(Ui.round(c, 0, 14));
        cell.setFocusable(true);
        cell.setOnClickListener(v -> onDay.accept((Long) v.getTag()));
        TextView weekday = Ui.label(c, "");
        weekday.setGravity(Gravity.CENTER);
        weekday.setMaxLines(1);
        weekday.setAccessibilityHeading(false);
        cell.addView(weekday, new LayoutParams(-1, -2));
        TextView number = Ui.figure(c, "", 17);
        number.setGravity(Gravity.CENTER);
        float large = Math.max(1, Math.min(1.3f, c.getResources().getConfiguration().fontScale));
        number.setTextSize(TypedValue.COMPLEX_UNIT_PX, Fmt.gridSp(c, c.getResources().getConfiguration().screenWidthDp < 360 ? 14 : 17));
        weekday.setTextSize(TypedValue.COMPLEX_UNIT_PX, Fmt.gridSp(c, c.getResources().getConfiguration().screenWidthDp < 360 ? 10 : 12));
        weekday.setLetterSpacing(0);
        int size = Ui.dp(c, 30 * large);
        cell.addView(number, new LayoutParams(size, size));
        return cell;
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
            chip.setGravity(Gravity.CENTER_VERTICAL);
            ((Chip) chip).oneLine = true;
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
        Chip t = (Chip) spare.poll();
        if (t == null) {
            t = new Chip(getContext());
            t.setOnClickListener(v -> onEvent.accept(((Place) v.getTag()).event));
        }
        t.oneLine = false;
        t.setSingleLine(false);
        t.setGravity(Gravity.TOP);
        t.setMaxLines(Integer.MAX_VALUE);
        t.setText(e.location.isEmpty() ? title : title + "\n" + e.location);
        t.setContentDescription(title + ", " + time);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Fmt.gridSp(getContext(), days == 1 ? 14 : 11));
        boolean declined = e.selfStatus == Attendees.ATTENDEE_STATUS_DECLINED;
        t.setPaintFlags(declined ? t.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                : t.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        t.setTextColor(Colors.ink(getContext(), e.color));
        t.shape.setColor(Colors.fill(getContext(), e.color));
        t.mark.setColor(Colors.mark(getContext(), e.color));
        int pad = Ui.dp(getContext(), days == 1 ? 10 : 6);
        t.setPadding(pad, Ui.dp(getContext(), 2), Ui.dp(getContext(), 2), 0);
        return t;
    }

    /** An event block: a soft fill with the calendar's color down its side. */
    private static final class Chip extends TextView {
        final GradientDrawable shape;
        /** An all-day bar, however tall large text makes its row. */
        boolean oneLine;
        final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float width, radius;

        Chip(Context c) {
            super(c);
            width = Ui.dp(c, 3);
            radius = Ui.dp(c, 6);
            shape = Ui.shape(c, 0, 6);
            setBackground(new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.ripple)), shape, null));
            setTypeface(Ui.strong(c));
            setIncludeFontPadding(false);
            setEllipsize(TextUtils.TruncateAt.END);
            setGravity(Gravity.TOP);
        }

        /** Only whole lines: a short event gets one line ending in an ellipsis, in smaller text if need be. */
        @Override protected void onMeasure(int w, int h) {
            if (!oneLine && MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) {
                int room = MeasureSpec.getSize(h) - getPaddingTop() - getPaddingBottom();
                if (room < getLineHeight()) {
                    setPadding(getPaddingLeft(), 0, getPaddingRight(), 0);
                    room = MeasureSpec.getSize(h);
                    if (room < getLineHeight()) setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(1, room * 0.8f));
                }
                int lines = Math.max(1, room / getLineHeight());
                if (lines != getMaxLines()) {
                    setSingleLine(lines == 1);
                    if (lines > 1) setMaxLines(lines);
                }
            }
            super.onMeasure(w, h);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.drawRoundRect(0, 0, width, getHeight(), radius, radius, mark);
        }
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
            paint.setColor(getContext().getColor(R.color.hairline));
            float column = (getWidth() - gutter) / (float) days;
            for (int i = 0; i < 24; i++) c.drawRect(gutter, i * hour, getWidth(), i * hour + 1, paint);
            for (int i = 0; i < days; i++) c.drawRect(gutter + i * column, 0, gutter + i * column + 1, getHeight(), paint);
            paint.setColor(getContext().getColor(R.color.dim));
            paint.setTypeface(Ui.mono(getContext()));
            paint.setTextSize(Fmt.gridSp(getContext(), 10));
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
