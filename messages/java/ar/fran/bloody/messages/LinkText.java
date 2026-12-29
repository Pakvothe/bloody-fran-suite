package ar.fran.bloody.messages;

import android.content.Context;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;

/** Text whose links open when tapped and whose long press still reaches the message. */
final class LinkText extends TextView {
    LinkText(Context c) { super(c); }

    private ClickableSpan at(MotionEvent e) {
        if (!(getText() instanceof Spanned) || getLayout() == null) return null;
        int x = (int) e.getX() - getTotalPaddingLeft(), y = (int) e.getY() - getTotalPaddingTop();
        int line = getLayout().getLineForVertical(y);
        if (x < getLayout().getLineLeft(line) || x > getLayout().getLineRight(line)) return null;
        int offset = getLayout().getOffsetForHorizontal(line, x);
        ClickableSpan[] found = ((Spanned) getText()).getSpans(offset, offset, ClickableSpan.class);
        return found.length > 0 ? found[0] : null;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP
                && e.getEventTime() - e.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
            ClickableSpan link = at(e);
            if (link != null) {
                cancelLongPress();
                setPressed(false);
                link.onClick(this);
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
