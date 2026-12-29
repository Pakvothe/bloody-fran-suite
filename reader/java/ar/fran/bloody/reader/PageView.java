package ar.fran.bloody.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import ar.fran.bloody.Ui;

/** One page of an EPUB. It draws when told to and never otherwise. */
final class PageView extends View implements Pages.Painter {
    private final BookActivity book;
    private final Page colors;
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path marks = new Path(), ribbon = new Path();
    private final RectF box = new RectF();

    Pages pages;
    int page;
    boolean marked;
    /** A stretch to mark, as found by a search. */
    int findFrom, findTo;
    String section = "", percent = "";
    /** Where the text of the page starts inside the view. */
    int originX, originY;

    PageView(BookActivity book) {
        super(book);
        this.book = book;
        colors = book.colors;
        small.setTypeface(Ui.regular(book));
        small.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, getResources().getDisplayMetrics()));
        setFocusable(true);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) { book.measured(); }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(colors.paper);
        Pages p = pages;
        if (p == null) return;
        int w = getWidth() - getPaddingLeft() - getPaddingRight();
        originX = getPaddingLeft() + (w - p.setup.width) / 2;
        originY = getPaddingTop() + book.topMargin();

        canvas.save();
        canvas.translate(originX, originY);
        if (findTo > findFrom) {
            marks.rewind();
            p.highlight(page, findFrom, findTo, marks);
            paint.setColor(colors.mark);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(marks, paint);
        }
        Pages.Inline.painter = this;
        int slack = Ui.dp(getContext(), 12);
        p.visit(page, (it, first, last, top) -> {
            if (it.block.kind == Chapter.RULE) {
                paint.setColor(colors.faint);
                for (int i = -1; i <= 1; i++) canvas.drawCircle(p.setup.width / 2f + i * it.height, top + it.height / 2f, it.height / 9f, paint);
            } else if (it.picture != null) {
                box.set(it.x, top, it.x + it.width, top + it.height);
                picture(canvas, it.picture.path, box);
            } else if (it.layout != null) {
                canvas.save();
                canvas.translate(it.x, top - it.top(first));
                canvas.clipRect(-slack, it.top(first), it.width + slack, it.bottom(last - 1));
                it.layout.getPaint().setColor(colors.ink);
                it.layout.draw(canvas);
                canvas.restore();
            }
        });
        Pages.Inline.painter = null;
        canvas.restore();

        // The footer: where one is, out of the way of the text.
        small.setColor(colors.faint);
        float base = getHeight() - getPaddingBottom() - Ui.dp(getContext(), 14);
        float right = originX + p.setup.width;
        float room = p.setup.width - small.measureText(percent) - Ui.dp(getContext(), 16);
        CharSequence name = TextUtils.ellipsize(section, small, Math.max(0, room), TextUtils.TruncateAt.END);
        canvas.drawText(name, 0, name.length(), originX, base, small);
        canvas.drawText(percent, right - small.measureText(percent), base, small);

        if (marked) {
            float d = Ui.dp(getContext(), 1), x = right - 14 * d, y = getPaddingTop();
            ribbon.rewind();
            ribbon.moveTo(x, y);
            ribbon.lineTo(x + 14 * d, y);
            ribbon.lineTo(x + 14 * d, y + 24 * d);
            ribbon.lineTo(x + 7 * d, y + 18 * d);
            ribbon.lineTo(x, y + 24 * d);
            ribbon.close();
            paint.setColor(colors.accent);
            canvas.drawPath(ribbon, paint);
        }
    }

    @Override public void picture(Canvas canvas, String path, RectF into) {
        Bitmap image = book.bitmap(path, (int) into.width());
        if (image != null) {
            // Opaque again: the colour used last may have been a see-through one.
            paint.setColor(0xFF000000);
            canvas.drawBitmap(image, null, into, paint);
        } else {
            paint.setColor(colors.faint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(getContext(), 1));
            canvas.drawRect(into, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        book.describe(info, pages == null ? "" : pages.text(page));
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        return book.act(action) || super.performAccessibilityAction(action, args);
    }

    /** The page changed: draw it, and tell TalkBack. */
    void turned() {
        invalidate();
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }
}
