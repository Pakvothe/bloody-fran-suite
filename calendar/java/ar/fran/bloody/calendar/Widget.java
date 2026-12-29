package ar.fran.bloody.calendar;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.provider.CalendarContract;
import android.widget.RemoteViews;
import ar.fran.bloody.Look;
import java.time.LocalDate;

/**
 * Today's and the next events on the home screen. It is redrawn when the provider says the calendar changed, and by one
 * alarm that does not wake the phone, at the end of the next event or at midnight.
 */
public final class Widget extends AppWidgetProvider {
    private static final String REFRESH = "ar.fran.bloody.calendar.REFRESH", SOON = "ar.fran.bloody.calendar.SOON";

    private static int[] ids(Context c) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, Widget.class));
    }

    /** After the theme or the language was changed in the app, the widget is drawn again. */
    static void followTheme(Context c) {
        int theme = Look.get(c);
        String language = java.util.Locale.getDefault().toLanguageTag();
        if (Store.prefs(c).getInt("widget_theme", Look.AUTO) == theme
                && language.equals(Store.prefs(c).getString("widget_language", ""))) return;
        Store.prefs(c).edit().putInt("widget_theme", theme).putString("widget_language", language).apply();
        refresh(c);
    }

    /** Colors to set by hand when the app's theme is not the phone's; null when the resources already follow it. */
    static Context themed(Context c) {
        int theme = Look.get(c);
        if (theme == Look.AUTO) return null;
        Configuration cfg = new Configuration(c.getResources().getConfiguration());
        cfg.uiMode = cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK
                | (theme == Look.DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return c.createConfigurationContext(cfg);
    }

    static void refresh(Context c) {
        int[] ids = ids(c);
        if (ids.length == 0) return;
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int id : ids) m.updateAppWidget(id, views(c, id));
        m.notifyAppWidgetViewDataChanged(ids, R.id.list);
    }

    /**
     * Merges bursts: while a redraw is already pending nothing else is scheduled. The alarm does not wake the phone, so
     * changes made while it sleeps cost nothing until it is used.
     */
    static void refreshSoon(Context c) {
        Intent i = new Intent(c, Widget.class).setAction(SOON);
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT;
        if (PendingIntent.getBroadcast(c, 4, i, flags | PendingIntent.FLAG_NO_CREATE) != null) return;
        c.getSystemService(AlarmManager.class).set(AlarmManager.RTC, System.currentTimeMillis() + 5000,
                PendingIntent.getBroadcast(c, 4, i, flags));
    }

    private static RemoteViews views(Context c, int id) {
        Context themed = themed(c);
        // Another layout id makes the launcher inflate it anew, so colors set by hand do not outlive their theme.
        RemoteViews v = new RemoteViews(c.getPackageName(), themed == null ? R.layout.widget : R.layout.widget_fixed);
        if (themed != null) {
            v.setInt(R.id.background, "setColorFilter", themed.getColor(R.color.bg));
            v.setTextColor(R.id.date, themed.getColor(R.color.text));
            v.setTextColor(R.id.empty, themed.getColor(R.color.dim));
            v.setInt(R.id.add, "setColorFilter", themed.getColor(R.color.text));
        }
        long today = Fmt.today();
        v.setTextViewText(R.id.number, Integer.toString(LocalDate.ofEpochDay(today).getDayOfMonth()));
        v.setTextViewText(R.id.date, Fmt.weekdayMonth(today));
        Uri now = Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis());
        v.setOnClickPendingIntent(R.id.header, PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class)
                .setData(now).putExtra("agenda", true), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setOnClickPendingIntent(R.id.add, PendingIntent.getActivity(c, 1, new Intent(c, EditActivity.class),
                PendingIntent.FLAG_IMMUTABLE));
        Intent service = new Intent(c, WidgetList.class).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        service.setData(Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME)));
        v.setRemoteAdapter(R.id.list, service);
        v.setEmptyView(R.id.list, R.id.empty);
        v.setTextViewText(R.id.empty, c.getString(Store.canRead(c) ? R.string.no_upcoming : R.string.widget_no_access));
        v.setOnClickPendingIntent(R.id.empty, PendingIntent.getActivity(c, 2, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE));
        // Each row adds its event to this; it has to be mutable for that.
        int mutable = android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 3, new Intent(c, DetailActivity.class)
                .setAction(Intent.ACTION_VIEW), mutable | PendingIntent.FLAG_UPDATE_CURRENT));
        return v;
    }

    static Intent row(Event e) {
        return new Intent().setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end);
    }

    private static PendingIntent tick(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Widget.class).setAction(REFRESH), PendingIntent.FLAG_IMMUTABLE);
    }

    /** RTC, not RTC_WAKEUP: a screen nobody looks at can wait. */
    static void schedule(Context c, long at) {
        c.getSystemService(AlarmManager.class).set(AlarmManager.RTC, at, tick(c));
    }

    @Override public void onReceive(Context c, Intent i) {
        if (REFRESH.equals(i.getAction()) || SOON.equals(i.getAction())) refresh(c);
        else super.onReceive(c, i);
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        listen(c, true);
        refresh(c);
    }

    @Override public void onDisabled(Context c) {
        listen(c, false);
        c.getSystemService(AlarmManager.class).cancel(tick(c));
    }

    /** The broadcasts of calendar changes are only worth waking for while a widget exists. */
    private static void listen(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, Changes.class),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP);
    }
}
