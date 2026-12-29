package ar.fran.bloody.calendar;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import ar.fran.bloody.Ui;
import java.util.function.IntConsumer;

/** Takes horizontal drags from its child to change the period: -1 before, 1 after. */
final class SwipeFrame extends FrameLayout {
    IntConsumer onSwipe;
    private float x, y;
    private final int slop;

    SwipeFrame(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            x = e.getX();
            y = e.getY();
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && onSwipe != null) {
            float dx = Math.abs(e.getX() - x), dy = Math.abs(e.getY() - y);
            if (dx > slop * 2 && dx > dy * 2) {
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            x = e.getX();
            y = e.getY();
            return onSwipe != null;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_UP && onSwipe != null) {
            float dx = e.getX() - x;
            if (Math.abs(dx) > Ui.dp(getContext(), 48) && Math.abs(dx) > Math.abs(e.getY() - y)) onSwipe.accept(dx > 0 ? -1 : 1);
        }
        return true;
    }
}
