package ar.fran.bloody.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import ar.fran.bloody.R;
import ar.fran.bloody.Ui;
import java.util.List;
import java.util.function.LongFunction;

/**
 * Hours side by side, drawn by one view: time, sky, temperature on its curve, chance and amount of rain, wind, gusts
 * and where the wind goes. With {@code legend} it draws only the names of the rows, to stand beside the strip.
 */
final class HourStrip extends View {
    private final List<Forecast.Hour> hours;
    private final boolean legend;
    private final Paint glyph = Glyphs.paint(), line = Glyphs.paint(), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint time, temp, chance, small, wind, gust, name;
    private final String[] times, temps, chances, waters, winds, gusts;
    private final String[] names;
    private final float column, curve, icon, pad;
    private float yTime, yIcon, yCurve, yChance, yWater, yWind, yGust, yArrow;
    private final int lowest, highest;

    HourStrip(Context c, List<Forecast.Hour> hours, LongFunction<String> clock, String[] rowNames, boolean legend) {
        super(c);
        this.hours = hours;
        this.legend = legend;
        names = rowNames;
        time = text(c, 12, R.color.dim, Ui.regular(c));
        temp = text(c, 17, R.color.text, Ui.mono(c));
        chance = text(c, 14, R.color.text, Ui.mono(c));
        small = text(c, 12, R.color.dim, Ui.mono(c));
        wind = text(c, 15, R.color.text, Ui.mono(c));
        gust = text(c, 14, R.color.text_dim, Ui.mono(c));
        name = text(c, 12, R.color.dim, Ui.regular(c));
        name.setTextAlign(Paint.Align.LEFT);
        line.setColor(c.getColor(R.color.hairline));
        line.setStrokeWidth(Ui.dp(c, 2));
        dot.setColor(c.getColor(R.color.accent));
        glyph.setColor(c.getColor(R.color.text_dim));
        icon = Ui.dp(c, 26);
        curve = Ui.dp(c, 28);
        pad = Ui.dp(c, 12);

        // The legend has the same rows and none of the hours: nothing of theirs is worked out for it.
        int n = legend ? 0 : hours.size();
        times = new String[n];
        temps = new String[n];
        chances = new String[n];
        waters = new String[n];
        winds = new String[n];
        gusts = new String[n];
        float widest = Ui.dp(c, 52);
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            Forecast.Hour h = hours.get(i);
            times[i] = clock.apply(h.time);
            temps[i] = h.temp == Forecast.NONE ? "–" : h.temp + "°";
            chances[i] = h.chance == Forecast.NONE ? "–" : h.chance + "%";
            waters[i] = h.water.equals("0") ? "" : MainActivity.decimal(h.water);
            winds[i] = h.wind == Forecast.NONE ? "–" : Integer.toString(h.wind);
            gusts[i] = h.gust == Forecast.NONE ? "–" : Integer.toString(h.gust);
            widest = Math.max(widest, Math.max(time.measureText(times[i]), chance.measureText(chances[i])) + Ui.dp(c, 8));
            if (h.temp != Forecast.NONE) {
                low = Math.min(low, h.temp);
                high = Math.max(high, h.temp);
            }
        }
        lowest = low;
        highest = high;
        column = widest;

        float y = pad;
        y += height(time);
        yTime = y - time.getFontMetrics().descent;
        y += Ui.dp(c, 6);
        yIcon = y;
        y += icon + Ui.dp(c, 8);
        y += height(temp);
        yCurve = y + Ui.dp(c, 4);
        y += curve + Ui.dp(c, 12);
        y += height(chance);
        yChance = y - chance.getFontMetrics().descent;
        y += height(small);
        yWater = y - small.getFontMetrics().descent;
        y += Ui.dp(c, 8) + height(wind);
        yWind = y - wind.getFontMetrics().descent;
        y += height(gust);
        yGust = y - gust.getFontMetrics().descent;
        y += Ui.dp(c, 6);
        yArrow = y + Ui.dp(c, 9);

        if (legend) setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private Paint text(Context c, float sp, int color, Typeface face) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Past 1.4 the rows would take the whole screen; TalkBack reads them in full.
        float scale = Math.min(c.getResources().getConfiguration().fontScale, 1.4f);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, sp * scale, c.getResources().getDisplayMetrics()));
        p.setColor(c.getColor(color));
        p.setTypeface(face);
        p.setTextAlign(Paint.Align.CENTER);
        return p;
    }

    private static float height(Paint p) {
        Paint.FontMetrics m = p.getFontMetrics();
        return m.descent - m.ascent;
    }

    /** All the hours in words, put together only when a screen reader asks. */
    @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (!legend) info.setContentDescription(describe(getContext()));
    }

    private String describe(Context c) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < times.length; i++) {
            s.append(c.getString(ar.fran.bloody.weather.R.string.hour_spoken, times[i], temps[i], chances[i], winds[i],
                    gusts[i])).append(". ");
        }
        return s.toString();
    }

    @Override protected void onMeasure(int w, int h) {
        float wide = column * hours.size();
        if (legend) {
            wide = 0;
            for (String s : names) wide = Math.max(wide, name.measureText(s));
            wide += Ui.dp(getContext(), 16);
        }
        setMeasuredDimension(Math.round(wide), Math.round(yArrow + Ui.dp(getContext(), 9) + pad));
    }

    private float curveY(int t) {
        return highest == lowest ? yCurve + curve / 2 : yCurve + curve * (highest - t) / (float) (highest - lowest);
    }

    @Override protected void onDraw(Canvas c) {
        if (legend) {
            float left = Ui.dp(getContext(), 12);
            c.drawText(names[0], left, yChance, name);
            c.drawText(names[1], left, yWater, name);
            c.drawText(names[2], left, yWind, name);
            c.drawText(names[3], left, yGust, name);
            return;
        }
        // At most a day of columns, recorded once: scrolling moves them without drawing again.
        for (int i = 0; i < hours.size(); i++) {
            Forecast.Hour h = hours.get(i);
            float x = column * i + column / 2;
            c.drawText(times[i], x, yTime, time);
            Glyphs.draw(c, h.icon, h.isDay == 0, x - icon / 2, yIcon, icon, glyph);
            if (h.temp != Forecast.NONE) {
                float y = curveY(h.temp);
                if (i + 1 < hours.size() && hours.get(i + 1).temp != Forecast.NONE) {
                    c.drawLine(x, y, x + column, curveY(hours.get(i + 1).temp), line);
                }
                c.drawCircle(x, y, Ui.dp(getContext(), 3), dot);
                c.drawText(temps[i], x, y - Ui.dp(getContext(), 9), temp);
            }
            boolean likely = h.chance != Forecast.NONE && h.chance >= 40;
            chance.setColor(getContext().getColor(likely ? R.color.accent : R.color.text_dim));
            c.drawText(chances[i], x, yChance, chance);
            c.drawText(waters[i], x, yWater, small);
            c.drawText(winds[i], x, yWind, wind);
            c.drawText(gusts[i], x, yGust, gust);
            if (h.direction != Forecast.NONE) Glyphs.wind(c, h.direction, x, yArrow, Ui.dp(getContext(), 16), glyph);
        }
    }
}
