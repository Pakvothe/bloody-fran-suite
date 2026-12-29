package ar.fran.bloody.phone;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import android.widget.Toast;
import ar.fran.bloody.Sheet;
import java.util.ArrayList;
import java.util.List;

/**
 * Placing calls. Plain Java on purpose: an emergency call must go out with the core missing, without permissions, and
 * whatever else is broken.
 */
final class Dial {
    private static String last;
    private static long lastAt;

    private Dial() {}

    static boolean isDefault(Context c) {
        try {
            RoleManager r = c.getSystemService(RoleManager.class);
            return r != null && r.isRoleHeld(RoleManager.ROLE_DIALER);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean has(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean isEmergency(Context c, String number) {
        try {
            return c.getSystemService(TelephonyManager.class).isEmergencyNumber(number);
        } catch (RuntimeException e) {
            try {
                return PhoneNumberUtils.isEmergencyNumber(number);
            } catch (RuntimeException ignored) {
                return false;
            }
        }
    }

    /** Calls with the SIM the phone is set to use; if it is set to ask, the call screen asks. */
    static void call(Context c, String number) { call(c, number, null); }

    static void call(Context c, String number, PhoneAccountHandle sim) {
        if (number == null || number.trim().isEmpty()) return;
        // A double tap must not place two calls.
        long now = SystemClock.elapsedRealtime();
        if (number.equals(last) && now - lastAt < 1000) return;
        last = number;
        lastAt = now;
        // Before anything else: no chooser, no rules of ours.
        if (isEmergency(c, number)) {
            if (!isDefault(c) || !place(c, number, null)) systemDialer(c, number);
            return;
        }
        String secret = Rules.secretCode(number);
        if (secret != null && isDefault(c)) {
            try {
                c.getSystemService(TelephonyManager.class).sendDialerSpecialCode(secret);
                return;
            } catch (RuntimeException ignored) { /* placed like any number below */ }
        }
        if (!place(c, number, sim)) systemDialer(c, number);
    }

    private static boolean place(Context c, String number, PhoneAccountHandle sim) {
        if (!has(c, Manifest.permission.CALL_PHONE)) return false;
        try {
            Bundle extras = new Bundle();
            if (sim != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim);
            // fromParts keeps # and pauses, which a parsed string would lose.
            c.getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", number, null), extras);
            return true;
        } catch (RuntimeException e) {
            android.util.Log.e("phone", "placeCall", e);
            return false;
        }
    }

    /** The dialer that came with the phone, with the number written. */
    private static void systemDialer(Context c, String number) {
        Intent i = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String system = null;
        try {
            system = c.getSystemService(TelecomManager.class).getSystemDialerPackage();
        } catch (RuntimeException ignored) { /* any dialer then */ }
        try {
            if (system != null && !system.equals(c.getPackageName())) {
                c.startActivity(new Intent(i).setPackage(system));
                return;
            }
        } catch (RuntimeException ignored) { /* disabled or gone */ }
        try {
            // Never back to ourselves: it would only show our own keypad again.
            c.startActivity(Intent.createChooser(i, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                    new android.content.ComponentName[] {new android.content.ComponentName(c, MainActivity.class)})
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Toast.makeText(c, R.string.cannot_call, Toast.LENGTH_LONG).show();
        }
    }

    static void voicemail(Context c) {
        try {
            c.getSystemService(TelecomManager.class).placeCall(Uri.fromParts("voicemail", "", null), new Bundle());
        } catch (RuntimeException e) {
            Toast.makeText(c, R.string.cannot_call, Toast.LENGTH_LONG).show();
        }
    }

    /** The SIMs (and other accounts) that can call. Empty without permission. */
    static List<PhoneAccountHandle> sims(Context c) {
        try {
            return c.getSystemService(TelecomManager.class).getCallCapablePhoneAccounts();
        } catch (RuntimeException e) {
            return new ArrayList<>();
        }
    }

    static String simName(Context c, PhoneAccountHandle h) {
        try {
            PhoneAccount a = c.getSystemService(TelecomManager.class).getPhoneAccount(h);
            if (a != null && a.getLabel() != null) return a.getLabel().toString();
        } catch (RuntimeException ignored) { /* an account without a name */ }
        return "SIM";
    }

    /** Lets choose the SIM for one call; with only one, or for an emergency, calls at once. */
    static void choose(Activity a, String number) {
        List<PhoneAccountHandle> sims = sims(a);
        if (sims.size() < 2 || isEmergency(a, number)) {
            call(a, number);
            return;
        }
        Sheet s = new Sheet(a, a.getString(R.string.choose_sim));
        for (PhoneAccountHandle h : sims) s.row(R.drawable.ic_call, simName(a, h), null, () -> call(a, number, h));
        s.show();
    }

    static void message(Context c, String number) {
        start(c, new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)));
    }

    /** Starts another app, or says that there is none. */
    static void start(Context c, Intent i) {
        try {
            c.startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(c, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }
}
