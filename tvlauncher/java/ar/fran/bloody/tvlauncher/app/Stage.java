package ar.fran.bloody.tvlauncher.app;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

import ar.fran.bloody.tvlauncher.R;
import ar.fran.bloody.tvlauncher.anim.Animator;
import ar.fran.bloody.tvlauncher.anim.ClockTicker;
import ar.fran.bloody.tvlauncher.anim.SlowTicker;
import ar.fran.bloody.tvlauncher.data.AppEntry;
import ar.fran.bloody.tvlauncher.data.AppRepository;
import ar.fran.bloody.tvlauncher.data.Cache;
import ar.fran.bloody.tvlauncher.data.Config;
import ar.fran.bloody.tvlauncher.data.ConfigFile;
import ar.fran.bloody.tvlauncher.data.Pictures;
import ar.fran.bloody.tvlauncher.scene.AppListPanel;
import ar.fran.bloody.tvlauncher.scene.ClockLayer;
import ar.fran.bloody.tvlauncher.scene.DimLayer;
import ar.fran.bloody.tvlauncher.scene.PanelLayer;
import ar.fran.bloody.tvlauncher.scene.InputsPanel;
import ar.fran.bloody.tvlauncher.media.MediaWatcher;
import ar.fran.bloody.tvlauncher.scene.Layer;
import ar.fran.bloody.tvlauncher.scene.NowPlayingPill;
import ar.fran.bloody.tvlauncher.scene.Panel;
import ar.fran.bloody.tvlauncher.scene.RowsPanel;
import ar.fran.bloody.tvlauncher.scene.SettingsPanel;
import ar.fran.bloody.tvlauncher.scene.TextPanel;
import ar.fran.bloody.tvlauncher.tv.InputsRepository;
import ar.fran.bloody.tvlauncher.scene.MenuLayer;
import ar.fran.bloody.tvlauncher.scene.ShelfLayer;
import ar.fran.bloody.tvlauncher.scene.SkyLayer;
import ar.fran.bloody.tvlauncher.theme.OledShift;
import ar.fran.bloody.tvlauncher.theme.PhaseResolver;
import ar.fran.bloody.tvlauncher.theme.Theme;
import ar.fran.bloody.tvlauncher.util.Launch;
import ar.fran.bloody.tvlauncher.util.Trace;

