package ar.fran.bloody.mail;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ListView;
import ar.fran.bloody.Ui;

/** The list of conversations: a row swiped to either side is put away, and pulling down from the top looks again. */
final class MailList extends ListView {
    interface Gestures {
        /** Whether the row at this adapter position (headers included) can be swiped away. */
        boolean canSwipe(int position);

        /** The item that was under the finger when it touched, wherever the list has put it since. */
        void swiped(Object item);

        /** How far it has been pulled, from 0 to 1 and beyond; -1 when let go without asking. */
        void pull(float amount);

        void pulled();
    }

    private final Gestures gestures;
    private final int slop;
    private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG), words = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable icon;
    /** The row under the finger, and one still sliding away after its swipe. */
    private View row, leaving;
    private Object item;
    private int position;
    private float downX, downY;
    private boolean swiping, pulling, mayPull, sideways;
    private VelocityTracker speed;

    MailList(Context c, Gestures gestures) {
        super(c);
        this.gestures = gestures;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        back.setColor(c.getColor(ar.fran.bloody.R.color.tint));
        words.setColor(c.getColor(ar.fran.bloody.R.color.accent));
        words.setTypeface(Ui.strong(c));
        words.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14,
                c.getResources().getDisplayMetrics()));
        icon = Ui.icon(c, R.drawable.ic_archive, ar.fran.bloody.R.color.accent, 24);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (row != null && row.getTranslationX() != 0) {
            Context c = getContext();
            float x = row.getTranslationX();
            float top = row.getTop(), bottom = row.getBottom(), middle = (top + bottom) / 2;
            float radius = Ui.dp(c, 14);
            canvas.drawRoundRect(row.getLeft(), top, row.getRight(), bottom, radius, radius, back);
            String word = c.getString(R.string.archive);
            float wide = words.measureText(word);
            int side = Ui.dp(c, 24);
            float left = x > 0 ? row.getLeft() + Ui.dp(c, 20) : row.getRight() - Ui.dp(c, 20) - side - Ui.dp(c, 8) - wide;
            icon.setBounds((int) left, (int) middle - side / 2, (int) left + side, (int) middle + side / 2);
            icon.draw(canvas);
            canvas.drawText(word, left + side + Ui.dp(c, 8), middle - (words.ascent() + words.descent()) / 2, words);
        }
        super.dispatchDraw(canvas);
    }

    private boolean atTop() {
        return getFirstVisiblePosition() == 0 && (getChildCount() == 0 || getChildAt(0).getTop() >= getPaddingTop());
    }

    private void down(MotionEvent e) {
        downX = e.getX();
        downY = e.getY();
        swiping = pulling = sideways = false;
        mayPull = atTop();
        // One on its way out is let finish: stopping it would undo that swipe.
        if (row != null && row != leaving) {
            row.animate().cancel();
            row.setTranslationX(0);
            row.setHasTransientState(false);
        }
        int at = pointToPosition((int) downX, (int) downY);
        // The accounts and categories above the mail scroll sideways by themselves.
        row = at == INVALID_POSITION || at < getHeaderViewsCount() ? null : getChildAt(at - getFirstVisiblePosition());
        if (row == leaving) row = null;
        position = at;
        item = row == null ? null : getItemAtPosition(at);
    }

    /** Whether this movement is one of ours. */
    private boolean claims(MotionEvent e) {
        float dx = e.getX() - downX, dy = e.getY() - downY;
        if (!swiping && !pulling && !sideways) {
            if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f && row != null) {
                // A row that cannot be swiped is not opened by trying either.
                if (gestures.canSwipe(position)) {
                    swiping = true;
                    row.setHasTransientState(true);
                    speed = VelocityTracker.obtain();
                } else {
                    sideways = true;
                }
            } else if (mayPull && dy > slop * 2 && dy > Math.abs(dx) && atTop()) {
                pulling = true;
            }
            if (swiping || pulling) {
                downX = e.getX();
                downY = e.getY();
                getParent().requestDisallowInterceptTouchEvent(true);
            }
        }
        return swiping || pulling || sideways;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) down(e);
        else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && claims(e)) return true;
        return super.onInterceptTouchEvent(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int what = e.getActionMasked();
        if (what == MotionEvent.ACTION_DOWN) {
            down(e);
            return super.onTouchEvent(e);
        }
        boolean already = swiping || pulling || sideways;
        if (what == MotionEvent.ACTION_MOVE && claims(e)) {
            if (!already) {
                MotionEvent stop = MotionEvent.obtain(e);
                stop.setAction(MotionEvent.ACTION_CANCEL);
                super.onTouchEvent(stop);
                stop.recycle();
            }
        }
        if (sideways) return true;
        if (swiping && row != null) {
            speed.addMovement(e);
            if (what == MotionEvent.ACTION_MOVE) {
                row.setTranslationX(e.getX() - downX);
                invalidate();
            } else if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
                release(what == MotionEvent.ACTION_UP);
            }
            return true;
        }
        if (pulling) {
            float amount = Math.max(0, e.getY() - downY) / Ui.dp(getContext(), 120);
            if (what == MotionEvent.ACTION_MOVE) gestures.pull(amount);
            else if (what == MotionEvent.ACTION_UP && amount >= 1) {
                pulling = false;
                gestures.pulled();
            } else if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
                pulling = false;
                gestures.pull(-1);
            }
            return true;
        }
        return super.onTouchEvent(e);
    }

    private void release(boolean lifted) {
        swiping = false;
        speed.computeCurrentVelocity(1000);
        float x = row.getTranslationX(), v = speed.getXVelocity();
        speed.recycle();
        speed = null;
        boolean away = lifted && (Math.abs(x) > row.getWidth() * 0.35f
                || Math.abs(v) > Ui.dp(getContext(), 700) && v * x > 0 && Math.abs(x) > Ui.dp(getContext(), 48));
        View gone = row;
        Object swiped = item;
        if (away) leaving = gone;
        gone.animate().translationX(away ? Math.signum(x) * gone.getWidth() : 0).setDuration(away ? 160 : 200)
                .setUpdateListener(a -> invalidate()).withEndAction(() -> {
                    gone.setHasTransientState(false);
                    if (away) {
                        if (leaving == gone) leaving = null;
                        gone.setTranslationX(0);
                        gestures.swiped(swiped);
                    }
                    invalidate();
                });
    }

}
