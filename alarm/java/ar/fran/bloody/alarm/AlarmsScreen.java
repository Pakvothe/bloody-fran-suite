package ar.fran.bloody.alarm;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.Sheet;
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
    private View next;
    private TextView nextTime, nextAbout;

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
        ListView list = list(adapter);
        // The next alarm leads the screen and scrolls with the list.
        FrameLayout top = new FrameLayout(a);
        LinearLayout hero = column();
        hero.setPadding(dp(24), dp(low() ? 0 : 16), dp(24), dp(low() ? 8 : 20));
        hero.addView(Ui.label(a, a.getString(R.string.next_alarm)));
        nextTime = figure(72, 7);
        hero.addView(nextTime);
        nextAbout = Ui.detail(a, "");
        hero.addView(nextAbout);
        top.addView(hero);
        list.addHeaderView(top, null, false);
        next = hero;
        showNext();
        root.addView(withEmpty(list, R.drawable.ic_alarm, R.string.no_alarms), new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(action(R.string.add_alarm, v -> {
            if (Store.get(a).alarms.size() < Store.MAX_ALARMS) a.open(new Editor(a, new Store.Alarm(), true));
        }));
        return root;
    }

    private void showNext() {
        Store.Alarm first = null;
        for (Store.Alarm x : rows) if (x.due() > 0 && (first == null || x.due() < first.due())) first = x;
        next.setVisibility(first == null ? View.GONE : View.VISIBLE);
        if (first == null) return;
        nextTime.setText(smallMarker(Notes.time(a, first.due())));
        nextAbout.setText(until(a, first.due()) + (first.label.isEmpty() ? "" : " · " + first.label));
    }

    @Override void refresh() {
        load();
        adapter.notifyDataSetChanged();
        showNext();
    }

    @Override void minute() {
        refresh();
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

    /** Only what is out of the ordinary; how long until the next one is at the top. */
    private String status(Store.Alarm x) {
        if (x.snoozeAt > 0) return a.getString(R.string.snoozed_until, Notes.time(a, x.snoozeAt));
        return x.at > 0 && Clockwork.skipping(x) ? a.getString(R.string.next_skipped) : "";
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

    private boolean menu(Store.Alarm x) {
        Sheet m = new Sheet(a, time(a, x.minute) + (x.label.isEmpty() ? "" : " · " + x.label));
        if (x.enabled && x.mask != 0) {
            boolean skipping = Clockwork.skipping(x);
            m.row(R.drawable.b_next, a.getString(skipping ? R.string.unskip : R.string.skip_next), null, () -> {
                Clockwork.skip(a, x, !skipping);
                a.refresh();
            });
        }
        if (x.snoozeAt > 0) {
            m.row(R.drawable.b_close, a.getString(R.string.dismiss_snooze), null, () -> {
                Clockwork.cancelSnooze(a, x.id);
                a.refresh();
            });
        }
        m.danger(R.drawable.b_delete, a.getString(R.string.delete), () -> delete(x)).show();
        return true;
    }

    private static final class Holder {
        TextView time, about, status;
        ImageView more;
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
                h.row.setPadding(dp(16), dp(10), dp(4), dp(10));
                h.row.setBackground(Ui.control(a, 14));
                LinearLayout text = column();
                h.time = Ui.figure(a, "", 36);
                h.about = Ui.detail(a, "");
                h.status = Ui.text(a, "", 14, R.color.accent);
                text.addView(h.time);
                text.addView(h.about);
                text.addView(h.status);
                h.row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                h.on = new Switch(a);
                h.on.setMinHeight(dp(48));
                h.on.setMinWidth(dp(56));
                h.row.addView(h.on);
                h.more = Ui.iconButton(a, R.drawable.b_more, a.getString(R.string.more), false, null);
                h.row.addView(h.more);
                h.row.setClickable(true);
                h.row.setFocusable(true);
                old = spaced(h.row);
                old.setTag(h);
            }
            h = (Holder) old.getTag();
            Store.Alarm x = rows.get(i);
            boolean live = x.enabled || x.snoozeAt > 0;
            h.time.setText(smallMarker(time(a, x.minute)));
            h.time.setTextColor(a.getColor(live ? R.color.text : R.color.dim));
            h.about.setText((x.label.isEmpty() ? "" : x.label + " · ") + days(a, x.mask));
            String status = status(x);
            h.status.setText(status);
            h.status.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
            h.on.setOnCheckedChangeListener(null);
            h.on.setChecked(x.enabled);
            h.on.setContentDescription(time(a, x.minute) + " " + x.label);
            h.on.setOnCheckedChangeListener((v, checked) -> toggle(x, checked));
            h.row.setOnClickListener(v -> a.open(new Editor(a, x.copy(), false)));
            h.row.setOnLongClickListener(v -> menu(x));
            h.more.setOnClickListener(v -> menu(x));
            return old;
        }
    }
}
