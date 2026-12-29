package ar.fran.bloody.messages;

import android.Manifest;
import android.content.Context;
import android.database.Cursor;
import android.os.Build;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import java.util.Collections;
import java.util.List;

/** Which SIM sends. Always a definite one when the phone says which there are. */
final class Sims {
    private Sims() {}

    static List<SubscriptionInfo> active(Context c) {
        if (!Store.can(c, Manifest.permission.READ_PHONE_STATE)) return Collections.emptyList();
        List<SubscriptionInfo> all = c.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoList();
        return all == null ? Collections.emptyList() : all;
    }

    private static boolean has(List<SubscriptionInfo> all, int sub) {
        for (SubscriptionInfo s : all) if (s.getSubscriptionId() == sub) return true;
        return false;
    }

    /**
     * The one chosen for these people, else the one that received their last message, else the system's, else -1 when
     * there are several and nothing says which: the screen asks.
     */
    static int choose(Context c, String key, long thread) {
        List<SubscriptionInfo> all = active(c);
        int fallback = SubscriptionManager.getDefaultSmsSubscriptionId();
        if (all.isEmpty()) return fallback;
        if (all.size() == 1) return all.get(0).getSubscriptionId();
        int chosen = c.getSharedPreferences("sims", 0).getInt(key, -1);
        if (has(all, chosen)) return chosen;
        if (thread >= 0) {
            try (Cursor q = Store.query(c, Store.SMS, new String[]{"sub_id"}, "thread_id=" + thread + " AND type=1", null,
                    "date DESC LIMIT 1")) {
                if (q != null && q.moveToFirst() && has(all, q.getInt(0))) return q.getInt(0);
            }
        }
        return has(all, fallback) ? fallback : -1;
    }

    /** For sending with no screen to ask on: never -1 while there is a SIM. */
    static int headless(Context c, String key, long thread) {
        int sub = choose(c, key, thread);
        List<SubscriptionInfo> all = active(c);
        return sub >= 0 || all.isEmpty() ? sub : all.get(0).getSubscriptionId();
    }

    static void remember(Context c, String key, int sub) {
        c.getSharedPreferences("sims", 0).edit().putInt(key, sub).apply();
    }

    static String label(Context c, int sub) {
        for (SubscriptionInfo s : active(c)) {
            if (s.getSubscriptionId() == sub) return "SIM " + (s.getSimSlotIndex() + 1);
        }
        return "SIM";
    }

    @SuppressWarnings("deprecation")
    static SmsManager manager(Context c, int sub) {
        if (sub < 0) return SmsManager.getDefault();
        return Build.VERSION.SDK_INT >= 31 ? c.getSystemService(SmsManager.class).createForSubscriptionId(sub)
                : SmsManager.getSmsManagerForSubscriptionId(sub);
    }
}
