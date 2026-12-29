package ar.fran.bloody.launcher.data;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.nio.ByteBuffer;

/**
 * Icon pixels between drawables, the packed form on disk and bitmaps. What the screen keeps are hardware bitmaps:
 * one copy, on the GPU. Not thread safe: it belongs to the disk thread, and {@link #release} drops its buffers.
 */
final class Icons {
    private Bitmap cell;
    private byte[] pixels, scratch;

    private void size(int px) {
        if (cell != null && cell.getWidth() == px) return;
        release();
        cell = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        pixels = new byte[px * px * 4];
    }

    /** Null if the drawable or the core fails. */
    byte[] pack(Drawable d, int px) {
        if (d == null) return null;
        size(px);
        cell.eraseColor(0);
        d.setBounds(0, 0, px, px);
        d.draw(new Canvas(cell));
        cell.copyPixelsToBuffer(ByteBuffer.wrap(pixels));
        if (scratch == null) scratch = new byte[px * px * 5];
        return Core.pack(pixels, scratch);
    }

    /** The unpacked icon in a bitmap that is reused by the next call, or null. */
    Bitmap unpack(byte[] packed, int px) {
        size(px);
        if (!Core.unpack(packed, pixels)) return null;
        cell.copyPixelsFromBuffer(ByteBuffer.wrap(pixels));
        return cell;
    }

    /** Moves a finished bitmap to the GPU; keeps the software one if the phone refuses. */
    static Bitmap upload(Bitmap b) {
        Bitmap h = b.copy(Bitmap.Config.HARDWARE, false);
        if (h == null) return b;
        b.recycle();
        return h;
    }

    void release() {
        if (cell != null) cell.recycle();
        cell = null;
        pixels = scratch = null;
    }
}
