package ar.fran.bloody.calendar;

import android.accounts.Account;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;
import ar.fran.bloody.Ui;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The accounts behind the calendars. Signing in and syncing are Android's: the app only asks for them, and says why
 * when they cannot happen. The account list comes from the calendar rows, so no permission for accounts is needed.
 */
final class Accounts {
    static final String GOOGLE = "com.google";
    /** Google's calendar sync is a package of its own, apart from their calendar app. */
    private static final String GOOGLE_SYNC = "com.google.android.syncadapters.calendar";

    private Accounts() {}

    private static Set<Account> synced(List<Store.Calendar> calendars) {
        Set<Account> out = new LinkedHashSet<>();
        for (Store.Calendar k : calendars) {
            if (!k.local() && !k.account.isEmpty() && !k.accountType.isEmpty()) {
                out.add(new Account(k.account, k.accountType));
            }
        }
        return out;
    }

    static void sync(Account a) {
        Bundle now = new Bundle();
        now.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true);
        now.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true);
        ContentResolver.requestSync(a, CalendarContract.AUTHORITY, now);
    }

    /** One sync of every account, asked for by hand. There is no periodic work of the app's own. */
    static void refresh(Context c, List<Store.Calendar> calendars) {
        Set<Account> accounts = synced(calendars);
        for (Account a : accounts) sync(a);
        Toast.makeText(c, accounts.isEmpty() ? R.string.nothing_to_sync : R.string.syncing, Toast.LENGTH_SHORT).show();
    }

    static void add(Activity a) {
        open(a, new Intent(Settings.ACTION_ADD_ACCOUNT).putExtra(Settings.EXTRA_ACCOUNT_TYPES, new String[] {GOOGLE}));
    }

    private static void open(Activity a, Intent i) {
        try {
            a.startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(a, R.string.open_settings_by_hand, Toast.LENGTH_LONG).show();
        }
    }

    static boolean googleSyncMissing(Context c) {
        try {
            return !c.getPackageManager().getApplicationInfo(GOOGLE_SYNC, 0).enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    /** Why changes would not arrive, in one line with a way to fix it; null when nothing stands in the way. */
    static View notice(Activity a, List<Store.Calendar> calendars) {
        Set<Account> accounts = synced(calendars);
        boolean google = false;
        for (Account k : accounts) google |= GOOGLE.equals(k.type);
        if (google && googleSyncMissing(a)) return line(a, R.string.no_google_sync, null);
        boolean off = !accounts.isEmpty() && !ContentResolver.getMasterSyncAutomatically();
        for (Account k : accounts) off |= !ContentResolver.getSyncAutomatically(k, CalendarContract.AUTHORITY);
        return off ? line(a, R.string.sync_off, v -> open(a, new Intent(Settings.ACTION_SYNC_SETTINGS))) : null;
    }

    private static View line(Activity a, int text, View.OnClickListener fix) {
        LinearLayout card = Form.card(a);
        LinearLayout row = Ui.row(a, R.drawable.b_info, a.getString(text), fix == null ? null : a.getString(R.string.open_settings), fix);
        card.addView(row);
        return card;
    }
}
