package ar.fran.bloody.launcher.data;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.Log;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.function.Consumer;

/**
 * Everything slow: asking the system for apps and shortcuts, drawing icons and the files. One background thread does
 * it in order, so the files have a single writer and a single reader; answers come back on the main thread.
 */
public final class Apps {
    private static final String STORE = "apps.bin", CONFIG = "config.bin";

    public static final class Listing {
        public final List<AppEntry> apps = new ArrayList<>();
        /** Profiles that answered, by serial number; see {@link #gone}. */
        public final Set<Long> answered = new HashSet<>(), profiles = new HashSet<>();

        /**
         * Whether a key that is not in the list was uninstalled. A profile that is paused or locked may list nothing:
         * its favorites stay. Without any answer for the main user, nothing is considered gone.
         */
        public boolean gone(String key) {
            int hash = key.indexOf('#');
            if (hash < 0) return !apps.isEmpty() && answered.contains(-1L);
            try {
                long serial = Long.parseLong(key.substring(hash + 1));
                return answered.contains(serial) || !profiles.isEmpty() && !profiles.contains(serial);
            } catch (NumberFormatException e) {
                return true;
            }
        }
    }

    public static final class Shortcut {
        public final ShortcutInfo info;
        public final String label;
        public final Bitmap icon;

        Shortcut(ShortcutInfo info, String label, Bitmap icon) {
            this.info = info;
            this.label = label;
            this.icon = icon;
        }
    }

