package ar.fran.bloody.recorder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import ar.fran.bloody.Ui;

/** One recording of the list, drawn by itself: play, its name, length and size. */
final class RowView extends View {
    private final TextPaint name, detail;
    private final Drawable tile, disc, play;
    private final int pad, gap, icon, inset;
    private String title = "", second = "";
    private StaticLayout lines;

    RowView(Context c) {
        super(c);
        pad = Ui.dp(c, 14);
        gap = Ui.dp(c, 4);
        icon = Ui.dp(c, 44);
        inset = Ui.dp(c, 4);
        name = paint(c, 17, ar.fran.bloody.R.color.text);
        name.setTypeface(Ui.strong(c));
        detail = paint(c, 14, ar.fran.bloody.R.color.text_dim);
        detail.setTypeface(Ui.regular(c));
        tile = Ui.tile(c);
        tile.setCallback(this);
        disc = Ui.shape(c, c.getColor(ar.fran.bloody.R.color.tint), 999);
        play = Ui.icon(c, R.drawable.ic_play, ar.fran.bloody.R.color.accent, 22);
        setClickable(false);
        setBackground(tile);
    }

    private static TextPaint paint(Context c, float sp, int color) {
        TextPaint p = new TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics()));
        p.setColor(c.getColor(color));
        return p;
    }

    void bind(Recording r) {
        title = r.name;
        second = r.detail;
        lines = null;
        setContentDescription(r.name + ", " + r.detail);
        requestLayout();
        invalidate();
    }

    /** The name on up to two lines: with large text it must not lose its end, where names differ. */
    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), room = Math.max(1, width - icon - 3 * pad);
        if (lines == null || lines.getWidth() != room) {
            lines = StaticLayout.Builder.obtain(title, 0, title.length(), name, room).setMaxLines(getResources().getConfiguration().fontScale >= 1.5f ? 3 : 2)
                    .setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build();
        }
        int text = lines.getHeight() + gap + (int) (detail.descent() - detail.ascent());
        setMeasuredDimension(width, Math.max(Ui.dp(getContext(), 72), text + 2 * pad));
    }

    @Override protected void onDraw(Canvas canvas) {
        int h = getHeight();
        int top = (h - icon) / 2;
        disc.setBounds(pad, top, pad + icon, top + icon);
        disc.draw(canvas);
        int half = play.getBounds().width() / 2;
        canvas.save();
        canvas.translate(pad + icon / 2 - half + inset / 2, h / 2 - half);
        play.draw(canvas);
        canvas.restore();
        int x = pad + icon + pad;
        float block = lines.getHeight() + gap + detail.descent() - detail.ascent();
        float y = (h - block) / 2;
        canvas.save();
        canvas.translate(x, y);
        lines.draw(canvas);
        canvas.restore();
        canvas.drawText(second, x, y + lines.getHeight() + gap - detail.ascent(), detail);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Button");
    }
}
