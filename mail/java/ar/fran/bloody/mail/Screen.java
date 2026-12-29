package ar.fran.bloody.mail;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** What the screens share: reading off the main thread, watching saved data, the bar that offers to undo. */
abstract class Screen extends BloodyActivity {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor READ = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());

    /** What waits on another app, or on a copy being made: it must not keep lists from loading. */
    private static final ThreadPoolExecutor SLOW = new ThreadPoolExecutor(2, 2, 5, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());

    static {
        READ.allowCoreThreadTimeOut(true);
        SLOW.allowCoreThreadTimeOut(true);
    }

    /** Something just done that can still be taken back; it follows the person to the next screen. */
    private static final class Undo {
        String text;
        long until;
        Consumer<Screen> run;
    }

    private static Undo undo;

    private final Runnable watcher = this::changed;
    private final Runnable hide = this::hideSnack;
    private FrameLayout frame;
    private View snack;
    private boolean started;

    /** Saved data changed while on screen. */
    void changed() {}

    final boolean started() { return started; }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        Mail.watch(watcher);
        showUndo();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        Mail.unwatch(watcher);
        hideSnack();
    }

    /** Reads off the main thread; the answer is dropped if the screen is gone or the work failed. */
    final <T> void load(Supplier<T> work, Consumer<T> done) {
        run(READ, work, done);
    }

    final <T> void slow(Supplier<T> work, Consumer<T> done) {
        run(SLOW, work, done);
    }

    private <T> void run(ThreadPoolExecutor on, Supplier<T> work, Consumer<T> done) {
        on.execute(() -> {
            if (isDestroyed()) return;
            T result;
            try {
                result = work.get();
            } catch (RuntimeException e) {
                Log.w("mail", e);
                return;
            }
            MAIN.post(() -> {
                if (!isDestroyed()) done.accept(result);
            });
        });
    }

    final int dp(float v) { return Ui.dp(this, v); }

    final int color(int res) { return getColor(res); }

    final boolean largeText() { return getResources().getConfiguration().fontScale >= 1.5f; }

    /** The screen's content, no wider than a comfortable line, with room over it for the undo bar. */
    final void setColumn(View content) {
        frame = Views.column(this, content);
        setScreen(frame);
    }

    /** Offers to undo for as long as it still can be done. */
    static void offer(String text, long ms, Consumer<Screen> run) {
        Undo u = new Undo();
        u.text = text;
        u.until = System.currentTimeMillis() + ms - 300;
        u.run = run;
        undo = u;
    }

    final void showUndo() {
        Undo u = undo;
        if (u == null || frame == null) return;
        long left = u.until - System.currentTimeMillis();
        if (left <= 0) {
            undo = null;
            return;
        }
        hideSnack();
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(6), dp(6), dp(6));
        bar.setBackground(Ui.cardShape(this));
        bar.setElevation(dp(8));
        bar.setClickable(true);
        TextView t = Ui.body(this, u.text);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView b = Ui.button(this, getString(R.string.undo), 16, ar.fran.bloody.R.color.accent, 0, null, v -> {
            if (undo != u) return;
            undo = null;
            hideSnack();
            u.run.accept(this);
        });
        b.setTypeface(Ui.strong(this));
        b.setPadding(dp(16), 0, dp(16), 0);
        bar.addView(b);
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        l.width = Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(24));
        l.bottomMargin = snackMargin();
        frame.addView(bar, l);
        snack = bar;
        int wait = (int) left;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            wait = Math.min(wait, getSystemService(AccessibilityManager.class)
                    .getRecommendedTimeoutMillis(wait, AccessibilityManager.FLAG_CONTENT_CONTROLS));
        }
        MAIN.postDelayed(hide, Math.max(1000, wait));
        lift(true);
    }

    /** How far from the bottom the undo bar sits, over whatever the screen keeps there. */
    int snackMargin() { return dp(12); }

    /** The undo bar came or went: a floating button may have to move. */
    void lift(boolean up) {}

    final void hideSnack() {
        MAIN.removeCallbacks(hide);
        if (snack != null) {
            frame.removeView(snack);
            snack = null;
            lift(false);
        }
    }

    final void open(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(getString(R.string.no_app));
        }
    }

    final void toast(CharSequence s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    /** A link out of a message: only the kinds that cannot reach into this phone's files or apps. */
    static boolean safeLink(Uri u) {
        String s = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        return s.equals("http") || s.equals("https") || s.equals("mailto") || s.equals("tel");
    }

    final void openLink(String url) {
        Uri u = Uri.parse(url);
        if (!safeLink(u)) {
            // sms:, geo: and the like are not followed; their address can still be read and copied.
            if (u.getScheme() != null && !u.getScheme().equalsIgnoreCase("about")) showLink(url);
            return;
        }
        u = u.normalizeScheme();
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        if (u.getScheme().startsWith("http")) i.addCategory(Intent.CATEGORY_BROWSABLE);
        open(i);
    }

    /** The real address behind a link, before opening it. */
    final void showLink(String url) {
        ar.fran.bloody.Sheet s = new ar.fran.bloody.Sheet(this, getString(R.string.link));
        TextView t = Ui.body(this, url.length() > 2000 ? url.substring(0, 2000) + "…" : url);
        t.setTextIsSelectable(true);
        s.view(t);
        if (safeLink(Uri.parse(url))) s.primary(getString(R.string.open), () -> openLink(url));
        s.secondary(getString(R.string.copy_link), () -> Ui.copy(this, url));
        s.show();
    }

    /** A question that sends or deletes takes no touch through another app's window laid over it. */
    static void guard(ar.fran.bloody.Sheet s) {
        android.view.Window w = s.show().getWindow();
        if (w != null) w.getDecorView().setFilterTouchesWhenObscured(true);
    }

    static Context app(Activity a) { return a.getApplicationContext(); }
}
