package ar.fran.bloody.tvlauncher.util;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;

/**
 * The font (Outfit variable, subset to wght 200–400) and the text Paints.
 * One Typeface per weight, created once. {@link #preload} makes them while the activity starts: the three took 20 ms of it.
 */
public final class Typography {
    private static final int[] WEIGHTS = {200, 300, 400};
    private static final Typeface[] FACES = new Typeface[WEIGHTS.length];
    private static final Object[] LOCKS = {new Object(), new Object(), new Object()};

    private Typography() {}

    /** On its own thread, from the first moment there is a context. Whoever needs a face meanwhile waits for it. */
    public static void preload(Context c) {
        new Thread(() -> {
            for (int w : WEIGHTS) face(c, w);
            Shadow.preload(c.getResources().getDisplayMetrics().heightPixels / 1080f);
        }, "preload").start();
    }

    public static Typeface face(Context c, int weight) {
        int i = 0;
        while (i < WEIGHTS.length - 1 && WEIGHTS[i] < weight) i++;
        synchronized (LOCKS[i]) {
            if (FACES[i] != null) return FACES[i];
            Typeface t = new Typeface.Builder(c.getAssets(), "outfit.ttf")
                .setFontVariationSettings("'wght' " + WEIGHTS[i]).build();
            return FACES[i] = t != null ? t : Typeface.create("sans-serif-light", Typeface.NORMAL);
        }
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
