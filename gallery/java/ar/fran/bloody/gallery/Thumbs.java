package ar.fran.bloody.gallery;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.CancellationSignal;
import android.util.LruCache;
import android.util.Size;
import android.view.View;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Small square pictures of the cells: a bounded cache, two threads, newest request first. A request whose cell left the
 * screen is cancelled. Used from the UI thread.
 */
final class Thumbs {
    private final ContentResolver resolver;
    private final View view;
    private final LruCache<Long, Bitmap> cache;
    private final HashMap<Long, Task> pending = new HashMap<>();
    private final LinkedBlockingDeque<Runnable> queue = new LinkedBlockingDeque<Runnable>() {
        // Last in, first out: what was just scrolled into view matters most.
        @Override public boolean offer(Runnable r) {
            return offerFirst(r);
        }
    };
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 5, TimeUnit.SECONDS, queue);
    private final HashSet<Long> broken = new HashSet<>();
    /** Pictures smaller than a cell: there is no sharper one to ask for. */
    private final HashSet<Long> small = new HashSet<>();
    private int frame;

    private final class Task implements Runnable {
        final long id;
        final boolean video;
        final int size;
        final CancellationSignal signal = new CancellationSignal();
        int seen;

        Task(long id, boolean video, int size) {
            this.id = id;
            this.video = video;
            this.size = size;
        }

        @Override public void run() {
            Bitmap result = null;
            try {
                if (!signal.isCanceled()) {
                    Bitmap full = resolver.loadThumbnail(Library.uri(id, video), new Size(size, size), signal);
                    result = square(full, size);
                }
            } catch (Exception | OutOfMemoryError e) {
                // Broken file, deleted meanwhile or cancelled: the cell stays empty.
            }
            Bitmap done = result;
            view.post(() -> {
                if (pending.get(id) != this) return;
                pending.remove(id);
                if (done == null) {
                    broken.add(id);
                } else {
                    cache.put(id, done);
                    if (done.getWidth() < size * 3 / 4) small.add(id);
                }
                view.invalidate();
            });
        }
    }

    Thumbs(Context c, View view) {
        resolver = c.getContentResolver();
        this.view = view;
        int heap = c.getSystemService(ActivityManager.class).getMemoryClass();
        cache = new LruCache<Long, Bitmap>(Math.min(heap / 8, 20) * 1024 * 1024) {
            @Override protected int sizeOf(Long key, Bitmap b) {
                return b.getAllocationByteCount();
            }
        };
        pool.allowCoreThreadTimeOut(true);
    }

    /** Center square of the thumbnail at the cell's size, two bytes a pixel. */
    private static Bitmap square(Bitmap from, int size) {
        int side = Math.min(from.getWidth(), from.getHeight());
        int to = Math.min(size, Math.max(1, side));
        Bitmap b = Bitmap.createBitmap(to, to, Bitmap.Config.RGB_565);
        int x = (from.getWidth() - side) / 2, y = (from.getHeight() - side) / 2;
        new Canvas(b).drawBitmap(from, new Rect(x, y, x + side, y + side), new Rect(0, 0, to, to),
                new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
        from.recycle();
        return b;
    }

    void begin() {
        frame++;
    }

    Bitmap get(long id, boolean video, int size) {
        Bitmap b = cache.get(id);
        // After zooming in, the small one is shown until a sharper one arrives.
        if (b != null && (b.getWidth() >= size * 3 / 4 || small.contains(id)) || broken.contains(id)) return b;
        Task t = pending.get(id);
        if (t == null || t.size < size * 3 / 4) {
            if (t != null) cancel(t);
            t = new Task(id, video, size);
            pending.put(id, t);
            pool.execute(t);
        }
        t.seen = frame;
        return b;
    }

    /** The file could not be read. */
    boolean broken(long id) {
        return broken.contains(id);
    }

    /** After the phone changed: what failed may be whole now. */
    void forgive() {
        broken.clear();
        small.clear();
    }

    /** Drops the requests of cells that were not drawn in this frame. */
    void end() {
        for (Iterator<Task> i = pending.values().iterator(); i.hasNext(); ) {
            Task t = i.next();
            if (t.seen != frame) {
                cancel(t);
                i.remove();
            }
        }
    }

    private void cancel(Task t) {
        t.signal.cancel();
        pool.remove(t);
    }

    void stop() {
        for (Task t : pending.values()) t.signal.cancel();
        pending.clear();
        queue.clear();
    }

    void trim(boolean all) {
        if (all) cache.evictAll();
        else cache.trimToSize(cache.maxSize() / 2);
    }
}
