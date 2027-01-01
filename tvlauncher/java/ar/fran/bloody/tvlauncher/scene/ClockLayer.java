package ar.fran.bloody.tvlauncher.scene;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.text.format.DateFormat;

import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

import ar.fran.bloody.tvlauncher.theme.Theme;
import ar.fran.bloody.tvlauncher.util.Typography;

/**
 * Time, seconds hand and date. The layer is the container (scale and position for panel, ambient and OLED);
 * the face is a child node re-recorded once a second. No per-tick allocations except when the day changes.
 */
public final class ClockLayer extends Layer {
    public static final int SECONDS_NUMBER = 0, SECONDS_LINE = 1, SECONDS_OFF = 2;
    public static final int HOUR_SYSTEM = 0, HOUR_24 = 1, HOUR_12 = 2;

    private final Context context;
    public final RenderNode face = new RenderNode("clock.face");
    private NowPlayingPill pill;
    private final Paint time, secs, date, ampm, line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Calendar cal = Calendar.getInstance();
    private TimeZone zone = TimeZone.getDefault();
    private final char[] hhmm = new char[5];
    private final char[] ss = new char[2];
    private String dateText = "", ampmText = "";
    private int dayKey = -1, ampmKey = -1, hhmmLen;
    private int second;
    private Theme theme;
    private int secondsMode = SECONDS_NUMBER, hourFormat = HOUR_SYSTEM;
    private boolean faceDirty = true, system24;
    private final Recorder faceRecorder = this::recordFace;
    /** The face's box on screen: tight bounds so the temporary layer is not full screen. */
    private float faceL, faceT;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable layerOff = () -> face.setUseCompositingLayer(false, null);
    /** Center of the block (time + date) and its height, in real px: the Stage uses them to place the rest. */
    public float centerX, centerY, dateBottom;

    public ClockLayer(Context context) {
        super("clock");
        this.context = context;
        time = Typography.paint(context, 240, 200, true);
        time.setLetterSpacing(-6f / 240f);
        secs = Typography.paint(context, 76, 300, true);
        date = Typography.paint(context, 32, 300, false);
        ampm = Typography.paint(context, 30, 300, false);
        face.setHasOverlappingRendering(false);
        system24 = DateFormat.is24HourFormat(context);
    }

    /** The pill goes below the date and is included in the block's centering. */
    public void setPill(NowPlayingPill p) {
        pill = p;
        faceDirty = true;
    }

    @Override
    protected void onRestore() {
        if (pill != null && theme != null) pill.setTheme(theme);
        faceDirty = true;
    }

    @Override
    public void release() {
        super.release();
        handler.removeCallbacks(layerOff);
        face.setUseCompositingLayer(false, null);
        face.discardDisplayList();
    }

    public void pillChanged() {
        faceDirty = true;
    }

    public void setTheme(Theme t) {
        theme = t;
        time.setColor(t.text);
        secs.setColor(t.seconds);
        ampm.setColor(t.seconds);
        date.setColor(t.textSecondary);
        faceDirty = true;
    }

    public void setSecondsMode(int m) {
        secondsMode = m;
        faceDirty = true;
    }

    public void setHourFormat(int f) {
        hourFormat = f;
        system24 = DateFormat.is24HourFormat(context);
        dayKey = -1;
        faceDirty = true;
    }

    /** Date cached in the snapshot: avoids initializing ICU on the first frame. */
    public void seedDate(int day, String text) {
        if (day >= 0 && !text.isEmpty()) {
            dayKey = day;
            dateText = text;
        }
    }

    public int dateDay() {
        return dayKey;
    }

    public String dateText() {
        return dateText;
    }

    /** Locale or time zone changed: rebuild the date. */
    public void resetDate() {
        zone = TimeZone.getDefault();
        system24 = DateFormat.is24HourFormat(context);
        dayKey = -1;
        // -2 forces recomputing AM/PM also when switching to 24 h (otherwise the old suffix stayed).
        ampmKey = -2;
        ampmText = "";
        faceDirty = true;
    }

    @Override
    protected void onSizeChanged() {
        time.setTextSize(240 * s);
        secs.setTextSize(76 * s);
        date.setTextSize(32 * s);
        ampm.setTextSize(30 * s);
        line.setStrokeWidth(0);
        centerX = w / 2f;
        centerY = 370 * s;
        node.setPivotX(centerX);
        node.setPivotY(centerY);
        faceL = centerX - 700 * s;
        faceT = centerY - 240 * s;
        face.setPosition(Math.round(faceL), Math.round(faceT), Math.round(centerX + 700 * s), Math.round(centerY + 240 * s));
        faceDirty = true;
    }

