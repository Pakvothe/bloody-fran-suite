package ar.fran.bloody.scanner;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Photos and pages, always decoded no larger than needed, and one large one at a time. */
final class Images {
    private Images() {}

    /** Long side of a straightened page and of a kept photo, smaller on a 1 GB phone. */
    static int pageSide(Context c) { return lowRam(c) ? 1600 : 2000; }

    static int photoSide(Context c) { return lowRam(c) ? 2100 : 2600; }

    static boolean lowRam(Context c) { return c.getSystemService(ActivityManager.class).isLowRamDevice(); }

    private interface Source { InputStream open() throws IOException; }

    /** A picture whose long side is at most {@code most}, scaled while decoding: never a second copy. */
    private static Bitmap decode(Source from, int most, Bitmap.Config config) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = from.open()) {
            BitmapFactory.decodeStream(in, null, o);
        }
        int side = Math.max(o.outWidth, o.outHeight);
        if (side <= 0) throw new IOException("not a picture");
        o.inJustDecodeBounds = false;
        o.inPreferredConfig = config;
        o.inSampleSize = 1;
        while (side / (o.inSampleSize * 2) >= most) o.inSampleSize *= 2;
        int sampled = side / o.inSampleSize;
        if (sampled > most) {
            o.inScaled = true;
            o.inDensity = sampled;
            o.inTargetDensity = most;
        }
        try (InputStream in = from.open()) {
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            if (b == null) throw new IOException("not a picture");
            b.setDensity(Bitmap.DENSITY_NONE);
            return b;
        }
    }

    static Bitmap decode(File file, int most, Bitmap.Config config) throws IOException {
        return decode(() -> new FileInputStream(file), most, config);
    }

    static Bitmap decode(ContentResolver r, Uri uri, int most, Bitmap.Config config) throws IOException {
        return decode(() -> {
            InputStream in = r.openInputStream(uri);
            if (in == null) throw new IOException("no such picture");
            return in;
        }, most, config);
    }

    /** Clockwise degrees to turn the stored picture to see it upright. */
    static int orientation(InputStream in) {
        try {
            switch (new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                case 3: case 4: return 180;
                case 5: case 6: return 90;
                case 7: case 8: return 270;
                default: return 0;
            }
        } catch (IOException | RuntimeException unreadable) {
            return 0;
        }
    }

    /** Draws a stored picture turned upright, to fit {@code area} wide or tall. */
    static Matrix upright(int w, int h, int degrees) {
        Matrix m = new Matrix();
        m.postRotate(degrees);
        if (degrees == 90) m.postTranslate(h, 0);
        else if (degrees == 180) m.postTranslate(w, h);
        else if (degrees == 270) m.postTranslate(0, w);
        return m;
    }

    /** Luma of the pixels into {@code into} from {@code at}. */
    static void gray(Bitmap b, byte[] into, int at) {
        int w = b.getWidth(), h = b.getHeight();
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                into[at++] = (byte) (((p >> 16 & 255) * 77 + (p >> 8 & 255) * 150 + (p & 255) * 29) >> 8);
            }
        }
    }

    /** A turned and smaller gray copy, for the core. */
    static byte[] gray(Bitmap b, int degrees, int most) {
        boolean turned = degrees % 180 != 0;
        int w = turned ? b.getHeight() : b.getWidth(), h = turned ? b.getWidth() : b.getHeight();
        float scale = Math.min(1, most / (float) Math.max(w, h));
        int sw = Math.max(21, Math.round(w * scale)), sh = Math.max(21, Math.round(h * scale));
        Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(small);
        c.drawColor(Color.WHITE);
        Matrix m = upright(b.getWidth(), b.getHeight(), degrees);
        m.postScale(sw / (float) w, sh / (float) h);
        c.drawBitmap(b, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        byte[] out = Core.gray(0, sw, sh);
        gray(small, out, 8);
        small.recycle();
        return out;
    }

    /** The corners of the sheet in a photo, as fractions of its upright sides. Whole photo when not sure. */
    static boolean findCorners(File photo, int degrees, float[] into) throws IOException {
        Bitmap b = decode(photo, 1000, Bitmap.Config.RGB_565);
        byte[] gray = gray(b, degrees, 500);
        b.recycle();
        int w = (gray[0] & 255) | (gray[1] & 255) << 8, h = (gray[4] & 255) | (gray[5] & 255) << 8;
        float[] found = new float[8];
        boolean sure = Core.corners(gray, found);
        float[] whole = {0, 0, 1, 0, 1, 1, 0, 1};
        for (int i = 0; i < 8; i++) into[i] = sure ? Math.max(0, Math.min(1, found[i] / (i % 2 == 0 ? w : h))) : whole[i];
        return sure;
    }

    /** Straightens and cleans a photo into {@code to}: the page's picture. */
    static void render(Context context, File photo, Draft.Page p, File to) throws IOException {
        Bitmap source = decode(photo, photoSide(context), lowRam(context) ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
        int degrees = p.orientation;
        boolean turned = degrees % 180 != 0;
        int sw = source.getWidth(), sh = source.getHeight();
        int uw = turned ? sh : sw, uh = turned ? sw : sh;
        float[] corners = new float[8];
        for (int i = 0; i < 8; i += 2) {
            corners[i] = p.corners[i] * uw;
            corners[i + 1] = p.corners[i + 1] * uh;
        }
        int[] size = Core.size(uw, uh, pageSide(context), corners);
        if (size == null) {
            // Corners that cross cannot be kept by the screen that sets them; a damaged list could still hold them.
            corners = new float[]{0, 0, uw, 0, uw, uh, 0, uh};
            size = Core.size(uw, uh, pageSide(context), corners);
            if (size == null) throw new IOException("picture too small");
        }
        int w = size[0], h = size[1];
        // Turning the page is only naming other corners as the top left: no second picture.
        int ow = p.turns % 2 == 0 ? w : h, oh = p.turns % 2 == 0 ? h : w;
        float[] square = {0, 0, ow, 0, ow, oh, 0, oh};
        float[] to4 = new float[8];
        for (int i = 0; i < 4; i++) {
            int k = (i + p.turns) % 4;
            to4[i * 2] = square[k * 2];
            to4[i * 2 + 1] = square[k * 2 + 1];
        }
        float[] stored = corners.clone();
        Matrix back = new Matrix();
        upright(sw, sh, degrees).invert(back);
        back.mapPoints(stored);
        Matrix m = new Matrix();
        if (!m.setPolyToPoly(stored, 0, to4, 0, 4)) throw new IOException("no such shape");
        Bitmap page = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(page);
        c.drawColor(Color.WHITE);
        c.drawBitmap(source, m, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
        source.recycle();
        if (p.look != Draft.ORIGINAL) look(page, p.look);
        page.setHasAlpha(false);
        try (FileOutputStream out = new FileOutputStream(to)) {
            if (!page.compress(Bitmap.CompressFormat.JPEG, p.look == Draft.BLACK ? 80 : 85, out)) throw new IOException("not written");
            out.getFD().sync();
        } finally {
            page.recycle();
        }
    }

    private static void look(Bitmap page, int look) throws IOException {
        int w = page.getWidth(), h = page.getHeight();
        float scale = Math.min(1, 500f / Math.max(w, h));
        Bitmap small = Bitmap.createScaledBitmap(page, Math.max(8, Math.round(w * scale)), Math.max(8, Math.round(h * scale)), true);
        byte[] gray = Core.gray(0, small.getWidth(), small.getHeight());
        gray(small, gray, 8);
        if (small != page) small.recycle();
        byte[] paper = Core.paper(gray);
        if (paper == null) throw new IOException("no paper");
        // A few rows at a time: the page is never copied whole.
        int step = Math.max(1, 100_000 / w);
        int[] pixels = new int[step * w];
        for (int y = 0; y < h; y += step) {
            int rows = Math.min(step, h - y);
            page.getPixels(pixels, 0, w, 0, y, w, rows);
            if (!Core.look(look, w, h, y, rows, paper, pixels)) throw new IOException("look failed");
            page.setPixels(pixels, 0, w, 0, y, w, rows);
        }
    }

    /** Keeps a chosen picture as a photo of the draft: smaller, and with its turn apart. */
    static int keep(Context context, Uri uri, File to) throws IOException {
        ContentResolver r = context.getContentResolver();
        int degrees;
        try (InputStream in = r.openInputStream(uri)) {
            if (in == null) throw new IOException("no such picture");
            degrees = orientation(in);
        }
        Bitmap b = decode(r, uri, photoSide(context), Bitmap.Config.ARGB_8888);
        File part = new File(to.getPath() + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            if (!b.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw new IOException("not written");
            out.getFD().sync();
        } finally {
            b.recycle();
        }
        if (!part.renameTo(to)) throw new IOException("not written");
        return degrees;
    }
}
