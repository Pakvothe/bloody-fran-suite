package ar.fran.bloody.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import ar.fran.bloody.R;
import ar.fran.bloody.Ui;

/**
 * One row of any list, drawn by itself: a cover, an icon or a number; two lines; a time; and the button for more.
 * A single view, so that binding and scrolling cost as little as they can.
 */
final class RowView extends View {
    private final TextPaint title, second, side;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final float d;
    private final int picture, textColor, dimColor, accentColor, tintColor, boxColor;
    private final Drawable dots;

    private String line = "", under = "", time = "", number = "";
    private Drawable icon;
    /** The last icon made, kept while the next row asks for the same. */
    private Drawable made;
    private int madeRes, madeColor;
    private Bitmap cover;
    private BitmapShader shader;
    private boolean active, faint;
    private Runnable more;
    private boolean onDots, oneLine;
    private CharSequence lineCut, underCut;
    private int cutFor = -1;

    RowView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        picture = Ui.dp(c, 48);
        textColor = c.getColor(R.color.text);
        dimColor = c.getColor(R.color.text_dim);
        accentColor = c.getColor(R.color.accent);
        tintColor = c.getColor(R.color.tint);
        boxColor = c.getColor(R.color.surface_high);
        title = paint(17, Ui.regular(c));
        second = paint(14, Ui.regular(c));
        side = paint(13, Ui.mono(c));
        dots = Ui.icon(c, R.drawable.b_more, R.color.text_dim, 24);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    // Not a delegate: a list takes the delegate away from the rows it uses again.
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        // Put together only when something reads the screen.
        StringBuilder all = new StringBuilder(line);
        for (String part : new String[]{under, time, active ? getContext().getString(R.string.playing) : ""}) {
            if (!part.isEmpty()) all.append(". ").append(part);
        }
        info.setContentDescription(all);
        if (more != null) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                android.R.id.button1, getContext().getString(R.string.b_more)));
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == android.R.id.button1 && more != null) {
            more.run();
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }

    private TextPaint paint(float sp, android.graphics.Typeface face) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics()));
        p.setTypeface(face);
        return p;
    }

    /** What the row says. {@code active}: it is what plays; {@code faint}: it cannot be played. */
    void set(String line, String under, String time, boolean active, boolean faint, Runnable more) {
        this.line = line.replace('\n', ' ');
        this.under = under.replace('\n', ' ');
        this.time = time;
        this.active = active;
        this.faint = faint;
        this.more = more;
        number = "";
        icon = null;
        cover = null;
        shader = null;
        cutFor = -1;
        // The height only changes with the second line.
        if (getHeight() == 0 || this.under.isEmpty() != oneLine) requestLayout();
        oneLine = this.under.isEmpty();
        invalidate();
    }

    void icon(int res, int color) {
        if (res != madeRes || color != madeColor) {
            made = Ui.icon(getContext(), res, color, 24);
            madeRes = res;
            madeColor = color;
        }
        icon = made;
    }

    void number(String n) {
        number = n;
    }

    /** Null keeps the icon given. */
    void cover(Bitmap b) {
        if (b != null && b != cover) {
            shader = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(picture / (float) b.getWidth(), picture / (float) b.getHeight());
            shader.setLocalMatrix(m);
        } else if (b == null) {
            shader = null;
        }
        cover = b;
        invalidate();
    }

    private static float height(TextPaint p) {
        return p.descent() - p.ascent();
    }

    @Override protected void onMeasure(int w, int h) {
        float text = height(title) + (under.isEmpty() ? 0 : height(second) + 2 * d);
        setMeasuredDimension(MeasureSpec.getSize(w), Math.max(Math.round(68 * d), Math.round(text + 20 * d)));
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        boolean inside = more != null && (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? e.getX() < 56 * d
                : e.getX() > getWidth() - 56 * d);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                onDots = inside;
                invalidate();
                return onDots;
            case MotionEvent.ACTION_UP:
                if (onDots && inside) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    more.run();
                }
                onDots = false;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                onDots = false;
                invalidate();
                return true;
            default:
                return onDots;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        int width = getWidth(), height = getHeight();
        float pad = 16 * d, radius = 10 * d;
        if (active || isPressed()) {
            paint.setShader(null);
            paint.setColor(active ? tintColor : boxColor);
            box.set(8 * d, 2 * d, width - 8 * d, height - 2 * d);
            canvas.drawRoundRect(box, 14 * d, 14 * d, paint);
        }
        float top = (height - picture) / 2f;
        box.set(pad, top, pad + picture, top + picture);
        if (shader != null) {
            canvas.save();
            canvas.translate(pad, top);
            paint.setShader(shader);
            box.offsetTo(0, 0);
            canvas.drawRoundRect(box, radius, radius, paint);
            paint.setShader(null);
            canvas.restore();
        } else {
            paint.setColor(active ? getContext().getColor(R.color.surface) : boxColor);
            canvas.drawRoundRect(box, radius, radius, paint);
            if (!number.isEmpty()) {
                side.setColor(active ? accentColor : dimColor);
                side.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(number, box.centerX(), box.centerY() - (side.ascent() + side.descent()) / 2, side);
            } else if (icon != null) {
                int half = icon.getBounds().width() / 2, x = Math.round(box.centerX()), y = Math.round(box.centerY());
                canvas.save();
                canvas.translate(x - half, y - half);
                icon.draw(canvas);
                canvas.restore();
            }
        }
        float left = pad + picture + 14 * d;
        float right = width - (more != null ? 56 * d : pad);
        if (more != null) {
            int x = Math.round(width - 40 * d), y = height / 2 - Math.round(12 * d);
            if (onDots) {
                paint.setColor(boxColor);
                canvas.drawCircle(x + 12 * d, height / 2f, 22 * d, paint);
            }
            canvas.save();
            canvas.translate(x, y);
            dots.draw(canvas);
            canvas.restore();
        }
        side.setTextAlign(Paint.Align.RIGHT);
        side.setColor(dimColor);
        float timeWide = time.isEmpty() ? 0 : side.measureText(time) + 8 * d;
        // With very large text the second line matters more than the length of the song.
        boolean timed = timeWide > 0 && timeWide < (right - left) * 0.3f;
        if (!timed) timeWide = 0;
        int key = width;
        if (cutFor != key) {
            cutFor = key;
            lineCut = TextUtils.ellipsize(line, title, Math.max(0, right - left), TextUtils.TruncateAt.END);
            underCut = TextUtils.ellipsize(under, second, Math.max(0, right - left - timeWide), TextUtils.TruncateAt.END);
        }
        title.setColor(active ? accentColor : faint ? dimColor : textColor);
        second.setColor(dimColor);
        float all = height(title) + (under.isEmpty() ? 0 : height(second) + 2 * d);
        float y = (height - all) / 2f - title.ascent();
        canvas.drawText(lineCut, 0, lineCut.length(), left, y, title);
        if (!under.isEmpty()) {
            y += title.descent() + 2 * d - second.ascent();
            canvas.drawText(underCut, 0, underCut.length(), left, y, second);
        }
        // Beside the second line, so the name keeps the whole width.
        if (timed) canvas.drawText(time, right, y, side);
    }
}
