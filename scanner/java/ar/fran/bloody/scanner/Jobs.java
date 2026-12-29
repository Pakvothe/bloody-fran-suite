package ar.fran.bloody.scanner;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** The one thread for pictures and files: with one at a time, two full pictures are never in memory. */
final class Jobs {
    private Jobs() {}

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor ONE = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

    static {
        // Nothing stays when there is nothing to do.
        ONE.allowCoreThreadTimeOut(true);
    }

    static void run(Runnable work) {
        ONE.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException | OutOfMemoryError failed) {
                android.util.Log.e("scanner", "job failed", failed);
            }
        });
    }
}
