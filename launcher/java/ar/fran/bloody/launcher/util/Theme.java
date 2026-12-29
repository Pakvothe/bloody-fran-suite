package ar.fran.bloody.launcher.util;

import ar.fran.bloody.launcher.data.Config;

/**
 * Colors of the background and the text, the ones of DESIGN.md where the background is a plain color. Immutable: a
 * change of phase, background or light/dark picks another one.
 */
public final class Theme {
    public final int phase;
    /** Dark text and dark system bar icons. */
    public final boolean light;
    public final int bg, orbA, orbB;
    public final int text, textSecondary, dot, accent, pillBg, fieldBg;

    private Theme(int phase, boolean light, int background) {
        this.phase = phase;
        this.light = light;
        int[] p = PALETTE[phase];
        boolean orbs = background == Config.BG_ORBS;
        bg = light ? (orbs ? 0xFFF1F0EE : 0xFFE7E6E3) : orbs ? p[0] : 0xFF09090B;
        orbA = p[1];
        // Bloody is the family's near black with one glow of its red.
        orbB = background == Config.BG_BLOODY ? 0xFFC8202C : p[2];
        text = light ? 0xFF1A1918 : 0xFFFAFAFA;
        // Over orbs and photos a fixed gray would get lost.
        textSecondary = light ? 0xFF3F3D3A : orbs || background == Config.BG_WALLPAPER ? alpha(0xFAFAFA, 0.70f) : 0xFFA1A1AA;
        accent = light ? 0xFFA3121D : 0xFFF2505C;
        dot = accent;
        pillBg = light ? alpha(0x1A1918, 0.07f) : 0x21FFFFFF;
        fieldBg = light ? alpha(0x1A1918, 0.06f) : 0x1AFFFFFF;
    }

    /** Background, orb A, orb B. Indexed by phase. */
    static final int[][] PALETTE = {
        {0xFF07080F, 0xFF2B3A8C, 0xFF5B2A7A},
        {0xFF2B2A4A, 0xFFFF9A8B, 0xFF6FB7FF},
        {0xFF1D4E7A, 0xFF6FD3FF, 0xFFFFD27A},
        {0xFF2A1630, 0xFFFF7A59, 0xFF7B5CFF},
    };

    private static final Theme[] CACHE = new Theme[4 * 2 * Config.BACKGROUNDS];

    /** A photo keeps light text whatever the theme says: it is drawn over a dark veil. */
    public static Theme of(int phase, boolean light, int background) {
        boolean l = light && background != Config.BG_WALLPAPER;
        int i = phase + 4 * ((l ? 1 : 0) + 2 * background);
        if (CACHE[i] == null) CACHE[i] = new Theme(phase, l, background);
        return CACHE[i];
    }

    public static int alpha(int rgb, float a) {
        return (Math.round(a * 255) << 24) | (rgb & 0xFFFFFF);
    }
}
