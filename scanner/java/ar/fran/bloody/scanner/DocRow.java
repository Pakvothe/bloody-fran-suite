package ar.fran.bloody.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import ar.fran.bloody.Ui;

/** One saved document: its first page, its name and what is known of it. One view, drawn. */
final class DocRow extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint name = new TextPaint(Paint.ANTI_ALIAS_FLAG), detail = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private String title = "", about = "";
    private Bitmap thumb;
    long id;

    DocRow(Context c) {
        super(c);
        name.setTypeface(Ui.strong(c));
        name.setColor(c.getColor(R.color.text));
        name.setTextSize(sp(17));
        detail.setTypeface(Ui.regular(c));
        detail.setColor(c.getColor(R.color.text_dim));
        detail.setTextSize(sp(14));
        setBackground(Ui.tile(c));
    }

    private float sp(float v) {
        return android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    void set(long id, String title, String about, Bitmap thumb) {
        this.id = id;
        this.title = title;
        this.about = about;
        this.thumb = thumb;
        setContentDescription(title + ", " + about);
        requestLayout();
        invalidate();
    }

    // The lines of text, as they fit the last width measured.
    private CharSequence line1 = "", line2, detail1 = "", detail2;

    private int room(int width) { return Math.max(1, width - Ui.dp(getContext(), 44 + 12 * 3)); }

    /** The name whole if it fits in two lines, breaking at a space; what is known of it in one line, or two. */
    private void lines(int room) {
        int cut = name.breakText(title, true, room, null);
        line2 = null;
        if (cut < title.length() && title.lastIndexOf(' ', cut) > 0) {
            cut = title.lastIndexOf(' ', cut);
            line1 = title.substring(0, cut);
            line2 = TextUtils.ellipsize(title.substring(cut + 1), name, room, TextUtils.TruncateAt.MIDDLE);
        } else {
            line1 = TextUtils.ellipsize(title, name, room, TextUtils.TruncateAt.MIDDLE);
        }
        int end = detail.breakText(about, true, room, null);
        detail2 = null;
        if (end < about.length() && about.lastIndexOf(" · ", end) > 0) {
            end = about.lastIndexOf(" · ", end);
            detail1 = about.substring(0, end);
            detail2 = TextUtils.ellipsize(about.substring(end + 3), detail, room, TextUtils.TruncateAt.END);
        } else {
            detail1 = TextUtils.ellipsize(about, detail, room, TextUtils.TruncateAt.END);
        }
    }

    private float textHeight() {
        return name.getFontSpacing() * (line2 != null ? 2 : 1) + detail.getFontSpacing() * (detail2 != null ? 2 : 1);
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        lines(room(width));
        setMeasuredDimension(width, (int) Math.max(Ui.dp(getContext(), 84), textHeight() + Ui.dp(getContext(), 20)));
    }

    @Override protected void onDraw(Canvas c) {
        Context x = getContext();
        int pad = Ui.dp(x, 12), tw = Ui.dp(x, 44), th = Ui.dp(x, 60), h = getHeight();
        box.set(pad, (h - th) / 2f, pad + tw, (h + th) / 2f);
        paint.setColor(0xFFFFFFFF);
        c.drawRect(box, paint);
        if (thumb != null) {
            float s = Math.min(tw / (float) thumb.getWidth(), th / (float) thumb.getHeight());
            float bw = thumb.getWidth() * s, bh = thumb.getHeight() * s;
            box.set(pad + (tw - bw) / 2, (h - bh) / 2f, pad + (tw + bw) / 2, (h + bh) / 2f);
            c.drawBitmap(thumb, null, box, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, Ui.dp(x, 1)));
        paint.setColor(x.getColor(R.color.hairline));
        c.drawRect(box, paint);
        paint.setStyle(Paint.Style.FILL);
        float left = pad * 2 + tw, y = (h - textHeight()) / 2 - name.ascent();
        c.drawText(line1, 0, line1.length(), left, y, name);
        if (line2 != null) c.drawText(line2, 0, line2.length(), left, y += name.getFontSpacing(), name);
        y += detail.getFontSpacing();
        c.drawText(detail1, 0, detail1.length(), left, y, detail);
        if (detail2 != null) c.drawText(detail2, 0, detail2.length(), left, y + detail.getFontSpacing(), detail);
    }
}
