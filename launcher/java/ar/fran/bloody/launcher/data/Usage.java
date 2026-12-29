package ar.fran.bloody.launcher.data;

import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Process;

import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

/**
 * Screen time by package: the two full days before today, and today. Queried off the main thread: today when the home
 * screen comes back, the past days once a day since they no longer change.
 */
public final class Usage {
    public final Map<String, Long> week = new HashMap<>(), today = new HashMap<>();

    public static boolean granted(Context c) {
        AppOpsManager ops = c.getSystemService(AppOpsManager.class);
        if (ops == null) return false;
        int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    /** Null without the permission. {@code week}: the past days from an earlier query of the same day, or null. */
    public static Usage query(Context c, Map<String, Long> week) {
        try {
            if (!granted(c)) return null;
            UsageStatsManager usm = c.getSystemService(UsageStatsManager.class);
            if (usm == null) return null;
            long now = System.currentTimeMillis();
            Usage u = new Usage();
            if (week != null) u.week.putAll(week);
            long midnight = midnight(now);
            if (week == null) fill(usm.queryAndAggregateUsageStats(midnight - 2L * 86_400_000L, midnight), u.week);
            fill(usm.queryAndAggregateUsageStats(midnight, now), u.today);
            return u;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Today counts three times, so that what is used now moves up soon. */
    public long weight(AppEntry e) {
        if (e.profile) return 0;
        Long w = week.get(e.packageName()), t = today.get(e.packageName());
        return (w == null ? 0 : w) + 3 * (t == null ? 0 : t);
    }

    public static long midnight(long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static void fill(Map<String, UsageStats> src, Map<String, Long> out) {
        if (src == null) return;
        for (Map.Entry<String, UsageStats> e : src.entrySet()) {
            long t = e.getValue().getTotalTimeInForeground();
            if (t > 0) out.put(e.getKey(), t);
        }
    }
}
