package ar.fran.bloody.tvlauncher.theme;

/** All UI colors. Immutable: when theme or phase changes, a new one is created and affected nodes are re-recorded. */
public final class Theme {
    public static final int MODE_AUTO = 0, MODE_DARK = 1, MODE_LIGHT = 2;

    public final int mode, phase;
    /** The family's look: near black (or its light gray) with one red glow, and red for the focus. */
    public final boolean bloody;
    public final boolean light;
    public final int skyTop, skyBottom, orbA, orbB;
    public final int text, textSecondary, seconds, roundBg, focusRing, shadowRest, shadowFocus, panel, divider, menu;

    private Theme(int mode, int phase, boolean bloody) {
        this.mode = mode;
        this.bloody = bloody;
        this.phase = phase;
        light = mode == MODE_LIGHT || (mode == MODE_AUTO && (phase == PhaseResolver.DAWN || phase == PhaseResolver.DAY));
        if (bloody) {
            skyTop = skyBottom = light ? 0xFFE7E6E3 : 0xFF09090B;
            orbA = 0;
            orbB = 0xFFC8202C;
            int ink = light ? 0x1A1918 : 0xFAFAFA;
            text = 0xFF000000 | ink;
            textSecondary = light ? 0xFF3F3D3A : 0xFFA1A1AA;
            seconds = light ? 0xFF54514D : 0xFFA1A1AA;
            roundBg = alpha(ink, light ? 0.08f : 0.13f);
            focusRing = light ? 0xFFA3121D : 0xFFF2505C;
            shadowRest = alpha(0x000000, light ? 0.14f : 0.30f);
            shadowFocus = alpha(0x000000, light ? 0.24f : 0.50f);
            panel = light ? 0xF2F1F0EE : 0xF2111113;
            divider = light ? 0xFFD3D1CD : 0xFF2A2A2F;
            menu = light ? 0xFFFCFCFB : 0xFF1C1C1F;
            return;
        }
        int[] sky = (light ? Palettes.LIGHT : Palettes.DARK)[phase];
        skyTop = sky[0];
        skyBottom = sky[1];
        orbA = sky[2];
        orbB = sky[3];
        menu = light ? 0xFFF4F5F8 : 0xFF1E2133;
        int ink = 0x16171D;
        if (light) {
            text = 0xFF000000 | ink;
            textSecondary = alpha(ink, 0.72f);
            seconds = alpha(ink, 0.55f);
            roundBg = alpha(ink, 0.08f);
            focusRing = 0xFF000000 | ink;
            shadowRest = alpha(0x282846, 0.18f);
            shadowFocus = alpha(0x282846, 0.30f);
            panel = alpha(0xF4F5F8, 0.88f);
            divider = alpha(ink, 0.10f);
        } else {
            text = 0xFFFFFFFF;
            textSecondary = alpha(0xFFFFFF, 0.88f);
            seconds = alpha(0xFFFFFF, 0.70f);
            roundBg = alpha(0xFFFFFF, 0.14f);
            focusRing = alpha(0xFFFFFF, 0.95f);
            shadowRest = alpha(0x000000, 0.30f);
            shadowFocus = alpha(0x000000, 0.50f);
            panel = alpha(0x15172A, 0.86f);
            divider = alpha(0xFFFFFF, 0.10f);
        }
    }

    public static Theme of(int mode, int phase, boolean bloody) {
        return new Theme(mode, phase, bloody);
    }

    public boolean sameAs(int mode, int phase, boolean bloody) {
        return this.bloody == bloody && this.mode == mode && this.phase == phase;
    }

    static int alpha(int rgb, float a) {
        return (Math.round(a * 255) << 24) | (rgb & 0xFFFFFF);
    }
}
