package ar.fran.bloody.launcher;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlertDialog;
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
import android.provider.Settings;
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
import android.widget.EditText;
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

import ar.fran.bloody.Ui;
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
import ar.fran.bloody.launcher.scene.SheetLayer;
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
    private static final int T_HOME = 0, T_DRAWER = 1, T_SCRUB = 2, T_SHEET = 3, T_DRAWER_CLOSE = 4;
    /** Today's screen time is asked again on return to the home screen, at most once a minute. */
    private static final long USAGE_EVERY_MS = 60_000;
    private static final int SHEET_APP = 0, SHEET_SETTINGS = 1, SHEET_HIDDEN = 2, SHEET_WELCOME = 3;
    private static final int HIDDEN_BASE = 1000, SHORTCUT_BASE = 2000;
    private static final int R_FAV = 1, R_HIDE = 2, R_INFO = 3, R_UNINSTALL = 4, R_RENAME = 5, R_UP = 6, R_DOWN = 7,
            S_BG = 10, S_WALL_PICK = 11, S_ICONS = 12, S_PHASE = 13, S_PLAYING = 14, S_ORDER = 15, S_HOUR = 16,
            S_HOME = 17, S_SYSTEM = 18, S_HIDDEN = 19, S_AMBIENT = 20, S_ROTATION = 21, S_EXPORT = 22,
            S_IMPORT = 23, S_ABOUT = 24, W_USAGE = 30, W_PLAYING = 31, W_DONE = 32;

    private final HomeActivity activity;
    private final long t0;
    Config config;
    private final Animator animator = new Animator(this);
    private final SkyLayer sky = new SkyLayer(animator);
    private final ClockLayer clock;
    private final HomeLayer home;
    private final DrawerLayer drawer;
    private final SheetLayer sheet;
    private final Apps repo;
    private final MediaWatcher media;
    private final ClockTicker minutes = new ClockTicker(this);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OverScroller scroller;
    private final int slop, minFling;
    private float density;
    private int densityDpi;
    private String locale;
    private float insetTop, insetBottom, imeBottom;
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

    // Sheets.
    private AppEntry sheetApp;
    private int sheetKind;
    private List<Apps.Shortcut> shortcuts = Collections.emptyList();
    private final List<String> hiddenList = new ArrayList<>();
    private AlertDialog dialog;

    private final Runnable homeFling = new Runnable() {
        @Override public void run() {
            if (!scroller.computeScrollOffset()) return;
            home.setScroll(scroller.getCurrY());
            invalidate();
            postOnAnimation(this);
        }
    };
    private final Runnable fling = new Runnable() {
        @Override public void run() {
            if (!scroller.computeScrollOffset()) return;
            drawer.setScroll(scroller.getCurrY());
            invalidate();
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
        sheet = new SheetLayer(activity, animator);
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
        sheet.restore();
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
        if (!config.welcomed) showWelcome();
        else if (sheet.isOpen() && sheetKind == SHEET_SETTINGS) sheet.replace(settingsRows());
        invalidate();
        scheduleAmbient();
    }

    void onStop() {
        started = false;
        main.removeCallbacks(enterAmbient);
        if (ambient) exitAmbient(false);
        minutes.stop();
        media.stop();
        MediaAccessService.listen(null);
        dismissDialog();
        // The welcome stays: the grants it offers leave the screen.
        if (sheetKind != SHEET_WELCOME) closeSheet();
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
        ActivityManager am = getContext().getSystemService(ActivityManager.class);
        boolean small = am != null && am.isLowRamDevice();
        // Leaving for another app happens all the time: only small phones rebuild the drawer every time for it.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                && (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || small)) drawer.release();
    }

    void onHome() {
        if (ambient) exitAmbient(true);
        else if (sheet.isOpen()) {
            if (sheetKind != SHEET_WELCOME) closeSheet();
        } else if (home.isExpanded()) expandHome(false);
        else if (drawerOpen) closeDrawer(true);
        scheduleAmbient();
    }

    void onBack() {
        if (sheet.isOpen()) closeSheet();
        else if (home.isExpanded()) expandHome(false);
        else if (drawerOpen) closeDrawer(true);
    }

    void onConfigChanged() {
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
            if (sheet.isOpen()) {
                closeSheet();
                if (!config.welcomed) showWelcome();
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
        homeIcons.keySet().retainAll(wanted);
        askedIcons.retainAll(wanted);
        if (missing.isEmpty()) return;
        repo.icons(missing, got -> {
            if (destroyed || got.isEmpty()) return;
            homeIcons.putAll(got);
            applyHome();
        });
    }

    @Override
    public void atlas(List<String> keys, int cell, int cols) {
        repo.atlas(keys, cell, cols, b -> {
            if (destroyed) return;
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

    private void save() {
        repo.saveConfig(config.copy());
    }

    // --- Measures and insets ---

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        sky.setSize(w, h, density);
        clock.setSize(w, h, density);
        home.setSize(w, h, density);
        drawer.setSize(w, h, density);
        sheet.setSize(w, h, density);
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
            insetBottom = in.getStableInsetBottom();
            imeBottom = in.getSystemWindowInsetBottom();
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
        // The sheet stays above the keyboard: some keyboards do not close when asked.
        sheet.setInsetTop(insetTop);
        sheet.setInsetBottom(Math.max(insetBottom, imeBottom));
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
            sheet.restore();
        }
        // Every layer is always drawn: a node that leaves the tree loses its resources in HWUI. Transparent or off
        // screen ones cost nothing.
        sky.draw(canvas);
        clock.draw(canvas);
        home.draw(canvas);
        drawer.draw(canvas);
        sheet.draw(canvas);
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
        theme = Theme.of(p, config.background == Config.BG_WHITE, config.background == Config.BG_BLOODY);
        activity.setLightBars(theme.light);
        sky.setTheme(theme, animate);
        clock.setTheme(theme);
        home.setTheme(theme);
        drawer.setTheme(theme);
        sheet.setTheme(theme);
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
                // While resting, the first touch only wakes.
                wakeTouch = ambient;
                if (ambient) {
                    exitAmbient(true);
                    return true;
                }
                downX = x; downY = y; lastY = y;
                moved = false; longPressed = false; dragDrawer = false; homeScroll = false;
                scroller.forceFinished(true);
                if (velocity == null) velocity = VelocityTracker.obtain();
                velocity.clear();
                velocity.addMovement(e);
                if (sheet.isOpen()) target = T_SHEET;
                else if (drawerOpen) target = drawer.inIndex(x, y) ? T_SCRUB : T_DRAWER;
                else target = T_HOME;
                if (target == T_HOME) {
                    pressed = home.hit(x, y);
                    home.press(pressed, true);
                    invalidate();
                }
                if (target == T_SCRUB) drawer.scrub(y);
                if (target == T_SHEET) sheet.dragStart();
                if (target != T_SHEET && target != T_SCRUB) main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (wakeTouch) return true;
                velocity.addMovement(e);
                if (!moved && Math.hypot(x - downX, y - downY) > slop) {
                    moved = true;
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
                if (target == T_HOME && homeScroll) home.scrollBy(y - lastY);
                else if (target == T_HOME && dragDrawer) setDrawerY(Math.max(0, getHeight() + (y - downY)));
                else if (target == T_DRAWER_CLOSE) setDrawerY(Math.max(0, y - downY));
                else if (target == T_DRAWER && moved) drawer.scrollBy(lastY - y);
                else if (target == T_SCRUB) drawer.scrub(y);
                else if (target == T_SHEET && moved) sheet.drag(y - downY);
                lastY = y;
                invalidate();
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
            case T_SHEET: {
                // A drag is never a tap: lowering the sheet must not press the row under the finger.
                if (moved) {
                    sheet.release(y - downY, vy, minFling * 4);
                    if (!sheet.isOpen()) sheetClosed();
                    break;
                }
                int id = sheet.hit(x, y);
                if (id == -1) closeSheet();
                else if (id >= 0) onSheetRow(id);
                break;
            }
            case T_HOME:
                if (homeScroll) {
                    if (Math.abs(vy) > minFling) {
                        scroller.fling(0, (int) home.scroll(), 0, (int) vy, 0, 0, 0, (int) home.maxScroll());
                        postOnAnimation(homeFling);
                    }
                } else if (dragDrawer) {
                    if (vy < -minFling * 4 || drawer.node.getTranslationY() < h * 0.7f) openDrawer();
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
                if (vy > minFling * 4 || drawer.node.getTranslationY() > h * 0.3f) closeDrawer(true);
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
            if (hit >= 0) showAppSheet(favAt(hit));
            else if (hit == HomeLayer.HIT_NONE) showSettings();
        } else if (target == T_DRAWER) {
            AppEntry a = drawer.appAt(downX, downY);
            if (a != null) {
                hideIme();
                showAppSheet(a);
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
        if (started && secs > 0 && !ambient && !drawerOpen && !sheet.isOpen() && !home.isExpanded())
            main.postDelayed(enterAmbient, secs * 1000L);
    }

    /** The clock grows to the center and the list fades: one animation and then nothing. */
    private void enterAmbient() {
        if (!started || drawerOpen || sheet.isOpen()) return;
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
        drawer.node.setTranslationY(y);
        float t = Math.min(1f, y / Math.max(1, getHeight()));
        clock.node.setAlpha(t);
        home.node.setAlpha(t);
    }

    private void openDrawer() {
        drawerOpen = true;
        drawer.open();
        animator.animate(drawer.node, Animator.TY, 0f, 280);
        animator.animate(clock.node, Animator.ALPHA, 0f, 200);
        animator.animate(home.node, Animator.ALPHA, 0f, 200);
    }

    private void closeDrawer(boolean animate) {
        drawerOpen = false;
        hideIme();
        setQuery("", "");
        drawer.close();
        int d = animate ? 260 : 0;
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
        if (!drawerOpen || sheet.isOpen()) return super.onKeyDown(code, ev);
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
        return drawerOpen && !sheet.isOpen();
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

    // --- Sheets ---

    private void closeSheet() {
        if (!sheet.isOpen()) return;
        sheet.hide();
        sheetClosed();
    }

    private void sheetClosed() {
        if (sheetKind == SHEET_WELCOME && !config.welcomed) {
            config.welcomed = true;
            save();
        }
        shortcuts = Collections.emptyList();
        sheetApp = null;
        scheduleAmbient();
        invalidate();
    }

    private SheetLayer.Row row(int id, int label, String value) {
        return new SheetLayer.Row(id, getContext().getString(label), value, false);
    }

    private void showAppSheet(AppEntry e) {
        if (e == null) return;
        sheetApp = e;
        sheetKind = SHEET_APP;
        shortcuts = Collections.emptyList();
        sheet.show(drawer.name(e), e.packageName(), appRows(e));
        hideIme();
        invalidate();
        repo.shortcuts(e, Math.round(28 * density), densityDpi, found -> {
            // Only if the same sheet is still open.
            if (destroyed || !sheet.isOpen() || sheetKind != SHEET_APP || sheetApp != e) return;
            shortcuts = found;
            sheet.show(drawer.name(e), e.packageName(), appRows(e));
            invalidate();
        });
    }

    private List<SheetLayer.Row> appRows(AppEntry e) {
        List<SheetLayer.Row> rows = new ArrayList<>();
        for (int i = 0; i < shortcuts.size(); i++) {
            SheetLayer.Row r = new SheetLayer.Row(SHORTCUT_BASE + i, shortcuts.get(i).label, null, false);
            r.icon = shortcuts.get(i).icon;
            rows.add(r);
        }
        boolean fav = config.favorites.contains(e.key);
        rows.add(row(R_FAV, fav ? R.string.remove_home : R.string.add_home, null));
        if (fav && neighbour(e.key, 1) >= 0) rows.add(row(R_UP, R.string.move_up, null));
        if (fav && neighbour(e.key, -1) >= 0) rows.add(row(R_DOWN, R.string.move_down, null));
        rows.add(row(R_RENAME, R.string.rename, null));
        rows.add(row(R_HIDE, config.hidden.contains(e.key) ? R.string.unhide : R.string.hide, null));
        rows.add(row(R_INFO, R.string.app_info, null));
        if (!e.system) rows.add(new SheetLayer.Row(R_UNINSTALL, getContext().getString(R.string.uninstall), null, true));
        return rows;
    }

    /** The next favorite that is on screen in that direction (1 is up), or -1. */
    private int neighbour(String key, int step) {
        for (int i = config.favorites.indexOf(key) + step; i >= 0 && i < config.favorites.size(); i += step) {
            if (byKey.containsKey(config.favorites.get(i))) return i;
        }
        return -1;
    }

    private void showSettings() {
        sheetKind = SHEET_SETTINGS;
        sheet.show(getContext().getString(ar.fran.bloody.R.string.settings), "", settingsRows());
        invalidate();
    }

    private void showWelcome() {
        sheetKind = SHEET_WELCOME;
        if (sheet.isOpen()) sheet.replace(welcomeRows());
        else sheet.show(getContext().getString(R.string.welcome), getContext().getString(R.string.welcome_sub), welcomeRows());
        invalidate();
    }

    private String granted(boolean yes) {
        return getContext().getString(yes ? R.string.yes : R.string.grant);
    }

    private List<SheetLayer.Row> welcomeRows() {
        List<SheetLayer.Row> r = new ArrayList<>();
        r.add(row(S_HOME, R.string.set_home, activity.isDefaultHome() ? getContext().getString(R.string.yes) : null));
        r.add(row(W_USAGE, R.string.welcome_usage, granted(Usage.granted(getContext()))));
        r.add(row(W_PLAYING, R.string.set_playing, granted(media.granted())));
        r.add(row(W_DONE, R.string.welcome_done, null));
        return r;
    }

    private List<SheetLayer.Row> settingsRows() {
        Context c = getContext();
        String yes = c.getString(R.string.yes), no = c.getString(R.string.no);
        int[] bg = {R.string.bg_orbs, R.string.bg_wall, R.string.bg_white, R.string.bg_black, R.string.bg_bloody};
        int[] hour = {R.string.hour_system, R.string.hour_24, R.string.hour_12};
        List<SheetLayer.Row> r = new ArrayList<>();
        r.add(row(S_BG, R.string.set_bg, c.getString(bg[config.background])));
        if (config.background == Config.BG_WALLPAPER) r.add(row(S_WALL_PICK, R.string.wallpaper_pick, null));
        r.add(row(S_ICONS, R.string.set_icons, config.icons ? yes : no));
        r.add(row(S_PHASE, R.string.set_phase, config.followPhase ? yes : no));
        r.add(row(S_PLAYING, R.string.set_playing, config.nowPlaying ? granted(media.granted()) : no));
        r.add(row(S_ORDER, R.string.set_order, c.getString(config.manualOrder ? R.string.order_manual
                : Usage.granted(c) ? R.string.order_usage : R.string.grant)));
        r.add(row(S_HOUR, R.string.set_hour, c.getString(hour[config.hourFormat])));
        if (!activity.isPhone()) {
            int[] rot = {R.string.rot_auto, R.string.rot_portrait, R.string.rot_landscape};
            r.add(row(S_ROTATION, R.string.set_rotation, c.getString(rot[config.rotation])));
        }
        int secs = config.ambientSeconds();
        r.add(row(S_AMBIENT, R.string.set_ambient,
                secs == 0 ? c.getString(R.string.off) : c.getString(R.string.ambient_after, secs)));
        if (!config.hidden.isEmpty()) r.add(row(S_HIDDEN, R.string.set_hidden, String.valueOf(config.hidden.size())));
        r.add(row(S_HOME, R.string.set_home, activity.isDefaultHome() ? yes : null));
        r.add(row(S_EXPORT, R.string.set_export, null));
        r.add(row(S_IMPORT, R.string.set_import, null));
        r.add(row(S_SYSTEM, R.string.set_system, null));
        r.add(row(S_ABOUT, ar.fran.bloody.R.string.about, null));
        return r;
    }

    private void showHidden() {
        sheetKind = SHEET_HIDDEN;
        hiddenList.clear();
        List<SheetLayer.Row> rows = new ArrayList<>();
        for (String key : config.hidden) {
            AppEntry e = byKey.get(key);
            if (e == null) continue;
            hiddenList.add(key);
            rows.add(new SheetLayer.Row(HIDDEN_BASE + hiddenList.size() - 1, drawer.name(e),
                    getContext().getString(R.string.unhide), false));
        }
        sheet.show(getContext().getString(R.string.set_hidden), "", rows);
        invalidate();
    }

    private void onSheetRow(int id) {
        if (sheetKind == SHEET_HIDDEN) {
            int i = id - HIDDEN_BASE;
            if (i >= 0 && i < hiddenList.size()) {
                config.hidden.remove(hiddenList.get(i));
                pushDrawer();
                save();
            }
            if (config.hidden.isEmpty()) closeSheet();
            else showHidden();
        } else if (sheetKind == SHEET_APP) {
            if (sheetApp != null) onAppRow(id, sheetApp);
        } else {
            onSettingsRow(id);
        }
    }

    private void onAppRow(int id, AppEntry e) {
        if (id >= SHORTCUT_BASE) {
            int i = id - SHORTCUT_BASE;
            if (i < shortcuts.size()) {
                try {
                    launcherApps.startShortcut(shortcuts.get(i).info, null, null);
                } catch (ActivityNotFoundException | SecurityException | IllegalStateException ex) {
                    Toast.makeText(getContext(), R.string.cannot_open, Toast.LENGTH_SHORT).show();
                }
            }
            closeSheet();
            return;
        }
        switch (id) {
            case R_FAV:
                if (!config.favorites.remove(e.key)) config.favorites.add(e.key);
                config.favoritesState = Config.FAV_OWN;
                // The new one takes its place by use now, not at the next query.
                reorder();
                applyHome();
                break;
            case R_UP:
            case R_DOWN: {
                int from = config.favorites.indexOf(e.key), to = neighbour(e.key, id == R_UP ? 1 : -1);
                if (from >= 0 && to >= 0) {
                    Collections.swap(config.favorites, from, to);
                    // Moving by hand means the order stops following use.
                    config.manualOrder = true;
                    config.favoritesState = Config.FAV_OWN;
                    applyHome();
                    save();
                }
                // The sheet stays, to keep moving.
                sheet.replace(appRows(e));
                invalidate();
                return;
            }
            case R_RENAME:
                closeSheet();
                rename(e);
                return;
            case R_HIDE:
                if (!config.hidden.remove(e.key)) config.hidden.add(e.key);
                pushDrawer();
                break;
            case R_INFO:
                try {
                    launcherApps.startAppDetailsActivity(e.component, e.user, null, null);
                } catch (ActivityNotFoundException | SecurityException | IllegalStateException ex) {
                    Toast.makeText(getContext(), R.string.cannot_open, Toast.LENGTH_SHORT).show();
                }
                break;
            case R_UNINSTALL:
                Launch.start(getContext(), new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.packageName()))
                        .putExtra(Intent.EXTRA_USER, e.user).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            default:
        }
        save();
        closeSheet();
    }

    private void onSettingsRow(int id) {
        Context c = getContext();
        switch (id) {
            case S_BG:
                config.background = (config.background + 1) % Config.BACKGROUNDS;
                restyle();
                break;
            case S_WALL_PICK:
                Launch.start(c, Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), null)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            case S_ICONS:
                config.icons = !config.icons;
                pushDrawer();
                applyHome();
                break;
            case S_PHASE:
                config.followPhase = !config.followPhase;
                phase = -1;
                applyPhase(System.currentTimeMillis(), true);
                break;
            case S_PLAYING:
                if (config.nowPlaying && !media.granted()) {
                    Launch.settings(c, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                } else {
                    config.nowPlaying = !config.nowPlaying;
                    applyPlaying();
                }
                break;
            case W_PLAYING:
                config.nowPlaying = true;
                if (!media.granted()) Launch.settings(c, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                break;
            case S_ORDER:
                if (!config.manualOrder && !Usage.granted(c)) {
                    Launch.settings(c, Settings.ACTION_USAGE_ACCESS_SETTINGS);
                } else {
                    config.manualOrder = !config.manualOrder;
                    if (reorder()) applyHome();
                }
                break;
            case W_USAGE:
                if (!Usage.granted(c)) Launch.settings(c, Settings.ACTION_USAGE_ACCESS_SETTINGS);
                break;
            case W_DONE:
                closeSheet();
                return;
            case S_ROTATION:
                config.rotation = (config.rotation + 1) % 3;
                activity.applyRotation(config.rotation);
                break;
            case S_AMBIENT:
                config.ambient = (config.ambient + 1) % Config.AMBIENT_SECONDS.length;
                break;
            case S_HOUR:
                config.hourFormat = (config.hourFormat + 1) % 3;
                clock.setHourFormat(config.hourFormat);
                break;
            case S_HOME:
                activity.requestHome();
                break;
            case S_HIDDEN:
                showHidden();
                return;
            case S_EXPORT:
                pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_TITLE, "bloody-launcher.settings"), HomeActivity.PICK_EXPORT);
                return;
            case S_IMPORT:
                pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), HomeActivity.PICK_IMPORT);
                return;
            case S_SYSTEM:
                Launch.systemSettings(c);
                break;
            case S_ABOUT:
                Ui.about(activity);
                return;
            default:
        }
        save();
        sheet.replace(sheetKind == SHEET_WELCOME ? welcomeRows() : settingsRows());
        invalidate();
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

    // --- Rename ---

    private void rename(AppEntry e) {
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(60)});
        name.setText(drawer.name(e));
        name.setHint(e.label);
        name.selectAll();
        show(new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.rename)
                .setView(name)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String s = name.getText().toString().trim();
                    // Empty, or the app's own name: back to the original.
                    if (s.isEmpty() || s.equals(e.label)) config.renames.remove(e.key);
                    else config.renames.put(e.key, s);
                    pushDrawer();
                    applyHome();
                    save();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create());
        name.requestFocus();
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    private void show(AlertDialog d) {
        dismissDialog();
        dialog = d;
        main.removeCallbacks(enterAmbient);
        d.setOnDismissListener(x -> scheduleAmbient());
        d.show();
    }

    private void dismissDialog() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        dialog = null;
    }

    // --- Export and import ---

    private void pick(Intent i, int request) {
        try {
            activity.startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(getContext(), R.string.no_files_app, Toast.LENGTH_LONG).show();
        }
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
        closeSheet();
        if (!started) return;
        show(new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(R.string.import_confirm)
                .setPositiveButton(android.R.string.ok, (d, w) -> apply(found))
                .setNegativeButton(android.R.string.cancel, null)
                .create());
    }

    private void apply(Config found) {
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
