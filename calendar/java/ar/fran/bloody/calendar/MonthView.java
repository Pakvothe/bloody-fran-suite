package ar.fran.bloody.calendar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import ar.fran.bloody.Ui;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/** A month: weekday names and one cell a day, with the events as bars, or as dots when there is no room. */
final class MonthView extends ViewGroup {
    private static final int MAX_ROWS = 8;

    /** A piece of an event inside one cell. */
    private static final class Bar {
        Event event;
        int row;
        boolean first, last;
    }

    private final Cell[] cells = new Cell[42];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int header;
    private long first;
    private int weeks, month;
    private long selected;
    LongConsumer onDay;

    MonthView(Context c) {
        super(c);
        setWillNotDraw(false);
        small.setTextSize(sp(10));
        small.setTypeface(Ui.regular(c));
        header = Math.round(sp(12) * 2);
        for (int i = 0; i < cells.length; i++) {
            cells[i] = new Cell(c);
            addView(cells[i]);
        }
    }

    /** Grid text grows with the phone's font size only as far as seven columns allow. */
    private float sp(float v) {
        return Fmt.gridSp(getContext(), v);
    }

    static int[] grid(LocalDate d, int firstDayOfWeek) {
        return Core.table(Core.call(Core.MONTH_GRID, d.getYear() + "," + d.getMonthValue() + "," + firstDayOfWeek))[0];
    }

    void show(LocalDate d, long selectedDay, int firstDayOfWeek, List<Event> events) {
        int[] g = grid(d, firstDayOfWeek);
        first = g[0];
        weeks = g[1];
        month = d.getMonthValue();
        selected = selectedDay;
        for (int i = 0; i < cells.length; i++) {
            cells[i].setVisibility(i < weeks * 7 ? VISIBLE : GONE);
            cells[i].bars.clear();
            cells[i].count = 0;
        }
        for (int w = 0; w < weeks; w++) week(w, events);
        for (int i = 0; i < weeks * 7; i++) cells[i].bind(first + i);
        requestLayout();
        invalidate();
    }

    void select(long day) {
        selected = day;
        for (int i = 0; i < weeks * 7; i++) cells[i].bind(first + i);
    }

    /** The core stacks the events of one week so that longer ones keep their row from day to day. */
    private void week(int w, List<Event> events) {
        long from = first + w * 7L, to = from + 6;
        List<Event> here = new ArrayList<>();
        StringBuilder in = new StringBuilder();
        for (Event e : events) {
            if (e.endDay < from || e.startDay > to || here.size() >= 500) continue;
            here.add(e);
            in.append(in.length() == 0 ? "" : ";").append(Math.max(from, e.startDay)).append(',').append(Math.min(to, e.endDay));
        }
        int[][] rows = Core.table(Core.call(Core.ROWS, in.toString()).replace(';', ','));
        for (int i = 0; i < here.size(); i++) {
            Event e = here.get(i);
            int row = rows[0][i];
            for (long day = Math.max(from, e.startDay); day <= Math.min(to, e.endDay); day++) {
                Cell cell = cells[(int) (day - first)];
                cell.count++;
                if (row >= MAX_ROWS) continue;
                Bar b = new Bar();
                b.event = e;
                b.row = row;
                b.first = day == e.startDay || day == from;
                b.last = day == e.endDay || day == to;
                cell.bars.add(b);
            }
        }
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        if (weeks == 0) return;
        int cw = getMeasuredWidth() / 7, ch = Math.max(0, getMeasuredHeight() - header) / weeks;
        for (int i = 0; i < weeks * 7; i++) {
            cells[i].measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (weeks == 0) return;
        int width = r - l, height = Math.max(0, b - t - header);
        for (int i = 0; i < weeks * 7; i++) {
            int x = i % 7, y = i / 7;
            cells[i].layout(x * width / 7, header + y * height / weeks, (x + 1) * width / 7, header + (y + 1) * height / weeks);
        }
    }

    @Override protected void onDraw(Canvas c) {
        if (weeks == 0) return;
        paint.setTextSize(sp(12));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Ui.strong(getContext()));
        paint.setColor(getContext().getColor(R.color.dim));
        for (int i = 0; i < 7; i++) {
            c.drawText(Fmt.weekday(first + i), (i + 0.5f) * getWidth() / 7, header / 2f + paint.getTextSize() / 3, paint);
        }
        paint.setColor(getContext().getColor(R.color.hairline));
        float height = getHeight() - header;
        for (int y = 0; y < weeks; y++) c.drawRect(0, header + y * height / weeks, getWidth(), header + y * height / weeks + 1, paint);
    }

