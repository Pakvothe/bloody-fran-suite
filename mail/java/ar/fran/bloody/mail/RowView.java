package ar.fran.bloody.mail;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import ar.fran.bloody.Ui;

/**
 * One conversation of the list, drawn by itself: who, subject, the start of the text, when, and the account's color.
 * A single view, so binding and scrolling cost as little as they can.
 */
final class RowView extends View {
    private final TextPaint who = paint(16), subject = paint(15), snippet = paint(14), date = paint(12);
    private final Paint strip = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float pad, gap;
    private final boolean large;
    private final Drawable clip, star, check;
    private final android.graphics.drawable.Drawable unreadTile, readTile, chosenTile;
    private final android.graphics.RectF box = new android.graphics.RectF();
    private String name = "", title = "", text = "", when = "", account = "";
    private int count, color;
    private boolean unread, starred, files, chosen;
    private CharSequence nameCut, titleCut, textCut;
    private int cutFor = -1;

    RowView(Context c) {
        super(c);
        pad = Ui.dp(c, 14);
        gap = Ui.dp(c, 3);
        large = c.getResources().getConfiguration().fontScale >= 1.5f;
        clip = Ui.icon(c, R.drawable.ic_attach, ar.fran.bloody.R.color.dim, 16);
        star = Ui.icon(c, R.drawable.ic_star_full, ar.fran.bloody.R.color.accent, 16);
        check = Ui.icon(c, ar.fran.bloody.R.drawable.b_check, ar.fran.bloody.R.color.accent, 22);
        unreadTile = tile(c, ar.fran.bloody.R.color.surface_high);
        readTile = tile(c, ar.fran.bloody.R.color.surface);
        chosenTile = Ui.chosen(c, 14);
        setBackground(readTile);
    }

