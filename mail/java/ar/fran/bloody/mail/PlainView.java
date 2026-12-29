package ar.fran.bloody.mail;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.SpannableString;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;
import ar.fran.bloody.Ui;

/** A message of plain text: links open when tapped and show themselves when held; the rest can be selected. */
@SuppressLint("ViewConstructor")
final class PlainView extends TextView {
    /** As much as is shown of one text. */
    static final int MOST = 200_000;

    private float x, y;

    PlainView(Context c, String text, HtmlView.Links links) {
        super(c);
        setTextSize(16);
        setTextColor(c.getColor(ar.fran.bloody.R.color.text));
        setTypeface(Ui.regular(c));
        setLineSpacing(0, 1.2f);
        setLinkTextColor(c.getColor(ar.fran.bloody.R.color.accent));
        // Finding links costs: not in a text of hundreds of pages.
        SpannableString s = new SpannableString(text.length() > MOST ? text.substring(0, MOST) : text);
        if (s.length() < 60_000) {
            Linkify.addLinks(s, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
            for (URLSpan u : s.getSpans(0, s.length(), URLSpan.class)) {
                int from = s.getSpanStart(u), to = s.getSpanEnd(u);
                s.removeSpan(u);
                String url = u.getURL();
                s.setSpan(new ClickableSpan() {
                    @Override public void onClick(View v) { links.open(url); }
                }, from, to, 0);
                marks.add(new Mark(from, to, url));
            }
        }
        setText(s);
        setTextIsSelectable(true);
        setMovementMethod(LinkMovementMethod.getInstance());
        setOnLongClickListener(v -> {
            if (getLayout() == null) return false;
            int line = getLayout().getLineForVertical((int) y - getTotalPaddingTop());
            int at = getLayout().getOffsetForHorizontal(line, x - getTotalPaddingLeft());
            for (Mark m : marks) {
                if (at >= m.from && at < m.to) {
                    links.show(m.url);
                    return true;
                }
            }
            return false;
        });
    }

    private static final class Mark {
        final int from, to;
        final String url;

        Mark(int from, int to, String url) {
            this.from = from;
            this.to = to;
            this.url = url;
        }
    }

    private final java.util.List<Mark> marks = new java.util.ArrayList<>();

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        x = e.getX();
        y = e.getY();
        return super.onTouchEvent(e);
    }
}
