package ar.fran.bloody.launcher.util;

/** Local hour to phase of the sky. */
public final class PhaseResolver {
    public static final int NIGHT = 0, DAWN = 1, DAY = 2, DUSK = 3;

    private PhaseResolver() {}

    /** Night 21-5, dawn 5-8, day 8-17, dusk 17-21. */
    public static int phaseAt(int hourOfDay) {
        if (hourOfDay >= 21 || hourOfDay < 5) return NIGHT;
        if (hourOfDay < 8) return DAWN;
        if (hourOfDay < 17) return DAY;
        return DUSK;
    }
}
