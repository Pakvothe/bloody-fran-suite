package ar.fran.bloody.messages;

import android.content.Context;
import android.content.SharedPreferences;

/** The few choices of the app. */
final class Settings {
    private Settings() {}

    static SharedPreferences of(Context c) {
        return c.getSharedPreferences("settings", 0);
    }

    /** Delivery reports: off until asked for, as some carriers charge for them. */
    static boolean reports(Context c) {
        return of(c).getBoolean("reports", false);
    }
}