    private static android.graphics.drawable.Drawable tile(Context c, int colorRes) {
        android.graphics.drawable.GradientDrawable d = Ui.shape(c, c.getColor(colorRes), 14);
        // What was read stays back: no edge.
        if (colorRes != ar.fran.bloody.R.color.surface) {
            d.setStroke(Math.max(1, Ui.dp(c, 1)), c.getColor(ar.fran.bloody.R.color.card_line));
        }
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(
                c.getColor(ar.fran.bloody.R.color.ripple)), d, Ui.shape(c, 0xFFFFFFFF, 14));
    }

    private TextPaint paint(float sp) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics()));
        return p;
    }

    private static String line(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('\r', ' ');
    }

    /** {@code color}: the account's, or 0 where it would say nothing. {@code account}: its name, for TalkBack. */
    void set(Conv v, String who, String when, int color, String account, boolean chosen) {
        Context c = getContext();
        name = line(who);
        title = v.subject == null || v.subject.isEmpty() ? c.getString(R.string.no_subject) : line(v.subject);
        text = v.answered ? c.getString(R.string.sent_line, line(v.snippet)) : line(v.snippet);
        this.when = when;
        this.color = color;
        this.account = account;
        count = v.count;
        unread = v.unread;
        starred = v.starred;
        files = v.files;
        this.chosen = chosen;
        setBackground(chosen ? chosenTile : unread ? unreadTile : readTile);
        setSelected(chosen);
        cutFor = -1;
        setContentDescription(describe());
        requestLayout();
        invalidate();
    }

    private String describe() {
        Context c = getContext();
        StringBuilder s = new StringBuilder();
        if (unread) s.append(c.getString(R.string.unread)).append(". ");
        s.append(name).append(". ").append(title).append(". ").append(text).append(". ").append(when);
        if (count > 1) s.append(". ").append(c.getResources().getQuantityString(R.plurals.messages, count, count));
        if (starred) s.append(". ").append(c.getString(R.string.starred));
        if (files) s.append(". ").append(c.getString(R.string.has_files));
        if (!account.isEmpty()) s.append(". ").append(account);
        return s.toString();
    }

    private static float height(TextPaint p) {
        Paint.FontMetrics m = p.getFontMetrics();
        return m.descent - m.ascent;
    }

    @Override protected void onMeasure(int w, int h) {
        float all = pad * 1.6f + height(who) + height(subject) + height(snippet) + gap * 2;
        if (large) all += height(date) + gap;
        setMeasuredDimension(MeasureSpec.getSize(w), Math.max(Ui.dp(getContext(), 56), Math.round(all)));
    }

    @Override protected void onDraw(Canvas canvas) {
        Context c = getContext();
        float left = pad + (color != 0 ? Ui.dp(c, 6) : 0), right = getWidth() - pad;
        if (color != 0) {
            strip.setColor(color);
            box.set(Ui.dp(c, 6), pad, Ui.dp(c, 10), getHeight() - pad);
            canvas.drawRoundRect(box, Ui.dp(c, 2), Ui.dp(c, 2), strip);
        }
        int textColor = c.getColor(ar.fran.bloody.R.color.text), soft = c.getColor(ar.fran.bloody.R.color.text_dim),
                dim = c.getColor(ar.fran.bloody.R.color.dim);
        who.setTypeface(unread ? Ui.strong(c) : Ui.regular(c));
        who.setColor(unread ? textColor : soft);
        subject.setTypeface(unread ? Ui.strong(c) : Ui.regular(c));
        subject.setColor(unread ? textColor : soft);
        snippet.setTypeface(Ui.regular(c));
        snippet.setColor(dim);
        date.setTypeface(unread ? Ui.strong(c) : Ui.regular(c));
        date.setColor(c.getColor(unread ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.dim));

        float dateWide = chosen ? Ui.dp(c, 22) : date.measureText(when);
        String many = count > 1 ? " " + count : "";
        float countWide = date.measureText(many);
        float marks = (files ? Ui.dp(c, 22) : 0) + (starred ? Ui.dp(c, 22) : 0);
        float dot = unread ? Ui.dp(c, 16) : 0;
        int width = getWidth();
        if (cutFor != width) {
            cutFor = width;
            float nameRoom = right - left - dot - countWide - (large ? (chosen ? dateWide : 0) : dateWide + Ui.dp(c, 8));
            nameCut = TextUtils.ellipsize(name, who, Math.max(0, nameRoom), TextUtils.TruncateAt.END);
            titleCut = TextUtils.ellipsize(title, subject, right - left, TextUtils.TruncateAt.END);
            textCut = TextUtils.ellipsize(text, snippet, Math.max(0, right - left - marks), TextUtils.TruncateAt.END);
        }

        float y = pad * 0.8f - who.getFontMetrics().ascent;
        if (unread) {
            strip.setColor(c.getColor(ar.fran.bloody.R.color.accent));
            canvas.drawCircle(left + Ui.dp(c, 5), y - who.getTextSize() * 0.36f, Ui.dp(c, 5), strip);
        }
        canvas.drawText(nameCut, 0, nameCut.length(), left + dot, y, who);
        date.setTextAlign(Paint.Align.LEFT);
        if (count > 1) {
            int before = date.getColor();
            date.setColor(dim);
            canvas.drawText(many, left + dot + who.measureText(nameCut, 0, nameCut.length()), y, date);
            date.setColor(before);
        }
        if (chosen) {
            int top = Math.round(pad * 0.8f);
            check.setBounds(Math.round(right) - Ui.dp(c, 22), top, Math.round(right), top + Ui.dp(c, 22));
            check.draw(canvas);
        } else if (!large) {
            canvas.drawText(when, right - dateWide, y, date);
        }
        y += who.getFontMetrics().descent + gap - subject.getFontMetrics().ascent;
        canvas.drawText(titleCut, 0, titleCut.length(), left, y, subject);
        y += subject.getFontMetrics().descent + gap - snippet.getFontMetrics().ascent;
        canvas.drawText(textCut, 0, textCut.length(), left, y, snippet);
        float x = right;
        for (int i = 0; i < 2; i++) {
            Drawable d = i == 0 ? star : clip;
            if (i == 0 ? !starred : !files) continue;
            int side = Ui.dp(c, 16), bottom = Math.round(y + Ui.dp(c, 3));
            d.setBounds(Math.round(x) - side, bottom - side, Math.round(x), bottom);
            d.draw(canvas);
            x -= Ui.dp(c, 22);
        }
        if (large) {
            y += snippet.getFontMetrics().descent + gap - date.getFontMetrics().ascent;
            canvas.drawText(when, left, y, date);
        }
    }
}
