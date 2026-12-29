package ar.fran.bloody.reader;

import android.content.Context;
import android.content.SharedPreferences;

/** How the reader likes to read, the same for every book. */
final class Prefs {
    static final int SERIF = 0, SANS = 1;
    static final int PAGE_APP = 0, PAGE_LIGHT = 1, PAGE_SEPIA = 2, PAGE_DARK = 3;
    static final int MIN_SIZE = 12, MAX_SIZE = 40;

    final SharedPreferences p;

    Prefs(Context c) { p = c.getSharedPreferences("reader", 0); }

    int font() { return p.getInt("font", SERIF); }
    int size() { return p.getInt("size", 19); }
    int margins() { return p.getInt("margins", 1); }
    int spacing() { return p.getInt("spacing", 1); }
    boolean justify() { return p.getBoolean("justify", true); }
    int page() { return p.getInt("page", PAGE_APP); }
    boolean volumeKeys() { return p.getBoolean("volume", true); }
    boolean edgeBrightness() { return p.getBoolean("edge", true); }
    /** Of the window, from 0 to 1; negative follows the phone. */
    float brightness() { return p.getFloat("brightness", -1); }

    void set(String key, int v) { p.edit().putInt(key, v).apply(); }
    void set(String key, boolean v) { p.edit().putBoolean(key, v).apply(); }
    void brightness(float v) { p.edit().putFloat("brightness", v).apply(); }

    /** The book open now, to come back to it when the app starts again; null when the library was left in front. */
    String reading() { return p.getString("reading", null); }
    void reading(String id) { p.edit().putString("reading", id).apply(); }

    /** Set while a PDF page is drawn: if it is still set at the next start, drawing it crashed the app. */
    String rendering() { return p.getString("rendering", null); }
    void rendering(String id) { p.edit().putString("rendering", id).commit(); }
    void rendered() { p.edit().remove("rendering").apply(); }
}
