package ar.fran.bloody.files;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import ar.fran.bloody.Ui;

/** A thin line filled up to a part: storage used, or how far a copy got. Redrawn only when that changes. */
final class Bar extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float part;

    Bar(Context c) {
        super(c);
        track.setColor(c.getColor(R.color.hairline));
        fill.setColor(c.getColor(R.color.action));
    }

    void set(float value) {
        float v = Math.round(Math.max(0, Math.min(1, value)) * 500) / 500f;
        if (v == part) return;
        part = v;
        invalidate();
    }

    @Override protected void onMeasure(int width, int height) {
        setMeasuredDimension(MeasureSpec.getSize(width), Ui.dp(getContext(), 6));
    }

    @Override protected void onDraw(Canvas canvas) {
        float h = getHeight(), r = h / 2, w = getWidth();
        canvas.drawRoundRect(0, 0, w, h, r, r, track);
        if (part > 0) canvas.drawRoundRect(0, 0, Math.max(h, w * part), h, r, r, fill);
    }
}
