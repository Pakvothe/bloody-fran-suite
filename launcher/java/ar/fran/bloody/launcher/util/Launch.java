package ar.fran.bloody.launcher.util;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.Settings;

/** Intents to the outside. Each one answers whether something took it. */
public final class Launch {
    private Launch() {}

    public static boolean start(Context c, Intent i) {
        try {
            c.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    public static boolean settings(Context c, String action) {
        return start(c, new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    public static boolean pkg(Context c, String pkg) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
        return i != null && start(c, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** The alarms of whichever clock app answers. */
    public static boolean alarms(Context c) {
        if (settings(c, AlarmClock.ACTION_SHOW_ALARMS)) return true;
        // Some clocks (Samsung) do not answer SHOW_ALARMS: open the app that answers "set an alarm".
        android.content.pm.ResolveInfo ri = c.getPackageManager().resolveActivity(new Intent(AlarmClock.ACTION_SET_ALARM), 0);
        return ri != null && ri.activityInfo != null && pkg(c, ri.activityInfo.packageName);
    }

    /** The calendar on today; if nothing takes that address, the calendar app. */
    public static boolean calendar(Context c) {
        Uri today = Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis());
        if (start(c, new Intent(Intent.ACTION_VIEW, today).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return true;
        return start(c, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    public static boolean systemSettings(Context c) {
        return settings(c, Settings.ACTION_SETTINGS);
    }
}
