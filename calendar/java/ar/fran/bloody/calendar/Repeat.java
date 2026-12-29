package ar.fran.bloody.calendar;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.res.Resources;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import ar.fran.bloody.Ui;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/** A repetition rule in words, and the dialog that builds one. */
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
    static void ask(Context c, String current, LocalDate start, boolean allDay, ZoneId zone, int firstDay,
                    Consumer<String> done) {
        Rule parsed = Rule.parse(current);
        Rule r = parsed != null ? parsed : new Rule();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), 0);

        RadioGroup kind = new RadioGroup(c);
        int[] names = {R.string.never_repeats, R.string.daily, R.string.weekly, R.string.monthly, R.string.yearly};
        for (int i = 0; i < names.length; i++) {
            RadioButton b = new RadioButton(c);
            b.setId(100 + i);
            b.setText(names[i]);
            b.setMinHeight(Ui.dp(c, 48));
            kind.addView(b);
        }
        box.addView(kind);

        LinearLayout more = new LinearLayout(c);
        more.setOrientation(LinearLayout.VERTICAL);
        more.addView(Ui.text(c, c.getString(R.string.interval), 13, R.color.text_dim));
        EditText interval = number(c, r.interval);
        more.addView(interval);

        // Rows of at most four, so the names fit narrow screens and large fonts.
        LinearLayout days = new LinearLayout(c);
        days.setOrientation(LinearLayout.VERTICAL);
        CheckBox[] checks = new CheckBox[7];
        LinearLayout line = null;
        int chosen = r.weekdays != 0 ? r.weekdays : 1 << (start.getDayOfWeek().getValue() - 1);
        for (int n = 0; n < 7; n++) {
            int i = (firstDay - 1 + n) % 7;
            if (n % 4 == 0) {
                line = new LinearLayout(c);
                days.addView(line);
            }
            checks[i] = new CheckBox(c);
            checks[i].setText(Fmt.weekday(4 + i));
            checks[i].setChecked((chosen & 1 << i) != 0);
            checks[i].setMinHeight(Ui.dp(c, 48));
            line.addView(checks[i], new LinearLayout.LayoutParams(0, -2, 1));
        }
        for (int n = line.getChildCount(); n < 4; n++) line.addView(new View(c), new LinearLayout.LayoutParams(0, 0, 1));
        more.addView(days);

        more.addView(Ui.text(c, c.getString(R.string.ends), 13, R.color.text_dim));
        RadioGroup ends = new RadioGroup(c);
        int[] endNames = {R.string.ends_never, R.string.ends_on, R.string.ends_after};
        RadioButton[] end = new RadioButton[3];
        for (int i = 0; i < 3; i++) {
            end[i] = new RadioButton(c);
            end[i].setId(200 + i);
            end[i].setText(endNames[i]);
            end[i].setMinHeight(Ui.dp(c, 48));
            ends.addView(end[i]);
        }
        more.addView(ends);
        long known = untilDay(r.until, allDay ? ZoneOffset.UTC : zone);
        LocalDate[] until = {known >= 0 ? LocalDate.ofEpochDay(known) : start.plusMonths(r.freq == Rule.YEARLY ? 60 : 3)};
        android.widget.TextView date = Ui.button(c, Fmt.shortDate(until[0].toEpochDay()), 16, R.color.text, R.color.surface, null, null);
        date.setOnClickListener(v -> new DatePickerDialog(c, (p, y, m, d) -> {
            until[0] = LocalDate.of(y, m + 1, d);
            date.setText(Fmt.shortDate(until[0].toEpochDay()));
        }, until[0].getYear(), until[0].getMonthValue() - 1, until[0].getDayOfMonth()).show());
        more.addView(date);
        EditText count = number(c, r.count > 0 ? r.count : 10);
        count.setContentDescription(c.getString(R.string.ends_after));
        more.addView(count);
        box.addView(more);

        Runnable update = () -> {
            int k = kind.getCheckedRadioButtonId() - 101;
            more.setVisibility(k < 0 ? View.GONE : View.VISIBLE);
            days.setVisibility(k == Rule.WEEKLY ? View.VISIBLE : View.GONE);
            date.setVisibility(ends.getCheckedRadioButtonId() == 201 ? View.VISIBLE : View.GONE);
            count.setVisibility(ends.getCheckedRadioButtonId() == 202 ? View.VISIBLE : View.GONE);
        };
        kind.setOnCheckedChangeListener((g, id) -> update.run());
        ends.setOnCheckedChangeListener((g, id) -> update.run());
        kind.check(current == null ? 100 : 101 + r.freq);
        ends.check(r.count > 0 ? 202 : known >= 0 ? 201 : 200);
        update.run();

        ScrollView scroll = new ScrollView(c);
        scroll.addView(box);
        new AlertDialog.Builder(c).setTitle(R.string.repetition).setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    int k = kind.getCheckedRadioButtonId() - 101;
                    if (k < 0) {
                        done.accept(null);
                        return;
                    }
                    Rule out = new Rule();
                    out.freq = k;
                    out.weekStart = parsed != null ? parsed.weekStart : firstDay - 1;
                    out.interval = value(interval, 999);
                    if (k == Rule.WEEKLY) {
                        for (int i = 0; i < 7; i++) if (checks[i].isChecked()) out.weekdays |= 1 << i;
                    }
                    if (ends.getCheckedRadioButtonId() == 202) out.count = value(count, 9999);
                    if (ends.getCheckedRadioButtonId() == 201) {
                        LocalDate last = until[0].isBefore(start) ? start : until[0];
                        out.until = allDay ? last.format(DateTimeFormatter.BASIC_ISO_DATE)
                                : Writer.utc(last.atTime(LocalTime.of(23, 59, 59)).atZone(zone).toInstant().toEpochMilli());
                    }
                    done.accept(out.text());
                }).show();
    }

    private static EditText number(Context c, int value) {
        EditText e = new EditText(c);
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
