package ar.fran.bloody.weather;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SimpleTimeZone;
import java.util.TimeZone;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The one screen: how it is now, whether it will rain, the next hours and days. The network is used only when the app
 * is open and the saved forecast is older than half an hour, or when asked with the refresh button.
 */
public final class MainActivity extends BloodyActivity {
    static final long STALE = 30 * 60 * 1000L;
    private static final int ASK_LOCATION = 1;
    private static final int[] WORDS = {R.string.sky_clear, R.string.sky_mostly_clear, R.string.sky_partly,
            R.string.sky_cloudy, R.string.sky_fog, R.string.sky_drizzle, R.string.sky_freezing_drizzle,
            R.string.sky_light_rain, R.string.sky_rain, R.string.sky_heavy_rain, R.string.sky_freezing_rain,
            R.string.sky_light_snow, R.string.sky_snow, R.string.sky_heavy_snow, R.string.sky_showers,
            R.string.sky_heavy_showers, R.string.sky_snow_showers, R.string.sky_storm, R.string.sky_hail,
            R.string.sky_unknown};
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor DISK = executor(), NET = executor();

    /** What the last attempt to fetch ran into. */
    private static final int FINE = 0, OFFLINE = 1, BROKEN = 2;

    private Store store;
    private SharedPreferences prefs;
    private Locator locator;
    private final List<Place> places = new ArrayList<>();
    private int chosen;
    private boolean loaded, started;
    /** The saved forecast of the chosen place and its view in the chosen units. */
    private Store.Saved saved;
    private String view;
    private Forecast forecast;
    private int failure = FINE;
    /** The place being fetched, or null. */
    private String fetching;
    /** A position is being looked for before fetching. */
    private boolean finding;
    private int generation;
    private Sheet locating;
    /** The sheet last shown, so that none outlives the screen when the theme or the language redraws it. */
    private android.app.Dialog sheet;

    private LinearLayout content;
    private TextView title;
    private ScrollView scroll;
    private TextView status;
    private LinearLayout statusRow;
    private TextView retry;

