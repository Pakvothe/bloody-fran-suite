package ar.fran.bloody.launcher.data;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Settings, favorites, hidden and renamed apps. Apps are named by {@link AppEntry#key}. */
public final class Config {
    public static final int BG_ORBS = 0, BG_WALLPAPER = 1, BG_WHITE = 2, BG_BLACK = 3, BG_BLOODY = 4, BACKGROUNDS = 5;
    public static final int HOUR_SYSTEM = 0, HOUR_24 = 1, HOUR_12 = 2;
    public static final int ROT_AUTO = 0, ROT_PORTRAIT = 1, ROT_LANDSCAPE = 2;
    /** Seconds without a touch until the clock takes the screen; 0 is off. */
    public static final int[] AMBIENT_SECONDS = {8, 15, 30, 60, 0};
    /** How the favorites got there: nothing yet, the built-in starting list (usage may replace it), or the owner's. */
    public static final int FAV_NONE = 0, FAV_DEFAULT = 1, FAV_OWN = 2;

    public int background = BG_ORBS;
    public boolean icons = true;
    /** The background follows the time of day; otherwise it stays at dusk. */
    public boolean followPhase = true;
    public boolean nowPlaying = true;
    /** Favorites stay where the owner put them instead of moving with use. */
    public boolean manualOrder;
    public int hourFormat = HOUR_SYSTEM;
    public int ambient = 0;
    public int rotation = ROT_AUTO;
    /** Bottom first: the first one sits next to the thumb. */
    public final List<String> favorites = new ArrayList<>();
    public int favoritesState = FAV_NONE;
    public final Set<String> hidden = new HashSet<>();
    public final Map<String, String> renames = new LinkedHashMap<>();
    public boolean welcomed;

    /** A snapshot to write from the disk thread while the screen keeps changing its own. */
    public Config copy() {
        Config c = new Config();
        c.background = background;
        c.icons = icons;
        c.followPhase = followPhase;
        c.nowPlaying = nowPlaying;
        c.manualOrder = manualOrder;
        c.hourFormat = hourFormat;
        c.ambient = ambient;
        c.rotation = rotation;
        c.favorites.addAll(favorites);
        c.favoritesState = favoritesState;
        c.hidden.addAll(hidden);
        c.renames.putAll(renames);
        c.welcomed = welcomed;
        return c;
    }

    public int ambientSeconds() {
        return AMBIENT_SECONDS[Math.max(0, Math.min(ambient, AMBIENT_SECONDS.length - 1))];
    }
}
