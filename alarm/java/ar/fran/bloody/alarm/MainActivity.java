package ar.fran.bloody.alarm;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

public final class MainActivity extends BloodyActivity {
    static final int ALARMS = 0, TIMERS = 1, STOPWATCH = 2, WORLD = 3;
    static final String EXTRA_TAB = "tab", EXTRA_NEW = "new";
    static final int PICK_TONE = 1;
    private static final int[] TITLES = {R.string.alarms, R.string.timer, R.string.stopwatch, R.string.world};
    private static final int[] ICONS = {R.drawable.ic_note, R.drawable.ic_timer, R.drawable.ic_stopwatch, R.drawable.ic_world};

    private static MainActivity visible;
    private static boolean restored;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int tab;
    private Screen screen;
    /** Over the tabs: the alarm editor or the city search. */
    Screen panel;
    private LinearLayout warnings, undoBar;
    private boolean started, askedNotifications;
    private CharSequence undoText;
    private Runnable undo;

    private final BroadcastReceiver minute = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_TIME_TICK.equals(i.getAction())) screen.minute();
            else refresh();
        }
    };

    static PendingIntent open(Context c, int tab) {
        Intent i = new Intent(c, MainActivity.class).putExtra(EXTRA_TAB, tab).setData(Uri.parse("bloody:tab/" + tab))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, tab, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void refreshIfOpen() {
        if (visible != null) visible.refresh();
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        tab = getSharedPreferences("screen", MODE_PRIVATE).getInt(EXTRA_TAB, ALARMS);
        if (saved != null) {
            tab = saved.getInt(EXTRA_TAB, tab);
            askedNotifications = saved.getBoolean("asked");
            String draft = saved.getString("draft");
            if (draft != null) panel = new Editor(this, Store.parseAlarm(draft.split("\t", -1)), saved.getBoolean("isNew"));
        } else {
            read(getIntent());
        }
        build();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        read(intent);
        build();
    }

    private void read(Intent i) {
        if (i == null || !i.hasExtra(EXTRA_TAB)) return;
        tab = Math.max(0, Math.min(WORLD, i.getIntExtra(EXTRA_TAB, ALARMS)));
        panel = i.getBooleanExtra(EXTRA_NEW, false) ? new Editor(this, new Store.Alarm(), true) : null;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(EXTRA_TAB, tab);
        out.putBoolean("asked", askedNotifications);
        if (panel instanceof Editor) {
            out.putString("draft", Store.line(((Editor) panel).draft));
            out.putBoolean("isNew", ((Editor) panel).isNew);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        visible = this;
        started = true;
        // Puts alarms back after a force stop, which also ends the process. After the first frame.
        if (!restored) {
            restored = true;
            Context app = getApplicationContext();
            handler.postDelayed(() -> {
                Clockwork.rescheduleAll(app);
                refresh();
            }, 300);
        }
        // The user may have switched between 12 and 24 hours.
        AlarmsScreen.clock = null;
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(minute, f);
        screen.start();
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        showWarnings();
        if (RingService.active != null) startActivity(new Intent(this, RingActivity.class));
    }

    @Override protected void onStop() {
        super.onStop();
        unregisterReceiver(minute);
        screen.stop();
        started = false;
        if (visible == this) visible = null;
        getSharedPreferences("screen", MODE_PRIVATE).edit().putInt(EXTRA_TAB, tab).apply();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    void refresh() {
        screen.refresh();
    }

    private Screen tabScreen() {
        switch (tab) {
            case TIMERS: return new TimerScreen(this);
            case STOPWATCH: return new StopwatchScreen(this);
            case WORLD: return new WorldScreen(this);
            default: return new AlarmsScreen(this);
        }
    }

    void open(Screen over) {
        panel = over;
        build();
    }

    /** Back to the tabs. */
    void closePanel() {
        panel = null;
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
        build();
    }

    @Override protected void onBack() {
        closePanel();
    }

    private void build() {
        if (screen != null && started) screen.stop();
        screen = panel != null ? panel : tabScreen();
        catchBack(panel != null);
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);

        if (panel == null) {
            LinearLayout header = new LinearLayout(this);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 8), 0);
            TextView title = Ui.text(this, getString(TITLES[tab]), 22, R.color.text);
            title.setAccessibilityHeading(true);
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            header.addView(Ui.button(this, "ⓘ", 20, R.color.text_dim, 0, getString(R.string.about), v -> Ui.about(this)));
            main.addView(header);
        }
        warnings = new LinearLayout(this);
        warnings.setOrientation(LinearLayout.VERTICAL);
        main.addView(warnings);
        main.addView(screen.create(), new LinearLayout.LayoutParams(-1, 0, 1));

        undoBar = new LinearLayout(this);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        main.addView(undoBar);
        showUndo();

        // Lines no wider than is comfortable to read.
        FrameLayout column = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                int side = Math.max(0, (MeasureSpec.getSize(w) - Ui.dp(getContext(), 640)) / 2);
                setPadding(side, 0, side, 0);
                super.onMeasure(w, h);
            }
        };
        column.addView(main);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (panel != null) {
            root.addView(column, new LinearLayout.LayoutParams(-1, -1));
        } else if (wide) {
            root.addView(tabs(true), new LinearLayout.LayoutParams(Ui.dp(this, 88), -1));
            root.addView(column, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            root.addView(column, new LinearLayout.LayoutParams(-1, 0, 1));
            root.addView(tabs(false), new LinearLayout.LayoutParams(-1, -2));
        }
        setScreen(root);
        showWarnings();
        if (started) {
            screen.start();
            screen.refresh();
        }
    }

    /** At the bottom, or down the side when the screen is on its side. */
    private View tabs(boolean side) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(side ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(getColor(R.color.surface));
        for (int i = 0; i <= WORLD; i++) {
            int which = i;
            TextView t = Ui.button(this, getString(TITLES[i]), 12,
                    i == tab ? R.color.accent : R.color.text_dim, 0, getString(TITLES[i]), v -> {
                        tab = which;
                        build();
                    });
            t.setSelected(i == tab);
            android.graphics.drawable.Drawable icon = getDrawable(ICONS[i]).mutate();
            icon.setTint(t.getCurrentTextColor());
            t.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null);
            t.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 4));
            t.setMinHeight(Ui.dp(this, side ? 48 : 56));
            // Long names at large fonts shrink instead of being cut.
            t.setMaxLines(1);
            t.setAutoSizeTextTypeUniformWithConfiguration(8, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            bar.addView(t, side ? new LinearLayout.LayoutParams(-1, 0, 1)
                    : new LinearLayout.LayoutParams(0, Ui.dp(this, 60), 1));
        }
        return bar;
    }

    // Undo

    void offerUndo(int text, Runnable action) {
        handler.removeCallbacks(forget);
        undoText = getString(text);
        undo = action;
        showUndo();
        handler.postDelayed(forget, 7000);
    }

    private final Runnable forget = () -> {
        undo = null;
        showUndo();
    };

    private void showUndo() {
        undoBar.removeAllViews();
        undoBar.setVisibility(undo == null ? View.GONE : View.VISIBLE);
        if (undo == null) return;
        TextView t = Ui.text(this, undoText, 15, R.color.text);
        t.setPadding(Ui.dp(this, 20), 0, 0, 0);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        undoBar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        Runnable action = undo;
        undoBar.addView(Ui.button(this, getString(R.string.undo), 15, R.color.accent, 0, null, v -> {
            handler.removeCallbacks(forget);
            forget.run();
            action.run();
            refresh();
        }));
    }

    // What would stop an alarm from ringing or being seen

    private void warning(int text, View.OnClickListener fix) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        row.setBackground(Ui.round(this, getColor(R.color.surface_high), 14));
        row.addView(Ui.text(this, getString(text), 14, R.color.text), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(Ui.button(this, getString(R.string.fix), 14, R.color.accent, 0, null, fix));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        warnings.addView(row, p);
    }

    private void showWarnings() {
        warnings.removeAllViews();
        if (panel != null) return;
        NotificationManager n = Notes.channels(this);
        Intent app = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        NotificationChannel ringing = n.getNotificationChannel(Notes.RINGING);
        if (!n.areNotificationsEnabled()) {
            warning(R.string.warn_notifications, v -> {
                if (!askNotifications()) settings(app);
            });
        } else if (ringing != null && ringing.getImportance() < NotificationManager.IMPORTANCE_HIGH) {
            warning(R.string.warn_channel, v -> settings(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Notes.RINGING)));
        }
        Uri me = Uri.parse("package:" + getPackageName());
        if (!Clockwork.canBeExact(this)) {
            warning(R.string.warn_exact, v -> settings(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, me)));
        }
        if (Build.VERSION.SDK_INT >= 34 && !n.canUseFullScreenIntent()) {
            warning(R.string.warn_full_screen, v -> settings(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, me)));
        }
        if (getSystemService(AudioManager.class).getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            warning(R.string.warn_volume, v -> settings(new Intent(Settings.ACTION_SOUND_SETTINGS)));
        }
    }

    private void settings(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    /** Asks for the notification permission when it first matters. False if the system will not show the question. */
    boolean askNotifications() {
        if (Build.VERSION.SDK_INT < 33 || askedNotifications
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        askedNotifications = true;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        return true;
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        showWarnings();
        // What was posted without permission shows now.
        Clockwork.rescheduleAll(this);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK_TONE && result == RESULT_OK && data != null && panel instanceof Editor) {
            ((Editor) panel).picked(data);
        }
    }
}
