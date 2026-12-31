package ar.fran.bloody.alarm;

import android.animation.ValueAnimator;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import ar.fran.bloody.Ui;

/**
 * Makes a button answer to a long press only, filling up meanwhile. Clicks that are not touches, from TalkBack or a
 * keyboard, still work at once.
 */
final class Hold implements View.OnTouchListener {
    /** Long enough that a sleeping hand does not get there. */
    private static final int TIME = 3000;

    /** Off: the button works with a tap. */
    boolean on;
    private final View button;
    private final Drawable fill;
    private final Runnable done;
    private ValueAnimator filling;

    Hold(View button, int shade) {
        this.button = button;
        done = () -> {
            release();
            button.performClick();
        };
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(shade);
        shape.setCornerRadius(Ui.dp(button.getContext(), 14));
        fill = new ClipDrawable(shape, Gravity.LEFT, ClipDrawable.HORIZONTAL);
        button.setBackground(new LayerDrawable(new Drawable[]{button.getBackground(), fill}));
        button.setOnTouchListener(this);
    }

    @Override public boolean onTouch(View v, MotionEvent e) {
        if (!on) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                release();
                // The time is counted apart: with animations off, the animator ends at once.
                v.postDelayed(done, TIME);
                filling = ValueAnimator.ofInt(0, 10000).setDuration(TIME);
                filling.setInterpolator(new LinearInterpolator());
                filling.addUpdateListener(a -> fill.setLevel((int) a.getAnimatedValue()));
                filling.start();
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getX() < 0 || e.getY() < 0 || e.getX() > v.getWidth() || e.getY() > v.getHeight()) release();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                release();
                break;
            default:
        }
        return true;
    }

    /** Lets go: the count starts over. */
    void release() {
        button.removeCallbacks(done);
        if (filling != null) filling.cancel();
        filling = null;
        fill.setLevel(0);
    }
}
