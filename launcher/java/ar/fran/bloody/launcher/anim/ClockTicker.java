package ar.fran.bloody.launcher.anim;

import android.os.Handler;
import android.os.Looper;

/** Once a minute, on the change of the wall clock minute. */
public final class ClockTicker implements Runnable {
    public interface Listener {
        void onMinute(long wallMs);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private boolean running;

    public ClockTicker(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        run();
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(this);
    }

    /** After the time or time zone changes: align again without waiting for the next tick. */
    public void now() {
        if (!running) return;
        handler.removeCallbacks(this);
        run();
    }

    @Override
    public void run() {
        if (!running) return;
        long now = System.currentTimeMillis();
        listener.onMinute(now);
        // +5 ms to always land in the new minute.
        handler.postDelayed(this, 60_000 - (now % 60_000) + 5);
    }
}
