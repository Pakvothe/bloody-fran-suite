package ar.fran.bloody.tvlauncher.data;

/** An app that can be opened, as the cache keeps it. */
public final class AppEntry {
    /** "package/class". */
    public final String component;
    public final String label;
    /** Behind the icon when the app has no banner. */
    public final int color;
    /** lastUpdateTime of the package: when it changes, its pictures are drawn again. */
    public final long stamp;
    /** An app of the system: it cannot be uninstalled. */
    public final boolean system;
    /** 0 is '#', 1 to 26 is A to Z. */
    public int letter;
    /** The packed pictures, empty if there are none: where they are in the file, or the bytes until it is written. */
    public int bannerAt, bannerSize, iconAt, iconSize;
    byte[] banner, icon;
    /** The cache whose file has them, when it is not the one this entry is in. */
    Cache source;

    public AppEntry(String component, String label, int color, long stamp, boolean system) {
        this.component = component;
        this.label = label;
        this.color = color;
        this.stamp = stamp;
        this.system = system;
    }

    public String packageName() {
        int i = component.indexOf('/');
        return i < 0 ? component : component.substring(0, i);
    }

    public boolean hasBanner() {
        return bannerSize > 0;
    }
}
