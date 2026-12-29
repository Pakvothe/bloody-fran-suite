package ar.fran.bloody.calendar;

import android.content.Context;

/** Calendar colors come from the server, bright or pale: softened here so that text on them reads in both themes. */
final class Colors {
    private Colors() {}

    private static int mix(int a, int b, float t) {
        int r = Math.round((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t);
        int g = Math.round((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int u = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | r << 16 | g << 8 | u;
    }

    /** Behind an event: mostly the screen, with a hint of its calendar. */
    static int fill(Context c, int color) {
        return mix(c.getColor(R.color.bg), color, c.getResources().getBoolean(R.bool.light_bars) ? 0.22f : 0.26f);
    }

    /** Text on {@link #fill}: the calendar color pulled towards the text color. */
    static int ink(Context c, int color) {
        return mix(color, c.getColor(R.color.text), 0.7f);
    }

    /** The mark of a calendar: its color, only nudged so that no shade disappears into the screen. */
    static int mark(Context c, int color) {
        return mix(color, c.getColor(R.color.text), 0.15f);
    }
}
