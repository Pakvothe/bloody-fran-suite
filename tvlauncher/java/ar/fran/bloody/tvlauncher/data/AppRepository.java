package ar.fran.bloody.tvlauncher.data;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ar.fran.bloody.tvlauncher.tv.InputsRepository;
import ar.fran.bloody.tvlauncher.util.Trace;

/**
 * Asks the system for the apps, on the only disk thread. Of an app that did not change nothing is opened nor drawn:
 * its name and its packed pictures come from the cache.
 */
public final class AppRepository {
    public interface Listener {
        /** On the main thread, only when something changed. */
        void onApps(Cache cache);
    }

    private final Context context;
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("io", Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Config pendingConfig;
    private final Runnable saveConfig = this::flushConfig;

    public AppRepository(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        thread.start();
        io = new Handler(thread.getLooper());
    }

    public static File configFile(Context c) {
        return new File(c.getFilesDir(), "config.bin");
    }

    public static File cacheFile(Context c) {
        return new File(c.getFilesDir(), "apps.bin");
    }

    private void flushConfig() {
        Config c;
        synchronized (this) {
            c = pendingConfig;
            pendingConfig = null;
        }
        if (c != null) ConfigFile.write(configFile(context), c);
    }

    public void quit() {
        io.post(saveConfig);
        thread.quitSafely();
    }

    /** Half a second after the last change. It gets a copy: the main thread goes on with its own. */
    public void saveConfig(Config copy) {
        synchronized (this) {
            pendingConfig = copy;
        }
        io.removeCallbacks(saveConfig);
        io.postDelayed(saveConfig, 500);
    }

    /** The core, loaded before the first key needs it and after the first frame. */
    public void warmCore() {
        io.post(Core::warm);
    }

    public void post(Runnable r) {
        io.post(r);
    }

    /** {@code like} has the screen, the language and the date the result is for. */
    public void sync(Cache prev, Pictures sizes, Cache like) {
        io.post(() -> {
            Trace.begin(Trace.SYNC_APPS);
            long t0 = SystemClock.uptimeMillis();
            try {
                boolean changed = build(prev, sizes, like);
                if (changed || prev.dateDay != like.dateDay) {
                    boolean written = like.write(cacheFile(context));
                    // From the file, mapped, rather than with every picture in memory.
                    Cache read = written ? Cache.read(cacheFile(context), like.density, like.width, like.height, like.locale) : null;
                    if (changed) main.post(() -> listener.onApps(read != null ? read : like));
                }
                Log.i("BloodyLauncher", "sync=" + (SystemClock.uptimeMillis() - t0) + " apps=" + like.apps.size() + " changed=" + changed);
            } finally {
                Trace.end();
            }
        });
    }

    /** Fills {@code next}. True if it differs from {@code prev}. */
    private boolean build(Cache prev, Pictures sizes, Cache next) {
        PackageManager pm = context.getPackageManager();
        Map<String, ResolveInfo> found = new LinkedHashMap<>();
        // Those made for a television first; the other category for apps that do not say so.
        for (String cat : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                String pkg = ri.activityInfo.packageName;
                if (!pkg.equals(context.getPackageName()) && !found.containsKey(pkg)) found.put(pkg, ri);
            }
        }
        Map<String, AppEntry> old = new HashMap<>();
        if (prev != null) for (AppEntry e : prev.apps) old.put(e.component, e);
        boolean changed = prev == null || prev.apps.size() != found.size() || !prev.locale.equals(next.locale);
        boolean sameWords = prev != null && prev.locale.equals(next.locale);

        List<AppEntry> apps = new ArrayList<>(found.size());
        Pictures.Packer packer = new Pictures.Packer();
        for (ResolveInfo ri : found.values()) {
            ActivityInfo ai = ri.activityInfo;
            String component = ai.packageName + "/" + ai.name;
            long stamp = stamp(pm, ai.packageName);
            AppEntry o = old.get(component);
            boolean same = o != null && o.stamp == stamp;
            if (same && sameWords) {
                AppEntry e = new AppEntry(component, o.label, o.color, stamp, o.system);
                reuse(e, prev, o);
                apps.add(e);
                continue;
            }
            changed = true;
            String label = String.valueOf(ri.loadLabel(pm));
            boolean system = (ai.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (same) {
                AppEntry e = new AppEntry(component, label, o.color, stamp, system);
                reuse(e, prev, o);
                apps.add(e);
                continue;
            }
            Drawable icon = ri.loadIcon(pm), banner = ai.loadBanner(pm);
            int color = packer.color(icon);
            AppEntry e = new AppEntry(component, label, color, stamp, system);
            e.icon = packer.pack(icon, sizes.iconPx, sizes.iconPx, 0);
            e.banner = packer.banner(banner, sizes.bannerW, sizes.bannerH, color);
            e.iconSize = e.icon == null ? 0 : e.icon.length;
            e.bannerSize = e.banner == null ? 0 : e.banner.length;
            apps.add(e);
        }
        packer.release();
        sort(apps, next.apps);
        next.hasInputs = InputsRepository.hasHardwareInputs(context);
        return changed || prev.hasInputs != next.hasInputs;
    }

    private static void reuse(AppEntry e, Cache prev, AppEntry o) {
        // Only where they are: nothing is read unless there is a new file to write.
        e.banner = o.banner;
        e.icon = o.icon;
        e.source = o.source != null ? o.source : prev;
        e.bannerAt = o.bannerAt;
        e.iconAt = o.iconAt;
        e.bannerSize = o.bannerSize;
        e.iconSize = o.iconSize;
    }

    private static void sort(List<AppEntry> apps, List<AppEntry> into) {
        String[] labels = new String[apps.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = apps.get(i).label;
        ByteBuffer order = Core.index(labels);
        if (order != null) {
            for (int i = 0; i < labels.length; i++) into.add(apps.get(order.getShort() & 0xFFFF));
            for (AppEntry e : into) e.letter = order.get();
            return;
        }
        // Without the core: plain order, and only the letters without accents.
        apps.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
        for (AppEntry e : apps) {
            char c = e.label.isEmpty() ? '#' : Character.toLowerCase(e.label.charAt(0));
            e.letter = c >= 'a' && c <= 'z' ? 1 + c - 'a' : 0;
            into.add(e);
        }
    }

    private static long stamp(PackageManager pm, String pkg) {
        try {
            return pm.getPackageInfo(pkg, 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }
}
