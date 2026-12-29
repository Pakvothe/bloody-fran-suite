package ar.fran.bloody.reader;

/** The colors of a page. One object, changed in place: a new theme repaints without laying anything out again. */
final class Page {
    int paper, ink, faint, accent, mark;

    void set(int theme, boolean appIsDark) {
        if (theme == Prefs.PAGE_APP) theme = appIsDark ? Prefs.PAGE_DARK : Prefs.PAGE_LIGHT;
        if (theme == Prefs.PAGE_SEPIA) {
            paper = 0xFFF2E6CE; ink = 0xFF3A2F21; faint = 0xFF75654C; accent = 0xFF8E1A12; mark = 0x40C8202C;
        } else if (theme == Prefs.PAGE_DARK) {
            // Softer than the app's white: a page is looked at for hours.
            paper = 0xFF09090B; ink = 0xFFC9C6C1; faint = 0xFF7C7C85; accent = 0xFFF2505C; mark = 0x55C8202C;
        } else {
            paper = 0xFFFBFAF7; ink = 0xFF1A1918; faint = 0xFF6B6863; accent = 0xFFA3121D; mark = 0x33C8202C;
        }
    }
}
