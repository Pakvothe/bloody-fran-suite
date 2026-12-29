package ar.fran.bloody.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import ar.fran.bloody.Ui;

/** The welcome's drawing: the home screen in three strokes, the clock, the favorite that leads and the rest. */
final class WelcomeArt extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    WelcomeArt(Context c) {
        super(c);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(getContext(), 120));
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, w = getWidth(), mid = w / 2;
        color(ar.fran.bloody.R.color.surface_high);
        c.drawRoundRect(0, 0, w, getHeight(), 14 * d, 14 * d, paint);
        color(ar.fran.bloody.R.color.tint);
        c.drawCircle(mid, 60 * d, 52 * d, paint);
        color(ar.fran.bloody.R.color.text);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5 * d);
        c.drawCircle(mid - 62 * d, 60 * d, 26 * d, paint);
        c.drawLine(mid - 62 * d, 60 * d, mid - 62 * d, 45 * d, paint);
        c.drawLine(mid - 62 * d, 60 * d, mid - 50 * d, 66 * d, paint);
        paint.setStyle(Paint.Style.FILL);
        color(ar.fran.bloody.R.color.dim);
        c.drawRoundRect(mid - 8 * d, 34 * d, mid + 52 * d, 44 * d, 5 * d, 5 * d, paint);
        c.drawRoundRect(mid - 8 * d, 54 * d, mid + 70 * d, 66 * d, 6 * d, 6 * d, paint);
        color(ar.fran.bloody.R.color.action);
        c.drawRoundRect(mid - 8 * d, 76 * d, mid + 92 * d, 92 * d, 8 * d, 8 * d, paint);
    }

    private void color(int res) {
        paint.setColor(getContext().getColor(res));
    }
}
