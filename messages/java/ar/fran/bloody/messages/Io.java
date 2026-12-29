package ar.fran.bloody.messages;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Background threads that go away when idle: one for what screens read, one for what writes messages. */
final class Io {
    private static ThreadPoolExecutor one() {
        ThreadPoolExecutor e = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    /** Writing goes on its own thread, in order, so a long read never delays a message. */
    private static final ThreadPoolExecutor READ = one(), WRITE = one();
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Io() {}

    static void write(Runnable r) {
        WRITE.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                // A provider that failed, or a permission taken away halfway.
                Log.w("messages", e);
            }
        });
    }

    /** The work of a broadcast, kept alive until it is done. */
    static void receive(BroadcastReceiver receiver, Runnable r) {
        BroadcastReceiver.PendingResult pending = receiver.goAsync();
        write(() -> {
            try {
                r.run();
            } finally {
                pending.finish();
            }
        });
    }

    /** Reads off the main thread; the answer is dropped if the screen is gone or the work failed. */
    static <T> void load(Activity a, Supplier<T> work, Consumer<T> done) {
        READ.execute(() -> {
            if (a.isDestroyed()) return;
            T result;
            try {
                result = work.get();
            } catch (RuntimeException e) {
                Log.w("messages", e);
                return;
            }
            MAIN.post(() -> {
                if (!a.isDestroyed()) done.accept(result);
            });
        });
    }
}
