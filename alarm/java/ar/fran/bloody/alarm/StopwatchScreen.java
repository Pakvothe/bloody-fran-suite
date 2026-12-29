package ar.fran.bloody.alarm;

import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Redraws only while it runs and is seen; otherwise the time is worked out from when it started. */
final class StopwatchScreen extends Screen implements Runnable {
    /** Hundredths change too fast to read anyway: 30 redraws a second look the same as 120. */
    private static final int FRAME = 33;

    private final Rows adapter = new Rows();
    private final List<Long> durations = new ArrayList<>();
    private int best = -1, worst = -1;
    private TextView time, lap, play, reset;
    // The stopwatch at the moment `since` of the steady clock.
    private long base, since;
    private boolean visible;

    StopwatchScreen(MainActivity a) {
        super(a);
    }

    @Override View create() {
        LinearLayout root = column();
        // Sized once for the longest time, "0:00:00.00".
        time = figure(80, 10);
        time.setGravity(Gravity.CENTER);
        root.addView(time, new LinearLayout.LayoutParams(-1, dp(low() ? 80 : 200)));
        ListView laps = list(adapter);
        root.addView(withEmpty(laps, R.drawable.ic_stopwatch, R.string.no_laps), new LinearLayout.LayoutParams(-1, 0, 1));
        // On a low screen the sentence does not fit under the time.
        if (low()) laps.getEmptyView().setAlpha(0);

        LinearLayout keys = new LinearLayout(a);
        keys.setPadding(dp(12), dp(8), dp(12), dp(12));
        reset = key(keys, Ui.secondary(a, a.getString(R.string.reset), v -> {
            Store.Watch w = Store.get(a).watch;
            w.running = false;
            w.acc = 0;
            w.laps.clear();
            Store.get(a).save();
            Notes.stopwatch(a);
            refresh();
        }));
        play = key(keys, Ui.primary(a, a.getString(R.string.start), v -> {
            Clockwork.toggleWatch(a);
            refresh();
            if (Store.get(a).watch.running) a.askNotifications();
        }));
        lap = key(keys, Ui.secondary(a, a.getString(R.string.lap), v -> {
            Store.Watch w = Store.get(a).watch;
            if (!w.running || w.laps.size() >= Store.MAX_LAPS) return;
            w.laps.add(w.elapsed(a));
            Store.get(a).save();
            refresh();
        }));
        root.addView(keys);
        return root;
    }

    private TextView key(LinearLayout to, TextView t) {
        t.setMinHeight(dp(64));
        t.setPadding(dp(4), dp(8), dp(4), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
        p.setMargins(dp(4), 0, dp(4), 0);
        to.addView(t, p);
        return t;
    }

    @Override void start() {
        visible = true;
        refresh();
    }

    @Override void stop() {
        visible = false;
        time.removeCallbacks(this);
    }

    @Override void refresh() {
        Store.Watch w = Store.get(a).watch;
        base = w.elapsed(a);
        since = SystemClock.elapsedRealtime();
        laps(w);
        adapter.notifyDataSetChanged();
        time.setText(Core.stopwatch(base));
        play.setText(w.running ? R.string.pause : R.string.start);
        lap.setEnabled(w.running);
        lap.setAlpha(w.running ? 1 : 0.4f);
        boolean used = w.running || base > 0;
        reset.setEnabled(used);
        reset.setAlpha(used ? 1 : 0.4f);
        time.removeCallbacks(this);
        if (visible && w.running) time.postDelayed(this, FRAME);
    }

    @Override public void run() {
        if (!visible || !Store.get(a).watch.running) return;
        time.setText(Core.stopwatch(base + SystemClock.elapsedRealtime() - since));
        time.postDelayed(this, FRAME);
    }

    private void laps(Store.Watch w) {
        durations.clear();
        best = worst = -1;
        StringBuilder totals = new StringBuilder();
        for (long t : w.laps) totals.append(t).append(' ');
        String r = Core.run(Core.LAPS, totals.toString());
        if (r == null) return;
        String[] lines = r.split("\n");
        String[] marks = lines[0].split(" ");
        best = Integer.parseInt(marks[0]);
        worst = Integer.parseInt(marks[1]);
        for (int i = 1; i < lines.length; i++) durations.add(Long.parseLong(lines[i]));
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return durations.size(); }
        @Override public Object getItem(int i) { return durations.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int position, View old, ViewGroup parent) {
            LinearLayout outer = (LinearLayout) old;
            if (outer == null) {
                outer = column();
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(24), dp(10), dp(24), dp(10));
                TextView name = Ui.detail(a, "");
                row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                TextView lapTime = Ui.figure(a, "", 17);
                row.addView(lapTime);
                TextView total = Ui.figure(a, "", 14);
                total.setTextColor(a.getColor(R.color.dim));
                total.setGravity(Gravity.END);
                row.addView(total, new LinearLayout.LayoutParams(dp(96), -2));
                outer.addView(row);
                View line = new View(a);
                line.setBackgroundColor(a.getColor(R.color.hairline));
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
                l.setMargins(dp(24), 0, dp(24), 0);
                outer.addView(line, l);
            }
            LinearLayout row = (LinearLayout) outer.getChildAt(0);
            // Newest first.
            int i = durations.size() - 1 - position;
            TextView name = (TextView) row.getChildAt(0), lapTime = (TextView) row.getChildAt(1);
            // Words as well as color, for those who cannot tell colors apart.
            String mark = i == best ? " · " + a.getString(R.string.best) : i == worst ? " · " + a.getString(R.string.worst) : "";
            name.setText(a.getString(R.string.lap_number, i + 1) + mark);
            int color = a.getColor(i == best ? R.color.ok : i == worst ? R.color.danger : R.color.text);
            lapTime.setTextColor(color);
            name.setTextColor(i == best || i == worst ? color : a.getColor(R.color.text_dim));
            lapTime.setText(Core.stopwatch(durations.get(i)));
            ((TextView) row.getChildAt(2)).setText(Core.stopwatch(Store.get(a).watch.laps.get(i)));
            return outer;
        }
    }
}
