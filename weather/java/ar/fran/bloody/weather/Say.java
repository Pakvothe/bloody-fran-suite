package ar.fran.bloody.weather;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.text.format.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

/** A forecast in words, for the screen and for the widget. Times are the place's, not the phone's. One thread each. */
final class Say {
    private static final int[] WORDS = {R.string.sky_clear, R.string.sky_mostly_clear, R.string.sky_partly,
            R.string.sky_cloudy, R.string.sky_fog, R.string.sky_drizzle, R.string.sky_freezing_drizzle,
            R.string.sky_light_rain, R.string.sky_rain, R.string.sky_heavy_rain, R.string.sky_freezing_rain,
            R.string.sky_light_snow, R.string.sky_snow, R.string.sky_heavy_snow, R.string.sky_showers,
            R.string.sky_heavy_showers, R.string.sky_snow_showers, R.string.sky_storm, R.string.sky_hail,
            R.string.sky_unknown};

    private final Context c;

    Say(Context c) { this.c = c; }

    static String units(SharedPreferences prefs) {
        String u = prefs.getString("units", null);
        if (u != null) return u;
        u = Core.run(Core.UNITS, Resources.getSystem().getConfiguration().getLocales().get(0).getCountry());
        return u == null ? "0 0 0" : u;
    }

    String sky(int words) {
        return c.getString(WORDS[Math.max(0, Math.min(WORDS.length - 1, words))]);
    }

    /** Formatters of the zone and language in use: finding a pattern and a zone is slow, and hours are many. */
    private final Map<String, SimpleDateFormat> formats = new HashMap<>();
    private String formatsFor;

    private static TimeZone zone(Forecast forecast) {
        if (forecast == null) return TimeZone.getDefault();
        TimeZone z = TimeZone.getTimeZone(forecast.zone);
        // An unknown name answers GMT: then the offset the service gave.
        return z.getID().equals(forecast.zone) ? z : new SimpleTimeZone(forecast.offset * 1000, "place");
    }

    String format(Forecast forecast, String skeleton, long seconds) {
        Locale l = c.getResources().getConfiguration().getLocales().get(0);
        String now = l + " " + (forecast == null ? "" : forecast.zone + " " + forecast.offset);
        if (!now.equals(formatsFor)) {
            formats.clear();
            formatsFor = now;
        }
        SimpleDateFormat f = formats.get(skeleton);
        if (f == null) {
            f = new SimpleDateFormat(DateFormat.getBestDateTimePattern(l, skeleton), l);
            f.setTimeZone(zone(forecast));
            formats.put(skeleton, f);
        }
        return f.format(new Date(seconds * 1000));
    }

    String clock(Forecast f, long seconds) {
        return format(f, DateFormat.is24HourFormat(c) ? "Hm" : "hm", seconds);
    }

    String day(Forecast f, long seconds) {
        return format(f, "yyyyMMdd", seconds);
    }

    /** A moment of the next rain, saying so if it is not today. */
    private String moment(Forecast f, long seconds) {
        long now = System.currentTimeMillis() / 1000;
        return day(f, seconds).equals(day(f, now)) ? clock(f, seconds) : c.getString(R.string.tomorrow_at, clock(f, seconds));
    }

    /** The next rain, in words. */
    String rain(Forecast f) {
        switch (f.rain) {
            case 1: return c.getString(R.string.rain_from, moment(f, f.rainTime));
            case 2: return c.getString(R.string.rain_until, moment(f, f.rainTime));
            case 3: return c.getString(R.string.rain_now);
            case 4: return c.getString(R.string.snow_from, moment(f, f.rainTime));
            case 5: return c.getString(R.string.snow_until, moment(f, f.rainTime));
            case 6: return c.getString(R.string.snow_now);
            case 7: return c.getString(R.string.rain_soon);
            case 8: return c.getString(R.string.snow_soon);
            default: return c.getString(R.string.rain_none);
        }
    }

    String ago(long millis) {
        long minutes = Math.max(0, millis / 60_000);
        if (minutes < 1) return c.getString(R.string.just_now);
        if (minutes < 60) return c.getResources().getQuantityString(R.plurals.minutes_ago, (int) minutes, (int) minutes);
        long hours = minutes / 60;
        if (hours < 48) return c.getResources().getQuantityString(R.plurals.hours_ago, (int) hours, (int) hours);
        int days = (int) (hours / 24);
        return c.getResources().getQuantityString(R.plurals.days_ago, days, days);
    }
}
