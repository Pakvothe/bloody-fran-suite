package ar.fran.bloody.launcher.util;

/** Colors of the background and the text. Immutable: a change of phase or background picks another one. */
public final class Theme {
    public final int phase;
    /** White background: dark text and dark system bar icons. */
    public final boolean light;
    public final int bg, orbA, orbB;
    public final int text, textSecondary, sheet, divider, dot, accent, pillBg, fieldBg, handle, danger;

    private Theme(int phase, boolean light, boolean bloody) {
        this.phase = phase;
        this.light = light;
        int[] p = PALETTE[phase];
        bg = light ? 0xFFF6F4F0 : bloody ? 0xFF000000 : p[0];
        orbA = p[1];
        // Black with the suite's dark red.
        orbB = bloody ? 0xFFB3141F : p[2];
        if (light) {
            text = 0xFF1C1B19;
            textSecondary = alpha(0x1C1B19, 0.62f);
            sheet = 0xFFFFFFFF;
            divider = alpha(0x1C1B19, 0.12f);
            dot = 0xFFB5651D;
            accent = 0xFFB5651D;
            pillBg = alpha(0x1C1B19, 0.07f);
            fieldBg = alpha(0x1C1B19, 0.06f);
            handle = alpha(0x1C1B19, 0.25f);
            danger = 0xFFB3261E;
        } else {
            text = 0xFFFFF6EE;
            textSecondary = alpha(0xFFF6EE, 0.68f);
            sheet = bloody ? 0xFF170A0B : 0xFF1A1020;
            divider = bloody ? alpha(0xE5484F, 0.30f) : alpha(0xFFF6EE, 0.14f);
            dot = bloody ? 0xFFE5484F : 0xFFFFD27A;
            accent = bloody ? 0xFFFF6B72 : 0xFFFFB38F;
            pillBg = bloody ? alpha(0xE5484F, 0.16f) : 0x21FFFFFF;
            fieldBg = bloody ? alpha(0xE5484F, 0.14f) : 0x1AFFFFFF;
            handle = bloody ? alpha(0xE5484F, 0.55f) : 0x55FFFFFF;
            danger = bloody ? 0xFFFF8A80 : 0xFFE8A49A;
        }
    }

    /** Background, orb A, orb B. Indexed by phase. */
    static final int[][] PALETTE = {
        {0xFF07080F, 0xFF2B3A8C, 0xFF5B2A7A},
        {0xFF2B2A4A, 0xFFFF9A8B, 0xFF6FB7FF},
        {0xFF1D4E7A, 0xFF6FD3FF, 0xFFFFD27A},
        {0xFF2A1630, 0xFFFF7A59, 0xFF7B5CFF},
    };

    private static final Theme[] CACHE = new Theme[12];

    public static Theme of(int phase, boolean light, boolean bloody) {
        int i = phase + (light ? 4 : bloody ? 8 : 0);
        if (CACHE[i] == null) CACHE[i] = new Theme(phase, light, bloody);
        return CACHE[i];
    }

    public static int alpha(int rgb, float a) {
        return (Math.round(a * 255) << 24) | (rgb & 0xFFFFFF);
    }
}
