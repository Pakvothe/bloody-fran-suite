package ar.fran.bloody.gallery;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;

import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** Rotate and crop. The result is always a new file. */
final class Editor extends FrameLayout {
    private static final String[] RATIOS = {null, null, "1:1", "4:3", "3:4", "16:9", "9:16"};
    private static final float[] PROPORTION = {0, -1, 1, 4 / 3f, 3 / 4f, 16 / 9f, 9 / 16f};

    private final Activity activity;
    private final Actions actions;
    private final Media media;
    private final Runnable close;
    private final CropView view;
    private final TextView ratio;
    private int turns, chosen;

    Editor(Activity a, Actions actions, Media media, Runnable close) {
        super(Icons.dark(a));
        activity = a;
        this.actions = actions;
        this.media = media;
        this.close = close;
        Context dark = getContext();
        setBackgroundColor(dark.getColor(R.color.bg));
        setClickable(true);
        view = new CropView(dark);
        view.setContentDescription(a.getString(R.string.crop_area));
        LinearLayout top = Ui.bar(dark, a.getString(R.string.edit), v -> close.run());
        ratio = Icons.action(dark, R.drawable.ic_crop, R.string.ratio, R.color.text, v -> chooseRatio());
        TextView rotate = Icons.action(dark, R.drawable.ic_rotate, R.string.rotate, R.color.text, v -> rotate());
        LinearLayout keys = Icons.bar(dark, ratio, rotate);
        TextView save = Ui.primary(dark, a.getString(R.string.save_copy), v -> actions.saving(this::save));
        LinearLayout column = new LinearLayout(dark);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(top);
        column.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        column.addView(keys);
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(-1, -2);
        wide.setMargins(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 8));
        column.addView(save, wide);
        addView(column);
        WindowInsets in = a.getWindow().getDecorView().getRootWindowInsets();
        if (in != null) {
            setPadding(in.getStableInsetLeft(), in.getStableInsetTop(), in.getStableInsetRight(), in.getStableInsetBottom());
        }
        load();
    }

    private void load() {
        ContentResolver r = activity.getContentResolver();
        new Thread(() -> {
            Bitmap b = null;
            try {
                b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(r, media.uri), (d, info, s) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    d.setTargetSampleSize(Math.max(1, Math.max(w, h) / 1600));
                    d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            } catch (Exception | OutOfMemoryError ignored) {
                // Told below.
            }
            Bitmap done = b;
            post(() -> {
                if (done == null) {
                    Toast.makeText(activity, R.string.failed, Toast.LENGTH_SHORT).show();
                    close.run();
                } else {
                    view.set(done);
                }
            });
        }).start();
    }

    private void rotate() {
        if (view.bitmap == null) return;
        turns = (turns + 1) % 4;
        Matrix m = new Matrix();
        m.postRotate(90);
        Bitmap old = view.bitmap;
        view.set(Bitmap.createBitmap(old, 0, 0, old.getWidth(), old.getHeight(), m, true));
    }

    private void chooseRatio() {
        String[] names = RATIOS.clone();
        names[0] = activity.getString(R.string.free);
        names[1] = activity.getString(R.string.original);
        Sheet sheet = new Sheet(activity, activity.getString(R.string.ratio));
        for (int i = 0; i < names.length; i++) {
            int which = i;
            sheet.option(names[i], i == chosen, () -> {
                chosen = which;
                ratio.setText(names[which]);
                view.shape();
            });
        }
        sheet.show();
    }

    private float proportion() {
        if (view.bitmap == null) return 0;
        float p = PROPORTION[chosen];
        return p < 0 ? view.bitmap.getWidth() / (float) view.bitmap.getHeight() : p;
    }

    private void save() {
        if (view.bitmap == null) return;
        float[] box = view.box.clone();
        float w = view.bitmap.getWidth(), h = view.bitmap.getHeight();
        boolean whole = box[0] < 0.5f && box[1] < 0.5f && box[2] > w - 0.5f && box[3] > h - 0.5f;
        if (whole && turns == 0) {
            close.run();
            return;
        }
        // The rectangle as parts of the turned picture.
        float[] part = {box[0] / w, box[1] / h, box[2] / w, box[3] / h};
        int quarter = turns;
        actions.background(() -> write(part, whole, quarter), close);
    }

    private void write(float[] part, boolean whole, int quarter) throws Exception {
        ContentResolver r = activity.getContentResolver();
        String type = r.getType(media.uri);
        boolean jpeg = "image/jpeg".equals(type), png = "image/png".equals(type);
        String name = actions.name(media.uri);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String folder = "Pictures/";
        try (android.database.Cursor c = r.query(media.uri, new String[] {"relative_path"}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null
                    && (c.getString(0).startsWith("DCIM/") || c.getString(0).startsWith("Pictures/"))) folder = c.getString(0);
        }
        Uri source = actions.original(media.uri);
        int exif = 1;
        try (InputStream in = r.openInputStream(source)) {
            if (jpeg) exif = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        }

        if (whole && jpeg) {
            // Only the orientation tag changes: the pixels stay exactly as they were.
            Core.Turn t = Core.orient(exif, quarter, 1, 1, 0, 0, 0, 0);
            Uri to = actions.create(stem + "_edit.jpg", "image/jpeg", folder, false, media.time);
            try {
                try (InputStream in = r.openInputStream(source); OutputStream out = r.openOutputStream(to)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                }
                try (ParcelFileDescriptor f = r.openFileDescriptor(to, "rw")) {
                    ExifInterface e = new ExifInterface(f.getFileDescriptor());
                    e.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(t.exif));
                    e.saveAttributes();
                }
                actions.publish(to);
            } catch (Exception e) {
                r.delete(to, null, null);
                throw e;
            }
            return;
        }

        Bitmap result = pixels(r, source, exif, quarter, part);
        Uri to = actions.create(stem + (png ? "_edit.png" : "_edit.jpg"), png ? "image/png" : "image/jpeg", folder,
                false, media.time);
        try {
            try (OutputStream out = r.openOutputStream(to)) {
                if (!result.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 95, out)) {
                    throw new IllegalStateException();
                }
            }
            if (!png) copyTags(r, source, to);
            actions.publish(to);
        } catch (Exception e) {
            r.delete(to, null, null);
            throw e;
        } finally {
            result.recycle();
        }
    }

    /** The chosen part at full size (less if the phone's memory asks for it), upright. */
    private Bitmap pixels(ContentResolver r, Uri source, int exif, int quarter, float[] part) throws Exception {
        int heap = activity.getSystemService(android.app.ActivityManager.class).getMemoryClass();
        long most = heap * 1024L * 1024 / 16;
        BitmapRegionDecoder region = null;
        try (ParcelFileDescriptor f = r.openFileDescriptor(source, "r")) {
            region = BitmapRegionDecoder.newInstance(f.getFileDescriptor(), false);
        } catch (java.io.IOException unsupported) {
            // Decoded whole below.
        }
        Bitmap piece;
        Matrix m = new Matrix();
        if (region != null) {
            int w = region.getWidth(), h = region.getHeight();
            Core.Turn size = Core.orient(exif, quarter, w, h, 0, 0, 0, 0);
            Core.Turn t = Core.orient(exif, quarter, w, h, Math.round(part[0] * size.width), Math.round(part[1] * size.height),
                    Math.round(part[2] * size.width), Math.round(part[3] * size.height));
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 1;
            while ((long) (t.right - t.left) * (t.bottom - t.top) / ((long) o.inSampleSize * o.inSampleSize) > most) {
                o.inSampleSize *= 2;
            }
            piece = region.decodeRegion(new Rect(t.left, t.top, t.right, t.bottom), o);
            region.recycle();
            if (t.mirrored == 1) m.postScale(-1, 1);
            m.postRotate(90 * t.turns);
        } else {
            // ImageDecoder already turns the picture as its EXIF says.
            piece = ImageDecoder.decodeBitmap(ImageDecoder.createSource(r, source), (d, info, s) -> {
                long n = (long) info.getSize().getWidth() * info.getSize().getHeight();
                int sample = 1;
                while (n / ((long) sample * sample) > most) sample *= 2;
                d.setTargetSampleSize(sample);
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            m.postRotate(90 * quarter);
            Bitmap turned = Bitmap.createBitmap(piece, 0, 0, piece.getWidth(), piece.getHeight(), m, true);
            int w = turned.getWidth(), h = turned.getHeight();
            int l = Math.round(part[0] * w), top = Math.round(part[1] * h);
            return Bitmap.createBitmap(turned, l, top, Math.max(1, Math.round(part[2] * w) - l),
                    Math.max(1, Math.round(part[3] * h) - top));
        }
        return Bitmap.createBitmap(piece, 0, 0, piece.getWidth(), piece.getHeight(), m, true);
    }

    private static void copyTags(ContentResolver r, Uri from, Uri to) {
        String[] tags = {ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
                ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF};
        try (InputStream in = r.openInputStream(from); ParcelFileDescriptor f = r.openFileDescriptor(to, "rw")) {
            ExifInterface a = new ExifInterface(in), b = new ExifInterface(f.getFileDescriptor());
            for (String tag : tags) {
                String v = a.getAttribute(tag);
                if (v != null) b.setAttribute(tag, v);
            }
            b.saveAttributes();
        } catch (Exception ignored) {
            // The picture is saved; only its camera data is missing.
        }
    }

    /** The picture with a rectangle whose corners, sides and middle can be dragged. */
    private final class CropView extends View {
        Bitmap bitmap;
        final float[] box = new float[4];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF shown = new RectF(), crop = new RectF();
        private final float density = getResources().getDisplayMetrics().density;
        private int handle = -1;
        private float x, y, scale = 1;

        CropView(Context c) {
            super(c);
        }

        void set(Bitmap b) {
            bitmap = b;
            box[0] = box[1] = 0;
            box[2] = b.getWidth();
            box[3] = b.getHeight();
            shape();
        }

        void shape() {
            if (bitmap == null) return;
            Core.crop(bitmap.getWidth(), bitmap.getHeight(), box, Core.CROP_RESET, 0, 0, proportion(), 1);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (bitmap == null) return;
            float margin = 20 * density;
            scale = Math.min((getWidth() - 2 * margin) / bitmap.getWidth(), (getHeight() - 2 * margin) / bitmap.getHeight());
            if (scale <= 0) return;
            float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
            shown.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
            canvas.drawBitmap(bitmap, null, shown, paint);
            crop.set(shown.left + box[0] * scale, shown.top + box[1] * scale,
                    shown.left + box[2] * scale, shown.top + box[3] * scale);
            paint.setColor(0x99000000);
            canvas.drawRect(shown.left, shown.top, shown.right, crop.top, paint);
            canvas.drawRect(shown.left, crop.bottom, shown.right, shown.bottom, paint);
            canvas.drawRect(shown.left, crop.top, crop.left, crop.bottom, paint);
            canvas.drawRect(crop.right, crop.top, shown.right, crop.bottom, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(0x80FFFFFF);
            for (int i = 1; i < 3; i++) {
                float gx = crop.left + crop.width() * i / 3, gy = crop.top + crop.height() * i / 3;
                canvas.drawLine(gx, crop.top, gx, crop.bottom, paint);
                canvas.drawLine(crop.left, gy, crop.right, gy, paint);
            }
            paint.setColor(0xFFFFFFFF);
            canvas.drawRect(crop, paint);
            paint.setStyle(Paint.Style.FILL);
            for (float cx : new float[] {crop.left, crop.right}) {
                for (float cy : new float[] {crop.top, crop.bottom}) canvas.drawCircle(cx, cy, 8 * density, paint);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (bitmap == null) return true;
            float reach = 28 * density;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    x = e.getX();
                    y = e.getY();
                    handle = -1;
                    int sides = 0;
                    boolean across = x > crop.left - reach && x < crop.right + reach;
                    boolean down = y > crop.top - reach && y < crop.bottom + reach;
                    if (across && down) {
                        if (Math.abs(x - crop.left) < reach) sides |= 1;
                        else if (Math.abs(x - crop.right) < reach) sides |= 4;
                        if (Math.abs(y - crop.top) < reach) sides |= 2;
                        else if (Math.abs(y - crop.bottom) < reach) sides |= 8;
                        handle = sides;
                    }
                    break;
                }
                case MotionEvent.ACTION_MOVE:
                    if (handle >= 0) {
                        Core.crop(bitmap.getWidth(), bitmap.getHeight(), box, handle, (e.getX() - x) / scale,
                                (e.getY() - y) / scale, proportion(), 48 * density / scale);
                        x = e.getX();
                        y = e.getY();
                        invalidate();
                    }
                    break;
                default:
                    break;
            }
            return true;
        }
    }
}
