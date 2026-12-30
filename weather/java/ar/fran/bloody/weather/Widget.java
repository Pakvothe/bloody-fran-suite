package ar.fran.bloody.weather;

import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;
import ar.fran.bloody.Look;
import java.util.List;

/**
 * The place chosen in the app, on the home screen. While a widget exists, one job an hour, run by the system when it
 * suits the phone, asks for the forecast and draws it. The job is born with the first widget and goes with the last
 * one: without widgets nothing of this ever runs.
 */
public final class Widget extends AppWidgetProvider {
    private static final int JOB = 1;
    private static final long HOUR = 60 * 60 * 1000L;
    /** A little less than the period: what the app has just fetched is not asked for again. */
    private static final long STALE = 45 * 60 * 1000L;

    /** Never on the main thread: it reads files and wakes the core. */
    static void refresh(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        // Some phones have no widgets at all.
        if (m == null) return;
        int[] ids = m.getAppWidgetIds(new ComponentName(c, Widget.class));
        if (ids.length == 0) return;
        Store store = new Store(c.getFilesDir());
        Place p = place(c, store);
        Store.Saved saved = p == null ? null : store.forecast(p);
        Forecast f = saved == null ? null : Forecast.parse(Core.run(Core.VIEW,
                System.currentTimeMillis() / 1000 + " " + Say.units(prefs(c)) + "\n" + saved.record));
        for (int id : ids) m.updateAppWidget(id, views(c, m.getAppWidgetOptions(id), p, saved, f));
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("app", 0);
    }

    private static Place place(Context c, Store store) {
        List<Place> places = store.places();
        return places.isEmpty() ? null : places.get(Math.max(0, Math.min(prefs(c).getInt("chosen", 0), places.size() - 1)));
    }

    /** Asks for a new forecast if the saved one is old. "My location" stays where the app last found it. */
    private static void fetch(Context c) {
        Store store = new Store(c.getFilesDir());
        Place p = place(c, store);
        if (p == null) return;
        Store.Saved saved = store.forecast(p);
        long age = saved == null ? Long.MAX_VALUE : System.currentTimeMillis() - saved.fetched;
        if (age >= 0 && age < STALE) return;
        try {
            String record = Core.run(Core.FORECAST, Net.get(Net.forecastUrl(p)));
            if (record != null) store.saveForecast(p, System.currentTimeMillis(), record);
        } catch (Net.Failed later) {
            // The saved forecast also has the hours to come: it is drawn, saying how old it is.
        }
    }

    /** Colors to set by hand when the app's theme is not the phone's; null when the resources already follow it. */
    private static Context themed(Context c) {
        int theme = Look.get(c);
        if (theme == Look.AUTO) return null;
        Configuration own = new Configuration(c.getResources().getConfiguration());
        own.uiMode = own.uiMode & ~Configuration.UI_MODE_NIGHT_MASK
                | (theme == Look.DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return c.createConfigurationContext(own);
    }

    private static RemoteViews views(Context c, Bundle size, Place p, Store.Saved saved, Forecast f) {
        // As it is with the phone upright. Zero: the home screen does not say.
        int height = size.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
        float text = c.getResources().getConfiguration().fontScale;
        int width = size.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
        boolean tight = height > 0 && height < 90 + 44 * text;
        // Side by side only where there is room for the words beside the temperature.
        boolean low = tight && width >= 130 + 80 * text;
        Context themed = themed(c);
        // Another layout id makes the home screen inflate it anew, so colors set by hand do not outlive their theme.
        RemoteViews v = new RemoteViews(c.getPackageName(), themed == null ? (low ? R.layout.widget_low : R.layout.widget)
                : low ? R.layout.widget_low_fixed : R.layout.widget_fixed);
        if (themed != null) {
            v.setInt(R.id.background, "setColorFilter", themed.getColor(R.color.bg));
            v.setInt(R.id.sky, "setColorFilter", themed.getColor(R.color.text));
            v.setTextColor(R.id.temperature, themed.getColor(R.color.text));
            v.setTextColor(R.id.rain, themed.getColor(R.color.text));
            v.setTextColor(R.id.message, themed.getColor(R.color.text));
            v.setTextColor(R.id.place, themed.getColor(R.color.text_dim));
            v.setTextColor(R.id.detail, themed.getColor(R.color.text_dim));
        }
        v.setOnClickPendingIntent(R.id.widget, PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE));
        boolean told = f != null && f.today != null;
        v.setViewVisibility(R.id.weather, told ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.message, told ? View.GONE : View.VISIBLE);
        if (!told) {
            v.setTextViewText(R.id.message, c.getString(p == null ? R.string.welcome : f == null ? R.string.widget_waiting : R.string.too_old));
            return v;
        }
        Say say = new Say(c);
        String name = p.gps ? c.getString(R.string.my_location) : p.name, degrees = degrees(f.temp), rain = say.rain(f);
        long age = System.currentTimeMillis() - saved.fetched;
        String detail = age > 2 * HOUR ? c.getString(R.string.updated, say.ago(age))
                : f.today.high == Forecast.NONE || f.today.low == Forecast.NONE ? say.sky(f.words)
                : c.getString(R.string.high_low, degrees(f.today.high), degrees(f.today.low));
        v.setImageViewBitmap(R.id.sky, Glyphs.picture(f.icon, f.isDay == 0,
                Math.round((low ? 40 : 56) * c.getResources().getDisplayMetrics().density)));
        v.setTextViewText(R.id.temperature, degrees);
        v.setTextViewText(R.id.place, name);
        v.setTextViewText(R.id.rain, rain);
        v.setTextViewText(R.id.detail, detail);
        // In the smallest size very large letters would leave no room for the temperature.
        if (tight && !low) v.setTextViewTextSize(R.id.rain, TypedValue.COMPLEX_UNIT_DIP, 15 * Math.min(text, 1.2f));
        else v.setTextViewTextSize(R.id.rain, TypedValue.COMPLEX_UNIT_SP, 15);
        v.setViewVisibility(R.id.place, tight && !low ? View.GONE : View.VISIBLE);
        v.setViewVisibility(R.id.detail, height > 0 && height < (low ? 28 + 58 * text : 90 + 66 * text) ? View.GONE : View.VISIBLE);
        v.setContentDescription(R.id.widget, name + ", " + degrees + ", " + say.sky(f.words) + ", " + rain + ", " + detail);
        return v;
    }

    private static String degrees(int v) {
        return v == Forecast.NONE ? "–" : v + "°";
    }

    /** After a restart of the phone too: the system asks for an update then, and the job does not outlive it. */
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(JOB) == null) {
            jobs.schedule(new JobInfo.Builder(JOB, new ComponentName(c, Hourly.class)).setPeriodic(HOUR).build());
        }
        draw(c);
    }

    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle size) {
        draw(c);
    }

    @Override public void onDisabled(Context c) {
        c.getSystemService(JobScheduler.class).cancel(JOB);
    }

    private void draw(Context c) {
        PendingResult wait = goAsync();
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                refresh(app);
            } finally {
                wait.finish();
            }
        }).start();
    }

    /** The hourly job. */
    public static final class Hourly extends JobService {
        @Override public boolean onStartJob(JobParameters job) {
            Context app = getApplicationContext();
            new Thread(() -> {
                try {
                    fetch(app);
                    refresh(app);
                } finally {
                    jobFinished(job, false);
                }
            }).start();
            return true;
        }

        /** It has its next hour anyway. */
        @Override public boolean onStopJob(JobParameters job) { return false; }
    }
}
