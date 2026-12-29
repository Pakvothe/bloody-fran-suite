package ar.fran.bloody.launcher;

import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Telephony;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.OverScroller;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ar.fran.bloody.launcher.anim.Animator;
import ar.fran.bloody.launcher.anim.ClockTicker;
import ar.fran.bloody.launcher.data.AppEntry;
import ar.fran.bloody.launcher.data.Apps;
import ar.fran.bloody.launcher.data.Config;
import ar.fran.bloody.launcher.data.ConfigCodec;
import ar.fran.bloody.launcher.data.Core;
import ar.fran.bloody.launcher.data.Files;
import ar.fran.bloody.launcher.data.Usage;
import ar.fran.bloody.launcher.scene.ClockLayer;
import ar.fran.bloody.launcher.scene.DrawerLayer;
import ar.fran.bloody.launcher.scene.HomeLayer;
import ar.fran.bloody.launcher.scene.SkyLayer;
import ar.fran.bloody.launcher.util.Launch;
import ar.fran.bloody.launcher.util.Theme;

/**
 * The only View. It owns the layers, the touches and the keyboard of the search. onDraw only draws nodes: each layer
 * records again when something changes, never per frame.
 */
final class Stage extends View implements MediaWatcher.Listener, ClockTicker.Listener, MediaAccessService.Listener,
        DrawerLayer.Source {
    private static final String TAG = "BloodyLauncher";
    private static final int T_HOME = 0, T_DRAWER = 1, T_SCRUB = 2, T_DRAWER_CLOSE = 4;
    /** Today's screen time is asked again on return to the home screen, at most once a minute. */
    private static final long USAGE_EVERY_MS = 60_000;
    private final HomeActivity activity;
    private final long t0;
    Config config;
    private final Animator animator = new Animator(this);
    private final SkyLayer sky = new SkyLayer(animator);
    private final ClockLayer clock;
    private final HomeLayer home;
    private final DrawerLayer drawer;
    private final Menus menus;
    private final Apps repo;
    private final MediaWatcher media;
    private final ClockTicker minutes = new ClockTicker(this);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OverScroller scroller;
    private final int slop, minFling;
    private float density;
    private int densityDpi;
    private String locale;
    private float insetTop, insetBottom, imeBottom, navBottom;
    private boolean started, firstFrame, drawerOpen, synced, destroyed;
    private int phase = -1;
    private Theme theme;

    // Apps.
    private List<AppEntry> apps = Collections.emptyList();
    private final Map<String, AppEntry> byKey = new HashMap<>();
    /** The favorites on screen, in the order of the home rows. */
    private AppEntry[] shownFavs = new AppEntry[0];
    private final Map<String, Bitmap> homeIcons = new HashMap<>();
    private final Set<String> askedIcons = new HashSet<>();

    // Usage and notifications.
    private Usage usage;
    private long usageAt, weekDay = -1;
    private Map<String, Integer> dots = Collections.emptyMap();
    private String playingPkg = "";

    private final LauncherApps launcherApps;
    private final Runnable syncNow = () -> sync(false);
    /** Installs, removals and updates while the process lives; the first start of a process syncs everything. */
    private final LauncherApps.Callback appsCallback = new LauncherApps.Callback() {
        @Override public void onPackageRemoved(String pkg, UserHandle u) { syncSoon(); }
        @Override public void onPackageAdded(String pkg, UserHandle u) { syncSoon(); }
        @Override public void onPackageChanged(String pkg, UserHandle u) { syncSoon(); }
        @Override public void onPackagesAvailable(String[] pkgs, UserHandle u, boolean r) { syncSoon(); }
        @Override public void onPackagesUnavailable(String[] pkgs, UserHandle u, boolean r) { syncSoon(); }
    };
    /** A work profile added, removed, paused or resumed. */
    private final BroadcastReceiver profiles = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { syncSoon(); }
    };

    // Touch.
    private int target;
    private float downX, downY, lastY;
    private boolean moved, longPressed, dragDrawer, homeScroll;
    private int pressed = HomeLayer.HIT_NONE;
    private VelocityTracker velocity;
    private final Runnable longPress = this::onLongPress;
    /** Rest mode: one timer restarted by each touch. */
    private boolean ambient, wakeTouch;
    private final Runnable enterAmbient = this::enterAmbient;
    private final Runnable prepareDrawer = this::prepareDrawer;

    private final Runnable homeFling = new Runnable() {
        @Override public void run() {
            if (!scroller.computeScrollOffset()) return;
            float before = home.scroll();
            home.setScroll(scroller.getCurrY());
            // The slow end of a fling stays on the same pixel for many frames: those are not drawn.
            if (home.scroll() != before) invalidate();
            postOnAnimation(this);
        }
    };
    private final Runnable fling = new Runnable() {
        @Override public void run() {
            if (!scroller.computeScrollOffset()) return;
            float before = drawer.scroll();
            drawer.setScroll(scroller.getCurrY());
            if (drawer.scroll() != before) invalidate();
            postOnAnimation(this);
        }
    };

    // Search: confirmed text plus what the keyboard is composing.
    private final StringBuilder typed = new StringBuilder();
    private String composing = "";

    Stage(HomeActivity activity, long t0) {
        super(activity);
        this.activity = activity;
        this.t0 = t0;
        density = getResources().getDisplayMetrics().density;
        densityDpi = getResources().getDisplayMetrics().densityDpi;
        locale = currentLocale();
        repo = new Apps(activity);
        config = repo.loadConfig();
        clock = new ClockLayer(activity);
        home = new HomeLayer(activity);
        drawer = new DrawerLayer(activity, animator, this);
        menus = new Menus(activity, this);
        media = new MediaWatcher(activity, this);
        scroller = new OverScroller(activity);
        launcherApps = activity.getSystemService(LauncherApps.class);
        launcherApps.registerCallback(appsCallback, main);
        IntentFilter f = new IntentFilter(Intent.ACTION_MANAGED_PROFILE_ADDED);
        f.addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED);
        f.addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE);
        f.addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE);
        f.addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED);
        activity.registerReceiver(profiles, f);
        ViewConfiguration vc = ViewConfiguration.get(activity);
        slop = vc.getScaledTouchSlop();
        minFling = vc.getScaledMinimumFlingVelocity();
        setFocusable(true);
        setFocusableInTouchMode(true);

        drawer.node.setTranslationY(10_000);
        sky.setMode(config.background);
        applyPhase(System.currentTimeMillis(), false);
        Apps.Listing cached = repo.cached(densityDpi, locale, iconPx());
        if (cached != null) applyListing(cached);
    }

    private String currentLocale() {
        return getResources().getConfiguration().getLocales().get(0).toLanguageTag();
    }

    /** The stored icons: the largest drawn on the home screen. */
    private int iconPx() {
        return Math.round(52 * density);
    }

    // --- Life cycle ---

    void onStart() {
        started = true;
        sky.restore();
        clock.restore();
        home.restore();
        clock.setHourFormat(config.hourFormat);
        minutes.start();
        if (config.nowPlaying) media.start();
        MediaAccessService.listen(this);
        // A full sync once per process; afterwards only when the system says something changed.
        if (!synced) {
            synced = true;
            sync(apps.isEmpty());
        }
        refreshUsage(false);
        if (menus.isOpen()) menus.refresh();
        else if (!config.welcomed) menus.welcome();
        invalidate();
        scheduleAmbient();
        main.removeCallbacks(prepareDrawer);
        main.postDelayed(prepareDrawer, 1500);
    }

    /** Ready before the first swipe, once the screen is quiet. Does nothing if it is already built. */
    private void prepareDrawer() {
        if (!started || drawerOpen || dragDrawer || apps.isEmpty()) return;
        drawer.open();
        drawer.close();
    }

    void onStop() {
        started = false;
        main.removeCallbacks(prepareDrawer);
        main.removeCallbacks(enterAmbient);
        if (ambient) exitAmbient(false);
        minutes.stop();
        media.stop();
        MediaAccessService.listen(null);
        // A sheet may not outlive the screen; the welcome comes back by itself.
        menus.drop();
        if (drawerOpen) closeDrawer(false);
        repo.flush();
    }

    void onDestroy() {
        destroyed = true;
        launcherApps.unregisterCallback(appsCallback);
        activity.unregisterReceiver(profiles);
        main.removeCallbacksAndMessages(null);
        repo.quit();
    }

    /** Gives back the drawer's list and icons when memory runs short. */
    void trim(int level) {
        // Never under the finger: an open (or opening) drawer is in use.
        if (drawerOpen || dragDrawer) return;
        // Leaving for another app happens all the time and is no reason: building the drawer again costs a visible stutter
        // on a slow phone, and there it weighs well under a megabyte.
        boolean shortNow = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE;
        if (shortNow) drawer.release();
    }

    void onHome() {
        if (ambient) exitAmbient(true);
        else if (menus.isOpen()) menus.home();
        else if (home.isExpanded()) expandHome(false);
        else if (drawerOpen) closeDrawer(true);
        scheduleAmbient();
    }

    void onBack() {
        if (menus.isOpen()) menus.close();
        else if (home.isExpanded()) expandHome(false);
        else if (drawerOpen) closeDrawer(true);
    }

    void onConfigChanged() {
        checkTheme();
        String l = currentLocale();
        float d = getResources().getDisplayMetrics().density;
        boolean densityChanged = d != density;
        if (densityChanged) {
            // Display size or resolution: the Activity is not recreated, so measure again and redraw the icons.
            density = d;
            densityDpi = getResources().getDisplayMetrics().densityDpi;
            if (getWidth() > 0) onSizeChanged(getWidth(), getHeight(), getWidth(), getHeight());
            homeIcons.clear();
        }
        if (!l.equals(locale) || densityChanged) {
            locale = l;
            sync(true);
            if (menus.isOpen()) {
                menus.drop();
                if (!config.welcomed) menus.welcome();
            }
        }
    }

    void onTimeChanged() {
        clock.timeZoneChanged();
        minutes.now();
    }

    // --- Apps ---

    private void syncSoon() {
        // An install arrives as added plus changed within milliseconds: one sync for both.
        main.removeCallbacks(syncNow);
        main.postDelayed(syncNow, 400);
    }

    private void sync(boolean always) {
        repo.sync(densityDpi, locale, iconPx(), always, this::onListing);
    }

    private void onListing(Apps.Listing l) {
        if (destroyed) return;
        askedIcons.clear();
        drawer.dropAtlas();
        applyListing(l);
        loadHomeIcons(true);
        if (drawerOpen) drawer.open();
    }

    private void applyListing(Apps.Listing l) {
        apps = l.apps;
        byKey.clear();
        for (AppEntry e : apps) byKey.put(e.key, e);
        // Uninstalled favorites leave; those of a paused profile stay.
        boolean changed = config.favorites.removeIf(k -> !byKey.containsKey(k) && l.gone(k));
        changed |= initFavorites();
        pushDrawer();
        pushWeights();
        applyHome();
        if (changed) save();
    }

    private void pushDrawer() {
        drawer.setData(apps, config.renames, config.hidden, config.icons);
        if (drawerOpen) drawer.open();
        invalidate();
    }

    private void applyHome() {
        List<AppEntry> favs = new ArrayList<>();
        for (String k : config.favorites) {
            AppEntry e = byKey.get(k);
            if (e != null && favs.size() < HomeLayer.MAX) favs.add(e);
        }
        String[] names = new String[favs.size()], today = new String[favs.size()];
        for (int i = 0; i < favs.size(); i++) {
            AppEntry e = favs.get(i);
            names[i] = drawer.name(e);
            Long t = usage == null || e.profile ? null : usage.today.get(e.packageName());
            if (t == null || t < 60_000) continue;
            long min = t / 60_000;
            today[i] = min >= 60 ? getContext().getString(R.string.today_h, (int) (min / 60), (int) (min % 60))
                    : getContext().getString(R.string.today_m, (int) min);
        }
        shownFavs = favs.toArray(new AppEntry[0]);
        home.setData(shownFavs, names, today, homeIcons, config.icons);
        home.setDots(dots);
        loadHomeIcons(false);
        invalidate();
    }

    /** Only the favorites have their own icon bitmap; the rest wait for the drawer. */
    private void loadHomeIcons(boolean all) {
        if (!config.icons) {
            homeIcons.clear();
            askedIcons.clear();
            return;
        }
        List<String> missing = new ArrayList<>();
        Set<String> wanted = new HashSet<>();
        for (AppEntry e : shownFavs) {
            wanted.add(e.key);
            if ((all || !homeIcons.containsKey(e.key)) && askedIcons.add(e.key)) missing.add(e.key);
        }
        homeIcons.entrySet().removeIf(e -> {
            if (wanted.contains(e.getKey())) return false;
            // The rows no longer use it: applyHome gave them the new list before coming here.
            e.getValue().recycle();
            return true;
        });
        askedIcons.retainAll(wanted);
        if (missing.isEmpty()) return;
        repo.icons(missing, got -> {
            if (destroyed || got.isEmpty()) return;
            List<Bitmap> replaced = new ArrayList<>();
            got.forEach((k, b) -> {
                Bitmap old = homeIcons.put(k, b);
                if (old != null) replaced.add(old);
            });
            applyHome();
            // Only now that every row is recorded with the new ones.
            for (Bitmap b : replaced) b.recycle();
        });
    }

    @Override
    public void atlas(List<String> keys, int cell, int cols) {
        repo.atlas(keys, cell, cols, b -> {
            if (destroyed) {
                b.recycle();
                return;
            }
            drawer.setAtlas(keys, b, cell, cols);
            invalidate();
        });
    }

    // --- Favorites ---

    /**
     * The first favorites: the most used apps if usage access is granted, else phone, messages, browser and camera.
     * That starting list still gives way to usage until the owner changes it.
     */
    private boolean initFavorites() {
        if (config.favoritesState == Config.FAV_OWN || apps.isEmpty()) return false;
        if (usage != null) {
            List<AppEntry> byUse = new ArrayList<>(apps);
            byUse.sort((a, b) -> Long.compare(usage.weight(b), usage.weight(a)));
            List<String> top = new ArrayList<>();
            // A minute of use in two days is noise, not a habit.
            for (AppEntry e : byUse) {
                if (top.size() == 6 || usage.weight(e) < 60_000) break;
                top.add(e.key);
            }
            if (top.size() >= 3) {
                config.favorites.clear();
                config.favorites.addAll(top);
                config.favoritesState = Config.FAV_OWN;
                return true;
            }
        }
        if (config.favoritesState != Config.FAV_NONE) return false;
        for (String pkg : startingPackages()) {
            for (AppEntry e : apps) {
                if (!e.profile && e.packageName().equals(pkg)) {
                    if (!config.favorites.contains(e.key)) config.favorites.add(e.key);
                    break;
                }
            }
        }
        config.favoritesState = Config.FAV_DEFAULT;
        return true;
    }

    private List<String> startingPackages() {
        List<String> out = new ArrayList<>();
        add(out, new Intent(Intent.ACTION_DIAL));
        try {
            String sms = Telephony.Sms.getDefaultSmsPackage(getContext());
            if (sms != null) out.add(sms);
        } catch (RuntimeException ignored) {
            // No telephony on this device.
        }
        add(out, new Intent(Intent.ACTION_VIEW, Uri.parse("https://")));
        add(out, new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA));
        return out;
    }

    /** The app that would open {@code i}, or the first of those that could. */
    private void add(List<String> out, Intent i) {
        try {
            PackageManager pm = getContext().getPackageManager();
            ResolveInfo ri = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri == null || "android".equals(ri.activityInfo.packageName)) {
                List<ResolveInfo> all = pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY);
                ri = all.isEmpty() ? null : all.get(0);
            }
            if (ri != null) out.add(ri.activityInfo.packageName);
        } catch (RuntimeException ignored) {
            // One favorite less.
        }
    }

    /** Heaviest first, unless the order is manual. */
    private boolean reorder() {
        if (config.manualOrder || usage == null) return false;
        long[] w = new long[config.favorites.size()];
        for (int i = 0; i < w.length; i++) {
            AppEntry e = byKey.get(config.favorites.get(i));
            w[i] = e == null ? 0 : usage.weight(e);
        }
        int[] order = Core.rank(w);
        if (order == null) return false;
        List<String> sorted = new ArrayList<>(config.favorites);
        for (int i = 0; i < order.length; i++) sorted.set(i, config.favorites.get(order[i]));
        if (sorted.equals(config.favorites)) return false;
        config.favorites.clear();
        config.favorites.addAll(sorted);
        return true;
    }

    private void refreshUsage(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && usage != null && now - usageAt < USAGE_EVERY_MS) return;
        usageAt = now;
        Context app = getContext().getApplicationContext();
        long day = Usage.midnight(System.currentTimeMillis());
        // The past days are reused while it is the same day.
        Map<String, Long> week = usage != null && day == weekDay ? new HashMap<>(usage.week) : null;
        weekDay = day;
        repo.post(() -> {
            Usage u = Usage.query(app, week);
            main.post(() -> onUsage(u));
        });
    }

    private void onUsage(Usage u) {
        if (destroyed) return;
        // Back from an app with nothing new to say (or no permission): the screen is already right.
        if (u == null ? usage == null : usage != null && u.week.equals(usage.week) && u.today.equals(usage.today)) return;
        usage = u;
        boolean changed = initFavorites();
        changed |= reorder();
        pushWeights();
        applyHome();
        if (changed) save();
    }

    private void pushWeights() {
        long[] w = new long[apps.size()];
        if (usage != null) for (int i = 0; i < w.length; i++) w[i] = usage.weight(apps.get(i));
        drawer.setWeights(w);
    }

    void save() {
        repo.saveConfig(config.copy());
    }

    // --- Measures and insets ---

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        sky.setSize(w, h, density);
        clock.setSize(w, h, density);
        home.setSize(w, h, density);
        drawer.setSize(w, h, density);
        layoutAll();
        if (!drawerOpen) drawer.node.setTranslationY(h);
    }

    @Override
    @SuppressWarnings("deprecation")
    public WindowInsets onApplyWindowInsets(WindowInsets in) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            insetTop = bars.top;
            insetBottom = bars.bottom;
            imeBottom = in.getInsets(WindowInsets.Type.ime()).bottom;
        } else {
            insetTop = in.getSystemWindowInsetTop();
            imeBottom = in.getSystemWindowInsetBottom();
            // Some phones give no stable inset for a bar with buttons. The other one includes the keyboard, which can only
            // be up while the drawer is open.
            if (!drawerOpen) navBottom = imeBottom;
            insetBottom = Math.max(in.getStableInsetBottom(), navBottom);
        }
        if (getWidth() > 0) layoutAll();
        return in;
    }

    private void layoutAll() {
        int w = getWidth(), h = getHeight();
        if (w == 0) return;
        boolean land = w > h;
        // A short screen cannot afford the generous top margin.
        float top = insetTop + (land ? 48 : h < 640 * density ? 32 : 72) * density;
        clock.place(land ? w * 0.26f : w / 2f, top, land);
        home.place(land ? insetTop : clock.bottom, insetTop, insetBottom, land);
        drawer.setInsets(insetTop, Math.max(insetBottom, imeBottom));
        if (ambient) placeAmbient(0);
        invalidate();
    }

    // --- Drawing ---

    @Override
    protected void onDraw(Canvas canvas) {
        if (!sky.node.hasDisplayList()) {
            sky.restore();
            clock.restore();
            home.restore();
            drawer.restore();
        }
        // Every layer is always drawn: a node that leaves the tree loses its resources in HWUI. Transparent or off
        // screen ones cost nothing.
        sky.draw(canvas);
        clock.draw(canvas);
        home.draw(canvas);
        drawer.draw(canvas);
        if (!firstFrame) {
            firstFrame = true;
            Log.i(TAG, "firstFrame=" + (SystemClock.uptimeMillis() - t0));
        }
    }

    // --- Ticks, notifications, media ---

    @Override
    public void onMinute(long wallMs) {
        clock.tick(wallMs);
        applyPhase(wallMs, true);
        invalidate();
    }

    private void applyPhase(long wallMs, boolean animate) {
        int p = ClockLayer.phaseFor(wallMs, config.followPhase);
        if (p == phase) return;
        phase = p;
        theme = Theme.of(p, nightOff(), config.background);
        activity.setLightBars(theme.light);
        sky.setTheme(theme, animate);
        clock.setTheme(theme);
        home.setTheme(theme);
        drawer.setTheme(theme);
        clock.setHourFormat(config.hourFormat);
        clock.tick(wallMs);
    }

    @Override
    public void onDots(Map<String, Integer> counts) {
        dots = counts;
        home.setDots(counts);
        drawer.setDots(counts);
        invalidate();
    }

    @Override
    public void onConnected() {
        if (started && config.nowPlaying) media.start();
    }

    @Override
    public void onNowPlaying(String title, String artist, String pkg, Bitmap art, boolean playing) {
        playingPkg = pkg;
        String sub = artist;
        if (sub.isEmpty()) {
            for (AppEntry e : apps) if (e.packageName().equals(pkg)) { sub = drawer.name(e); break; }
        }
        home.setPill(config.nowPlaying ? title : "", sub, playing, art);
        invalidate();
    }

    // --- Touch ---

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                main.removeCallbacks(enterAmbient);
                // While resting, a tap only wakes: nothing under it was visible. A swipe wakes and also does its work.
                wakeTouch = ambient;
                if (ambient) exitAmbient(true);
                downX = x; downY = y; lastY = y;
                moved = false; longPressed = false; dragDrawer = false; homeScroll = false;
                scroller.forceFinished(true);
                if (velocity == null) velocity = VelocityTracker.obtain();
                velocity.clear();
                velocity.addMovement(e);
                if (drawerOpen) target = drawer.inIndex(x, y) ? T_SCRUB : T_DRAWER;
                else target = T_HOME;
                if (target == T_HOME && !wakeTouch) {
                    pressed = home.hit(x, y);
                    home.press(pressed, true);
                    invalidate();
                }
                if (target == T_SCRUB) drawer.scrub(y);
                if (target != T_SCRUB && !wakeTouch) main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                return true;
            case MotionEvent.ACTION_MOVE:
                velocity.addMovement(e);
                if (!moved && Math.hypot(x - downX, y - downY) > slop) {
                    moved = true;
                    wakeTouch = false;
                    main.removeCallbacks(longPress);
                    unpress();
                    boolean vertical = Math.abs(y - downY) > Math.abs(x - downX);
                    // An expanded list scrolls; otherwise dragging up brings the drawer.
                    if (target == T_HOME && vertical && home.isExpanded()) homeScroll = true;
                    else if (target == T_HOME && y < downY && vertical) {
                        dragDrawer = true;
                        drawer.open();
                    }
                    if (target == T_DRAWER && drawer.atTop() && y > downY && Math.abs(y - downY) > Math.abs(x - downX))
                        target = T_DRAWER_CLOSE;
                    if (target == T_DRAWER || target == T_DRAWER_CLOSE) hideIme();
                }
                if (longPressed) return true;
                // A finger that has not moved enough, or pulls past the end of a list, changes nothing on screen.
                if (!moved && target != T_SCRUB) {
                    lastY = y;
                    return true;
                }
                float homeWas = home.scroll(), drawerWas = drawer.scroll();
                if (target == T_HOME && homeScroll) home.scrollBy(y - lastY);
                else if (target == T_HOME && dragDrawer) setDrawerY(Math.max(0, getHeight() + (y - downY)));
                else if (target == T_DRAWER_CLOSE) setDrawerY(Math.max(0, y - downY));
                else if (target == T_DRAWER && moved) drawer.scrollBy(lastY - y);
                else if (target == T_SCRUB) drawer.scrub(y);
                lastY = y;
                if (target != T_DRAWER || drawer.scroll() != drawerWas) {
                    if (!homeScroll || home.scroll() != homeWas) invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (wakeTouch) {
                    wakeTouch = false;
                    scheduleAmbient();
                    return true;
                }
                velocity.addMovement(e);
                velocity.computeCurrentVelocity(1000);
                float vy = velocity.getYVelocity();
                main.removeCallbacks(longPress);
                if (!longPressed) onRelease(x, y, vy);
                unpress();
                scheduleAmbient();
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                main.removeCallbacks(longPress);
                unpress();
                if (target == T_HOME && dragDrawer) closeDrawer(true);
                if (target == T_SCRUB) drawer.scrubEnd();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void unpress() {
        if (pressed != HomeLayer.HIT_NONE) home.press(pressed, false);
        pressed = HomeLayer.HIT_NONE;
    }

    private void onRelease(float x, float y, float vy) {
        int h = getHeight();
        switch (target) {
            case T_HOME:
                if (homeScroll) {
                    if (Math.abs(vy) > minFling) {
                        scroller.fling(0, (int) home.scroll(), 0, (int) vy, 0, 0, 0, (int) home.maxScroll());
                        postOnAnimation(homeFling);
                    }
                } else if (dragDrawer) {
                    // Judged where the finger lifts: a busy frame can merge a whole swipe into one early move.
                    if (vy < -minFling * 4 || h + (y - downY) < h * 0.7f) openDrawer();
                    else closeDrawer(true);
                } else if (!moved) {
                    int hit = home.hit(x, y);
                    boolean clockVisible = !home.isExpanded() || getWidth() > getHeight();
                    if (hit == HomeLayer.HIT_MORE) expandHome(true);
                    else if (hit == HomeLayer.HIT_LESS) expandHome(false);
                    else if (hit == HomeLayer.HIT_NONE && clockVisible && clock.timeRect.contains(x, y)) Launch.alarms(getContext());
                    else if (hit == HomeLayer.HIT_NONE && clockVisible && clock.dateRect.contains(x, y)) Launch.calendar(getContext());
                    else if (hit == HomeLayer.HIT_PILL_BUTTON) media.toggle();
                    else if (hit == HomeLayer.HIT_PILL) Launch.pkg(getContext(), playingPkg);
                    else if (hit >= 0) launch(favAt(hit), home.rowRect(hit));
                } else if (y < downY - 80 * density) {
                    openDrawer();
                }
                break;
            case T_DRAWER_CLOSE:
                if (vy > minFling * 4 || y - downY > h * 0.3f) closeDrawer(true);
                else openDrawer();
                break;
            case T_DRAWER:
                if (!moved) {
                    if (drawer.inSearch(x, y)) showIme();
                    else launch(drawer.appAt(x, y), null);
                } else if (Math.abs(vy) > minFling) {
                    scroller.fling(0, (int) drawer.scroll(), 0, (int) -vy, 0, 0, 0, (int) drawer.maxScroll());
                    postOnAnimation(fling);
                }
                break;
            case T_SCRUB:
                drawer.scrubEnd();
                break;
            default:
        }
    }

    private void onLongPress() {
        if (moved) return;
        longPressed = true;
        unpress();
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        if (target == T_HOME) {
            int hit = home.hit(downX, downY);
            if (hit >= 0 && favAt(hit) != null) menus.app(favAt(hit));
            else if (hit == HomeLayer.HIT_NONE) menus.settings();
        } else if (target == T_DRAWER) {
            AppEntry a = drawer.appAt(downX, downY);
            if (a != null) {
                hideIme();
                menus.app(a);
            }
        }
        invalidate();
    }

    private AppEntry favAt(int i) {
        return i >= 0 && i < shownFavs.length ? shownFavs[i] : null;
    }

    private void launch(AppEntry e, RectF from) {
        if (e == null) return;
        Bundle opts = null;
        Rect bounds = null;
        if (from != null) {
            bounds = new Rect();
            from.roundOut(bounds);
            opts = ActivityOptions.makeScaleUpAnimation(this, bounds.left, bounds.top, bounds.width(), bounds.height())
                    .toBundle();
        }
        try {
            launcherApps.startMainActivity(e.component, e.user, bounds, opts);
        } catch (ActivityNotFoundException | SecurityException | IllegalStateException | NullPointerException ex) {
            // Gone or disabled between the listing and the tap.
            Toast.makeText(getContext(), R.string.cannot_open, Toast.LENGTH_SHORT).show();
            syncSoon();
        }
        invalidate();
    }

    // --- Show more ---

    private void expandHome(boolean on) {
        home.setExpanded(on);
        if (on) main.removeCallbacks(enterAmbient);
        else scheduleAmbient();
        // In portrait the clock makes room; in landscape it is beside the list.
        if (getHeight() >= getWidth()) animator.animate(clock.node, Animator.ALPHA, on ? 0f : 1f, 200);
        invalidate();
    }

    // --- Rest mode ---

    private void scheduleAmbient() {
        main.removeCallbacks(enterAmbient);
        int secs = config.ambientSeconds();
        if (started && secs > 0 && !ambient && !drawerOpen && !menus.isOpen() && !home.isExpanded())
            main.postDelayed(enterAmbient, secs * 1000L);
    }

    /** The clock grows to the center and the list fades: one animation and then nothing. */
    private void enterAmbient() {
        if (!started || drawerOpen || menus.isOpen()) return;
        if (home.isExpanded()) expandHome(false);
        ambient = true;
        placeAmbient(400);
        animator.animate(home.node, Animator.ALPHA, 0f, 300);
    }

    private void placeAmbient(int d) {
        float clockMid = (clock.top + clock.bottom) / 2;
        animator.animate(clock.node, Animator.TY, getHeight() / 2f - clockMid, d);
        animator.animate(clock.node, Animator.TX, getWidth() / 2f - clock.centerX, d);
        float grow = getWidth() > getHeight() ? 1.35f : 1.25f;
        animator.animate(clock.node, Animator.SCALE, Math.max(1f, Math.min(grow, getWidth() * 0.88f / clock.width)), d);
    }

    private void exitAmbient(boolean animate) {
        ambient = false;
        int d = animate ? 300 : 0;
        animator.animate(clock.node, Animator.TY, 0f, d);
        animator.animate(clock.node, Animator.TX, 0f, d);
        animator.animate(clock.node, Animator.SCALE, 1f, d);
        animator.animate(home.node, Animator.ALPHA, 1f, d);
    }

    // --- Drawer ---

    private void setDrawerY(float y) {
        uncover(0);
        drawer.node.setTranslationY(y);
        float t = Math.min(1f, y / Math.max(1, getHeight()));
        clock.node.setAlpha(t);
        home.node.setAlpha(t);
    }

    private void drawerSettled() {
        drawer.setBacked(drawerOpen);
    }

    /** The home screen is about to show again behind the drawer. */
    private void uncover(int ms) {
        drawer.setBacked(false);
        sky.setCovered(false, ms);
    }

    private void openDrawer() {
        drawerOpen = true;
        drawer.open();
        // The system wallpaper shows through the drawer: there both stay.
        boolean plain = config.background != Config.BG_WALLPAPER;
        if (plain) sky.setCovered(true, 200);
        animator.animate(drawer.node, Animator.TY, 0f, 280, plain ? this::drawerSettled : null);
        animator.animate(clock.node, Animator.ALPHA, 0f, 200);
        animator.animate(home.node, Animator.ALPHA, 0f, 200);
    }

    private void closeDrawer(boolean animate) {
        drawerOpen = false;
        hideIme();
        setQuery("", "");
        drawer.close();
        int d = animate ? 260 : 0;
        uncover(d);
        animator.animate(drawer.node, Animator.TY, getHeight(), d);
        animator.animate(clock.node, Animator.ALPHA, 1f, d);
        animator.animate(home.node, Animator.ALPHA, 1f, d);
        drawer.setScroll(0);
        scheduleAmbient();
    }

    // --- Keyboard and search ---

    /** Keys typed before the on-screen keyboard connects, or on a physical one, go to the search too. */
    @Override
    public boolean onKeyDown(int code, KeyEvent ev) {
        if (!drawerOpen || menus.isOpen()) return super.onKeyDown(code, ev);
        if (code == KeyEvent.KEYCODE_DEL) {
            typed.setLength(Math.max(0, typed.length() - 1));
            setQuery(typed.toString(), "");
            return true;
        }
        if (code == KeyEvent.KEYCODE_ENTER) {
            launch(drawer.first(), null);
            return true;
        }
        int ch = ev.getUnicodeChar();
        if (ch > 0 && !Character.isISOControl(ch)) {
            typed.appendCodePoint(ch & Integer.MAX_VALUE);
            setQuery(typed.toString(), "");
            return true;
        }
        return super.onKeyDown(code, ev);
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return drawerOpen && !menus.isOpen();
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo out) {
        out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        out.imeOptions = EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN;
        return new BaseInputConnection(this, false) {
            @Override public boolean commitText(CharSequence text, int pos) {
                typed.append(text);
                setQuery(typed.toString(), "");
                return true;
            }

            @Override public boolean setComposingText(CharSequence text, int pos) {
                setQuery(typed.toString(), text.toString());
                return true;
            }

            @Override public boolean finishComposingText() {
                typed.append(composing);
                setQuery(typed.toString(), "");
                return true;
            }

            @Override public boolean deleteSurroundingText(int before, int after) {
                if (!composing.isEmpty()) composing = "";
                else typed.setLength(Math.max(0, typed.length() - before));
                setQuery(typed.toString(), "");
                return true;
            }

            @Override public boolean performEditorAction(int action) {
                launch(drawer.first(), null);
                return true;
            }

            @Override public boolean sendKeyEvent(KeyEvent ev) {
                if (ev.getAction() == KeyEvent.ACTION_DOWN) {
                    if (ev.getKeyCode() == KeyEvent.KEYCODE_DEL) return deleteSurroundingText(1, 0);
                    if (ev.getKeyCode() == KeyEvent.KEYCODE_ENTER) return performEditorAction(0);
                    int ch = ev.getUnicodeChar();
                    if (ch > 0) return commitText(String.valueOf(Character.toChars(ch & Integer.MAX_VALUE)), 1);
                }
                return true;
            }
        };
    }

    private void setQuery(String committed, String comp) {
        if (committed.isEmpty() && comp.isEmpty()) typed.setLength(0);
        composing = comp;
        String q = committed + comp;
        if (!q.equals(drawer.query())) drawer.setQuery(q);
        invalidate();
    }

    private void showIme() {
        requestFocus();
        InputMethodManager imm = getContext().getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.restartInput(this);
            imm.showSoftInput(this, 0);
        }
    }

    private void hideIme() {
        InputMethodManager imm = getContext().getSystemService(InputMethodManager.class);
        if (imm == null) return;
        imm.hideSoftInputFromWindow(getWindowToken(), 0);
        // With a sheet open the view stops being an editor: the keyboard drops the connection and leaves.
        imm.restartInput(this);
    }

    // --- What the menus ask for ---

    boolean light() {
        return theme != null && theme.light;
    }

    /** The phone's theme or the one chosen for the launcher says light. */
    private boolean nightOff() {
        return getResources().getBoolean(ar.fran.bloody.R.bool.light_bars);
    }

    /** The Activity keeps running through a change of theme: repaint if it flipped. */
    private void checkTheme() {
        if (theme != null && theme.light != (nightOff() && config.background != Config.BG_WALLPAPER)) {
            menus.drop();
            restyle();
        }
    }

    void sheetOpening() {
        hideIme();
        main.removeCallbacks(enterAmbient);
    }

    void sheetClosed() {
        scheduleAmbient();
        invalidate();
    }

    String name(AppEntry e) {
        return drawer.name(e);
    }

    AppEntry app(String key) {
        return byKey.get(key);
    }

    boolean listening() {
        return media.granted();
    }

    void shortcuts(AppEntry e, java.util.function.Consumer<List<Apps.Shortcut>> to) {
        repo.shortcuts(e, Math.round(28 * density), densityDpi, found -> {
            if (!destroyed) to.accept(found);
        });
    }

    void startShortcut(Apps.Shortcut s) {
        try {
            launcherApps.startShortcut(s.info, null, null);
        } catch (ActivityNotFoundException | SecurityException | IllegalStateException ex) {
            Toast.makeText(getContext(), R.string.cannot_open, Toast.LENGTH_SHORT).show();
        }
    }

    void appInfo(AppEntry e) {
        try {
            launcherApps.startAppDetailsActivity(e.component, e.user, null, null);
        } catch (ActivityNotFoundException | SecurityException | IllegalStateException ex) {
            Toast.makeText(getContext(), R.string.cannot_open, Toast.LENGTH_SHORT).show();
        }
    }

    void toggleFavorite(AppEntry e) {
        if (!config.favorites.remove(e.key)) config.favorites.add(e.key);
        config.favoritesState = Config.FAV_OWN;
        // The new one takes its place by use now, not at the next query.
        reorder();
        applyHome();
        save();
    }

    /** The next favorite that is on screen in that direction (1 is up), or -1. */
    int neighbour(String key, int step) {
        for (int i = config.favorites.indexOf(key) + step; i >= 0 && i < config.favorites.size(); i += step) {
            if (byKey.containsKey(config.favorites.get(i))) return i;
        }
        return -1;
    }

    void move(AppEntry e, int step) {
        int from = config.favorites.indexOf(e.key), to = neighbour(e.key, step);
        if (from < 0 || to < 0) return;
        Collections.swap(config.favorites, from, to);
        // Moving by hand means the order stops following use.
        config.manualOrder = true;
        config.favoritesState = Config.FAV_OWN;
        applyHome();
        save();
    }

    void toggleHidden(AppEntry e) {
        if (!config.hidden.remove(e.key)) config.hidden.add(e.key);
        pushDrawer();
        save();
    }

    void rename(AppEntry e, String name) {
        // Empty, or the app's own name: back to the original.
        if (name.isEmpty() || name.equals(e.label)) config.renames.remove(e.key);
        else config.renames.put(e.key, name);
        pushDrawer();
        applyHome();
        save();
    }

    void setBackground(int background) {
        config.background = background;
        restyle();
        save();
    }

    void setIcons(boolean on) {
        config.icons = on;
        pushDrawer();
        applyHome();
        save();
    }

    void setFollowPhase(boolean on) {
        config.followPhase = on;
        phase = -1;
        applyPhase(System.currentTimeMillis(), true);
        save();
        invalidate();
    }

    void setNowPlaying(boolean on) {
        config.nowPlaying = on;
        applyPlaying();
        save();
    }

    void setManualOrder(boolean manual) {
        config.manualOrder = manual;
        if (reorder()) applyHome();
        save();
    }

    void setHourFormat(int format) {
        config.hourFormat = format;
        clock.setHourFormat(format);
        save();
        invalidate();
    }

    void setRotation(int rotation) {
        config.rotation = rotation;
        activity.applyRotation(rotation);
        save();
    }

    void setAmbient(int ambient) {
        config.ambient = ambient;
        save();
    }

    private void restyle() {
        sky.setMode(config.background);
        activity.setWallpaperMode(config.background == Config.BG_WALLPAPER);
        phase = -1;
        applyPhase(System.currentTimeMillis(), false);
        invalidate();
    }

    private void applyPlaying() {
        if (config.nowPlaying) media.start();
        else {
            media.stop();
            home.setPill("", "", false, null);
        }
    }

    // --- Export and import ---

    void export() {
        menus.pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "bloody-launcher.settings"), HomeActivity.PICK_EXPORT);
    }

    void pickImport() {
        menus.pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), HomeActivity.PICK_IMPORT);
    }

    void onPicked(int request, Uri uri) {
        Context app = getContext().getApplicationContext();
        if (request == HomeActivity.PICK_EXPORT) {
            byte[] bytes = ConfigCodec.encode(config);
            repo.post(() -> {
                boolean ok;
                try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(bytes);
                    ok = true;
                } catch (IOException | RuntimeException e) {
                    ok = false;
                }
                int message = ok ? R.string.exported : R.string.export_failed;
                main.post(() -> Toast.makeText(app, message, Toast.LENGTH_SHORT).show());
            });
        } else if (request == HomeActivity.PICK_IMPORT) {
            repo.post(() -> {
                Config read;
                try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                    read = ConfigCodec.decode(Files.read(in, ConfigCodec.MAX_BYTES));
                } catch (IOException | RuntimeException e) {
                    read = null;
                }
                Config found = read;
                main.post(() -> confirmImport(found));
            });
        }
    }

    private void confirmImport(Config found) {
        if (destroyed) return;
        if (found == null) {
            Toast.makeText(getContext(), R.string.import_failed, Toast.LENGTH_LONG).show();
            return;
        }
        if (started) menus.confirmImport(found);
    }

    void apply(Config found) {
        config = found;
        config.welcomed = true;
        activity.applyRotation(config.rotation);
        restyle();
        applyPlaying();
        // Favorites of apps that this phone does not have stay until the next listing finds them gone.
        pushDrawer();
        reorder();
        applyHome();
        save();
        sync(true);
    }
}
