package ar.fran.bloody.calendar;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.res.Resources;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/** A repetition rule in words, and the sheet that builds one. */
final class Repeat {
    private Repeat() {}

    private static final int[] UNITS = {R.plurals.every_day, R.plurals.every_week, R.plurals.every_month, R.plurals.every_year};

    /** The local date of an UNTIL value, or -1. */
    static long untilDay(String until, ZoneId zone) {
        try {
            if (until.length() == 8) return LocalDate.parse(until, DateTimeFormatter.BASIC_ISO_DATE).toEpochDay();
            return Instant.from(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX").parse(until)).atZone(zone)
                    .toLocalDate().toEpochDay();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    static String describe(Context c, String rrule, long begin, boolean allDay) {
        Rule r = Rule.parse(rrule);
        if (r == null) return c.getString(R.string.custom_repeat);
        Resources res = c.getResources();
        StringBuilder out = new StringBuilder(res.getQuantityString(UNITS[r.freq], r.interval, r.interval));
        if (r.weekdays != 0) {
            out.append(": ");
            String sep = "";
            for (int i = 0; i < 7; i++) {
                if ((r.weekdays & 1 << i) == 0) continue;
                // 1970-01-05 is a Monday.
                out.append(sep).append(Fmt.weekday(4 + i));
                sep = ", ";
            }
        }
        if (r.count > 0) out.append(", ").append(res.getQuantityString(R.plurals.times, r.count, r.count));
        long until = untilDay(r.until, allDay ? ZoneOffset.UTC : ZoneId.systemDefault());
        if (until >= 0) out.append(", ").append(c.getString(R.string.until_date, Fmt.shortDate(until)));
        return out.toString();
    }

    /** {@code current} may be null. The answer is null for an event that does not repeat. */
    static void ask(Activity c, String current, LocalDate start, boolean allDay, ZoneId zone, int firstDay,
                    Consumer<String> done) {
        Rule parsed = Rule.parse(current);
        Rule r = parsed != null ? parsed : new Rule();
        // Frequency 0 to 3, or -1 for none; how it ends: 0 never, 1 on a date, 2 after a number of times.
        int[] kind = {current == null ? -1 : r.freq};
        long known = untilDay(r.until, allDay ? ZoneOffset.UTC : zone);
        int[] ending = {r.count > 0 ? 2 : known >= 0 ? 1 : 0};
        LocalDate[] until = {known >= 0 ? LocalDate.ofEpochDay(known) : start.plusMonths(r.freq == Rule.YEARLY ? 60 : 3)};

        LinearLayout box = column(c);
        LinearLayout kinds = column(c);
        box.addView(kinds);
        LinearLayout more = column(c);
        more.addView(label(c, R.string.interval));
        EditText interval = number(c, r.interval);
        more.addView(interval);

        LinearLayout days = column(c);
        days.setPadding(0, Ui.dp(c, 8), 0, 0);
        boolean[] on = new boolean[7];
        int chosen = r.weekdays != 0 ? r.weekdays : 1 << (start.getDayOfWeek().getValue() - 1);
        CharSequence[] names = new CharSequence[7];
        for (int n = 0; n < 7; n++) {
            int i = (firstDay - 1 + n) % 7;
            on[n] = (chosen & 1 << i) != 0;
            names[n] = Fmt.weekday(4 + i);
        }
        TextView[][] weekdays = new TextView[1][];
        weekdays[0] = Pills.grid(days, names, 4, n -> {
            on[n] = !on[n];
            Pills.choose(weekdays[0][n], on[n]);
        });
        for (int n = 0; n < 7; n++) Pills.choose(weekdays[0][n], on[n]);
        more.addView(days);

        more.addView(label(c, R.string.ends));
        LinearLayout endings = column(c);
        more.addView(endings);
        TextView date = Ui.secondary(c, Fmt.shortDate(until[0].toEpochDay()), null);
        date.setOnClickListener(v -> new DatePickerDialog(c, (p, y, m, d) -> {
            until[0] = LocalDate.of(y, m + 1, d);
            date.setText(Fmt.shortDate(until[0].toEpochDay()));
        }, until[0].getYear(), until[0].getMonthValue() - 1, until[0].getDayOfMonth()).show());
        more.addView(date, below(c));
        EditText count = number(c, r.count > 0 ? r.count : 10);
        count.setContentDescription(c.getString(R.string.ends_after));
        more.addView(count, below(c));
        box.addView(more);

        TextView[][] kindPills = new TextView[1][], endPills = new TextView[1][];
        Runnable update = () -> {
            for (int i = 0; i < 5; i++) Pills.choose(kindPills[0][i], i == kind[0] + 1);
            for (int i = 0; i < 3; i++) Pills.choose(endPills[0][i], i == ending[0]);
            more.setVisibility(kind[0] < 0 ? View.GONE : View.VISIBLE);
            days.setVisibility(kind[0] == Rule.WEEKLY ? View.VISIBLE : View.GONE);
            date.setVisibility(ending[0] == 1 ? View.VISIBLE : View.GONE);
            count.setVisibility(ending[0] == 2 ? View.VISIBLE : View.GONE);
        };
        kindPills[0] = Pills.grid(kinds, new CharSequence[] {c.getString(R.string.never_repeats), c.getString(R.string.daily),
                c.getString(R.string.weekly), c.getString(R.string.monthly), c.getString(R.string.yearly)}, 2, i -> {
            kind[0] = i - 1;
            update.run();
        });
        endPills[0] = Pills.grid(endings, new CharSequence[] {c.getString(R.string.ends_never), c.getString(R.string.ends_on),
                c.getString(R.string.ends_after)}, 3, i -> {
            ending[0] = i;
            update.run();
        });
        update.run();

        new Sheet(c, c.getString(R.string.repetition)).view(box).primary(c.getString(R.string.ok), () -> {
            if (kind[0] < 0) {
                done.accept(null);
                return;
            }
            Rule out = new Rule();
            out.freq = kind[0];
            out.weekStart = parsed != null ? parsed.weekStart : firstDay - 1;
            out.interval = value(interval, 999);
            if (out.freq == Rule.WEEKLY) {
                for (int n = 0; n < 7; n++) if (on[n]) out.weekdays |= 1 << (firstDay - 1 + n) % 7;
            }
            if (ending[0] == 2) out.count = value(count, 9999);
            if (ending[0] == 1) {
                LocalDate last = until[0].isBefore(start) ? start : until[0];
                out.until = allDay ? last.format(DateTimeFormatter.BASIC_ISO_DATE)
                        : Writer.utc(last.atTime(LocalTime.of(23, 59, 59)).atZone(zone).toInstant().toEpochMilli());
            }
            done.accept(out.text());
        }).show();
    }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static TextView label(Context c, int text) {
        TextView t = Ui.label(c, c.getString(text));
        t.setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 8));
        return t;
    }

    private static LinearLayout.LayoutParams below(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Ui.dp(c, 8);
        return p;
    }

    private static EditText number(Context c, int value) {
        EditText e = Ui.field(new EditText(c));
        e.setTypeface(Ui.mono(c));
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(Integer.toString(value));
        e.setSingleLine(true);
        return e;
    }

    private static int value(EditText e, int max) {
        try {
            return Math.max(1, Math.min(max, Integer.parseInt(e.getText().toString().trim())));
        } catch (NumberFormatException x) {
            return 1;
        }
    }
}
