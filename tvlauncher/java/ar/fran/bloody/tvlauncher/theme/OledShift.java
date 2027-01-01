package ar.fran.bloody.tvlauncher.theme;

/**
 * Clock shift in ambient mode: one position per minute within x ±12, y ±8 (px at 1080p),
 * in an order that jumps around the grid and repeats no position for 35 minutes.
 */
public final class OledShift {
    private static final int[] XS = {-12, -8, -4, 0, 4, 8, 12};
    private static final int[] YS = {-8, -4, 0, 4, 8};
    public static final int PERIOD = XS.length * YS.length; // 35
    /** Step coprime with 35: visits all 35 cells without repeating and no small steps between consecutive minutes. */
    private static final int STRIDE = 13;

    private OledShift() {}

    public static int x(int minute) {
        return XS[cell(minute) % XS.length];
    }

    public static int y(int minute) {
        return YS[cell(minute) / XS.length];
    }

    private static int cell(int minute) {
        return (int) (((long) Math.floorMod(minute, PERIOD) * STRIDE) % PERIOD);
    }
}