    private static ThreadPoolExecutor executor() {
        ThreadPoolExecutor e = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(getApplicationContext().getFilesDir());
        prefs = getSharedPreferences("app", 0);
        locator = new Locator(getApplicationContext());
        build();
        if (state != null) scroll.post(() -> scroll.setScrollY(state.getInt("scroll")));
        if (state != null && state.getString("search") != null) searchSheet(state.getString("search"));
        DISK.execute(() -> {
            List<Place> read = store.places();
            MAIN.post(() -> {
                if (isDestroyed()) return;
                places.addAll(read);
                chosen = Math.max(0, Math.min(prefs.getInt("chosen", 0), places.size() - 1));
                loaded = true;
                reload();
                renderAll();
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        // A theme or language change redraws the screen: what was being typed is not lost.
        if (searching != null) out.putString("search", searching.getText().toString());
        out.putInt("scroll", scroll.getScrollY());
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        // The hours pass while the app is away.
        if (loaded) {
            reload();
            renderStatus();
        }
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        locator.stop();
        // Its answer will not come now: the next start asks again.
        if (finding) fetching = null;
        finding = false;
        if (locating != null) locating.dismiss();
    }

    @Override protected void onDestroy() {
        if (sheet != null && sheet.isShowing()) sheet.dismiss();
        super.onDestroy();
    }

    /** The field of the search sheet while it is open. */
    private android.widget.EditText searching;

    private void show(Sheet s) {
        sheet = s.show();
    }

    @Override public void onConfigurationChanged(Configuration now) {
        super.onConfigurationChanged(now);
        int y = scroll.getScrollY();
        build();
        renderAll();
        scroll.post(() -> scroll.setScrollY(y));
    }

    private Place place() {
        return places.isEmpty() ? null : places.get(chosen);
    }

    // Units

    private String units() {
        String u = prefs.getString("units", null);
        if (u != null) return u;
        u = Core.run(Core.UNITS, Resources.getSystem().getConfiguration().getLocales().get(0).getCountry());
        return u == null ? "0 0 0" : u;
    }

    private int unit(int which) {
        String[] u = units().split(" ");
        return u.length == 3 ? u[which].charAt(0) - '0' : 0;
    }

    private void setUnit(int which, int value) {
        String[] u = units().split(" ");
        u[which] = Integer.toString(value);
        prefs.edit().putString("units", u[0] + " " + u[1] + " " + u[2]).apply();
        view = null;
        reload();
    }

    private String windUnit() {
        return getString(unit(1) == 1 ? R.string.mph : unit(1) == 2 ? R.string.ms : R.string.kmh);
    }

    private String rainUnit() {
        return getString(unit(2) == 1 ? R.string.inch : R.string.mm);
    }

    static String decimal(String s) {
        return s.replace('.', DecimalFormatSymbols.getInstance().getDecimalSeparator());
    }

    // Times are the place's, not the phone's.

    /** Formatters of the zone and language in use: finding a pattern and a zone is slow, and hours are many. */
    private final Map<String, SimpleDateFormat> formats = new HashMap<>();
    private String formatsFor;

    private TimeZone zone() {
        if (forecast == null) return TimeZone.getDefault();
        TimeZone z = TimeZone.getTimeZone(forecast.zone);
        // An unknown name answers GMT: then the offset the service gave.
        return z.getID().equals(forecast.zone) ? z : new SimpleTimeZone(forecast.offset * 1000, "place");
    }

    private String format(String skeleton, long seconds) {
        Locale l = getResources().getConfiguration().getLocales().get(0);
        String now = l + " " + (forecast == null ? "" : forecast.zone + " " + forecast.offset);
        if (!now.equals(formatsFor)) {
            formats.clear();
            formatsFor = now;
        }
        SimpleDateFormat f = formats.get(skeleton);
        if (f == null) {
            f = new SimpleDateFormat(DateFormat.getBestDateTimePattern(l, skeleton), l);
            f.setTimeZone(zone());
            formats.put(skeleton, f);
        }
        return f.format(new Date(seconds * 1000));
    }

    private String clock(long seconds) {
        return format(DateFormat.is24HourFormat(this) ? "Hm" : "hm", seconds);
    }

    /** The label of an hour in a strip: short. */
    private String hour(long seconds) {
        return format(DateFormat.is24HourFormat(this) ? "Hm" : "h", seconds);
    }

    private String day(long seconds) {
        return format("yyyyMMdd", seconds);
    }

    /** A moment of the next rain, saying so if it is not today. */
    private String moment(long seconds) {
        long now = System.currentTimeMillis() / 1000;
        return day(seconds).equals(day(now)) ? clock(seconds) : getString(R.string.tomorrow_at, clock(seconds));
    }

    private String rainWords(Forecast f) {
        switch (f.rain) {
            case 1: return getString(R.string.rain_from, moment(f.rainTime));
            case 2: return getString(R.string.rain_until, moment(f.rainTime));
            case 3: return getString(R.string.rain_now);
            case 4: return getString(R.string.snow_from, moment(f.rainTime));
            case 5: return getString(R.string.snow_until, moment(f.rainTime));
            case 6: return getString(R.string.snow_now);
            case 7: return getString(R.string.rain_soon);
            case 8: return getString(R.string.snow_soon);
            default: return getString(R.string.rain_none);
        }
    }

    // Data

    private void reload() {
        reload(false);
    }

    /**
     * Reads the saved forecast of the chosen place and shows it if it changed. An old one is fetched again, except just
     * after a fetch, so that an answer that cannot be shown is not asked for over and over.
     */
    private void reload(boolean fetched) {
        Place p = place();
        int g = ++generation;
        if (p == null) return;
        String units = units();
        DISK.execute(() -> {
            Store.Saved s = store.forecast(p);
            String v = s == null ? null
                    : Core.run(Core.VIEW, System.currentTimeMillis() / 1000 + " " + units + "\n" + s.record);
            Forecast f = Forecast.parse(v);
            MAIN.post(() -> {
                if (g != generation || isDestroyed()) return;
                boolean same = f != null && v.equals(view);
                saved = f == null ? null : s;
                view = f == null ? null : v;
                forecast = f;
                if (fetched && f == null) failure = BROKEN;
                if (same) renderStatus();
                else renderAll();
                if (started && !fetched && (saved == null || age() > STALE || age() < 0)) refresh();
            });
        });
    }

    private long age() {
        return System.currentTimeMillis() - saved.fetched;
    }

    private void refresh() {
        Place p = place();
        if (p == null || p.key().equals(fetching)) return;
        fetching = p.key();
        failure = FINE;
        renderStatus();
        if (saved == null) renderAll();
        if (p.gps && allowed() && !locator.off()) {
            // Only a recent position or one new fix, while the app is on screen.
            finding = true;
            locator.find(where -> {
                finding = false;
                int i = places.indexOf(p);
                if (i < 0) return;
                Place here = p;
                if (where != null) {
                    here = gpsPlace(where.getLatitude(), where.getLongitude());
                    if (!here.lat.equals(p.lat) || !here.lon.equals(p.lon)) {
                        places.set(i, here);
                        savePlaces();
                        saved = null;
                        view = null;
                        forecast = null;
                        generation++;
                        renderAll();
                    } else {
                        here = p;
                    }
                }
                fetch(here);
            });
        } else {
            fetch(p);
        }
    }

    private void fetch(Place p) {
        NET.execute(() -> {
            String record = null;
            int failed = BROKEN;
            try {
                record = Core.run(Core.FORECAST, Net.get(Net.forecastUrl(p)));
            } catch (Net.Failed e) {
                failed = e.offline ? OFFLINE : BROKEN;
            }
            if (record != null) {
                store.saveForecast(p, System.currentTimeMillis(), record);
                failed = FINE;
            }
            int result = failed;
            MAIN.post(() -> {
                if (p.key().equals(fetching)) fetching = null;
                if (isDestroyed()) return;
                if (!places.contains(p)) {
                    // Removed meanwhile; unless it was added again, its file goes too.
                    for (Place q : places) if (q.key().equals(p.key())) return;
                    DISK.execute(() -> store.forget(p));
                    return;
                }
                if (place() != p) return;
                failure = result;
                if (result == FINE) reload(true);
                else if (saved == null) renderAll();
                renderStatus();
            });
        });
    }

    private void savePlaces() {
        List<Place> copy = new ArrayList<>(places);
        prefs.edit().putInt("chosen", chosen).apply();
        DISK.execute(() -> store.savePlaces(copy));
    }

    private void select(int i) {
        if (i < 0 || i >= places.size() || i == chosen) return;
        chosen = i;
        prefs.edit().putInt("chosen", i).apply();
        saved = null;
        view = null;
        forecast = null;
        failure = FINE;
        fetching = null;
        locator.stop();
        renderAll();
        scroll.scrollTo(0, 0);
        reload();
    }

    // Screen

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = Ui.bar(this, getString(R.string.app_short), null,
                Ui.iconButton(this, R.drawable.ic_refresh, getString(R.string.refresh), false, v -> {
                    if (place() == null) searchSheet("");
                    else refresh();
                }),
                Ui.iconButton(this, R.drawable.ic_place, getString(R.string.places), false, v -> placesSheet()),
                Ui.iconButton(this, ar.fran.bloody.R.drawable.b_settings, getString(ar.fran.bloody.R.string.settings), false,
                        v -> settingsSheet()));
        title = (TextView) bar.getChildAt(0);
        // A long city name shrinks before it loses its end.
        title.setMaxLines(2);
        title.setAutoSizeTextTypeUniformWithConfiguration(14, 24, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
        title.getLayoutParams().height = dp(48);
        title.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(bar);

        statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(16), 0, dp(16), dp(4));
        status = Ui.detail(this, "");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        retry = Ui.button(this, getString(R.string.try_again), 14, ar.fran.bloody.R.color.accent, 0, null, v -> refresh());
        retry.setTypeface(Ui.strong(this));
        retry.setPadding(dp(12), 0, dp(12), 0);
        statusRow.addView(retry);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        root.addView(statusRow);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setScreen(root);
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private int color(int res) { return getColor(res); }

    private void renderAll() {
        content.removeAllViews();
        Place p = place();
        title.setText(p == null ? getString(R.string.app_short) : name(p));
        renderStatus();
        if (!loaded) return;
        if (p == null) {
            content.addView(welcome(), new LinearLayout.LayoutParams(-1, 0, 1));
            return;
        }
        if (places.size() > 1) content.addView(chips());
        if (forecast == null) {
            View empty;
            if (fetching != null || failure == FINE) {
                empty = Ui.empty(this, R.drawable.ic_cloud, getString(R.string.loading), null);
            } else {
                empty = Ui.empty(this, R.drawable.ic_cloud,
                        getString(failure == OFFLINE ? R.string.offline_empty : R.string.broken_empty),
                        Ui.primary(this, getString(R.string.try_again), v -> refresh()));
            }
            content.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
            return;
        }
        Forecast f = forecast;
        int width = getResources().getConfiguration().screenWidthDp, height = getResources().getConfiguration().screenHeightDp;
        boolean wide = width >= 720 || width >= 540 && width > height;
        LinearLayout first = column(), second = wide ? column() : first;
        if (wide) {
            LinearLayout both = new LinearLayout(this);
            both.setBaselineAligned(false);
            both.addView(first, new LinearLayout.LayoutParams(0, -2, 1));
            both.addView(second, new LinearLayout.LayoutParams(0, -2, 1));
            content.addView(centered(both, 1100));
        } else {
            content.addView(centered(first, 640));
        }
        first.addView(now(f));
        first.addView(rain(f), top(16));
        first.addView(wind(f), top(12));
        if (f.days.isEmpty()) {
            first.addView(Ui.detail(this, getString(R.string.too_old)), top(24));
            return;
        }
        if (wide) first.addView(details(f), top(12));
        second.addView(Ui.label(this, getString(R.string.next_hours)), top(wide ? 4 : 24));
        List<Forecast.Hour> soon = new ArrayList<>();
        for (Forecast.Hour h : f.hours) if (h.next) soon.add(h);
        second.addView(strip(soon), top(8));
        second.addView(Ui.label(this, getString(R.string.days)), top(24));
        second.addView(week(f), top(8));
        if (!wide) second.addView(details(f), top(24));
        TextView credit = Ui.button(this, getString(R.string.credit), 13, ar.fran.bloody.R.color.dim, 0, null,
                v -> open("https://open-meteo.com/"));
        second.addView(credit, top(8));
    }

    private String name(Place p) {
        return p.gps ? getString(R.string.my_location) : p.name;
    }

    private void renderStatus() {
        String text = "";
        boolean again = false;
        if (place() != null && loaded) {
            if (fetching != null) {
                text = getString(R.string.updating);
            } else if (saved != null) {
                String ago = ago(age());
                if (failure == OFFLINE) text = getString(R.string.offline_saved, ago);
                else if (failure == BROKEN) text = getString(R.string.broken_saved, ago);
                else text = getString(R.string.updated, ago);
                again = failure != FINE;
            }
        }
        if (!status.getText().toString().equals(text)) status.setText(text);
        status.setTextColor(color(again ? ar.fran.bloody.R.color.danger : ar.fran.bloody.R.color.text_dim));
        retry.setVisibility(again ? View.VISIBLE : View.GONE);
        statusRow.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String ago(long millis) {
        long minutes = Math.max(0, millis / 60_000);
        if (minutes < 1) return getString(R.string.just_now);
        if (minutes < 60) return getResources().getQuantityString(R.plurals.minutes_ago, (int) minutes, (int) minutes);
        long hours = minutes / 60;
        if (hours < 48) return getResources().getQuantityString(R.plurals.hours_ago, (int) hours, (int) hours);
        int days = (int) (hours / 24);
        return getResources().getQuantityString(R.plurals.days_ago, days, days);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(4), dp(16), dp(24));
        return l;
    }

    /** No wider than {@code most} dp, in the middle. */
    private View centered(View child, int most) {
        LinearLayout l = new LinearLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                int room = MeasureSpec.getSize(w), cap = dp(most);
                if (room > cap) setPadding((room - cap) / 2, 0, (room - cap) / 2, 0);
                else setPadding(0, 0, 0, 0);
                super.onMeasure(w, h);
            }
        };
        l.addView(child, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    private LinearLayout.LayoutParams top(int margin) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(margin);
        return l;
    }

    private View welcome() {
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.addView(Ui.primary(this, getString(R.string.search_city), v -> searchSheet("")), new LinearLayout.LayoutParams(-1, -2));
        actions.addView(Ui.secondary(this, getString(R.string.use_location), v -> useLocation()), top(12));
        return Ui.empty(this, R.drawable.ic_cloud, getString(R.string.welcome), actions);
    }

    private View chips() {
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), dp(4), dp(16), dp(8));
        for (int i = 0; i < places.size(); i++) {
            int k = i;
            TextView t = Ui.button(this, name(places.get(i)), 15,
                    i == chosen ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.text, 0, null, v -> select(k));
            t.setTypeface(Ui.strong(this));
            t.setBackground(i == chosen ? Ui.chosen(this, 999) : Ui.control(this, 999));
            t.setSelected(i == chosen);
            t.setSingleLine();
            // After setSingleLine, which forgets the minimum height.
            t.setMinHeight(dp(48));
            t.setPadding(dp(16), 0, dp(16), 0);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
            l.setMarginEnd(dp(8));
            row.addView(t, l);
            if (i == chosen) t.post(() -> s.scrollTo(Math.max(0, t.getLeft() - dp(48)), 0));
        }
        s.addView(row);
        return s;
    }

    /** The temperature leads; swiping it goes to the next place, as the chips do. */
    private View now(Forecast f) {
        GestureDetector swipe = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || Math.abs(vx) < Math.abs(vy) * 1.5f || Math.abs(b.getX() - a.getX()) < dp(60)) return false;
                select(chosen + (vx < 0 ? 1 : -1));
                return true;
            }
        });
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setOnTouchListener((v, e) -> swipe.onTouchEvent(e));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView temp = Ui.figure(this, degrees(f.temp), 96);
        float scale = Math.min(getResources().getConfiguration().fontScale, 1.2f);
        temp.setIncludeFontPadding(false);
        temp.setGravity(Gravity.CENTER_VERTICAL);
        // "-11°" or "104°" must keep its degree beside the drawing.
        temp.setAutoSizeTextTypeUniformWithConfiguration(40, Math.round(96 * scale), 2, android.util.TypedValue.COMPLEX_UNIT_DIP);
        row.addView(temp, new LinearLayout.LayoutParams(0, dp(116 * scale), 1));
        row.addView(new Glyphs.Picture(this, f.icon, f.isDay == 0, 88, ar.fran.bloody.R.color.text));
        l.addView(row);
        l.addView(Ui.title(this, getString(WORDS[Math.max(0, Math.min(WORDS.length - 1, f.words))])), top(4));
        if (f.feels != Forecast.NONE) {
            l.addView(Ui.text(this, getString(R.string.feels, degrees(f.feels)), 16, ar.fran.bloody.R.color.text_dim), top(4));
        }
        if (f.today != null && f.today.high != Forecast.NONE && f.today.low != Forecast.NONE) {
            l.addView(Ui.text(this, getString(R.string.high_low, degrees(f.today.high), degrees(f.today.low)), 16,
                    ar.fran.bloody.R.color.text_dim), top(2));
        }
        return l;
    }

    private static String degrees(int v) {
        return v == Forecast.NONE ? "–" : v + "°";
    }

    /** The second question of the app, in words. */
    private View rain(Forecast f) {
        boolean coming = f.rain != 0;
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        r.setBackground(coming ? Ui.chosen(this, 14) : Ui.cardShape(this));
        Glyphs.Picture drop = new Glyphs.Picture(this, Glyphs.DROP, false, 24,
                coming ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.dim);
        r.addView(drop);
        TextView t = Ui.text(this, rainWords(f), 18, ar.fran.bloody.R.color.text);
        t.setTypeface(Ui.strong(this));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
        l.setMarginStart(dp(14));
        r.addView(t, l);
        return r;
    }

    /** Wind and gusts in large figures, for whoever rides. */
    private View wind(Forecast f) {
        LinearLayout card = Ui.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.addView(Ui.label(this, getString(R.string.wind)));
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        // Large text: one under the other, or their words would break.
        if (large()) row.setOrientation(LinearLayout.VERTICAL);
        for (View m : new View[] {measure(getString(R.string.speed), f.wind), measure(getString(R.string.gusts), f.gust)}) {
            row.addView(m, large() ? top(4) : new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (f.direction != Forecast.NONE && f.point != Forecast.NONE) {
            LinearLayout from = new LinearLayout(this);
            from.setOrientation(LinearLayout.VERTICAL);
            from.setGravity(Gravity.CENTER_HORIZONTAL);
            from.addView(new Glyphs.Picture(this, Glyphs.ARROW, false, 34, ar.fran.bloody.R.color.accent).blowing(f.direction));
            TextView t = Ui.detail(this, getString(R.string.from, getResources().getStringArray(R.array.points)[f.point]));
            t.setGravity(Gravity.CENTER);
            from.addView(t, top(4));
            // Large text: the direction goes under the figures, not beside them.
            if (large()) card.addView(from, top(12));
            else row.addView(from, new LinearLayout.LayoutParams(-2, -2));
        }
        card.addView(row, 1, top(8));
        return card;
    }

    private View measure(String label, int value) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView figure = Ui.figure(this, value == Forecast.NONE ? "–" : Integer.toString(value), 36);
        float scale = Math.min(getResources().getConfiguration().fontScale, 1.4f);
        figure.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 36 * scale);
        l.addView(figure);
        l.addView(Ui.detail(this, label + "\n" + windUnit()));
        return l;
    }

    private View strip(List<Forecast.Hour> hours) {
        String[] rows = {getString(R.string.row_chance), rainUnit(), getString(R.string.row_wind), getString(R.string.row_gust)};
        LinearLayout card = Ui.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        // The scroller's fading edge must not paint over the card's own.
        card.setClipToOutline(false);
        card.setPadding(dp(1), dp(1), dp(1), dp(1));
        card.addView(new HourStrip(this, hours, this::hour, rows, true));
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        s.setHorizontalFadingEdgeEnabled(true);
        s.setFadingEdgeLength(dp(24));
        s.addView(new HourStrip(this, hours, this::hour, rows, false));
        card.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        return card;
    }

    private String dayName(Forecast.Day d) {
        long now = System.currentTimeMillis() / 1000;
        // The middle of the day, so that a change of clocks cannot move it to the one before.
        return day(d.time + 43200).equals(day(now)) ? getString(R.string.today) : capital(format("EEE", d.time + 43200));
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase() + s.substring(1).replace(".", "");
    }

    private View week(Forecast f) {
        LinearLayout card = Ui.card(this);
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        float wide = 0;
        android.graphics.Paint paint = DayRow.text(this, 16, ar.fran.bloody.R.color.text, Ui.strong(this));
        for (Forecast.Day d : f.days) {
            if (d.low != Forecast.NONE) low = Math.min(low, d.low);
            if (d.high != Forecast.NONE) high = Math.max(high, d.high);
            wide = Math.max(wide, paint.measureText(dayName(d)));
        }
        for (int i = 0; i < f.days.size(); i++) {
            Forecast.Day d = f.days.get(i);
            int index = i;
            String spoken = getString(R.string.day_spoken, format("EEEEMMMd", d.time + 43200),
                    getString(WORDS[Math.max(0, Math.min(WORDS.length - 1, d.words))]), degrees(d.high), degrees(d.low),
                    d.chance == Forecast.NONE ? "–" : d.chance + "%");
            DayRow row = new DayRow(this, d, dayName(d), spoken, wide + dp(12), low, high);
            row.setOnClickListener(v -> daySheet(f, index));
            if (i > 0) card.addView(line(), new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
            card.addView(row);
        }
        return card;
    }

    private View line() {
        View v = new View(this);
        v.setBackgroundColor(color(ar.fran.bloody.R.color.hairline));
        return v;
    }

    private View details(Forecast f) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        Forecast.Day d = f.today;
        if (d == null) return grid;
        grid.addView(pair(tile(getString(R.string.humidity), f.humidity == Forecast.NONE ? "–" : f.humidity + "%"),
                tile(getString(d.uv == Forecast.NONE ? R.string.uv : R.string.uv_named, d.uv == Forecast.NONE ? "" : uvWord(d.uv)),
                        d.uv == Forecast.NONE ? "–" : Integer.toString(d.uv))));
        if (d.polar != 0) {
            TextView t = Ui.body(this, getString(d.polar == 1 ? R.string.polar_night : R.string.midnight_sun));
            t.setPadding(dp(16), dp(14), dp(16), dp(14));
            t.setBackground(Ui.cardShape(this));
            grid.addView(t, top(12));
        } else {
            grid.addView(pair(tile(getString(R.string.sunrise), d.sunrise == 0 ? "–" : clock(d.sunrise)),
                    tile(getString(R.string.sunset), d.sunset == 0 ? "–" : clock(d.sunset))), top(12));
        }
        return grid;
    }

    private String uvWord(int uv) {
        return getResources().getStringArray(R.array.uv_levels)[uv < 3 ? 0 : uv < 6 ? 1 : uv < 8 ? 2 : uv < 11 ? 3 : 4];
    }

    private boolean large() {
        return getResources().getConfiguration().fontScale >= 1.5f;
    }

    private View pair(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setBaselineAligned(false);
        if (large()) {
            r.setOrientation(LinearLayout.VERTICAL);
            r.addView(a, top(0));
            r.addView(b, top(12));
            return r;
        }
        r.addView(a, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -1, 1);
        l.setMarginStart(dp(12));
        r.addView(b, l);
        return r;
    }

    private View tile(String label, String value) {
        LinearLayout l = Ui.card(this);
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        l.addView(Ui.label(this, label));
        TextView t = Ui.figure(this, value, 22);
        t.setMaxLines(2);
        l.addView(t, top(6));
        return l;
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Ui.copy(this, url);
        }
    }

    // Sheets

    private void daySheet(Forecast f, int i) {
        Forecast.Day d = f.days.get(i);
        List<Forecast.Hour> hours = new ArrayList<>();
        for (Forecast.Hour h : f.hours) if (h.day == i) hours.add(h);
        Sheet s = new Sheet(this, capital(format("EEEEMMMd", d.time + 43200)));
        s.text(getString(WORDS[Math.max(0, Math.min(WORDS.length - 1, d.words))]) + "  ·  "
                + getString(R.string.high_low, degrees(d.high), degrees(d.low)));
        if (!hours.isEmpty()) s.view(strip(hours));
        List<String> lines = new ArrayList<>();
        if (d.wind != Forecast.NONE) {
            String from = d.point == Forecast.NONE ? "" : ", " + getString(R.string.from_within, getResources().getStringArray(R.array.points)[d.point]);
            lines.add(getString(R.string.day_wind, d.wind + " " + windUnit() + from,
                    d.gust == Forecast.NONE ? "–" : d.gust + " " + windUnit()));
        }
        lines.add(getString(R.string.day_rain, d.chance == Forecast.NONE ? "–" : d.chance + "%",
                decimal(d.water) + " " + rainUnit()));
        if (d.uv != Forecast.NONE) lines.add(getString(R.string.uv) + ": " + d.uv + " " + uvWord(d.uv));
        if (d.polar != 0) lines.add(getString(d.polar == 1 ? R.string.polar_night : R.string.midnight_sun));
        else if (d.sunrise != 0 && d.sunset != 0) {
            lines.add(getString(R.string.sunrise) + " " + clock(d.sunrise) + "  ·  " + getString(R.string.sunset) + " " + clock(d.sunset));
        }
        show(s.text(String.join("\n", lines)));
    }

    private void placesSheet() {
        if (places.isEmpty()) {
            searchSheet("");
            return;
        }
        Sheet s = new Sheet(this, getString(R.string.places));
        for (int i = 0; i < places.size(); i++) {
            int k = i;
            Place p = places.get(i);
            LinearLayout row = Ui.row(this, 0, name(p), p.gps ? "" : p.region, v -> {
                s.dismiss();
                select(k);
            });
            row.setSelected(i == chosen);
            if (i == chosen) {
                ((TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(0)).setTextColor(color(ar.fran.bloody.R.color.accent));
            }
            if (i > 0) {
                row.addView(Ui.iconButton(this, R.drawable.ic_up, getString(R.string.move_up, name(p)), false, v -> {
                    s.dismiss();
                    move(k);
                    placesSheet();
                }));
            }
            row.addView(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_delete, getString(R.string.remove_named, name(p)), false, v -> {
                s.dismiss();
                confirmRemove(p);
            }));
            row.setPadding(dp(16), dp(6), dp(4), dp(6));
            s.item(row);
        }
        boolean hasGps = false;
        for (Place p : places) hasGps |= p.gps;
        s.primary(getString(R.string.add_city), () -> searchSheet(""));
        if (!hasGps) s.secondary(getString(R.string.use_location), this::useLocation);
        show(s);
    }

    private void move(int i) {
        Place current = place();
        java.util.Collections.swap(places, i, i - 1);
        chosen = places.indexOf(current);
        savePlaces();
        renderAll();
    }

    private void confirmRemove(Place p) {
        show(new Sheet(this, getString(R.string.remove_ask, name(p))).primary(getString(R.string.remove), () -> remove(p)));
    }

    private void remove(Place p) {
        int i = places.indexOf(p);
        if (i < 0) return;
        Place current = place();
        places.remove(i);
        if (current == p) {
            chosen = Math.max(0, Math.min(i, places.size() - 1));
            saved = null;
            view = null;
            forecast = null;
            failure = FINE;
            fetching = null;
            locator.stop();
        } else {
            chosen = places.indexOf(current);
        }
        savePlaces();
        DISK.execute(() -> store.forget(p));
        renderAll();
        if (current == p) reload();
    }

    /** Adds the place, or goes to it if it was saved already. */
    private void add(Place p) {
        int at = -1;
        for (int i = 0; i < places.size(); i++) {
            Place q = places.get(i);
            if (q.gps == p.gps && (p.gps || q.lat.equals(p.lat) && q.lon.equals(p.lon))) at = i;
        }
        if (at < 0) {
            if (places.size() >= 20) {
                show(new Sheet(this, getString(R.string.places_full)));
                return;
            }
            places.add(p);
            at = places.size() - 1;
        } else {
            places.set(at, p);
        }
        chosen = at;
        savePlaces();
        saved = null;
        view = null;
        forecast = null;
        failure = FINE;
        fetching = null;
        renderAll();
        scroll.scrollTo(0, 0);
        reload();
    }

    private void searchSheet(String typed) {
        Sheet s = new Sheet(this, getString(R.string.search_city));
        android.widget.EditText field = Ui.field(new android.widget.EditText(this));
        field.setSingleLine();
        field.setText(typed);
        field.setSelection(typed.length());
        searching = field;
        field.setHint(R.string.city_hint);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        field.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(80)});
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        int[] asked = {0};
        Runnable search = () -> {
            String name = field.getText().toString().trim();
            results.removeAllViews();
            int mine = ++asked[0];
            if (name.length() < 2) {
                results.addView(Ui.detail(this, getString(R.string.type_more)));
                return;
            }
            results.addView(Ui.detail(this, getString(R.string.searching)));
            String language = getResources().getConfiguration().getLocales().get(0).getLanguage();
            String url = Net.searchUrl(name, language.equals("es") || language.equals("pt") ? language : "en");
            NET.execute(() -> {
                List<Place> found = null;
                int problem = R.string.broken_search;
                try {
                    String text = Core.run(Core.SEARCH, Net.get(url));
                    if (text != null) found = Place.results(text);
                } catch (Net.Failed e) {
                    if (e.offline) problem = R.string.offline_search;
                }
                List<Place> list = found;
                int message = problem;
                MAIN.post(() -> {
                    if (mine != asked[0] || isDestroyed()) return;
                    results.removeAllViews();
                    if (list == null || list.isEmpty()) {
                        results.addView(Ui.detail(this, getString(list == null ? message : R.string.no_city)));
                        return;
                    }
                    for (Place p : list) {
                        LinearLayout row = Ui.row(this, 0, p.name, p.region, v -> {
                            s.dismiss();
                            add(p);
                        });
                        row.setPadding(0, dp(10), 0, dp(10));
                        results.addView(row);
                    }
                });
            });
        };
        field.setOnEditorActionListener((v, action, event) -> {
            if (event != null && event.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
            search.run();
            return true;
        });
        field.requestFocus();
        TextView go = Ui.primary(this, getString(ar.fran.bloody.R.string.search), v -> search.run());
        show(s.view(field).view(go).view(results).keyboard().onClose(() -> {
            asked[0]++;
            if (searching == field) searching = null;
        }));
    }

    private boolean allowed() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void useLocation() {
        if (allowed()) findMe();
        else requestPermissions(new String[] {Manifest.permission.ACCESS_COARSE_LOCATION}, ASK_LOCATION);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != ASK_LOCATION || results.length == 0) return;
        if (results[0] == PackageManager.PERMISSION_GRANTED) {
            findMe();
        } else {
            Sheet s = new Sheet(this, getString(R.string.no_permission))
                    .text(getString(R.string.no_permission_text))
                    .primary(getString(R.string.search_city), () -> searchSheet(""));
            // Refused for good: only the system settings can allow it.
            if (!shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                s.secondary(getString(R.string.open_settings), () -> startActivity(new Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
            }
            show(s);
        }
    }

    private Place gpsPlace(double lat, double lon) {
        return new Place(Place.coordinate(lat), Place.coordinate(lon), true, "GPS", "");
    }

    private void findMe() {
        if (locator.off()) {
            locationFailed(R.string.location_off);
            return;
        }
        boolean[] answered = {false};
        locating = new Sheet(this, getString(R.string.finding)).onClose(() -> {
            if (!answered[0]) locator.stop();
            locating = null;
        });
        show(locating);
        locator.find(where -> {
            answered[0] = true;
            if (locating != null) locating.dismiss();
            if (where == null) locationFailed(R.string.location_unknown);
            else add(gpsPlace(where.getLatitude(), where.getLongitude()));
        });
    }

    private void locationFailed(int why) {
        show(new Sheet(this, getString(why)).primary(getString(R.string.search_city), () -> searchSheet("")));
    }

    private void settingsSheet() {
        String version = "";
        try {
            version = " " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) { /* our own package always exists */ }
        show(new Sheet(this, getString(R.string.app_name) + version)
                .view(Ui.label(this, getString(R.string.temperature)))
                .view(Ui.segments(this, new CharSequence[] {"°C", "°F"}, unit(0), i -> setUnit(0, i)))
                .view(Ui.label(this, getString(R.string.wind_speed)))
                .view(Ui.segments(this, new CharSequence[] {getString(R.string.kmh), getString(R.string.mph),
                        getString(R.string.ms)}, unit(1), i -> setUnit(1, i)))
                .view(Ui.label(this, getString(R.string.rain_amount)))
                .view(Ui.segments(this, new CharSequence[] {getString(R.string.mm), getString(R.string.inch)}, unit(2),
                        i -> setUnit(2, i)))
                .view(Ui.label(this, getString(ar.fran.bloody.R.string.b_theme)))
                .view(ar.fran.bloody.Look.options(this))
                .view(Ui.label(this, getString(ar.fran.bloody.R.string.b_language)))
                .view(ar.fran.bloody.Lang.options(this))
                .view(Ui.label(this, getString(ar.fran.bloody.R.string.about)))
                .text(getString(ar.fran.bloody.R.string.about_by) + "\n\n" + getString(ar.fran.bloody.R.string.about_suite)
                        + "\n\n" + getString(R.string.credit_long))
                // In the scrolling part: on a small screen, buttons fixed below would leave no room for the settings.
                .view(Ui.secondary(this, getString(R.string.credit), v -> open("https://open-meteo.com/")))
                .view(Ui.secondary(this, getString(ar.fran.bloody.R.string.about_github),
                        v -> open("https://github.com/Pakvothe/bloody-fran-suite"))));
    }
}
