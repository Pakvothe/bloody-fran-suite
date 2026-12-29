package ar.fran.bloody.alarm;

import android.icu.text.TimeZoneNames;
import android.icu.util.TimeZone;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The cities the system knows a time zone for, named in the phone's language. */
final class Cities {
    private Cities() {}

    private static TimeZoneNames names;
    private static Locale namesFor;

    static synchronized String name(String id) {
        Locale now = Locale.getDefault();
        if (!now.equals(namesFor)) {
            names = TimeZoneNames.getInstance(now);
            namesFor = now;
        }
        String n = names.getExemplarLocationName(id);
        return n != null ? n : id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
    }

    static String country(String id) {
        try {
            String region = TimeZone.getRegion(id);
            return region.length() == 2 ? new Locale("", region).getDisplayCountry() : "";
        } catch (IllegalArgumentException unknown) {
            return "";
        }
    }

    /** One id per city, without aliases. */
    static List<String> all() {
        List<String> out = new ArrayList<>();
        for (String id : TimeZone.getAvailableIDs(TimeZone.SystemTimeZoneType.CANONICAL_LOCATION, null, null)) {
            if (ZoneId.getAvailableZoneIds().contains(id)) out.add(id);
        }
        return out;
    }
}
