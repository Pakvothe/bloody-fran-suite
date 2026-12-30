package ar.fran.bloody.weather;

import java.util.ArrayList;
import java.util.List;

/** A saved place. Coordinates have two decimals, about a kilometre, which is all that ever leaves the phone. */
final class Place {
    final String lat, lon, name, region;
    final boolean gps;

    Place(String lat, String lon, boolean gps, String name, String region) {
        this.lat = lat;
        this.lon = lon;
        this.gps = gps;
        this.name = name;
        this.region = region;
    }

    /** The file that keeps its forecast. */
    String key() { return gps ? "gps" : lat + "_" + lon; }

    String line() { return lat + '\t' + lon + '\t' + (gps ? '1' : '0') + '\t' + name + '\t' + region + '\n'; }

    static String lines(List<Place> places) {
        StringBuilder s = new StringBuilder();
        for (Place p : places) s.append(p.line());
        return s.toString();
    }

    /** What the core's op 3 gives back. */
    static List<Place> parse(String clean) {
        List<Place> out = new ArrayList<>();
        if (clean == null) return out;
        for (String line : clean.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length == 5) out.add(new Place(f[0], f[1], f[2].equals("1"), f[3], f[4]));
        }
        return out;
    }

    /** What the core's op 2 gives back. */
    static List<Place> results(String found) {
        List<Place> out = new ArrayList<>();
        for (String line : found.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length == 4) out.add(new Place(f[0], f[1], false, f[2], f[3]));
        }
        return out;
    }

    static String coordinate(double v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }
}
