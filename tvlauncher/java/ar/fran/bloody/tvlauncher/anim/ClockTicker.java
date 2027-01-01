package ar.fran.bloody.tvlauncher.anim;

import android.os.Handler;
import android.os.Looper;

/** 1 Hz, aligned to the wall clock's second change. */
public final class ClockTicker implements Runnable {
    public interface Listener {
        void onSecond(long wallMs);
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

    /** For time or time zone changes: realigns without waiting for the next tick. */
    public void now() {
        if (!running) return;
        handler.removeCallbacks(this);
        run();
    }

    @Override
    public void run() {
        if (!running) return;
        long now = System.currentTimeMillis();
        listener.onSecond(now);
        // +2 ms to always land on the new side of the second.
        handler.postDelayed(this, 1000 - (now % 1000) + 2);
    }
}
