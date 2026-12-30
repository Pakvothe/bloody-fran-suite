package ar.fran.bloody.music;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;

import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Cover pictures embedded in the files or next to them: sampled to the size shown, in a small cache, one thread, the
 * newest request first. Used from the UI thread.
 */
final class Covers {
    private static Covers instance;

    static Covers get(Context c) {
        if (instance == null) instance = new Covers(c.getApplicationContext());
        return instance;
    }

    private final Context c;
    private final LruCache<String, Bitmap> cache;
    private final HashSet<String> none = new HashSet<>();
    private final HashMap<String, List<Runnable>> pending = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedBlockingDeque<Runnable> queue = new LinkedBlockingDeque<Runnable>() {
        @Override public boolean offer(Runnable r) {
            return offerFirst(r);
        }
    };
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, queue);

    private Covers(Context c) {
        this.c = c;
        int heap = c.getSystemService(ActivityManager.class).getMemoryClass();
        cache = new LruCache<String, Bitmap>(Math.min(heap / 16, 8) * 1024 * 1024) {
            @Override protected int sizeOf(String key, Bitmap b) {
                return b.getAllocationByteCount();
            }
        };
        pool.allowCoreThreadTimeOut(true);
    }

    private static String key(Song s, int size) {
        return (s.albumId > 0 && !s.album.isEmpty() ? "a" + s.albumId : s.path() + s.id) + "@" + size;
    }

    /**
     * The cover if it is at hand. If not, it is read and {@code ready} runs when it arrives; with a null {@code ready}
     * nothing is read, for lists that are flying by.
     */
    Bitmap get(Song s, int size, Runnable ready) {
        if (s == null || s.external != null) return null;
        String k = key(s, size);
        Bitmap b = cache.get(k);
        if (b != null || ready == null || none.contains(k)) return b;
        List<Runnable> waiting = pending.get(k);
        if (waiting != null) {
            if (!waiting.contains(ready)) waiting.add(ready);
            return null;
        }
        waiting = new ArrayList<>();
        waiting.add(ready);
        pending.put(k, waiting);
        pool.execute(new Load(k, s, size));
        // Far behind the finger: the oldest are of no use any more.
        while (queue.size() > 16) {
            Runnable old = queue.pollLast();
            if (old instanceof Load) pending.remove(((Load) old).key);
        }
        return null;
    }

    private final class Load implements Runnable {
        final String key;
        private final Song song;
        private final int size;

        Load(String key, Song song, int size) {
            this.key = key;
            this.song = song;
            this.size = size;
        }

        @Override public void run() {
            Bitmap found = null;
            try {
                found = square(c.getContentResolver().loadThumbnail(song.uri(), new Size(size, size), null), size);
            } catch (Exception | OutOfMemoryError e) {
                // No picture in it, or a damaged one.
            }
            Bitmap b = found;
            main.post(() -> {
                if (b == null) none.add(key);
                else cache.put(key, b);
                List<Runnable> waiting = pending.remove(key);
                if (waiting != null && b != null) for (Runnable r : waiting) r.run();
            });
        }
    }

    /** The center square, no larger than asked, two bytes a pixel. */
    private static Bitmap square(Bitmap from, int size) {
        int side = Math.min(from.getWidth(), from.getHeight());
        int to = Math.max(1, Math.min(size, side));
        Bitmap b = Bitmap.createBitmap(to, to, Bitmap.Config.RGB_565);
        int x = (from.getWidth() - side) / 2, y = (from.getHeight() - side) / 2;
        new Canvas(b).drawBitmap(from, new Rect(x, y, x + side, y + side), new Rect(0, 0, to, to),
                new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
        from.recycle();
        return b;
    }

    /** After the files changed: what had no picture may have one now. */
    void forget() {
        none.clear();
    }

    void trim(boolean all) {
        if (all) cache.evictAll();
        else cache.trimToSize(cache.maxSize() / 2);
    }
}
