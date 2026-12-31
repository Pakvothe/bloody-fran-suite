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
    private static boolean front;
    private TextView title, labels, snooze, stop;
    private Hold holdSnooze, holdStop;

    static boolean inFront() {
        return front;
    }

    static void refresh() {
        if (visible != null) visible.show();
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        build();
        // Back must not silence or hide an alarm by accident.
        catchBack(true);
    }

    private TextClock clock(float dp, String twelve, String day) {
        TextClock c = new TextClock(this);
        c.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, dp);
        c.setTypeface(Ui.mono(this));
        c.setLetterSpacing(-0.04f);
        c.setTextColor(getColor(R.color.text));
        c.setGravity(Gravity.CENTER);
        c.setSingleLine();
        c.setIncludeFontPadding(false);
        c.setFormat12Hour(twelve);
        c.setFormat24Hour(day);
        return c;
    }

    private void build() {
        Configuration screen = getResources().getConfiguration();
        boolean wide = screen.orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = Ui.dp(this, 24);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER);
        info.setPadding(pad, pad, pad, pad);
        title = Ui.label(this, "");
        title.setTextColor(getColor(R.color.accent));
        title.setTextSize(16);
        title.setGravity(Gravity.CENTER);
        info.addView(title);
        // Five digits, "00:00", as large as the screen allows.
        int room = Math.min(640, wide ? screen.screenWidthDp / 2 : screen.screenWidthDp) - 48;
        info.addView(clock(Math.min(128, room / 2.8f), "h:mm", "HH:mm"));
        TextClock marker = clock(24, "a", "");
        marker.setTextColor(getColor(R.color.text_dim));
        marker.setVisibility(android.text.format.DateFormat.is24HourFormat(this) ? android.view.View.GONE
                : android.view.View.VISIBLE);
        info.addView(marker);
        labels = Ui.text(this, "", 22, R.color.text_dim);
        labels.setGravity(Gravity.CENTER);
        labels.setPadding(0, Ui.dp(this, 16), 0, 0);
        info.addView(labels);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(info);
        root.addView(scroll, wide ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.setPadding(pad, pad, pad, pad);
        snooze = Ui.secondary(this, "", v -> {
            if (RingService.active != null) RingService.active.snooze();
            finish();
        });
        holdSnooze = new Hold(snooze, getColor(R.color.text) & 0xffffff | 0x33000000);
        snooze.setTextSize(22);
        snooze.setMinHeight(Ui.dp(this, wide ? 72 : 88));
        buttons.addView(snooze, new LinearLayout.LayoutParams(-1, -2));
        stop = Ui.primary(this, getString(R.string.stop), v -> {
            if (RingService.active != null) RingService.active.stop();
            finish();
        });
        holdStop = new Hold(stop, 0x40000000);
        stop.setMinHeight(Ui.dp(this, wide ? 96 : 120));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 16);
        buttons.addView(stop, lp);
        root.addView(buttons, wide ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(
                Math.min(Ui.dp(this, 480), getResources().getDisplayMetrics().widthPixels), -2));
        setScreen(root);
    }

    private void release() {
        holdSnooze.release();
        holdStop.release();
    }

    private void show() {
        RingService s = RingService.active;
        if (s == null || s.rings.isEmpty()) {
            finish();
            return;
        }
        title.setText(s.title());
        labels.setText(s.labels());
        boolean hold = s.mustHold();
        holdSnooze.on = holdStop.on = hold;
        stop.setText(hold ? R.string.hold_to_stop : R.string.stop);
        stop.setTextSize(hold ? 22 : 28);
        Ring last = s.rings.get(s.rings.size() - 1);
        snooze.setText(last.timer ? getString(R.string.plus_minute)
                : getString(hold ? R.string.hold_to_snooze : R.string.snooze_for, last.snooze));
    }

    @Override protected void onResume() {
        super.onResume();
        front = true;
        if (RingService.active != null) RingService.active.onScreen(true);
    }

    @Override protected void onPause() {
        super.onPause();
        release();
        front = false;
        // With the screen off, a loud notification would wake it again and again.
        if (!isFinishing() && RingService.active != null
                && getSystemService(android.os.PowerManager.class).isInteractive()) {
            RingService.active.onScreen(false);
        }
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
        release();
        build();
        show();
    }

    /** Nothing: half asleep, they would turn the alarm down. */
    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || super.onKeyUp(code, e);
    }
}
