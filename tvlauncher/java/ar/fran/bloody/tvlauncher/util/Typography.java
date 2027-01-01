package ar.fran.bloody.tvlauncher.util;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;

/**
 * The font (Outfit variable, subset to wght 200–400) and the text Paints.
 * One Typeface per weight, created once from uncompressed assets (mapped, not copied).
 */
public final class Typography {
    private static final int[] WEIGHTS = {200, 300, 400};
    private static final Typeface[] FACES = new Typeface[WEIGHTS.length];

    private Typography() {}

    public static Typeface face(Context c, int weight) {
        int i = 0;
        while (i < WEIGHTS.length - 1 && WEIGHTS[i] < weight) i++;
        if (FACES[i] == null) {
            Typeface t = new Typeface.Builder(c.getAssets(), "outfit.ttf")
                .setFontVariationSettings("'wght' " + WEIGHTS[i]).build();
            FACES[i] = t != null ? t : Typeface.create("sans-serif-light", Typeface.NORMAL);
        }
        return FACES[i];
    }

    /** weight: 200, 300 or 400. */
    public static Paint paint(Context c, float size, int weight, boolean tabular) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(face(c, weight));
        p.setTextSize(size);
        if (tabular) p.setFontFeatureSettings("tnum");
        return p;
    }
}
