package ar.fran.bloody.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import ar.fran.bloody.R;
import ar.fran.bloody.Ui;

/** One day of the week: name, sky, chance of rain, and its low and high on a bar shared by all the days. */
final class DayRow extends View {
    private final Forecast.Day day;
    private final String name, chance, low, high;
    private final int weekLow, weekHigh;
    private final Paint glyph = Glyphs.paint(), bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title, rain, cold, warm;
    private final float nameWide, chanceWide, numberWide, pad, icon;
    private final boolean tall;
    private final RectF box = new RectF();

    DayRow(Context c, Forecast.Day day, String name, String spoken, float nameWide, int weekLow, int weekHigh) {
        super(c);
        this.day = day;
        this.name = name;
        this.weekLow = weekLow;
        this.weekHigh = weekHigh;
        title = text(c, 16, R.color.text, Ui.strong(c));
        rain = text(c, 13, R.color.text_dim, Ui.mono(c));
        cold = text(c, 16, R.color.text_dim, Ui.mono(c));
        warm = text(c, 16, R.color.text, Ui.mono(c));
        glyph.setColor(c.getColor(R.color.text_dim));
        chance = day.chance == Forecast.NONE || day.chance < 5 ? "" : day.chance + "%";
        low = day.low == Forecast.NONE ? "–" : day.low + "°";
        high = day.high == Forecast.NONE ? "–" : day.high + "°";
        pad = Ui.dp(c, 16);
        icon = Ui.dp(c, 26);
        this.nameWide = nameWide;
        chanceWide = rain.measureText("100%");
        numberWide = Math.max(warm.measureText("-88°"), warm.measureText(high));
        // Where name, sky, rain and both numbers leave no room for the bar, the bar goes below.
        float screen = c.getResources().getDisplayMetrics().widthPixels;
        tall = screen - Ui.dp(c, 32) < pad * 2 + nameWide + icon + chanceWide + numberWide * 2 + Ui.dp(c, 110);
        setContentDescription(spoken);
        setClickable(true);
        setFocusable(true);
        setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(c.getColor(R.color.ripple)), null, Ui.shape(c, 0xFFFFFFFF, 14)));
    }

    static Paint text(Context c, float sp, int color, Typeface face) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float scale = Math.min(c.getResources().getConfiguration().fontScale, 1.6f);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, sp * scale, c.getResources().getDisplayMetrics()));
        p.setColor(c.getColor(color));
        p.setTypeface(face);
        return p;
    }

    private float line() { return title.getTextSize() * 1.35f; }

    @Override protected void onMeasure(int w, int h) {
        float all = tall ? line() * 2 + Ui.dp(getContext(), 24) : Math.max(Ui.dp(getContext(), 56), line() + pad);
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(all));
    }

    @Override protected void onDraw(Canvas c) {
        float width = getWidth(), mid = tall ? Ui.dp(getContext(), 8) + line() / 2 : getHeight() / 2f;
        float base = mid - (title.ascent() + title.descent()) / 2;
        c.drawText(name, pad, base, title);
        float x = pad + nameWide;
        Glyphs.draw(c, day.icon, false, x, mid - icon / 2, icon, glyph);
        x += icon + Ui.dp(getContext(), 8);
        c.drawText(chance, x, base, rain);
        x += chanceWide + Ui.dp(getContext(), 8);
        float left = x, right = width - pad;
        if (tall) {
            mid += line() + Ui.dp(getContext(), 8);
            base = mid - (title.ascent() + title.descent()) / 2;
            left = pad;
        }
        c.drawText(low, left + numberWide - cold.measureText(low), base, cold);
        c.drawText(high, right - warm.measureText(high), base, warm);
        float from = left + numberWide + Ui.dp(getContext(), 10), to = right - numberWide - Ui.dp(getContext(), 10);
        if (to <= from) return;
        float thick = Ui.dp(getContext(), 6);
        box.set(from, mid - thick / 2, to, mid + thick / 2);
        bar.setColor(getContext().getColor(R.color.hairline));
        c.drawRoundRect(box, thick / 2, thick / 2, bar);
        if (day.low == Forecast.NONE || day.high == Forecast.NONE || weekHigh <= weekLow) return;
        float span = to - from, range = weekHigh - weekLow;
        box.left = from + span * (day.low - weekLow) / range;
        box.right = Math.max(box.left + thick, from + span * (day.high - weekLow) / range);
        if (box.right > to) {
            box.left -= box.right - to;
            box.right = to;
        }
        bar.setColor(getContext().getColor(R.color.accent));
        c.drawRoundRect(box, thick / 2, thick / 2, bar);
    }
}
