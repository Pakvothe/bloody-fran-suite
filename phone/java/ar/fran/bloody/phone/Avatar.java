package ar.fran.bloody.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.LruCache;
import android.view.View;
import ar.fran.bloody.Ui;
import java.io.InputStream;

/** A contact's photo in a circle, or their initial, or a drawing of a person. */
final class Avatar extends View {
    private static LruCache<String, Bitmap> cache;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), photo = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix fit = new Matrix();
    private final Drawable nobody;
    private String letter = "";
    private Bitmap bitmap;
    private String wanted;

    Avatar(Context c) {
        super(c);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Ui.strong(c));
        nobody = c.getDrawable(R.drawable.ic_person).mutate();
        nobody.setTint(c.getColor(R.color.text_dim));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static void drop() {
        if (cache != null) cache.evictAll();
    }

    private static LruCache<String, Bitmap> cache(Context c) {
        if (cache == null) {
            boolean low = c.getSystemService(android.app.ActivityManager.class).isLowRamDevice();
            cache = new LruCache<String, Bitmap>(low ? 1 << 20 : 2 << 20) {
                @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
            };
        }
        return cache;
    }

    /** {@code name} null for a number without a contact; {@code uri} null without a photo. */
    void set(String name, String uri, int sizePx) {
        String initial = "";
        if (name != null) {
            for (int i = 0; i < name.length(); ) {
                int c = name.codePointAt(i);
                if (Character.isLetter(c)) {
                    initial = new String(Character.toChars(Character.toUpperCase(c)));
                    break;
                }
                i += Character.charCount(c);
            }
        }
        letter = initial;
        wanted = uri;
        show(uri == null ? null : cache(getContext()).get(uri + sizePx));
        if (uri == null || bitmap != null) return;
        Context app = getContext().getApplicationContext();
        LruCache<String, Bitmap> kept = cache(app);
        Bg.run(() -> {
            Bitmap b = decode(app, Uri.parse(uri), sizePx);
            if (b == null) return;
            Bg.main.post(() -> {
                kept.put(uri + sizePx, b);
                // The row may show somebody else by now.
                if (uri.equals(wanted)) show(b);
            });
        });
    }

    private void show(Bitmap b) {
        bitmap = b;
        photo.setShader(b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        invalidate();
    }

    /** No larger than shown. */
    private static Bitmap decode(Context c, Uri u, int size) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(u)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            o.inSampleSize = 1;
            while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= size) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            try (InputStream in = c.getContentResolver().openInputStream(u)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        float r = Math.min(getWidth(), getHeight()) / 2f, x = getWidth() / 2f, y = getHeight() / 2f;
        if (bitmap != null) {
            float scale = 2 * r / Math.min(bitmap.getWidth(), bitmap.getHeight());
            fit.setScale(scale, scale);
            fit.postTranslate(x - bitmap.getWidth() * scale / 2, y - bitmap.getHeight() * scale / 2);
            photo.getShader().setLocalMatrix(fit);
            canvas.drawCircle(x, y, r, photo);
            return;
        }
        paint.setColor(getContext().getColor(letter.isEmpty() ? R.color.surface_high : R.color.tint));
        canvas.drawCircle(x, y, r, paint);
        if (letter.isEmpty()) {
            int h = (int) (r * .55f);
            nobody.setBounds((int) x - h, (int) y - h, (int) x + h, (int) y + h);
            nobody.draw(canvas);
        } else {
            paint.setColor(getContext().getColor(R.color.accent));
            paint.setTextSize(r * .9f);
            canvas.drawText(letter, x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }
    }
}