    /** Called every second. Returns true if the face changed. */
    public boolean tick(long wallMs) {
        // Arithmetic on the time zone offset: Calendar.get() allocates memory on every call.
        long local = wallMs + zone.getOffset(wallMs);
        int secOfDay = (int) Math.floorMod(local / 1000, 86_400L);
        int hour = secOfDay / 3600, min = secOfDay / 60 % 60, sec = secOfDay % 60;
        boolean h24 = hourFormat == HOUR_24 || (hourFormat == HOUR_SYSTEM && system24);
        int shown = h24 ? hour : (hour % 12 == 0 ? 12 : hour % 12);
        int len = 0;
        if (h24 || shown >= 10) hhmm[len++] = (char) ('0' + shown / 10);
        hhmm[len++] = (char) ('0' + shown % 10);
        hhmm[len++] = ':';
        hhmm[len++] = (char) ('0' + min / 10);
        hhmm[len++] = (char) ('0' + min % 10);
        hhmmLen = len;
        ss[0] = (char) ('0' + sec / 10);
        ss[1] = (char) ('0' + sec % 10);
        second = sec;
        int day = (int) Math.floorDiv(local, 86_400_000L);
        if (day != dayKey) {
            dayKey = day;
            cal.setTimeZone(zone);
            cal.setTimeInMillis(wallMs);
            Locale l = Locale.getDefault();
            String d = new SimpleDateFormat(DateFormat.getBestDateTimePattern(l, "EEEEdMMMM"), l).format(cal.getTime());
            dateText = d.isEmpty() ? d : d.substring(0, 1).toUpperCase(l) + d.substring(1);
        }
        int pm = h24 ? -1 : (hour < 12 ? Calendar.AM : Calendar.PM);
        if (pm != ampmKey) {
            ampmKey = pm;
            ampmText = pm < 0 ? "" : (pm == Calendar.AM ? amPm(true) : amPm(false));
        }
        if (secondsMode == SECONDS_OFF && sec != 0 && !faceDirty) return false;
        faceDirty = true;
        return true;
    }

    private static String amPm(boolean am) {
        String[] s = new java.text.DateFormatSymbols(Locale.getDefault()).getAmPmStrings();
        return am ? s[0] : s[1];
    }

    @Override
    protected void prepare() {
        if (!faceDirty || theme == null || w == 0) return;
        faceDirty = false;
        record(face, Math.round(1400 * s), Math.round(480 * s), faceRecorder);
    }

    /**
     * Same as the mockup: a row [HH:mm | 96 px column with AM/PM and seconds] aligned on the baseline
     * and centered as a block; below it, the seconds hand line (if shown) and the date. The whole block is centered
     * at centerY (the 740 px band over the row; in ambient and with a panel, the Stage lowers it to the true center).
     */
    private void recordFace(RecordingCanvas c) {
        c.translate(-faceL, -faceT);
        float tw = time.measureText(hhmm, 0, hhmmLen);
        float colW = secondsMode == SECONDS_NUMBER || !ampmText.isEmpty() ? 96 * s : 0;
        float gap = colW > 0 ? 18 * s : 0;
        Paint.FontMetrics tm = time.getFontMetrics(), dm = date.getFontMetrics();
        float timeBox = 240 * s;                       // line-height: 1
        float lineBox = secondsMode == SECONDS_LINE ? (18 + 2 + 10) * s : 0;
        float dateBox = dm.descent - dm.ascent;
        float pillH = pill != null ? pill.blockHeight() : 0;
        float blockH = timeBox + 4 * s + lineBox + dateBox + pillH;
        float top = centerY - blockH / 2;
        // Baseline of the time within its 240 px box.
        float baseline = top + timeBox / 2 - (tm.ascent + tm.descent) / 2;
        float x = centerX - (tw + gap + colW) / 2;
        c.drawText(hhmm, 0, hhmmLen, x, baseline, time);
        float colX = x + tw + gap;
        if (secondsMode == SECONDS_NUMBER) {
            c.drawText(ss, 0, 2, colX, baseline, secs);
            if (!ampmText.isEmpty()) c.drawText(ampmText, colX, baseline - 76 * s * 0.78f - 12 * s, ampm);
        } else if (!ampmText.isEmpty()) {
            c.drawText(ampmText, colX, baseline, ampm);
        }
        float y = top + timeBox + 4 * s;
        if (secondsMode == SECONDS_LINE) {
            float lw = 560 * s, lx = centerX - lw / 2, ly = y + 18 * s, lh = 2 * s;
            line.setColor(theme.roundBg);
            c.drawRect(lx, ly, lx + lw, ly + lh, line);
            line.setColor(theme.seconds);
            c.drawRect(lx, ly, lx + lw * (second / 60f), ly + lh, line);
            y += lineBox;
        }
        float dw = date.measureText(dateText);
        c.drawText(dateText, centerX - dw / 2, y - dm.ascent, date);
        dateBottom = y + dateBox;
        if (pill != null) {
            float px = centerX - pill.width() / 2, py = dateBottom + 36 * s;
            pill.node.setPosition(Math.round(px), Math.round(py), Math.round(px + pill.width()),
                Math.round(py + 72 * s));
            c.drawRenderNode(pill.node);
        }
    }

    /**
     * While the clock changes scale (panel 0.78, ambient 1.06), the face is a layer: the texture is scaled
     * instead of re-rasterizing the 240 px glyphs at every intermediate size (measured: +1.2 MB native per animation).
     */
    public void beginScale(int ms) {
        handler.removeCallbacks(layerOff);
        face.setUseCompositingLayer(true, null);
        handler.postDelayed(layerOff, ms + 50);
    }

    /** How far the clock moves down to sit at the screen center (ambient and open panel). */
    public float fullScreenShiftY() {
        return h / 2f - centerY;
    }

    @Override
    protected void record(RecordingCanvas c) {
        c.drawRenderNode(face);
    }
}
