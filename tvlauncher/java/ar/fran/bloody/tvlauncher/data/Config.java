package ar.fran.bloody.tvlauncher.data;

import java.util.ArrayList;
import java.util.List;

/** Settings, favorites and last app. Small, versioned and never discarded: if the format changes, it is migrated. */
public final class Config {
    public static final int THEME_AUTO = 0, THEME_DARK = 1, THEME_LIGHT = 2;
    public static final int SECONDS_NUMBER = 0, SECONDS_LINE = 1, SECONDS_OFF = 2;
    public static final int HOUR_SYSTEM = 0, HOUR_24 = 1, HOUR_12 = 2;
    /** One red glow, as in the rest of the family; the colors of the hour with two orbs that move; the same, still. */
    public static final int BG_BLOODY = 0, BG_ORBS = 1, BG_STILL = 2, BACKGROUNDS = 3;
    public static final int[] AMBIENT_SECONDS = {8, 15, 30, 60};
    public static final int LANG_SYSTEM = 0, LANG_ES = 1, LANG_EN = 2, LANG_PT = 3;
    public static final String[] LANG_TAGS = {"", "es", "en", "pt"};

    public int theme = THEME_AUTO;
    public int seconds = SECONDS_NUMBER;
    public int background = BG_BLOODY;
    /** Index into AMBIENT_SECONDS. */
    public int ambient = 0;
    public int hourFormat = HOUR_SYSTEM;
    public boolean oledProtection = true;
    public boolean showNowPlaying = false;
    /** "package/class" components, in order. Empty + favoritesInitialized=false = first start. */
    public final List<String> favorites = new ArrayList<>();
    public boolean favoritesInitialized;
    public String lastApp = "";
    /** LANG_*: System or a fixed language for the app. */
    public int language = LANG_SYSTEM;

    /** Copy to persist from the I/O thread while the main thread keeps using its own. */
    public Config copy() {
        Config c = new Config();
        c.theme = theme;
        c.seconds = seconds;
        c.background = background;
        c.ambient = ambient;
        c.hourFormat = hourFormat;
        c.oledProtection = oledProtection;
        c.showNowPlaying = showNowPlaying;
        c.favorites.addAll(favorites);
        c.favoritesInitialized = favoritesInitialized;
        c.lastApp = lastApp;
        c.language = language;
        return c;
    }

    public int ambientSeconds() {
        return AMBIENT_SECONDS[Math.max(0, Math.min(ambient, AMBIENT_SECONDS.length - 1))];
    }
}