    private final class Cell extends View {
        final List<Bar> bars = new ArrayList<>();
        int count;
        private long day;

        Cell(Context c) {
            super(c);
            setFocusable(true);
            setBackground(Ui.round(c, 0, 8));
            setOnClickListener(v -> {
                if (onDay != null) onDay.accept(day);
            });
        }

        void bind(long d) {
            day = d;
            setSelected(d == selected);
            setContentDescription(Fmt.date(d) + ", " + getResources().getQuantityString(R.plurals.events, count, count));
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            Context context = getContext();
            LocalDate date = LocalDate.ofEpochDay(day);
            boolean today = day == Fmt.today(), other = date.getMonthValue() != month;
            float number = sp(13), width = getWidth(), circle = number * 0.85f;
            float cx = width / 2, cy = circle + Ui.dp(context, 2);
            paint.setTypeface(Ui.mono(context));
            paint.setTextSize(number);
            paint.setTextAlign(Paint.Align.CENTER);
            if (today) {
                paint.setColor(context.getColor(R.color.action));
                c.drawCircle(cx, cy, circle, paint);
            } else if (day == selected) {
                paint.setColor(context.getColor(R.color.tint));
                c.drawCircle(cx, cy, circle, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Ui.dp(context, 1.5f));
                paint.setColor(context.getColor(R.color.accent));
                c.drawCircle(cx, cy, circle, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            paint.setColor(context.getColor(today ? R.color.on_accent : other ? R.color.dim : R.color.text));
            c.drawText(Integer.toString(date.getDayOfMonth()), cx, cy + number * 0.36f, paint);

            float top = cy + circle + Ui.dp(context, 2), line = small.getTextSize() * 1.35f;
            int fit = (int) ((getHeight() - top) / line);
            if (fit < 2 || width < Ui.dp(context, 36)) {
                float r = Math.min(Ui.dp(context, 3), width / 12);
                int dots = Math.min(3, bars.size());
                for (int i = 0; i < dots; i++) {
                    paint.setColor(Colors.mark(context, bars.get(i).event.color));
                    c.drawCircle(cx + (i - (dots - 1) / 2f) * r * 3, Math.min(top + r, getHeight() - r), r, paint);
                }
                return;
            }
            int room = count > fit ? fit - 1 : fit, drawn = 0;
            for (Bar b : bars) {
                if (b.row >= room) continue;
                drawn++;
                float y = top + b.row * line, left = b.first ? Ui.dp(context, 1) : 0, right = width - (b.last ? Ui.dp(context, 1) : 0);
                float bottom = y + line - Ui.dp(context, 2), r = Ui.dp(context, 3);
                if (b.event.allDay || b.event.startDay != b.event.endDay) {
                    // Rounded only where the event starts or ends: the rest joins its neighbour.
                    paint.setColor(Colors.fill(context, b.event.color));
                    c.drawRoundRect(left, y, right, bottom, r, r, paint);
                    if (!b.first) c.drawRect(left, y, left + r, bottom, paint);
                    if (!b.last) c.drawRect(right - r, y, right, bottom, paint);
                    small.setColor(Colors.ink(context, b.event.color));
                } else {
                    paint.setColor(Colors.mark(context, b.event.color));
                    c.drawRoundRect(left, y + 1, left + Ui.dp(context, 2), bottom - 1, r, r, paint);
                    small.setColor(context.getColor(other ? R.color.dim : R.color.text));
                }
                if (b.first) {
                    String title = b.event.title.isEmpty() ? context.getString(R.string.no_title) : b.event.title;
                    float from = left + Ui.dp(context, 3);
                    c.drawText(title, 0, small.breakText(title, true, right - from, null), from, y + small.getTextSize(), small);
                }
            }
            if (count > drawn) {
                small.setColor(context.getColor(R.color.dim));
                c.drawText("+" + (count - drawn), Ui.dp(context, 3), top + room * line + small.getTextSize(), small);
            }
        }
    }
}
