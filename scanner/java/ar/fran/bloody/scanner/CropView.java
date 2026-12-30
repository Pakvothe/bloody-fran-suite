package ar.fran.bloody.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import ar.fran.bloody.Ui;

/** A photo with the four corners of its sheet, to be dragged, and a magnifier while one is. */
final class CropView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path quad = new Path(), outside = new Path(), lens = new Path();
    private final Matrix place = new Matrix();
    private Bitmap photo;
    private int degrees;
    /** Fractions of the upright photo's sides. */
    final float[] corners = {0, 0, 1, 0, 1, 1, 0, 1};
    private float left, top, width, height;
    private int held = -1;
    private float grabX, grabY;

    CropView(Context c) {
        super(c);
    }

    void show(Bitmap b, int orientation) {
        photo = b;
        degrees = orientation;
        place();
        invalidate();
    }

    int uprightWidth() { return degrees % 180 == 0 ? photo.getWidth() : photo.getHeight(); }

    int uprightHeight() { return degrees % 180 == 0 ? photo.getHeight() : photo.getWidth(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { place(); }

    private void place() {
        if (photo == null || getWidth() == 0) return;
        float margin = Ui.dp(getContext(), 24);
        int w = uprightWidth(), h = uprightHeight();
        float s = Math.max(0.01f, Math.min((getWidth() - 2 * margin) / w, (getHeight() - 2 * margin) / h));
        width = w * s;
        height = h * s;
        left = (getWidth() - width) / 2;
        top = (getHeight() - height) / 2;
        place.set(Images.upright(photo.getWidth(), photo.getHeight(), degrees));
        place.postScale(s, s);
        place.postTranslate(left, top);
    }

    private float x(int i) { return left + corners[i * 2] * width; }

    private float y(int i) { return top + corners[i * 2 + 1] * height; }

    @Override protected void onDraw(Canvas c) {
        if (photo == null) return;
        Context x = getContext();
        c.drawBitmap(photo, place, paint);
        quad.rewind();
        quad.moveTo(x(0), y(0));
        for (int i = 1; i < 4; i++) quad.lineTo(x(i), y(i));
        quad.close();
        outside.rewind();
        outside.addRect(left, top, left + width, top + height, Path.Direction.CW);
        outside.addPath(quad);
        outside.setFillType(Path.FillType.EVEN_ODD);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x80000000);
        c.drawPath(outside, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(x, 3));
        paint.setColor(x.getColor(R.color.action));
        c.drawPath(quad, paint);
        for (int i = 0; i < 4; i++) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x55FFFFFF);
            c.drawCircle(x(i), y(i), Ui.dp(x, i == held ? 18 : 14), paint);
            paint.setStyle(Paint.Style.STROKE);
            // A dark edge under the white ring: seen on paper too.
            paint.setStrokeWidth(Ui.dp(x, 5));
            paint.setColor(0x99000000);
            c.drawCircle(x(i), y(i), Ui.dp(x, i == held ? 18 : 14), paint);
            paint.setStrokeWidth(Ui.dp(x, 3));
            paint.setColor(0xFFFFFFFF);
            c.drawCircle(x(i), y(i), Ui.dp(x, i == held ? 18 : 14), paint);
        }
        if (held >= 0) magnify(c);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF000000);
    }

    /** What is under the finger, larger, in the upper corner away from it. */
    private void magnify(Canvas c) {
        Context x = getContext();
        float r = Math.min(Ui.dp(x, 64), Math.min(getWidth(), getHeight()) / 4f), gap = Ui.dp(x, 8);
        float px = x(held), py = y(held);
        float cx = px < getWidth() / 2f ? getWidth() - r - gap : r + gap, cy = r + gap;
        lens.rewind();
        lens.addCircle(cx, cy, r, Path.Direction.CW);
        c.save();
        c.clipPath(lens);
        c.drawColor(0xFF000000);
        c.translate(cx, cy);
        c.scale(3, 3);
        c.translate(-px, -py);
        paint.setColor(0xFF000000);
        paint.setStyle(Paint.Style.FILL);
        c.drawBitmap(photo, place, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(x, 1));
        paint.setColor(x.getColor(R.color.action));
        c.drawPath(quad, paint);
        c.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(x, 3));
        paint.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, r, paint);
        paint.setStrokeWidth(Ui.dp(x, 1));
        c.drawLine(cx - r / 4, cy, cx + r / 4, cy, paint);
        c.drawLine(cx, cy - r / 4, cx, cy + r / 4, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (photo == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float best = Ui.dp(getContext(), 56);
                held = -1;
                for (int i = 0; i < 4; i++) {
                    float d = (float) Math.hypot(e.getX() - x(i), e.getY() - y(i));
                    if (d < best) {
                        best = d;
                        held = i;
                    }
                }
                if (held < 0) return false;
                // The corner keeps its distance to the finger, so that it stays in sight.
                grabX = x(held) - e.getX();
                grabY = y(held) - e.getY();
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (held < 0) return true;
                float[] next = corners.clone();
                next[held * 2] = Math.max(0, Math.min(1, (e.getX() + grabX - left) / width));
                next[held * 2 + 1] = Math.max(0, Math.min(1, (e.getY() + grabY - top) / height));
                // A move that would cross the sides over is not taken.
                if (valid(next)) System.arraycopy(next, 0, corners, 0, 8);
                break;
            }
            default:
                held = -1;
        }
        invalidate();
        return true;
    }

    private boolean valid(float[] c) {
        int w = uprightWidth(), h = uprightHeight();
        float[] px = new float[8];
        for (int i = 0; i < 8; i += 2) {
            px[i] = c[i] * w;
            px[i + 1] = c[i + 1] * h;
        }
        return Core.size(w, h, 1000, px) != null;
    }
}
