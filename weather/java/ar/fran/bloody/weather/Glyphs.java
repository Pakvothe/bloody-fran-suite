package ar.fran.bloody.weather;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.HashMap;
import java.util.Map;

/** Line drawings of the sky and of the wind, on a 24 unit square, drawn in code. Each is drawn once and stamped after. */
final class Glyphs {
    static final int SUN = 0, PARTLY = 1, CLOUD = 2, FOG = 3, DRIZZLE = 4, RAIN = 5, FREEZING = 6, SNOW = 7, STORM = 8;
    /** Not skies: a drop, an arrow that points up, a locate mark. */
    static final int DROP = 9, ARROW = 10;

    private static final Path cloud = new Path(), moon = new Path(), drop = new Path(), arrow = new Path(), bolt = new Path();

    static {
        cloud.moveTo(7, 18.5f);
        cloud.cubicTo(4.5f, 18.5f, 3, 16.8f, 3, 14.7f);
        cloud.cubicTo(3, 12.7f, 4.6f, 11, 6.6f, 11);
        cloud.cubicTo(7, 8, 9.4f, 6, 12.3f, 6);
        cloud.cubicTo(15.3f, 6, 17.6f, 8.2f, 17.8f, 11.1f);
        cloud.cubicTo(19.9f, 11.2f, 21, 12.8f, 21, 14.7f);
        cloud.cubicTo(21, 16.8f, 19.5f, 18.5f, 17, 18.5f);
        cloud.close();
        moon.moveTo(19.5f, 14.5f);
        moon.cubicTo(18.4f, 15, 17.2f, 15.3f, 16, 15.3f);
        moon.cubicTo(11.9f, 15.3f, 8.7f, 12.1f, 8.7f, 8);
        moon.cubicTo(8.7f, 6.8f, 9, 5.6f, 9.5f, 4.5f);
        moon.cubicTo(6.3f, 5.8f, 4, 8.9f, 4, 12.5f);
        moon.cubicTo(4, 17.2f, 7.8f, 20, 12, 20);
        moon.cubicTo(15.6f, 20, 18.2f, 17.7f, 19.5f, 14.5f);
        moon.close();
        drop.moveTo(12, 3.5f);
        drop.cubicTo(12, 3.5f, 5.5f, 10.5f, 5.5f, 14.5f);
        drop.cubicTo(5.5f, 18.1f, 8.4f, 21, 12, 21);
        drop.cubicTo(15.6f, 21, 18.5f, 18.1f, 18.5f, 14.5f);
        drop.cubicTo(18.5f, 10.5f, 12, 3.5f, 12, 3.5f);
        drop.close();
        arrow.moveTo(12, 3);
        arrow.lineTo(18.5f, 20);
        arrow.lineTo(12, 16);
        arrow.lineTo(5.5f, 20);
        arrow.close();
        bolt.moveTo(12.8f, 13);
        bolt.lineTo(10, 18);
        bolt.lineTo(13.2f, 18);
        bolt.lineTo(11, 22.5f);
    }

    private Glyphs() {}

    static Paint paint() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.7f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    /**
     * Every glyph already drawn, by kind, size and stroke, without colour. A stroked path is worked out again by the
     * graphics chip on every frame of a scroll, and a week of them was too much for a small phone.
     */
    private static final Map<String, Bitmap> stamps = new HashMap<>();
    private static final Paint STAMP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    /** {@code size} pixels wide and tall, from the top left corner given. Main thread only. */
    static void draw(Canvas c, int kind, boolean night, float left, float top, float size, Paint p) {
        int side = Math.round(size);
        if (side < 1) return;
        String key = kind + (night ? "n" : "d") + side + " " + p.getStrokeWidth();
        Bitmap b = stamps.get(key);
        if (b == null) {
            // A few sizes in use at a time; other screens and text sizes start again.
            if (stamps.size() > 60) stamps.clear();
            // Strokes may reach a little past the square.
            b = Bitmap.createBitmap(side + 2 * EDGE, side + 2 * EDGE, Bitmap.Config.ALPHA_8);
            Canvas on = new Canvas(b);
            on.translate(EDGE, EDGE);
            Paint ink = new Paint(p);
            ink.setColor(0xFF000000);
            sketch(on, kind, night, side, ink);
            stamps.put(key, b);
        }
        STAMP.setColor(p.getColor());
        c.drawBitmap(b, left - EDGE, top - EDGE, STAMP);
    }

    private static final int EDGE = 4;

