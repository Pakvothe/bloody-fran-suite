package ar.fran.bloody.phone;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One thread for providers and the core, which goes away when there is nothing to do. */
final class Bg {
    static final Handler main = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

    static {
        pool.allowCoreThreadTimeOut(true);
    }

    private Bg() {}

    static void run(Runnable work) {
        pool.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                // A provider of the phone's maker that misbehaves must not close the app in the middle of a call.
                android.util.Log.e("phone", "background", e);
            }
        });
    }
}
