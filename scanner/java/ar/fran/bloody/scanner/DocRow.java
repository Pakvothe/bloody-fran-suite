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

    @Override protected void onMeasure(int w, int h) {
        float text = name.getFontSpacing() + detail.getFontSpacing() * 2 + Ui.dp(getContext(), 20);
        setMeasuredDimension(MeasureSpec.getSize(w), (int) Math.max(Ui.dp(getContext(), 84), text));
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
        float left = pad * 2 + tw, room = getWidth() - left - pad;
        // The name on one line; what is known of it takes a second one when it has to.
        CharSequence first = TextUtils.ellipsize(title, name, room, TextUtils.TruncateAt.MIDDLE);
        int cut = detail.breakText(about, true, room, null);
        boolean two = cut < about.length();
        if (two && about.lastIndexOf(" · ", cut) > 0) cut = about.lastIndexOf(" · ", cut);
        float all = name.getFontSpacing() + detail.getFontSpacing() * (two ? 2 : 1), y = (h - all) / 2 - name.ascent();
        c.drawText(first, 0, first.length(), left, y, name);
        y += detail.getFontSpacing();
        c.drawText(about, 0, cut, left, y, detail);
        if (two) {
            String rest = about.substring(cut).replaceFirst("^ · ", "");
            CharSequence second = TextUtils.ellipsize(rest, detail, room, TextUtils.TruncateAt.END);
            c.drawText(second, 0, second.length(), left, y + detail.getFontSpacing(), detail);
        }
    }
}