    private final Context context;
    private final File store, config;
    private final HandlerThread thread = new HandlerThread("io", Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LauncherApps launcher;
    private final UserManager users;
    private final Icons icons = new Icons();
    /** What the file holds now. Used by the disk thread only. */
    private AppStore current;
    private Config pending;
    private final Runnable flush = this::flushConfig;

    public Apps(Context context) {
        this.context = context.getApplicationContext();
        store = new File(context.getFilesDir(), STORE);
        config = new File(context.getFilesDir(), CONFIG);
        launcher = context.getSystemService(LauncherApps.class);
        users = context.getSystemService(UserManager.class);
        thread.start();
        io = new Handler(thread.getLooper());
    }

    public Config loadConfig() {
        return Files.loadConfig(config);
    }

    /**
     * The list from the last sync, read on the caller's thread so that the first frame already has names. Null if
     * there is none or it was made for another language or density. Call before anything else is queued.
     */
    public Listing cached(int density, String locale, int iconPx) {
        AppStore s = AppStore.read(store);
        if (s == null || s.density != density || s.iconPx != iconPx || !s.locale.equals(locale)) return null;
        current = s;
        Listing l = new Listing();
        Map<Long, UserHandle> known = new HashMap<>();
        for (AppStore.Record r : s.records) {
            AppEntry e = entry(r, known);
            if (e != null) l.apps.add(e);
        }
        return l;
    }

    private AppEntry entry(AppStore.Record r, Map<Long, UserHandle> known) {
        int hash = r.key.indexOf('#');
        ComponentName cn = ComponentName.unflattenFromString(hash < 0 ? r.key : r.key.substring(0, hash));
        if (cn == null) return null;
        UserHandle user = Process.myUserHandle();
        if (hash >= 0) {
            try {
                long serial = Long.parseLong(r.key.substring(hash + 1));
                user = known.computeIfAbsent(serial, users::getUserForSerialNumber);
            } catch (RuntimeException e) {
                return null;
            }
            if (user == null) return null;
        }
        return new AppEntry(r.key, cn, user, r.label, r.system);
    }

    /**
     * Asks the system for the apps of every profile. Only new and updated ones get their icon drawn; if nothing
     * changed, nothing is written and {@code onChange} is not called (unless {@code always}).
     */
    public void sync(int density, String locale, int iconPx, boolean always, Consumer<Listing> onChange) {
        io.post(() -> {
            try {
                long start = System.nanoTime();
                Listing l = new Listing();
                AppStore next = list(l, density, locale, iconPx);
                boolean changed = differs(current, next);
                if (changed) {
                    draw(next);
                    if (next.write(store)) current = AppStore.read(store);
                    else current = null;
                }
                Log.i("BloodyLauncher", "sync=" + (System.nanoTime() - start) / 1_000_000 + " apps=" + l.apps.size()
                        + " changed=" + changed);
                if (changed || always) main.post(() -> onChange.accept(l));
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w("BloodyLauncher", "sync failed", e);
            }
        });
    }

    /** Icons to draw, only for the sync that is running. */
    private final Map<String, LauncherActivityInfo> found = new HashMap<>();

    private AppStore list(Listing l, int density, String locale, int iconPx) {
        AppStore s = new AppStore();
        s.density = density;
        s.locale = locale;
        s.iconPx = iconPx;
        found.clear();
        List<UserHandle> profiles;
        try {
            profiles = users.getUserProfiles();
        } catch (RuntimeException e) {
            profiles = new ArrayList<>();
        }
        if (profiles.isEmpty()) profiles = java.util.Collections.singletonList(Process.myUserHandle());
        String self = context.getPackageName();
        Map<String, AppStore.Record> old = byKey(current != null && current.locale.equals(locale) ? current : null);
        for (UserHandle user : profiles) {
            boolean mine = user.equals(Process.myUserHandle());
            long serial = mine ? -1 : users.getSerialNumberForUser(user);
            l.profiles.add(serial);
            List<LauncherActivityInfo> activities;
            try {
                activities = launcher.getActivityList(null, user);
            } catch (RuntimeException e) {
                continue;
            }
            if (!activities.isEmpty()) l.answered.add(serial);
            for (LauncherActivityInfo a : activities) {
                ComponentName cn = a.getComponentName();
                // Android adds a "details" entry for apps without a screen of their own.
                if (cn.getPackageName().equals(self) && mine || cn.getClassName().equals("android.app.AppDetailsActivity"))
                    continue;
                ApplicationInfo info = a.getApplicationInfo();
                String key = cn.flattenToString() + (mine ? "" : "#" + serial);
                // The path changes with every update; the file time and the build catch system apps.
                long stamp = new File(info.sourceDir).lastModified() * 31 + info.sourceDir.hashCode()
                        + Build.FINGERPRINT.hashCode();
                // Asking for a label opens the app's own file: for all of them that is tens of megabytes mapped, and most of
                // the time of a sync. The same file in the same language still has the same name.
                AppStore.Record known = old.get(key);
                String label = known != null && known.stamp == stamp ? known.label : String.valueOf(a.getLabel());
                boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                s.records.add(new AppStore.Record(key, label, stamp, system));
                l.apps.add(new AppEntry(key, cn, user, label, system));
                found.put(key, a);
            }
        }
        return s;
    }

    private static boolean differs(AppStore a, AppStore b) {
        if (a == null || a.density != b.density || a.iconPx != b.iconPx || !a.locale.equals(b.locale)
                || a.records.size() != b.records.size()) return true;
        Map<String, AppStore.Record> old = byKey(a);
        for (AppStore.Record r : b.records) {
            AppStore.Record o = old.get(r.key);
            if (o == null || o.stamp != r.stamp || o.system != r.system || !o.label.equals(r.label) || o.length == 0)
                return true;
        }
        return false;
    }

    private static Map<String, AppStore.Record> byKey(AppStore s) {
        Map<String, AppStore.Record> m = new HashMap<>();
        if (s != null) for (AppStore.Record r : s.records) m.put(r.key, r);
        return m;
    }

    private void draw(AppStore next) {
        Map<String, AppStore.Record> old = byKey(current != null && current.iconPx == next.iconPx
                && current.density == next.density ? current : null);
        try (RandomAccessFile file = old.isEmpty() ? null : new RandomAccessFile(store, "r")) {
            for (AppStore.Record r : next.records) {
                AppStore.Record o = old.get(r.key);
                if (o != null && o.stamp == r.stamp) r.icon = AppStore.icon(file, o);
                if (r.icon != null) continue;
                LauncherActivityInfo a = found.get(r.key);
                try {
                    // The system adds the work badge.
                    r.icon = icons.pack(a.getBadgedIcon(next.density), next.iconPx);
                } catch (RuntimeException | OutOfMemoryError e) {
                    Log.w("BloodyLauncher", "no icon for " + r.key, e);
                }
            }
        } catch (java.io.IOException e) {
            Log.w("BloodyLauncher", "icons", e);
        } finally {
            found.clear();
            icons.release();
        }
    }

    /** One bitmap per key, for the few that the home screen shows. */
    public void icons(List<String> keys, Consumer<Map<String, Bitmap>> then) {
        io.post(() -> {
            Map<String, Bitmap> out = new HashMap<>();
            read(keys, (key, i, b) -> out.put(key, Icons.upload(b.copy(Bitmap.Config.ARGB_8888, true))));
            main.post(() -> then.accept(out));
        });
    }

    /** All the drawer's icons in one bitmap: cell i is at column i % cols. */
    public void atlas(List<String> keys, int cell, int cols, Consumer<Bitmap> then) {
        io.post(() -> {
            int rows = Math.max(1, (keys.size() + cols - 1) / cols);
            try {
                Bitmap atlas = Bitmap.createBitmap(cols * cell, rows * cell, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(atlas);
                Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
                Rect dst = new Rect();
                read(keys, (key, i, b) -> {
                    int x = i % cols * cell, y = i / cols * cell;
                    dst.set(x, y, x + cell, y + cell);
                    c.drawBitmap(b, null, dst, smooth);
                });
                Bitmap done = Icons.upload(atlas);
                main.post(() -> then.accept(done));
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w("BloodyLauncher", "no drawer icons", e);
            }
        });
    }

    private interface Each {
        void icon(String key, int i, Bitmap reused);
    }

    private void read(List<String> keys, Each each) {
        AppStore s = current;
        if (s == null) return;
        Map<String, AppStore.Record> records = byKey(s);
        try (RandomAccessFile file = new RandomAccessFile(store, "r")) {
            for (int i = 0; i < keys.size(); i++) {
                AppStore.Record r = records.get(keys.get(i));
                if (r == null) continue;
                Bitmap b = icons.unpack(AppStore.icon(file, r), s.iconPx);
                if (b != null) each.icon(r.key, i, b);
            }
        } catch (java.io.IOException | RuntimeException e) {
            Log.w("BloodyLauncher", "icons", e);
        } finally {
            icons.release();
        }
    }

    /** The app's own shortcuts. Android only tells the default home screen; otherwise the list is empty. */
    public void shortcuts(AppEntry e, int iconPx, int density, Consumer<List<Shortcut>> then) {
        io.post(() -> {
            List<Shortcut> out = new ArrayList<>();
            try {
                if (launcher.hasShortcutHostPermission()) {
                    LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery()
                            .setPackage(e.packageName())
                            .setActivity(e.component)
                            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                                    | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                                    | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
                    List<ShortcutInfo> list = launcher.getShortcuts(q, e.user);
                    if (list != null) {
                        // Manifest ones first, each group in the app's order.
                        list.sort((a, b) -> a.isDeclaredInManifest() != b.isDeclaredInManifest()
                                ? (a.isDeclaredInManifest() ? -1 : 1) : a.getRank() - b.getRank());
                        for (ShortcutInfo s : list) {
                            if (out.size() == 5) break;
                            if (!s.isEnabled()) continue;
                            CharSequence label = s.getShortLabel() != null ? s.getShortLabel() : s.getLongLabel();
                            if (label == null) continue;
                            out.add(new Shortcut(s, label.toString(), small(launcher.getShortcutIconDrawable(s, density), iconPx)));
                        }
                    }
                }
            } catch (RuntimeException | OutOfMemoryError ex) {
                Log.w("BloodyLauncher", "no shortcuts", ex);
            }
            if (!out.isEmpty()) main.post(() -> then.accept(out));
        });
    }

    private static Bitmap small(Drawable d, int px) {
        if (d == null) return null;
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, px, px);
        d.draw(new Canvas(b));
        return b;
    }

    /** Written half a second after the last change; {@link #flush} does it at once. */
    public void saveConfig(Config copy) {
        synchronized (this) {
            pending = copy;
        }
        io.removeCallbacks(flush);
        io.postDelayed(flush, 500);
    }

    /** The process may die soon after the screen is left. */
    public void flush() {
        synchronized (this) {
            if (pending == null) return;
        }
        io.removeCallbacks(flush);
        io.post(flush);
    }

    private void flushConfig() {
        Config c;
        synchronized (this) {
            c = pending;
            pending = null;
        }
        if (c != null && !Files.saveConfig(config, c)) Log.w("BloodyLauncher", "settings not saved");
    }

    public void post(Runnable r) {
        io.post(r);
    }

    public void quit() {
        flush();
        thread.quitSafely();
    }
}
