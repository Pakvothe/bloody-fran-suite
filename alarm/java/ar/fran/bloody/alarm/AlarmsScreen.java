package ar.fran.bloody.alarm;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.Ui;
import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class AlarmsScreen extends Screen {
    private final List<Store.Alarm> rows = new ArrayList<>();
    private final Rows adapter = new Rows();

    AlarmsScreen(MainActivity a) {
        super(a);
        load();
    }

    private void load() {
        rows.clear();
        rows.addAll(Store.get(a).alarms);
        rows.sort((x, y) -> x.minute != y.minute ? x.minute - y.minute : x.id - y.id);
    }

    @Override View create() {
        LinearLayout root = column();
        root.addView(withEmpty(list(adapter), R.string.no_alarms), new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(wide(R.string.add_alarm, v -> {
            if (Store.get(a).alarms.size() < Store.MAX_ALARMS) a.open(new Editor(a, new Store.Alarm(), true));
        }));
        return root;
    }

    @Override void refresh() {
        load();
        adapter.notifyDataSetChanged();
    }

    @Override void minute() {
        adapter.notifyDataSetChanged();
    }

    /** Making a time format costs more than using it: one for all rows. */
    static java.text.DateFormat clock;

    static String time(Context c, int minute) {
        if (clock == null) {
            clock = android.text.format.DateFormat.getTimeFormat(c);
            clock.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        }
        return clock.format(new java.util.Date(minute * 60_000L));
    }

    /** Days of the week starting where the phone's country starts it; 0 is Monday. */
    static int[] week() {
        int first = WeekFields.of(Locale.getDefault()).getFirstDayOfWeek().getValue() - 1;
        int[] out = new int[7];
        for (int i = 0; i < 7; i++) out[i] = (first + i) % 7;
        return out;
    }

    static String dayName(int day, TextStyle style) {
        return DayOfWeek.of(day + 1).getDisplayName(style, Locale.getDefault());
    }

    static String days(Context c, int mask) {
        if (mask == 0) return c.getString(R.string.once);
        if (mask == 127) return c.getString(R.string.every_day);
        StringBuilder s = new StringBuilder();
        for (int d : week()) {
            if ((mask & 1 << d) != 0) s.append(s.length() > 0 ? ", " : "").append(dayName(d, TextStyle.SHORT));
        }
        return s.toString();
    }

    /** "in 7 h 20 min". */
    static String until(Context c, long instant) {
        long[] p = Core.numbers(Core.UNTIL, String.valueOf(instant - System.currentTimeMillis()));
        if (p == null) return "";
        String s = "";
        if (p[0] > 0) s += c.getString(R.string.days_short, p[0]) + " ";
        if (p[1] > 0) s += c.getString(R.string.hours_short, p[1]) + " ";
        if (p[2] > 0 || s.isEmpty()) s += c.getString(R.string.minutes_short, p[2]);
        return c.getString(R.string.in_time, s.trim());
    }

    private String status(Store.Alarm x) {
        if (x.snoozeAt > 0) return a.getString(R.string.snoozed_until, Notes.time(a, x.snoozeAt));
        if (!x.enabled || x.at == 0) return "";
        String s = until(a, x.at);
        return Clockwork.skipping(x) ? a.getString(R.string.next_skipped) + " · " + s : s;
    }

    private void toggle(Store.Alarm x, boolean on) {
        x.enabled = on;
        x.skip = 0;
        Clockwork.set(a, x);
        if (on) {
            a.askNotifications();
            Toast.makeText(a, until(a, x.at), Toast.LENGTH_SHORT).show();
        }
        a.refresh();
    }

    private void delete(Store.Alarm x) {
        int position = Store.get(a).alarms.indexOf(x);
        Clockwork.remove(a, x);
        a.refresh();
        a.offerUndo(R.string.alarm_deleted, () -> Clockwork.restore(a, x, position));
    }

    private boolean menu(View row, Store.Alarm x) {
        PopupMenu m = new PopupMenu(a, row);
        if (x.enabled && x.mask != 0) {
            boolean skipping = Clockwork.skipping(x);
            m.getMenu().add(skipping ? R.string.unskip : R.string.skip_next).setOnMenuItemClickListener(i -> {
                Clockwork.skip(a, x, !skipping);
                a.refresh();
                return true;
            });
        }
        if (x.snoozeAt > 0) {
            m.getMenu().add(R.string.dismiss_snooze).setOnMenuItemClickListener(i -> {
                Clockwork.cancelSnooze(a, x.id);
                a.refresh();
                return true;
            });
        }
        m.getMenu().add(R.string.delete).setOnMenuItemClickListener(i -> {
            delete(x);
            return true;
        });
        m.show();
        return true;
    }

    private static final class Holder {
        TextView time, about, more;
        Switch on;
        LinearLayout row;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Holder h;
            if (old == null) {
                h = new Holder();
                h.row = new LinearLayout(a);
                h.row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout text = column();
                h.time = Ui.text(a, "", 36, R.color.text);
                h.about = Ui.text(a, "", 14, R.color.text_dim);
                text.addView(h.time);
                text.addView(h.about);
                h.row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                h.on = new Switch(a);
                h.on.setMinHeight(dp(48));
                h.on.setMinWidth(dp(56));
                h.row.addView(h.on);
                h.more = Ui.button(a, "⋮", 20, R.color.text_dim, 0, a.getString(R.string.more), null);
                h.more.setMinWidth(dp(40));
                h.row.addView(h.more);
                h.row.setClickable(true);
                h.row.setFocusable(true);
                old = card(h.row);
                old.setTag(h);
            }
            h = (Holder) old.getTag();
            Store.Alarm x = rows.get(i);
            boolean live = x.enabled || x.snoozeAt > 0;
            h.time.setText(time(a, x.minute));
            h.time.setTextColor(a.getColor(live ? R.color.text : R.color.text_dim));
            String status = status(x);
            h.about.setText((x.label.isEmpty() ? "" : x.label + " · ") + days(a, x.mask)
                    + (status.isEmpty() ? "" : "\n" + status));
            h.on.setOnCheckedChangeListener(null);
            h.on.setChecked(x.enabled);
            h.on.setContentDescription(time(a, x.minute) + " " + x.label);
            h.on.setOnCheckedChangeListener((v, checked) -> toggle(x, checked));
            h.row.setOnClickListener(v -> a.open(new Editor(a, x.copy(), false)));
            h.row.setOnLongClickListener(v -> menu(v, x));
            h.more.setOnClickListener(v -> menu(v, x));
            return old;
        }
    }
}
