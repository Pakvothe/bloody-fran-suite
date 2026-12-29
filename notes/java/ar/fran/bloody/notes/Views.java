package ar.fran.bloody.notes;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import ar.fran.bloody.Ui;
import java.util.function.IntConsumer;

/** Pieces shared by both screens, on top of the ones every app shares. */
final class Views {
    private Views() {}

    static final int[] COLORS = {0, R.color.label_1, R.color.label_2, R.color.label_3, R.color.label_4,
            R.color.label_5, R.color.label_6};
    static final int[] COLOR_NAMES = {R.string.color_none, R.string.color_1, R.string.color_2, R.string.color_3,
            R.string.color_4, R.string.color_5, R.string.color_6};

    static ImageView icon(Context c, int drawable, int description, View.OnClickListener click) {
        ImageView b = Ui.iconButton(c, drawable, c.getString(description), false, click);
        b.setTooltipText(c.getString(description));
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)));
        return b;
    }

    static void enable(View b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.3f);
    }

    /** The mark of a label; color 0, without one, is an empty ring. */
    static GradientDrawable dot(Context c, int color, float sizeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        if (color > 0 && color < COLORS.length) d.setColor(c.getColor(COLORS[color]));
        else d.setStroke(Ui.dp(c, 1.8f), c.getColor(R.color.dim));
        d.setSize(Ui.dp(c, sizeDp), Ui.dp(c, sizeDp));
        d.setBounds(0, 0, Ui.dp(c, sizeDp), Ui.dp(c, sizeDp));
        return d;
    }

    /** A 48dp target holding a dot, ringed when chosen. */
    static View swatch(Context c, int color, boolean chosen, View.OnClickListener click) {
        ImageView v = new ImageView(c);
        v.setImageDrawable(dot(c, color, 24));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(chosen ? Ui.chosen(c, 999) : Ui.round(c, 0, 999));
        v.setContentDescription(c.getString(COLOR_NAMES[color]));
        v.setSelected(chosen);
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(click);
        v.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)));
        return v;
    }

    /** Every label in a line that scrolls on a narrow phone. */
    static View colorPicker(Context c, int chosen, IntConsumer pick) {
        LinearLayout line = new LinearLayout(c);
        for (int i = 0; i < COLORS.length; i++) {
            int which = i;
            line.addView(swatch(c, i, i == chosen, v -> pick.accept(which)));
        }
        HorizontalScrollView scroll = new HorizontalScrollView(c);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(line);
        return scroll;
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
            if (child.getVisibility() == GONE) {
                setMeasuredDimension(width, 0);
                return;
            }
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
