package ar.fran.bloody.calendar;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One background thread that goes away when idle. Results are dropped if the screen is gone. */
final class Io {
    private static final ThreadPoolExecutor ONE = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());
    static {
        ONE.allowCoreThreadTimeOut(true);
    }
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Io() {}

    static void run(Runnable r) {
        ONE.execute(r);
    }

    static <T> void load(Activity a, Supplier<T> work, Consumer<T> done) {
        load(a, () -> true, work, done);
    }

    /** Work that is no longer wanted by the time its turn comes is skipped. */
    static <T> void load(Activity a, BooleanSupplier wanted, Supplier<T> work, Consumer<T> done) {
        ONE.execute(() -> {
            if (a.isDestroyed() || !wanted.getAsBoolean()) return;
            T result;
            try {
                result = work.get();
            } catch (RuntimeException e) {
                // The provider of a phone maker, or a permission taken away halfway.
                Log.w("calendar", e);
                MAIN.post(() -> {
                    if (!a.isDestroyed()) Toast.makeText(a, R.string.failed, Toast.LENGTH_LONG).show();
                });
                return;
            }
            MAIN.post(() -> {
                if (!a.isDestroyed()) done.accept(result);
            });
        });
    }
}
