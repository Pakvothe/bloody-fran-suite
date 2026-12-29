package ar.fran.bloody.alarm;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** What shows over the lock screen while something rings. */
public final class RingActivity extends BloodyActivity {
    private static RingActivity visible;
    private TextView title, labels, snooze;

    static void refresh() {
        if (visible != null) visible.show();
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        build();
        // Back must not silence or hide an alarm by accident.
        catchBack(true);
    }

    private void build() {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = Ui.dp(this, 24);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        info.setPadding(pad, pad, pad, pad);
        title = Ui.text(this, "", 20, R.color.accent);
        title.setGravity(Gravity.CENTER);
        info.addView(title);
        TextClock clock = new TextClock(this);
        clock.setTextSize(64);
        clock.setTextColor(getColor(R.color.text));
        clock.setGravity(Gravity.CENTER);
        info.addView(clock);
        labels = Ui.text(this, "", 22, R.color.text_dim);
        labels.setGravity(Gravity.CENTER);
        info.addView(labels);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(info);
        info.setGravity(Gravity.CENTER);
        root.addView(scroll, wide ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.setPadding(pad, pad, pad, pad);
        snooze = Ui.button(this, "", 24, R.color.text, R.color.surface_high, null, v -> {
            if (RingService.active != null) RingService.active.snooze();
            finish();
        });
        snooze.setMinHeight(Ui.dp(this, 96));
        buttons.addView(snooze, new LinearLayout.LayoutParams(-1, -2));
        TextView stop = Ui.button(this, getString(R.string.stop), 28, R.color.on_accent, R.color.accent, null, v -> {
            if (RingService.active != null) RingService.active.stop();
            finish();
        });
        stop.setMinHeight(Ui.dp(this, 96));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 16);
        buttons.addView(stop, lp);
        root.addView(buttons, wide ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(Math.min(Ui.dp(this, 480), getResources().getDisplayMetrics().widthPixels), -2));
        setScreen(root);
    }

    private void show() {
        RingService s = RingService.active;
        if (s == null || s.rings.isEmpty()) {
            finish();
            return;
        }
        title.setText(s.title());
        labels.setText(s.labels());
        Ring last = s.rings.get(s.rings.size() - 1);
        snooze.setText(last.timer ? getString(R.string.plus_minute)
                : getString(R.string.snooze_for, last.snooze));
    }

    @Override protected void onStart() {
        super.onStart();
        visible = this;
        show();
    }

    @Override protected void onStop() {
        super.onStop();
        if (visible == this) visible = null;
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
        show();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (e.getRepeatCount() == 0 && RingService.active != null) {
                RingService.active.snooze();
                finish();
            }
            return true;
        }
        return super.onKeyDown(code, e);
    }
}
