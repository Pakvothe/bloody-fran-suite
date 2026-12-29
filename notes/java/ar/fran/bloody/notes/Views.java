package ar.fran.bloody.notes;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Spannable;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import ar.fran.bloody.Ui;

/** Pieces shared by both screens. */
final class Views {
    private Views() {}

    static final int[] COLORS = {0, R.color.label_1, R.color.label_2, R.color.label_3, R.color.label_4,
            R.color.label_5, R.color.label_6};
    static final int[] COLOR_NAMES = {R.string.color_none, R.string.color_1, R.string.color_2, R.string.color_3,
            R.string.color_4, R.string.color_5, R.string.color_6};

    /** A 48dp button with a picture; {@code description} is what TalkBack reads. */
    static ImageButton icon(Context c, int drawable, int description, View.OnClickListener click) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(drawable);
        b.setImageTintList(ColorStateList.valueOf(c.getColor(R.color.text)));
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(Ui.round(c, 0, 24));
        b.setContentDescription(c.getString(description));
        b.setTooltipText(c.getString(description));
        b.setOnClickListener(click);
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)));
        return b;
    }

    static void enable(ImageButton b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.3f);
    }

    /** Lines of text are unreadable across a whole tablet: its child is at most 640dp wide, centered. */
    static final class Column extends ViewGroup {
        Column(Context c, View child) {
            super(c);
            addView(child);
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w), inner = Math.min(width, Ui.dp(getContext(), 640));
            View child = getChildAt(0);
            child.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY), h);
            setMeasuredDimension(width, resolveSize(child.getMeasuredHeight(), h));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            View child = getChildAt(0);
            int left = (r - l - child.getMeasuredWidth()) / 2;
            child.layout(left, 0, left + child.getMeasuredWidth(), b - t);
        }
    }

    // Links and phone numbers: tappable while the field is being read, plain text while it is being written.

    static void linkify(EditText e) {
        if (!e.hasFocus() && e.length() < 20_000 && mayHaveLink(e.getText())) {
            Linkify.addLinks(e.getText(), Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES | Linkify.PHONE_NUMBERS);
        }
    }

    /** A link, an address or a number needs a dot, an at sign or a digit. */
    private static boolean mayHaveLink(CharSequence s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.' || c == '@' || c >= '0' && c <= '9') return true;
        }
        return false;
    }

    private static URLSpan linkAt(EditText e, float x, float y) {
        if (e.getLayout() == null) return null;
        int line = e.getLayout().getLineForVertical((int) y - e.getTotalPaddingTop() + e.getScrollY());
        float left = x - e.getTotalPaddingLeft() + e.getScrollX();
        if (left < e.getLayout().getLineLeft(line) || left > e.getLayout().getLineRight(line)) return null;
        int at = e.getLayout().getOffsetForHorizontal(line, left);
        Spannable s = e.getText();
        URLSpan[] found = s.getSpans(at, at, URLSpan.class);
        return found.length > 0 ? found[0] : null;
    }

    static void tappableLinks(EditText e) {
        final float[] down = new float[2];
        final URLSpan[] link = new URLSpan[1];
        int slop = ViewConfiguration.get(e.getContext()).getScaledTouchSlop();
        e.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                link[0] = e.hasFocus() ? null : linkAt(e, event.getX(), event.getY());
                down[0] = event.getX();
                down[1] = event.getY();
                return link[0] != null;
            }
            if (link[0] == null) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    && Math.abs(event.getX() - down[0]) < slop && Math.abs(event.getY() - down[1]) < slop) {
                link[0].onClick(e);
            }
            return true;
        });
    }
}
