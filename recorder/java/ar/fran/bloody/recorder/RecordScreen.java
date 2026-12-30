package ar.fran.bloody.recorder;

import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** The recording in progress: its time, the sound, and four big buttons. */
final class RecordScreen {
    /** Ten drawings a second, and only while on screen and recording. */
    private static final long FRAME = 100;

    private final MainActivity a;
    final View view;
    private final TextView status, time, warning, marks, pause, mark, primary, discard;
    private final LevelView level;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long shownSecond = -1;
    private Boolean shownPaused;

    RecordScreen(MainActivity activity, boolean answer) {
        a = activity;
        Configuration c = a.getResources().getConfiguration();
        boolean wide = c.screenWidthDp > c.screenHeightDp && c.screenHeightDp < 600;
        boolean low = c.screenHeightDp < 520 || c.fontScale >= 1.5f;

        LinearLayout left = column();
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        status = Ui.body(a, "");
        status.setTypeface(Ui.strong(a));
        status.setGravity(Gravity.CENTER);
        status.setCompoundDrawablePadding(dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        left.addView(status, -2, -2);
        time = Ui.figure(a, "0:00", 72);
        // As big as it fits, whatever the phone's text size.
        int room = Math.min(640, wide ? c.screenWidthDp - 300 : c.screenWidthDp) - 48;
        time.setTextSize(TypedValue.COMPLEX_UNIT_DIP, Math.min(low ? 56 : 80, room / (7 * 0.6f)));
        time.setGravity(Gravity.CENTER);
        left.addView(time, -1, -2);
        warning = Ui.detail(a, "");
        warning.setTextColor(a.getColor(ar.fran.bloody.R.color.danger));
        warning.setGravity(Gravity.CENTER);
        warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        left.addView(warning, -1, -2);
        level = new LevelView(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
        lp.setMargins(0, dp(8), 0, dp(8));
        level.setMinimumHeight(dp(low ? 48 : 96));
        left.addView(level, lp);
        marks = Ui.detail(a, "");
        marks.setGravity(Gravity.CENTER);
        marks.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        left.addView(marks, -1, -2);

        LinearLayout buttons = column();
        LinearLayout pair = new LinearLayout(a);
        pair.setBaselineAligned(false);
        mark = tile(R.drawable.ic_flag, R.string.mark, v -> {
            if (RecordService.active != null) RecordService.active.mark();
        });
        pause = tile(R.drawable.ic_pause, R.string.pause, v -> {
            RecordService s = RecordService.active;
            if (s == null) return;
            if (s.paused) s.resume();
            else s.pause(false);
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -1, 1);
        pair.addView(mark, half);
        half = new LinearLayout.LayoutParams(0, -1, 1);
        half.setMarginStart(dp(12));
        pair.addView(pause, half);
        buttons.addView(pair, -1, -2);
        primary = Ui.primary(a, a.getString(answer ? R.string.stop_use : R.string.stop_save), v -> {
            if (RecordService.active != null) RecordService.active.stop(RecordService.BY_USER);
        });
        primary.setMinHeight(dp(64));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(12);
        buttons.addView(primary, p);
        discard = Ui.button(a, a.getString(R.string.discard), 15, ar.fran.bloody.R.color.danger, 0, null, v -> askDiscard());
        discard.setTypeface(Ui.strong(a));
        android.graphics.drawable.Drawable bin = Ui.icon(a, ar.fran.bloody.R.drawable.b_delete,
                ar.fran.bloody.R.color.danger, 20);
        discard.setCompoundDrawablesRelative(bin, null, null, null);
        discard.setCompoundDrawablePadding(dp(8));
        discard.setPadding(dp(16), 0, dp(16), 0);
        p = new LinearLayout.LayoutParams(-2, -2);
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.topMargin = dp(4);
        buttons.addView(discard, p);

        LinearLayout all = new LinearLayout(a);
        all.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        all.setPadding(dp(16), dp(wide || low ? 8 : 24), dp(16), dp(8));
        if (wide) {
            all.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            ScrollView side = new ScrollView(a);
            side.setFillViewport(true);
            buttons.setGravity(Gravity.CENTER_VERTICAL);
            side.addView(buttons);
            LinearLayout.LayoutParams s = new LinearLayout.LayoutParams(dp(264), -1);
            s.setMarginStart(dp(16));
            all.addView(side, s);
            view = Column.wrap(a, all, 960);
        } else {
            all.addView(left, new LinearLayout.LayoutParams(-1, 0, 1));
            all.addView(buttons, -1, -2);
            // Very large text on a small screen: everything is still reachable.
            ScrollView scroll = new ScrollView(a);
            scroll.setFillViewport(true);
            scroll.addView(all);
            view = Column.wrap(a, scroll, 640);
        }
    }

    private int dp(float v) { return Ui.dp(a, v); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** A button with its drawing over its word. */
    private TextView tile(int icon, int word, View.OnClickListener click) {
        TextView t = Ui.secondary(a, a.getString(word), click);
        t.setMinHeight(dp(80));
        t.setCompoundDrawablePadding(dp(4));
        t.setCompoundDrawablesRelative(null, Ui.icon(a, icon, ar.fran.bloody.R.color.text, 28), null, null);
        return t;
    }

    void update() {
        RecordService s = RecordService.active;
        if (s == null) return;
        if (shownPaused == null || shownPaused != s.paused) {
            shownPaused = s.paused;
            pause.setText(s.paused ? R.string.resume : R.string.pause);
            pause.setCompoundDrawablesRelative(null, Ui.icon(a, s.paused ? R.drawable.ic_mic : R.drawable.ic_pause,
                    ar.fran.bloody.R.color.text, 28), null, null);
        }
        int word = s.saving ? R.string.saving : s.paused ? R.string.paused : R.string.recording;
        status.setText(word);
        int dot = s.paused ? ar.fran.bloody.R.color.dim : ar.fran.bloody.R.color.accent;
        android.graphics.drawable.GradientDrawable d = Ui.shape(a, a.getColor(dot), 999);
        d.setBounds(0, 0, dp(12), dp(12));
        status.setCompoundDrawablesRelative(d, null, null, null);
        int trouble = s.saving ? 0 : s.byCall ? R.string.paused_by_call : s.silenced ? R.string.mic_taken : 0;
        warning.setText(trouble == 0 ? "" : a.getString(trouble));
        warning.setVisibility(trouble == 0 ? View.GONE : View.VISIBLE);
        level.setPaused(s.paused);
        int n = s.marks.size();
        marks.setText(n == 0 ? "" : a.getResources().getQuantityString(R.plurals.marks, n, n, Core.time(s.marks.get(n - 1))));
        for (View v : new View[]{mark, pause, primary, discard}) {
            v.setEnabled(!s.saving);
            v.setAlpha(s.saving ? 0.4f : 1);
        }
        mark.setEnabled(!s.saving && !s.paused);
        mark.setAlpha(mark.isEnabled() ? 1 : 0.4f);
        clock(s);
        handler.removeCallbacks(frame);
        // A paused recording moves nothing, so nothing runs.
        if (!s.paused) handler.postDelayed(frame, FRAME);
    }

    private void clock(RecordService s) {
        long ms = s.elapsed(), second = ms / 1000;
        if (second == shownSecond) return;
        shownSecond = second;
        time.setText(Core.time(ms));
    }

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            RecordService s = RecordService.active;
            if (s == null || s.paused) return;
            level.add(Core.level(s.amplitude()));
            clock(s);
            handler.postDelayed(this, FRAME);
        }
    };

    void stop() {
        handler.removeCallbacksAndMessages(null);
    }

    void askDiscard() {
        if (RecordService.active == null || RecordService.active.saving) return;
        new Sheet(a, a.getString(R.string.discard_question))
                .text(a.getString(R.string.discard_text))
                .danger(ar.fran.bloody.R.drawable.b_delete, a.getString(R.string.discard), () -> {
                    if (RecordService.active != null) RecordService.active.discard();
                    if (a.isAnswer()) a.finish();
                })
                .show();
    }
}
