package ar.fran.bloody.phone;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract.PhoneLookup;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import java.util.Locale;

/** How a number is written on screen and who it belongs to. Nothing here throws: the raw number is good enough. */
final class Numbers {
    private Numbers() {}

    /** The country the SIM is from, which is what its contacts are written for, even abroad. */
    static String country(Context c) {
        try {
            TelephonyManager t = c.getSystemService(TelephonyManager.class);
            String iso = t.getSimCountryIso();
            if (iso == null || iso.isEmpty()) iso = t.getNetworkCountryIso();
            if (iso != null && !iso.isEmpty()) return iso.toUpperCase(Locale.ROOT);
        } catch (RuntimeException ignored) { /* a tablet or a broken modem: the language's country will do */ }
        return Locale.getDefault().getCountry();
    }

    static String format(String number, String country) {
        if (number == null || number.isEmpty()) return "";
        try {
            // Codes and numbers with pauses are shown as they are.
            for (int i = 0; i < number.length(); i++) {
                char x = number.charAt(i);
                if (x == '*' || x == '#' || x == ',' || x == ';') return number;
            }
            String f = PhoneNumberUtils.formatNumber(number, country);
            return f == null ? number : f;
        } catch (RuntimeException e) {
            return number;
        }
    }

    static final class Who {
        String name, label, photo, thumbnail;
        Uri contact;
    }

    /** The contact of a number, as the system matches it. Null without one, or without access to contacts. */
    static Who who(Context c, String number) {
        if (number == null || number.isEmpty()) return null;
        String[] columns = {PhoneLookup.DISPLAY_NAME, PhoneLookup.TYPE, PhoneLookup.LABEL, PhoneLookup.PHOTO_URI,
                PhoneLookup.PHOTO_THUMBNAIL_URI, PhoneLookup.CONTACT_ID, PhoneLookup.LOOKUP_KEY};
        try (Cursor r = c.getContentResolver().query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                columns, null, null, null)) {
            if (r == null || !r.moveToFirst() || r.getString(0) == null) return null;
            Who w = new Who();
            w.name = r.getString(0);
            w.label = label(c, r.getInt(1), r.getString(2));
            w.photo = r.getString(3);
            w.thumbnail = r.getString(4);
            w.contact = android.provider.ContactsContract.Contacts.getLookupUri(r.getLong(5), r.getString(6));
            return w;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "Mobile", "Work" or what the person typed. */
    static String label(Context c, int type, String custom) {
        if (type == 0 && (custom == null || custom.isEmpty())) return "";
        return android.provider.ContactsContract.CommonDataKinds.Phone.getTypeLabel(c.getResources(), type, custom).toString();
    }
}