/** The only View. Owns the node tree: onDraw just calls drawRenderNode for each layer. */
public final class Stage extends View implements SlowTicker.Listener, ClockTicker.Listener, AppRepository.Listener,
    MediaWatcher.Listener {
    private final long createdAt;
    private boolean firstFrameLogged;
    final Animator animator = new Animator(this);
    private final SlowTicker slow = new SlowTicker(this);
    private final ClockTicker clockTicker = new ClockTicker(this);
    final SkyLayer sky = new SkyLayer(animator);
    final ClockLayer clock;
    final ShelfLayer shelf;
    final PanelLayer panel;
    final AppListPanel allApps;
    final MenuLayer menu;
    final DimLayer dim = new DimLayer();
    final NowPlayingPill pill;
    /** App installs, removals and updates: resync (the diff regenerates only what changed). */
    private final android.content.pm.LauncherApps.Callback appsCallback = new android.content.pm.LauncherApps.Callback() {
        @Override
        public void onPackageRemoved(String p, android.os.UserHandle u) {
            syncApps();
        }

        @Override
        public void onPackageAdded(String p, android.os.UserHandle u) {
            syncApps();
        }

        @Override
        public void onPackageChanged(String p, android.os.UserHandle u) {
            syncApps();
        }

        @Override
        public void onPackagesAvailable(String[] p, android.os.UserHandle u, boolean r) {
            syncApps();
        }

        @Override
        public void onPackagesUnavailable(String[] p, android.os.UserHandle u, boolean r) {
            syncApps();
        }
    };
    /** Time, time zone, date and locale. Registered in onStart and released in onStop. */
    private final android.content.BroadcastReceiver timeReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context c, android.content.Intent i) {
            if (android.content.Intent.ACTION_LOCALE_CHANGED.equals(i.getAction())) syncApps();
            onTimeChanged();
            refreshTheme(true);
        }
    };
    private boolean receiverOn;
    private final A11y a11y = new A11y(this, this::collectA11y);

    @Override
    public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return a11y;
    }

    private int collectA11y(List<String> labels, List<android.graphics.Rect> rects) {
        int st = focus.state();
        if (st == FocusModel.MENU) {
            for (int i = 0; i < menu.optionCount(); i++) {
                labels.add(menu.option(i));
                android.graphics.Rect r = new android.graphics.Rect();
                menu.bounds(i, r);
                rects.add(r);
            }
            return focus.menuIndex();
        }
        int px = Math.round(panel.left()), py = Math.round(48 * getHeight() / 1080f);
        if (st == FocusModel.PANEL_LIST || st == FocusModel.PANEL_INDEX) {
            int f = focus.listIndex(), from = Math.max(0, f - 5), to = Math.min(allApps.size() - 1, f + 5);
            for (int i = from; i <= to; i++) {
                labels.add(allApps.get(i).label);
                android.graphics.Rect r = new android.graphics.Rect();
                allApps.bounds(i, r);
                r.offset(px, py);
                rects.add(r);
            }
            return f - from;
        }
        if (st == FocusModel.PANEL_ROWS && panel.current() instanceof RowsPanel) {
            RowsPanel rp = (RowsPanel) panel.current();
            for (int i = 0; i < rp.size(); i++) {
                labels.add(rp.label(i));
                android.graphics.Rect r = new android.graphics.Rect();
                rp.bounds(i, r);
                r.offset(px, py);
                rects.add(r);
            }
            return focus.rowIndex();
        }
        if (pill.visible()) {
            labels.add(getContext().getString(R.string.a11y_now_playing, pill.title()));
            // The clock face draws the pill in screen coordinates.
            rects.add(new android.graphics.Rect(pill.node.getLeft(), pill.node.getTop(), pill.node.getRight(), pill.node.getBottom()));
        }
        int base = labels.size();
        for (int i = 0; i < shelf.size(); i++) {
            labels.add(shelf.label(i));
            android.graphics.Rect r = new android.graphics.Rect();
            shelf.bounds(i, r);
            rects.add(r);
        }
        if (st == FocusModel.NOW_PLAYING) return 0;
        return st == FocusModel.SHELF ? base + focus.index() : -1;
    }
    final MediaWatcher media;
    private final Runnable ambientTimer = this::enterAmbient;
    final InputsRepository inputsRepo;
    final InputsPanel inputs;
    /** Created on first open: they are not on the critical path. */
    private SettingsPanel settings;
    private TextPanel text;
    private int settingsRow;
    private static final int ACT_MOVE = 0, ACT_REMOVE = 1, ACT_ADD = 2, ACT_INFO = 3, ACT_UNINSTALL = 4;
    private final int[] menuActions = new int[4];
    private AppEntry menuTarget;
    private int movingIndex = -1;
    /** Apps for the All panel, in the A-Z order of the cache. */
    private final List<AppEntry> sorted = new ArrayList<>();
    final FocusModel focus = new FocusModel();
    /** Favorites resolved against the cache, in order. */
    final List<AppEntry> favorites = new ArrayList<>();
    boolean hasInputs;
    private final Layer[] layers;
    private int lastMinute = -1;
    /** With the orbs running, the new second rides the next orb frame (≤ 200 ms) instead of requesting its own. */
    private long clockPendingSince = -1;
    private final int screenW, screenH, density;
    final Config config;
    Cache cache;
    final Pictures pictures;
    final AppRepository repo;
    private boolean synced;
    private final Runnable firstSync = this::afterFirstFrame;
    private boolean prewarmed;
    private final Runnable prewarm = this::prewarmPanels;
    private final Calendar calendar = Calendar.getInstance();
    private Theme theme;
    private int themeMode = Theme.MODE_AUTO;
    private boolean started;

    public Stage(Context context, long createdAt, int w, int h, int density) {
        super(context);
        this.createdAt = createdAt;
        screenW = w;
        screenH = h;
        this.density = density;
        config = ConfigFile.read(AppRepository.configFile(context));
        applyLanguage(context, config.language);
        cache = Cache.read(AppRepository.cacheFile(context), density, w, h, localeTag());
        pictures = new Pictures(h);
        pictures.set(cache);
        repo = new AppRepository(context, this);
        themeMode = config.theme;
        clock = new ClockLayer(context);
        pill = new NowPlayingPill(context, animator);
        pill.setScale(h / 1080f);
        clock.setPill(pill);
        media = new MediaWatcher(context, this);
        ar.fran.bloody.tvlauncher.media.MediaAccessService.onConnected = () -> post(() -> {
            if (started && config.showNowPlaying) media.start();
        });
        clock.setSecondsMode(config.seconds);
        clock.setHourFormat(config.hourFormat);
        if (cache != null) clock.seedDate(cache.dateDay, cache.dateText);
        shelf = new ShelfLayer(context, animator);
        shelf.setInvalidator(this::invalidate);
        panel = new PanelLayer(animator);
        allApps = new AppListPanel(context, animator);
        menu = new MenuLayer(context, animator);
        inputsRepo = new InputsRepository(context);
        inputs = new InputsPanel(context, animator, inputsRepo);
        layers = new Layer[] {sky, clock, shelf, panel, menu, dim};
        theme = Theme.of(themeMode, currentPhase(), bloody());
        sky.setTheme(theme, false);
        clock.setTheme(theme);
        pill.setTheme(theme);
        shelf.setTheme(theme);
        panel.setTheme(theme);
        allApps.setTheme(theme);
        inputs.setTheme(theme);
        menu.setTheme(theme);
        resolveFavorites();
        focusLastApp(false);
        clock.tick(System.currentTimeMillis());
    }

    void onStart() {
        started = true;
        // Theme, time and orbs before the first frame: the old time must not show on return.
        refreshTheme(false);
        clockTicker.start();
        updateSlowTicker();
        // Back from another app (or from uninstalling): resync. At startup the first frame does it.
        if (firstFrameLogged) syncApps();
        armAmbient();
        // Back to Home: whatever talks to the system (binder) waits until the home screen is drawn.
        removeCallbacks(deferredStart);
        postDelayed(deferredStart, 100);
    }

    private final Runnable deferredStart = this::startDeferred;

    private void startDeferred() {
        if (!started) return;
        if (firstFrameLogged && config.showNowPlaying) media.start();
        if (!receiverOn) {
            android.content.IntentFilter f = new android.content.IntentFilter();
            f.addAction(android.content.Intent.ACTION_TIME_CHANGED);
            f.addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(android.content.Intent.ACTION_DATE_CHANGED);
            f.addAction(android.content.Intent.ACTION_LOCALE_CHANGED);
            getContext().registerReceiver(timeReceiver, f);
            receiverOn = true;
        }
    }

    void onDestroy() {
        removeCallbacks(prewarm);
        android.content.pm.LauncherApps la = getContext().getSystemService(android.content.pm.LauncherApps.class);
        if (la != null) la.unregisterCallback(appsCallback);
        ar.fran.bloody.tvlauncher.media.MediaAccessService.onConnected = null;
        removeCallbacks(firstSync);
        repo.quit();
    }

    /**
     * The app's own language (or the system's). Applied on the Activity's Resources without recreating it;
     * Locale.setDefault covers the date and the sort order.
     */
    @SuppressWarnings("deprecation")
    static void applyLanguage(Context c, int lang) {
        String tag = Config.LANG_TAGS[Math.max(0, Math.min(lang, Config.LANG_TAGS.length - 1))];
        java.util.Locale l = tag.isEmpty() ? android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0)
            : java.util.Locale.forLanguageTag(tag);
        java.util.Locale.setDefault(l);
        for (android.content.res.Resources r : new android.content.res.Resources[] {c.getResources(),
            c.getApplicationContext().getResources()}) {
            android.content.res.Configuration conf = new android.content.res.Configuration(r.getConfiguration());
            conf.setLocale(l);
            r.updateConfiguration(conf, r.getDisplayMetrics());
        }
    }

    /** Language changed: reload the texts each piece stored when it was created. */
    private void reloadStrings() {
        Context c = getContext();
        shelf.reloadNames(c);
        allApps.setTitle(c.getString(R.string.all_apps));
        inputs.setTitle(c.getString(R.string.inputs));
        text = null;
        settings = null;
        clock.resetDate();
        clock.tick(System.currentTimeMillis());
        syncApps();
        invalidate();
    }

    /** Any configuration change brings back the system locale: re-apply the chosen one. */
    void onSystemLocaleChanged() {
        String before = localeTag();
        applyLanguage(getContext(), config.language);
        if (!before.equals(localeTag())) reloadStrings();
    }

    private static String localeTag() {
        return Locale.getDefault().toLanguageTag();
    }

    /** Whatever talks to the system (binder) goes after the first frame: measured, it added ~60 ms to startup. */
    private void afterFirstFrame() {
        placePanels();
        repo.warmCore();
        android.content.pm.LauncherApps la = getContext().getSystemService(android.content.pm.LauncherApps.class);
        if (la != null) la.registerCallback(appsCallback, new android.os.Handler(android.os.Looper.getMainLooper()));
        if (started && config.showNowPlaying) media.start();
        syncApps();
    }

    /** Off the critical path: called after the first frame and on return from another app. */
    void syncApps() {
        Cache next = new Cache();
        next.density = density;
        next.width = screenW;
        next.height = screenH;
        next.locale = localeTag();
        next.dateDay = clock.dateDay();
        next.dateText = clock.dateText();
        repo.sync(cache, pictures, next);
    }

    /** While idle, once per process: gets the first opening of All ready. */
    private void prewarmPanels() {
        if (prewarmed || !started || cache == null || focus.state() != FocusModel.SHELF || animator.isRunning()) return;
        prewarmed = true;
        refreshAllApps();
        allApps.setIndex(-1, false);
        allApps.setFocus(0, false);
        panel.prewarm(allApps, null);
        pictures.rest();
    }

    @Override
    public void onApps(Cache c) {
        cache = c;
        pictures.set(c);
        String focused = focusedComponent();
        resolveFavorites();
        int idx = indexOfFavorite(focused);
        focus.focusShelf(idx >= 0 ? idx : focus.index());
        shelf.setFocus(focus.index(), false);
        invalidate();
    }

    /** Maps config.favorites against the cache. First start: the first 6 apps with a banner. */
    private void resolveFavorites() {
        favorites.clear();
        hasInputs = cache != null && cache.hasInputs;
        if (cache != null) {
            if (!config.favoritesInitialized) {
                for (AppEntry e : cache.apps) {
                    if (e.hasBanner() && config.favorites.size() < 6) config.favorites.add(e.component);
                }
                config.favoritesInitialized = true;
                repo.saveConfig(config.copy());
            }
            Map<String, AppEntry> byComponent = new HashMap<>();
            for (AppEntry e : cache.apps) byComponent.put(e.component, e);
            for (String f : config.favorites) {
                AppEntry e = byComponent.get(f);
                if (e != null) favorites.add(e);
            }
        }
        focus.setShelf(favorites.size(), hasInputs);
        java.util.Set<String> shown = new HashSet<>();
        for (AppEntry e : favorites) shown.add(e.component);
        pictures.keepBanners(shown);
        shelf.setData(favorites, pictures, hasInputs);
        if (panel.current() == allApps) refreshAllApps();
    }

    private int indexOfFavorite(String component) {
        if (component == null) return -1;
        for (int i = 0; i < favorites.size(); i++) if (favorites.get(i).component.equals(component)) return i;
        return -1;
    }

    private String focusedComponent() {
        int f = focus.focusedFavorite();
        return f >= 0 && f < favorites.size() ? favorites.get(f).component : null;
    }

    /** Back on the home screen, focus stays on the last app launched from the launcher. */
    void focusLastApp(boolean animate) {
        int idx = indexOfFavorite(config.lastApp);
        focus.focusShelf(Math.max(idx, 0));
        shelf.setFocus(focus.index(), animate);
    }

    private void refreshAllApps() {
        sorted.clear();
        if (cache != null) sorted.addAll(cache.apps);
        byte[] letters = new byte[sorted.size()];
        for (int i = 0; i < letters.length; i++) letters[i] = (byte) sorted.get(i).letter;
        focus.setList(letters);
        allApps.setData(sorted, new HashSet<>(config.favorites), pictures);
    }

    private SettingsPanel settings() {
        if (settings == null) {
            String v = "1.0";
            try {
                v = getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName;
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
            settings = new SettingsPanel(getContext(), animator, v);
            settings.setTheme(theme);
            settings.layout(panel.panelWidth(), panel.panelHeight(), getHeight() / 1080f);
        }
        return settings;
    }

    private TextPanel text() {
        if (text == null) {
            text = new TextPanel(getContext(), animator);
            text.setTheme(theme);
            text.layout(panel.panelWidth(), panel.panelHeight(), getHeight() / 1080f);
        }
        return text;
    }

    private void openSettings(int row) {
        SettingsPanel sp = settings();
        sp.bind(config);
        focus.openRows(sp.size());
        focus.focusRow(row);
        sp.setFocus(focus.rowIndex(), false);
        if (panel.isOpen()) panel.show(sp); else openPanel(sp);
        // Are we the home app? PackageManager off the main thread.
        repo.post(() -> {
            android.content.pm.ResolveInfo ri = getContext().getPackageManager().resolveActivity(
                new android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            boolean home = ri != null && getContext().getPackageName().equals(ri.activityInfo.packageName);
            post(() -> {
                sp.setHomeStatus(home);
                sp.bind(config);
                invalidate();
            });
        });
    }

    private void openText(String title, String body) {
        TextPanel tp = text();
        tp.setText(title, body);
        tp.scrollTo(0);
        focus.openRows(tp.steps());
        panel.show(tp);
    }

    private void pickSetting(int row) {
        settingsRow = row;
        switch (row) {
            case SettingsPanel.THEME:
                config.theme = (config.theme + 1) % 3;
                themeMode = config.theme;
                refreshTheme(true);
                break;
            case SettingsPanel.SECONDS:
                config.seconds = (config.seconds + 1) % 3;
                setSecondsMode(config.seconds);
                break;
            case SettingsPanel.BACKGROUND:
                config.background = (config.background + 1) % Config.BACKGROUNDS;
                refreshTheme(false);
                updateSlowTicker();
                break;
            case SettingsPanel.AMBIENT:
                config.ambient = (config.ambient + 1) % Config.AMBIENT_SECONDS.length;
                break;
            case SettingsPanel.HOUR:
                config.hourFormat = (config.hourFormat + 1) % 3;
                setHourFormat(config.hourFormat);
                break;
            case SettingsPanel.LANGUAGE:
                config.language = (config.language + 1) % Config.LANG_TAGS.length;
                applyLanguage(getContext(), config.language);
                reloadStrings();
                repo.saveConfig(config.copy());
                openSettings(SettingsPanel.LANGUAGE);
                return;
            case SettingsPanel.OLED:
                config.oledProtection = !config.oledProtection;
                break;
            case SettingsPanel.NOW_PLAYING:
                config.showNowPlaying = !config.showNowPlaying;
                if (!config.showNowPlaying) {
                    media.stop();
                    onNowPlaying("", "", "", null, false);
                } else if (media.granted()) {
                    media.start();
                } else if (!Launch.start(getContext(), new android.content.Intent(
                    android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))) {
                    // Many TVs lack that screen: the exact command, same as in Set as home.
                    settings().bind(config);
                    repo.saveConfig(config.copy());
                    openText(getContext().getString(R.string.np_title), getContext().getString(R.string.np_body));
                    return;
                }
                break;
            case SettingsPanel.TV:
                Launch.systemSettings(getContext());
                return;
            case SettingsPanel.HOME:
                if (!requestHomeRole()) openText(getContext().getString(R.string.home_title), getContext().getString(R.string.home_body));
                return;
            default:
                repo.post(() -> {
                    String ofl;
                    try (java.io.InputStream in = getResources().openRawResource(R.raw.ofl)) {
                        // readAllBytes() is API 33: done by hand.
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                        ofl = out.toString("UTF-8");
                    } catch (java.io.IOException e) {
                        ofl = "";
                    }
                    // The OFL comes wrapped at 80 columns: join each paragraph's lines and drop the separators.
                    String flow = ofl.replace("\r", "").replaceAll("(?m)^-+$", "").replaceAll("([^\n])\n(?=[^\n])", "$1 ")
                        .replaceAll("\n{3,}", "\n\n").trim();
                    String body = getContext().getString(R.string.font_credit) + "\n\n" + flow;
                    post(() -> openText(getContext().getString(R.string.set_licenses), body));
                });
                return;
        }
        settings().bind(config);
        repo.saveConfig(config.copy());
    }

    /** RoleManager with ROLE_HOME shows the system dialog on TVs that support it. */
    private boolean requestHomeRole() {
        android.app.role.RoleManager rm = getContext().getSystemService(android.app.role.RoleManager.class);
        // Until someone asks for it, the app does not offer itself as a home: with two of them, the Home key would stop
        // at a question.
        getContext().getPackageManager().setComponentEnabledSetting(
            new android.content.ComponentName(getContext().getPackageName(), getContext().getPackageName() + ".Home"),
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP);
        if (rm == null || !rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) return false;
        if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) return false;
        if (!(getContext() instanceof android.app.Activity)) return false;
        try {
            ((android.app.Activity) getContext()).startActivityForResult(
                rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 1);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void openPanel(Panel p) {
        placePanels();
        panel.show(p);
        clock.beginScale(400);
        animator.animate(clock.node, Animator.SCALE, 0.78f, 400);
        animator.animate(clock.node, Animator.TX, (getWidth() - 796 * getHeight() / 1080f) / 2f - getWidth() / 2f, 400);
        animator.animate(clock.node, Animator.TY, clock.fullScreenShiftY(), 800);
        animator.animate(shelf.node, Animator.ALPHA, 0f, 300);
        updateSlowTicker();
    }

    void closePanel(boolean animate) {
        if (!panel.isOpen()) return;
        focus.closePanel();
        if (panel.current() == inputs) inputsRepo.watch(null);
        panel.hide();
        int d = animate ? 400 : 0;
        clock.beginScale(d);
        animator.animate(clock.node, Animator.SCALE, 1f, d);
        animator.animate(clock.node, Animator.TX, 0f, d);
        animator.animate(clock.node, Animator.TY, 0f, d);
        animator.animate(shelf.node, Animator.ALPHA, 1f, animate ? 300 : 0);
        if (!animate) animator.cancelAll();
        updateSlowTicker();
    }

    private void openMenu() {
        boolean fromShelf = focus.state() == FocusModel.SHELF;
        menuTarget = fromShelf ? favorites.get(focus.focusedFavorite()) : allApps.focused();
        if (menuTarget == null) return;
        boolean isFav = config.favorites.contains(menuTarget.component);
        int n = 0;
        if (fromShelf) {
            menuActions[n++] = ACT_MOVE;
            menuActions[n++] = ACT_REMOVE;
        } else {
            menuActions[n++] = isFav ? ACT_REMOVE : ACT_ADD;
        }
        menuActions[n++] = ACT_INFO;
        if (!menuTarget.system) menuActions[n++] = ACT_UNINSTALL;
        String[] labels = new String[n];
        int[] ids = {R.string.move, R.string.remove_home, R.string.add_home, R.string.app_info, R.string.uninstall};
        for (int i = 0; i < n; i++) labels[i] = getContext().getString(ids[menuActions[i]]);
        focus.openMenu(n);
        float s = getHeight() / 1080f;
        if (fromShelf) menu.show(menuTarget.label, labels, shelf.centerX(focus.index()), shelf.top() - 36 * s);
        else menu.show(menuTarget.label, labels, panel.left() - 240 * s, getHeight() / 2f + 160 * s);
        menu.setFocus(0);
    }

    private void runMenuAction(int action) {
        AppEntry e = menuTarget;
        if (e == null) return;
        switch (action) {
            case ACT_MOVE:
                movingIndex = focus.index();
                focus.startMoving();
                shelf.setMoving(true);
                break;
            case ACT_REMOVE:
                config.favorites.remove(e.component);
                resolveFavorites();
                shelf.setFocus(focus.index(), false);
                repo.saveConfig(config.copy());
                break;
            case ACT_ADD:
                if (!config.favorites.contains(e.component)) config.favorites.add(e.component);
                resolveFavorites();
                repo.saveConfig(config.copy());
                break;
            case ACT_INFO:
                Launch.appInfo(getContext(), e.packageName());
                break;
            default:
                Launch.uninstall(getContext(), e.packageName());
        }
    }

    private void launch(AppEntry e) {
        if (Launch.app(getContext(), e.component)) {
            config.lastApp = e.component;
            repo.saveConfig(config.copy());
        }
    }

    /** No polling: the timer is rearmed on every key press and on return to the home screen. */
    private void armAmbient() {
        removeCallbacks(ambientTimer);
        if (started) postDelayed(ambientTimer, config.ambientSeconds() * 1000L);
    }

    private void enterAmbient() {
        if (!started || !focus.enterAmbient()) return;
        updateSlowTicker();
        float s = getHeight() / 1080f;
        animator.animate(shelf.node, Animator.ALPHA, 0f, 500);
        animator.animate(shelf.node, Animator.TY, 32 * s, 500);
        clock.beginScale(800);
        animator.animate(clock.node, Animator.SCALE, 1.06f, 800);
        animator.animate(clock.node, Animator.TY, clock.fullScreenShiftY(), 800);
        // Night: 38% on any theme (a light background in a dark room is glaring). Otherwise 15% with OLED protection.
        float target = theme.phase == PhaseResolver.NIGHT ? 0.38f : config.oledProtection ? 0.15f : 0f;
        animator.animate(dim.node, Animator.ALPHA, target, 500);
        shiftClock(lastMinute, 800);
    }

    private void shiftClock(int minute, int ms) {
        if (!config.oledProtection) return;
        float s = getHeight() / 1080f;
        animator.animate(clock.node, Animator.TX, OledShift.x(minute) * s, ms);
        animator.animate(clock.node, Animator.TY, clock.fullScreenShiftY() + OledShift.y(minute) * s, ms);
    }

    private void exitAmbient(boolean animate) {
        post(this::updateSlowTicker);
        int d = animate ? 300 : 0;
        animator.animate(shelf.node, Animator.ALPHA, 1f, d);
        animator.animate(shelf.node, Animator.TY, 0f, d);
        clock.beginScale(d);
        animator.animate(clock.node, Animator.SCALE, 1f, d);
        animator.animate(clock.node, Animator.TX, 0f, d);
        animator.animate(clock.node, Animator.TY, 0f, d);
        animator.animate(dim.node, Animator.ALPHA, 0f, d);
    }

    @Override
    public void onNowPlaying(String title, String artist, String pkg, android.graphics.Bitmap art, boolean playing) {
        String app = "";
        if (cache != null) for (AppEntry e : cache.apps) if (e.packageName().equals(pkg)) { app = e.label; break; }
        pill.set(title, artist, app, art, playing);
        if (focus.setNowPlaying(pill.visible())) {
            pill.setFocused(false);
            shelf.setFocus(focus.index(), true);
        }
        clock.pillChanged();
        invalidate();
    }

    /** Logical key from InputRouter. */
    void onKey(int key) {
        armAmbient();
        onKeyInner(key);
        a11y.onFocusChanged();
    }

    private void onKeyInner(int key) {
        switch (focus.onKey(key)) {
            case FocusModel.NP_FOCUS:
                shelf.setFocus(-1, true);
                pill.setFocused(true);
                break;
            case FocusModel.NP_TOGGLE:
                media.toggle();
                break;
            case FocusModel.NP_LEAVE:
                pill.setFocused(false);
                shelf.setFocus(focus.index(), true);
                break;
            case FocusModel.WAKE:
                exitAmbient(true);
                break;
            case FocusModel.WAKE_HOME:
                exitAmbient(true);
                shelf.setFocus(0, true);
                break;
            case FocusModel.OPEN_ALL:
                refreshAllApps();
                focus.openList();
                allApps.setIndex(-1, false);
                allApps.setFocus(0, false);
                openPanel(allApps);
                break;
            case FocusModel.OPEN_INPUTS:
                inputs.refresh();
                focus.openRows(inputs.size());
                inputs.setFocus(0, false);
                openPanel(inputs);
                inputsRepo.watch(() -> {
                    inputs.refresh();
                    focus.setRowCount(inputs.size());
                    invalidate();
                });
                break;
            case FocusModel.OPEN_SETTINGS:
                openSettings(0);
                break;
            case FocusModel.ROW_FOCUS:
                if (panel.current() == text) text.scrollTo(focus.rowIndex());
                else if (panel.current() instanceof RowsPanel) ((RowsPanel) panel.current()).setFocus(focus.rowIndex(), true);
                break;
            case FocusModel.ROW_PICK:
                if (panel.current() == settings) pickSetting(focus.rowIndex());
                else if (panel.current() == inputs && inputs.get(focus.rowIndex()) != null)
                    Launch.start(getContext(), inputsRepo.intentFor(inputs.get(focus.rowIndex())));
                break;
            case FocusModel.LIST_FOCUS:
                allApps.setFocus(focus.listIndex(), true);
                break;
            case FocusModel.INDEX_ENTER:
            case FocusModel.INDEX_FOCUS:
                allApps.setIndex(focus.letterIndex(), true);
                break;
            case FocusModel.INDEX_EXIT:
                allApps.setIndex(focus.letterIndex(), false);
                allApps.setFocus(focus.listIndex(), true);
                break;
            case FocusModel.LIST_LAUNCH: {
                AppEntry e = allApps.focused();
                if (e != null) launch(e);
                break;
            }
            case FocusModel.OPEN_MENU:
                openMenu();
                break;
            case FocusModel.MENU_FOCUS:
                menu.setFocus(focus.menuIndex());
                break;
            case FocusModel.MENU_PICK:
                menu.hide(true);
                runMenuAction(menuActions[focus.menuIndex()]);
                break;
            case FocusModel.CLOSE_MENU:
                menu.hide(true);
                break;
            case FocusModel.MOVE_STEP: {
                // Moves within the resolved list: config.favorites may hold apps that are not installed right now.
                int to = focus.index();
                List<String> order = new ArrayList<>();
                for (AppEntry f : favorites) order.add(f.component);
                order.add(to, order.remove(movingIndex));
                for (String f : config.favorites) if (!order.contains(f)) order.add(f);
                config.favorites.clear();
                config.favorites.addAll(order);
                movingIndex = to;
                resolveFavorites();
                shelf.setFocus(to, true);
                break;
            }
            case FocusModel.MOVE_DROP:
                movingIndex = -1;
                shelf.setMoving(false);
                repo.saveConfig(config.copy());
                break;
            case FocusModel.CLOSE_PANEL:
                if (menu.isOpen()) menu.hide(true);
                // From Licenses or Home, Back returns to Settings.
                if (panel.current() == text && key != FocusModel.HOME) {
                    openSettings(settingsRow);
                    break;
                }
                closePanel(true);
                if (key == FocusModel.HOME) {
                    focus.focusShelf(0);
                    shelf.setFocus(0, true);
                }
                break;
            case FocusModel.FOCUS:
                shelf.setFocus(focus.index(), true);
                break;
            case FocusModel.LAUNCH: {
                AppEntry e = favorites.get(focus.focusedFavorite());
                shelf.press(focus.index());
                launch(e);
                break;
            }
            default:
                break;
        }
    }

    void onStop() {
        started = false;
        removeCallbacks(ambientTimer);
        removeCallbacks(deferredStart);
        media.stop();
        if (receiverOn) {
            getContext().unregisterReceiver(timeReceiver);
            receiverOn = false;
        }
        if (focus.state() == FocusModel.AMBIENT) {
            focus.onKey(FocusModel.BACK);
            exitAmbient(false);
        }
        if (menu.isOpen()) {
            menu.hide(false);
            focus.closeMenu();
        }
        if (focus.state() == FocusModel.MOVING) onKey(FocusModel.OK);
        closePanel(false);
        slow.stop();
        clockPendingSince = -1;
        clockTicker.stop();
        release();
    }

    /**
     * Another app is in front. The system cannot be counted on to ask for the memory, so what the GPU holds goes now:
     * the composited layers, the recorded nodes and the icons of the list. The next frame records it all again.
     */
    private void release() {
        for (Layer l : layers) l.release();
        allApps.onHidden();
        // Made again the next time they open.
        settings = null;
        text = null;
        pictures.dropIcons();
        pictures.rest();
    }

    private boolean bloody() {
        return config.background == Config.BG_BLOODY;
    }

    private void updateSlowTicker() {
        // With a panel open, it covers most of the screen: the orbs pause.
        // In ambient mode (nobody looking closely) the sky stays static: idle we spend no more than stock.
        if (started && config.background == Config.BG_ORBS && !panel.isOpen() && focus.state() != FocusModel.AMBIENT) slow.start();
        else slow.stop();
    }

    /** Re-records only if the phase or mode changed. */
    void refreshTheme(boolean animate) {
        int phase = currentPhase();
        if (theme.sameAs(themeMode, phase, bloody())) return;
        theme = Theme.of(themeMode, phase, bloody());
        sky.setTheme(theme, animate);
        clock.setTheme(theme);
        pill.setTheme(theme);
        clock.pillChanged();
        shelf.setTheme(theme);
        panel.setTheme(theme);
        allApps.setTheme(theme);
        inputs.setTheme(theme);
        // Panels created on open also change theme (the Settings one was left with white text).
        if (settings != null) settings.setTheme(theme);
        if (text != null) text.setTheme(theme);
        menu.setTheme(theme);
        invalidate();
    }

    private int currentPhase() {
        calendar.setTimeInMillis(System.currentTimeMillis());
        return PhaseResolver.phaseAt(calendar.get(Calendar.HOUR_OF_DAY));
    }

    void setSecondsMode(int m) {
        clock.setSecondsMode(m);
        clock.tick(System.currentTimeMillis());
        invalidate();
    }

    void setHourFormat(int f) {
        clock.setHourFormat(f);
        clock.tick(System.currentTimeMillis());
        invalidate();
    }

    /** Time, time zone or locale changed. */
    void onTimeChanged() {
        clock.resetDate();
        lastMinute = -1;
        clockTicker.now();
    }

    @Override
    public void onSecond(long wallMs) {
        if (clock.tick(wallMs)) {
            if (slow.isRunning()) clockPendingSince = SystemClock.uptimeMillis(); else invalidate();
        }
        // The phase change is checked once a minute within the same tick.
        int minute = (int) (wallMs / 60_000L);
        if (minute != lastMinute) {
            lastMinute = minute;
            refreshTheme(true);
            // Jump without animation: animating it was ~48 frames per minute idle (measured: CPU 1.17% → see bench).
            if (focus.state() == FocusModel.AMBIENT) shiftClock(minute, 0);
        }
    }

    @Override
    public void onSlowTick(long uptimeMs) {
        boolean moved = sky.onSlowTick(uptimeMs);
        boolean clockDue = clockPendingSince >= 0 && uptimeMs - clockPendingSince >= 200;
        if (moved || clockDue) {
            clockPendingSince = -1;
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        for (Layer l : layers) l.setSize(w, h);
        panelsPlaced = false;
        if (firstFrameLogged) placePanels();
    }

    private boolean panelsPlaced;

    /** Not before the first frame, where no panel shows, unless a key opens one. */
    private void placePanels() {
        if (panelsPlaced || getWidth() == 0) return;
        panelsPlaced = true;
        allApps.layout(panel.panelWidth(), panel.panelHeight(), getHeight() / 1080f);
        inputs.layout(panel.panelWidth(), panel.panelHeight(), getHeight() / 1080f);
    }

    /** Cheap sentinel: if the system took the display lists, the sky is the first to end up empty. */
    private boolean nodesLost() {
        return firstFrameLogged && (!sky.node.hasDisplayList() || !shelf.rowNode().hasDisplayList());
    }

    private void restoreAll() {
        for (Layer l : layers) l.restore();
        if (settings != null) settings.restore();
        if (text != null) text.restore();
        inputs.restore();
        // Closed, it is filled when it opens: its icons are not worth unpacking on every return.
        if (panel.isOpen() && panel.current() == allApps) allApps.restore();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (nodesLost()) restoreAll();
        for (Layer l : layers) l.draw(canvas);
        if (!firstFrameLogged) {
            firstFrameLogged = true;
            Trace.begin(Trace.FIRST_FRAME);
            Trace.end();
            // A single line per startup: bench.sh uses it for onCreate → first frame.
            // proc = since the system created the process: independent of how long the previous app takes to pause.
            long now = SystemClock.uptimeMillis(), born = android.os.Process.getStartUptimeMillis();
            // With "Show what's playing" the system binds the listener and the process exists before the Activity:
            // then proc does not measure a cold start and is not reported.
            String proc = createdAt - born < 1000 ? String.valueOf(now - born) : "-";
            Log.i("BloodyLauncher", "firstframe=" + (now - createdAt) + " proc=" + proc);
            post(firstSync);
            postDelayed(prewarm, 3000);
        }
    }
}
