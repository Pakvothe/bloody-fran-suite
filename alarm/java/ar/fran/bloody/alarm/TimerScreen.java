package ar.fran.bloody.alarm;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.NumberPicker;
import android.widget.TextView;
import ar.fran.bloody.Ui;

/** Several countdowns. The screen changes once a second, and only while it is seen. */
final class TimerScreen extends Screen {
    private static final int[] PRESETS = {1, 3, 5, 10, 15, 30, 60};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Rows adapter = new Rows();
    private ListView list;
    private boolean running;

    TimerScreen(MainActivity a) {
        super(a);
    }

    private final Runnable tick = this::update;

    /** Redraws the countdowns and sleeps until the next one changes. */
    private void update() {
        handler.removeCallbacks(tick);
        if (!running || list == null) return;
        long wait = Long.MAX_VALUE;
        for (Store.Timer t : Store.get(a).timers) {
            if (!t.running) continue;
            long left = t.remaining(a);
            if (left > 0) wait = Math.min(wait, (left - 1) % 1000 + 1);
        }
        for (int i = 0; i < list.getChildCount(); i++) {
            Object tag = list.getChildAt(i).getTag();
            if (tag instanceof Holder) show((Holder) tag);
        }
        if (wait != Long.MAX_VALUE) handler.postDelayed(tick, wait + 5);
    }

    private void show(Holder h) {
        if (h.timer == null || !h.timer.running) return;
        String now = Core.countdown(h.timer.remaining(a));
        if (!now.contentEquals(h.left.getText())) h.left.setText(now);
    }

    @Override View create() {
        LinearLayout root = column();
        Flow chips = new Flow(a);
        chips.setPadding(dp(12), dp(4), dp(12), dp(8));
        for (int m : PRESETS) {
            TextView t = Ui.button(a, a.getString(R.string.minutes_short, (long) m), 15, R.color.text, R.color.surface,
                    null, v -> add(m * 60_000L, ""));
            t.setPadding(dp(14), 0, dp(14), 0);
            chips.addView(t);
        }
        TextView other = Ui.button(a, a.getString(R.string.custom), 15, R.color.on_accent, R.color.accent, null,
                v -> custom());
        other.setPadding(dp(14), 0, dp(14), 0);
        chips.addView(other);
        root.addView(chips);
        list = list(adapter);
        root.addView(withEmpty(list, R.string.no_timers), new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @Override void start() {
        running = true;
        update();
    }

    @Override void stop() {
        running = false;
        handler.removeCallbacks(tick);
    }

    @Override void refresh() {
        adapter.notifyDataSetChanged();
        handler.removeCallbacks(tick);
        // After the rows are rebuilt.
        handler.post(tick);
    }

    private void add(long ms, String label) {
        Store s = Store.get(a);
        if (s.timers.size() >= Store.MAX_TIMERS) return;
        Store.Timer t = new Store.Timer();
        t.id = s.newTimerId();
        t.total = t.left = ms;
        t.label = label;
        s.timers.add(0, t);
        Clockwork.start(a, t);
        a.askNotifications();
        refresh();
        list.setSelection(0);
    }

    private NumberPicker wheel(LinearLayout to, int max, int name, int value) {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        NumberPicker p = new NumberPicker(a);
        p.setMaxValue(max);
        p.setValue(value);
        p.setContentDescription(a.getString(name));
        box.addView(p);
        box.addView(Ui.text(a, a.getString(name), 13, R.color.text_dim));
        to.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        return p;
    }

    private void custom() {
        LinearLayout form = column();
        form.setPadding(dp(20), dp(12), dp(20), 0);
        LinearLayout wheels = new LinearLayout(a);
        NumberPicker h = wheel(wheels, 99, R.string.hours, 0);
        NumberPicker m = wheel(wheels, 59, R.string.minutes, 5);
        NumberPicker s = wheel(wheels, 59, R.string.seconds, 0);
        form.addView(wheels);
        EditText label = new EditText(a);
        label.setHint(R.string.label);
        label.setSingleLine();
        label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        form.addView(label);
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.addView(form);
        new AlertDialog.Builder(a).setView(scroll).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.start, (d, w) -> {
                    // A number typed by hand counts only once the wheel loses focus.
                    h.clearFocus();
                    m.clearFocus();
                    s.clearFocus();
                    long ms = (h.getValue() * 3600L + m.getValue() * 60 + s.getValue()) * 1000;
                    if (ms > 0 && a.panel == null) add(ms, Store.clean(label.getText().toString()));
                }).show();
    }

    private static final class Holder {
        Store.Timer timer;
        TextView left, about, play, plus, reset, delete;
    }

    private TextView key(LinearLayout to, String s, int description) {
        TextView t = Ui.button(a, s, 20, R.color.text, R.color.surface_high, a.getString(description), null);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMarginEnd(dp(8));
        to.addView(t, p);
        return t;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return Store.get(a).timers.size(); }
        @Override public Object getItem(int i) { return Store.get(a).timers.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) {
                Holder h = new Holder();
                LinearLayout box = column();
                h.about = Ui.text(a, "", 14, R.color.text_dim);
                h.left = Ui.text(a, "", 44, R.color.text);
                h.left.setFontFeatureSettings("tnum");
                box.addView(h.about);
                box.addView(h.left);
                LinearLayout keys = new LinearLayout(a);
                h.play = key(keys, "", R.string.pause);
                h.plus = key(keys, a.getString(R.string.plus_minute), R.string.plus_minute);
                h.reset = key(keys, "↺", R.string.reset);
                h.delete = key(keys, "✕", R.string.delete);
                box.addView(keys);
                old = card(box);
                old.setTag(h);
            }
            Holder h = (Holder) old.getTag();
            Store.Timer t = Store.get(a).timers.get(i);
            h.timer = t;
            h.about.setText(t.label.isEmpty() ? a.getString(R.string.timer_of, Core.countdown(t.total)) : t.label);
            h.left.setText(Core.countdown(t.remaining(a)));
            h.left.setTextColor(a.getColor(t.running ? R.color.text : R.color.text_dim));
            h.play.setText(t.running ? "❚❚" : "▶︎");
            h.play.setContentDescription(a.getString(t.running ? R.string.pause : R.string.start));
            h.play.setOnClickListener(v -> {
                if (t.running) Clockwork.pause(a, t);
                else Clockwork.start(a, t);
                refresh();
            });
            h.plus.setOnClickListener(v -> {
                Clockwork.addMinute(a, t);
                refresh();
            });
            h.reset.setOnClickListener(v -> {
                Clockwork.reset(a, t);
                refresh();
            });
            h.delete.setOnClickListener(v -> {
                int position = Store.get(a).timers.indexOf(t);
                long left = t.remaining(a);
                boolean was = t.running;
                Clockwork.remove(a, t);
                refresh();
                a.offerUndo(R.string.timer_deleted, () -> {
                    Store s = Store.get(a);
                    t.left = Math.max(1, left);
                    s.timers.add(Math.min(position, s.timers.size()), t);
                    if (was) Clockwork.start(a, t);
                    else s.save();
                });
            });
            return old;
        }
    }
}
