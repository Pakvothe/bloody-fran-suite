package ar.fran.bloody.alarm;

import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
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
        time = Ui.text(a, "", 64, R.color.text);
        // Sized once for the longest time, "0:00:00.00", about 5.7 times as wide as the letters are tall.
        android.content.res.Configuration screen = a.getResources().getConfiguration();
        boolean low = screen.screenHeightDp < 500;
        int room = Math.min(640, screen.screenWidthDp - (screen.screenWidthDp > screen.screenHeightDp ? 88 : 0)) - 24;
        float size = Math.min(low ? 48 : 72, room / 5.7f);
        time.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        time.setSingleLine();
        time.setGravity(Gravity.CENTER);
        time.setFontFeatureSettings("tnum");
        root.addView(time, new LinearLayout.LayoutParams(-1, dp(low ? 72 : 140)));
        root.addView(withEmpty(list(adapter), R.string.no_laps), new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout keys = new LinearLayout(a);
        keys.setPadding(dp(12), dp(8), dp(12), dp(8));
        reset = key(keys, R.string.reset, R.color.surface_high, R.color.text, v -> {
            Store.Watch w = Store.get(a).watch;
            w.running = false;
            w.acc = 0;
            w.laps.clear();
            Store.get(a).save();
            Notes.stopwatch(a);
            refresh();
        });
        play = key(keys, R.string.start, R.color.accent, R.color.on_accent, v -> {
            Clockwork.toggleWatch(a);
            refresh();
            if (Store.get(a).watch.running) a.askNotifications();
        });
        lap = key(keys, R.string.lap, R.color.surface_high, R.color.text, v -> {
            Store.Watch w = Store.get(a).watch;
            if (!w.running || w.laps.size() >= Store.MAX_LAPS) return;
            w.laps.add(w.elapsed(a));
            Store.get(a).save();
            refresh();
        });
        root.addView(keys);
        return root;
    }

    private TextView key(LinearLayout to, int label, int background, int text, View.OnClickListener click) {
        TextView t = Ui.button(a, a.getString(label), 18, text, background, null, click);
        t.setMinHeight(dp(64));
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
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(20), dp(8), dp(20), dp(8));
                for (int k = 0; k < 3; k++) {
                    TextView t = Ui.text(a, "", 16, k == 1 ? R.color.text : R.color.text_dim);
                    t.setFontFeatureSettings("tnum");
                    t.setGravity(k == 0 ? Gravity.START : Gravity.END);
                    row.addView(t, new LinearLayout.LayoutParams(0, -2, k == 0 ? 1.4f : 1));
                }
            }
            // Newest first.
            int i = durations.size() - 1 - position;
            TextView name = (TextView) row.getChildAt(0), lapTime = (TextView) row.getChildAt(1);
            // Words as well as color, for those who cannot tell colors apart.
            String mark = i == best ? " · " + a.getString(R.string.best) : i == worst ? " · " + a.getString(R.string.worst) : "";
            name.setText(a.getString(R.string.lap_number, i + 1) + mark);
            int color = a.getColor(i == best ? R.color.best : i == worst ? R.color.accent : R.color.text);
            lapTime.setTextColor(color);
            name.setTextColor(i == best || i == worst ? color : a.getColor(R.color.text_dim));
            lapTime.setText(Core.stopwatch(durations.get(i)));
            ((TextView) row.getChildAt(2)).setText(Core.stopwatch(Store.get(a).watch.laps.get(i)));
            return row;
        }
    }
}
