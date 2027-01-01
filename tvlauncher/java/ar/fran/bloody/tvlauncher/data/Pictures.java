package ar.fran.bloody.tvlauncher.data;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * The pictures on screen, unpacked from the cache the first time each is drawn and kept as one copy, on the GPU:
 * the banners of the favorites always, the icons of the list only while the launcher is in front. Main thread.
 */
public final class Pictures {
    /** Sizes in real pixels, from the height of the screen. */
    public final int bannerW, bannerH, iconPx;
    private Cache cache;
    private final Map<String, Bitmap> banners = new HashMap<>(), icons = new HashMap<>();
    private byte[] pixels;
    private Bitmap cell;

    public Pictures(int screenHeight) {
        float s = screenHeight / 1080f;
        bannerW = Math.round(232 * s);
        bannerH = Math.round(130 * s);
        iconPx = Math.round(56 * s);
    }

    /** Another list of apps. What was drawn from the old one goes, except for the apps that did not change. */
    public void set(Cache next) {
        Map<String, Long> before = new HashMap<>();
        if (cache != null) for (AppEntry e : cache.apps) before.put(e.component, e.stamp);
        java.util.HashSet<String> same = new java.util.HashSet<>();
        if (next != null) for (AppEntry e : next.apps) if (Long.valueOf(e.stamp).equals(before.get(e.component))) same.add(e.component);
        keep(banners, same);
        keep(icons, same);
        cache = next;
    }

    /** Only these banners are of use. */
    public void keepBanners(Set<String> components) {
        keep(banners, components);
    }

    public void dropIcons() {
        keep(icons, java.util.Collections.emptySet());
    }

    /** What is being drawn holds on to its own copy, so this is safe at any time. */
    private static void keep(Map<String, Bitmap> all, Set<String> wanted) {
        for (Iterator<Map.Entry<String, Bitmap>> it = all.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Bitmap> e = it.next();
            if (wanted.contains(e.getKey())) continue;
            e.getValue().recycle();
            it.remove();
        }
    }

    /** Null if the app has none. */
    public Bitmap banner(AppEntry e) {
        Bitmap b = banners.get(e.component);
        if (b == null && cache != null && e.hasBanner()) {
            b = unpack(cache.banner(e), bannerW, bannerH, true);
            if (b != null) banners.put(e.component, b);
        }
        return b;
    }

    public Bitmap icon(AppEntry e) {
        Bitmap b = icons.get(e.component);
        if (b == null && cache != null && e.iconSize > 0) {
            b = unpack(cache.icon(e), iconPx, iconPx, false);
            if (b != null) icons.put(e.component, b);
        }
        return b;
    }

    /** The working buffers go back; the next picture makes them again. */
    public void rest() {
        pixels = null;
        if (cell != null) cell.recycle();
        cell = null;
    }

    private Bitmap unpack(byte[] packed, int w, int h, boolean opaque) {
        if (packed == null) return null;
        if (pixels == null || pixels.length != w * h * 4) {
            rest();
            pixels = new byte[w * h * 4];
            cell = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        if (!Core.unpack(packed, pixels)) return null;
        cell.copyPixelsFromBuffer(ByteBuffer.wrap(pixels));
        Bitmap from = cell;
        if (opaque) {
            // Half the memory; a banner has nothing to see through.
            from = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            new Canvas(from).drawBitmap(cell, 0, 0, null);
        }
        Bitmap hard = from.copy(Bitmap.Config.HARDWARE, false);
        if (hard != null) {
            if (opaque) from.recycle();
            return hard;
        }
        return opaque ? from : cell.copy(Bitmap.Config.ARGB_8888, false);
    }

    /** Draws pictures of the system and packs them. It belongs to the disk thread. */
    static final class Packer {
        private Bitmap cell;
        private byte[] pixels, scratch;

        private void draw(Drawable d, int w, int h, int behind) {
            if (cell == null || cell.getWidth() != w || cell.getHeight() != h) {
                release();
                cell = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                pixels = new byte[w * h * 4];
            }
            cell.eraseColor(behind);
            d.setBounds(0, 0, w, h);
            d.draw(new Canvas(cell));
            cell.copyPixelsToBuffer(ByteBuffer.wrap(pixels));
        }

        /** Null if there is nothing to draw or the core fails. */
        byte[] pack(Drawable d, int w, int h, int behind) {
            if (d == null) return null;
            draw(d, w, h, behind);
            if (scratch == null) scratch = new byte[w * h * 5];
            return Core.pack(pixels, scratch);
        }

        int color(Drawable d) {
            if (d == null) return 0xFF2A2E3A;
            draw(d, 16, 16, 0);
            return Core.color(pixels);
        }

        void release() {
            if (cell != null) cell.recycle();
            cell = null;
            pixels = scratch = null;
        }
    }
}
