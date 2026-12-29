package ar.fran.bloody.alarm;

import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.NumberPicker;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** Several countdowns. The screen changes once a second, and only while it is seen. */
final class TimerScreen extends Screen {
    /** Android never wakes an app sooner than 5 seconds after being asked, so a shorter timer would ring late. */
    static final int SHORTEST = 5;
    private static final int[] PRESETS = {1, 3, 5, 10, 15, 30, 45, 60};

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
        // Two even rows of four.
        LinearLayout chips = null;
        for (int i = 0; i < PRESETS.length; i++) {
            int m = PRESETS[i];
            if (i % 4 == 0) {
                chips = new LinearLayout(a);
                chips.setPadding(dp(12), 0, dp(12), dp(8));
                root.addView(chips);
            }
            TextView t = Ui.button(a, a.getString(R.string.minutes_short, (long) m), 15, R.color.text, 0, null,
                    v -> add(m * 60_000L, ""));
            t.setBackground(Ui.control(a, 999));
            t.setMinWidth(0);
            Ui.fit(t, 15);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1);
            p.setMargins(dp(4), 0, dp(4), 0);
            chips.addView(t, p);
        }
        list = list(adapter);
        root.addView(withEmpty(list, R.drawable.ic_timer, R.string.no_timers), new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(action(R.string.custom, v -> custom()));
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
        TextView unit = Ui.detail(a, a.getString(name));
        unit.setGravity(Gravity.CENTER);
        box.addView(unit);
        to.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        return p;
    }

    private void custom() {
        LinearLayout form = column();
        LinearLayout wheels = new LinearLayout(a);
        NumberPicker h = wheel(wheels, 99, R.string.hours, 0);
        NumberPicker m = wheel(wheels, 59, R.string.minutes, 5);
        NumberPicker s = wheel(wheels, 59, R.string.seconds, 0);
        NumberPicker.OnValueChangeListener shortest = (p, old, now) -> {
            boolean underMinute = h.getValue() == 0 && m.getValue() == 0;
            s.setMinValue(underMinute ? SHORTEST : 0);
            // Without turning around, a 2 typed by hand becomes 5 and not 57.
            s.setWrapSelectorWheel(!underMinute);
        };
        h.setOnValueChangedListener(shortest);
        m.setOnValueChangedListener(shortest);
        form.addView(wheels);
        EditText label = Ui.field(new EditText(a));
        label.setHint(R.string.label);
        label.setSingleLine();
        label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(12);
        form.addView(label, p);
        new Sheet(a, a.getString(R.string.custom)).view(form).primary(a.getString(R.string.start), () -> {
            // A number typed by hand counts only once the wheel loses focus.
            h.clearFocus();
            m.clearFocus();
            s.clearFocus();
            long ms = (h.getValue() * 3600L + m.getValue() * 60 + s.getValue()) * 1000;
            if (a.panel == null) add(Math.max(SHORTEST * 1000L, ms), Store.clean(label.getText().toString()));
        }).show();
    }

    private static final class Holder {
        Store.Timer timer;
        TextView left, about, plus;
        ImageView play, reset, delete;
        LinearLayout box;
    }

    private ImageView key(LinearLayout to, int icon, int description) {
        ImageView v = Ui.iconButton(a, icon, a.getString(description), true, null);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(56), dp(56));
        p.setMarginEnd(dp(12));
        to.addView(v, p);
        return v;
    }

    /** The newest countdown is the big one. */
    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return Store.get(a).timers.size(); }
        @Override public Object getItem(int i) { return Store.get(a).timers.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return i == 0 ? 0 : 1; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) {
                Holder h = new Holder();
                LinearLayout box = panel();
                box.setPadding(dp(16), dp(12), dp(4), dp(16));
                h.about = Ui.detail(a, "");
                h.left = i == 0 ? figure(80, 7) : Ui.figure(a, "", 36);
                box.addView(h.about);
                box.addView(h.left);
                LinearLayout keys = new LinearLayout(a);
                keys.setGravity(Gravity.CENTER_VERTICAL);
                h.play = key(keys, R.drawable.ic_play, R.string.start);
                h.plus = Ui.button(a, a.getString(R.string.plus_minute), 15, R.color.text, 0, null, null);
                h.plus.setBackground(Ui.control(a, 999));
                h.plus.setPadding(dp(12), 0, dp(12), 0);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(56));
                p.setMarginEnd(dp(12));
                keys.addView(h.plus, p);
                h.reset = key(keys, R.drawable.ic_reset, R.string.reset);
                keys.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
                h.delete = Ui.iconButton(a, R.drawable.b_delete, a.getString(R.string.delete), false, null);
                keys.addView(h.delete);
                LinearLayout.LayoutParams k = new LinearLayout.LayoutParams(-1, -2);
                k.topMargin = dp(8);
                box.addView(keys, k);
                old = spaced(box);
                h.box = box;
                old.setTag(h);
            }
            Holder h = (Holder) old.getTag();
            Store.Timer t = Store.get(a).timers.get(i);
            h.timer = t;
            h.about.setText(t.label.isEmpty() ? a.getString(R.string.timer_of, Core.countdown(t.total)) : t.label);
            h.left.setText(Core.countdown(t.remaining(a)));
            h.left.setTextColor(a.getColor(t.running ? R.color.text : R.color.text_dim));
            // What is counting is outlined, as whatever is active.
            h.box.setBackground(t.running ? Ui.chosen(a, 14) : Ui.cardShape(a));
            h.play.setImageDrawable(Ui.icon(a, t.running ? R.drawable.ic_pause : R.drawable.ic_play,
                    R.color.accent, 24));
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