    /** White, to be tinted by whoever shows it: for the widget, which another app draws. */
    static Bitmap picture(int kind, boolean night, int side) {
        Bitmap b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Paint ink = paint();
        ink.setColor(0xFFFFFFFF);
        sketch(new Canvas(b), kind, night, side, ink);
        return b;
    }

    /** One at a time: the widget draws from its own thread and the paths are shared. */
    private static synchronized void sketch(Canvas c, int kind, boolean night, float size, Paint p) {
        c.save();
        c.scale(size / 24, size / 24);
        switch (kind) {
            case SUN:
                if (night) c.drawPath(moon, p);
                else sun(c, 12, 12, 4.2f, p);
                break;
            case PARTLY:
                c.save();
                c.clipOutPath(shifted(0.86f, 0, 4));
                if (night) {
                    c.translate(8, -1);
                    c.scale(0.62f, 0.62f);
                    c.drawPath(moon, p);
                } else {
                    sun(c, 15.5f, 8.5f, 3.4f, p);
                }
                c.restore();
                c.drawPath(shifted(0.86f, 0, 4), p);
                break;
            case CLOUD:
                c.translate(0, -0.5f);
                c.drawPath(cloud, p);
                break;
            case FOG:
                c.drawPath(shifted(0.85f, 1.8f, -1), p);
                c.drawLine(5, 18.5f, 19, 18.5f, p);
                c.drawLine(7.5f, 22, 16.5f, 22, p);
                break;
            case DRIZZLE:
            case RAIN:
            case FREEZING:
            case SNOW:
            case STORM:
                c.drawPath(shifted(0.85f, 1.8f, -2.5f), p);
                below(c, kind, p);
                break;
            case DROP:
                c.drawPath(drop, p);
                break;
            default:
                Paint.Style style = p.getStyle();
                p.setStyle(Paint.Style.FILL_AND_STROKE);
                c.drawPath(arrow, p);
                p.setStyle(style);
        }
        c.restore();
    }

    private static final Path scratch = new Path();
    private static final android.graphics.Matrix matrix = new android.graphics.Matrix();

    private static Path shifted(float scale, float x, float y) {
        matrix.setScale(scale, scale);
        matrix.postTranslate(x, y);
        cloud.transform(matrix, scratch);
        return scratch;
    }

    private static void below(Canvas c, int kind, Paint p) {
        if (kind == STORM) {
            c.drawPath(bolt, p);
            return;
        }
        for (int i = 0; i < 3; i++) {
            float x = 8 + i * 4.2f;
            if (kind == DRIZZLE) {
                float y = i == 1 ? 21 : 17.5f;
                c.drawLine(x, y, x - 0.3f, y + 0.8f, p);
            } else if (kind == SNOW || kind == FREEZING && i == 1) {
                float y = i == 1 ? 20.5f : 18.5f;
                c.drawLine(x - 1.3f, y, x + 1.3f, y, p);
                c.drawLine(x, y - 1.3f, x, y + 1.3f, p);
            } else {
                c.drawLine(x, 16.8f, x - 1.6f, 21.5f, p);
            }
        }
    }

    private static void sun(Canvas c, float x, float y, float r, Paint p) {
        c.drawCircle(x, y, r, p);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            float sin = (float) Math.sin(a), cos = (float) Math.cos(a);
            c.drawLine(x + cos * (r + 2.6f), y + sin * (r + 2.6f), x + cos * (r + 4.4f), y + sin * (r + 4.4f), p);
        }
    }

    /** The wind comes from {@code degrees}; the arrow points where it goes. */
    static void wind(Canvas c, int degrees, float x, float y, float size, Paint p) {
        c.save();
        c.rotate(degrees + 180, x, y);
        draw(c, ARROW, false, x - size / 2, y - size / 2, size, p);
        c.restore();
    }

    /** One glyph as a view, a square of the size given. Silent: the words beside it say the same. */
    static final class Picture extends View {
        private final Paint p = paint();
        private final int side;
        private int kind, degrees;
        private boolean night;

        Picture(Context c, int kind, boolean night, int sizeDp, int color) {
            super(c);
            this.kind = kind;
            this.night = night;
            side = ar.fran.bloody.Ui.dp(c, sizeDp);
            p.setColor(c.getColor(color));
            // Large drawings keep a thin line.
            if (sizeDp > 40) p.setStrokeWidth(1.25f);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        /** An arrow for a wind that comes from these degrees. */
        Picture blowing(int degrees) {
            this.degrees = degrees;
            return this;
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(side, side);
        }

        @Override protected void onDraw(Canvas c) {
            if (kind == ARROW) wind(c, degrees, side / 2f, side / 2f, side, p);
            else Glyphs.draw(c, kind, night, 0, 0, side, p);
        }
    }
}
