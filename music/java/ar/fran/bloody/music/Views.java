package ar.fran.bloody.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import ar.fran.bloody.R;
import ar.fran.bloody.Ui;

/** The pieces only this app needs. */
final class Views {
    private Views() {}

    /** No wider than 640dp, in the middle. */
    static FrameLayout narrow(Context c, View child) {
        FrameLayout f = new FrameLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w), most = Ui.dp(c, 640);
                int side = Math.max(0, (width - most) / 2);
                setPadding(side, 0, side, 0);
                super.onMeasure(w, h);
            }
        };
        f.addView(child, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    /** A square cover with round corners, or a quiet drawing where there is none. It takes what room it is given. */
    static class Cover extends View {
        private Bitmap picture;
        private final Drawable icon;
        private final Drawable back;
        private final int most;
        private final android.graphics.Rect to = new android.graphics.Rect();

        Cover(Context c, int iconRes, int mostDp) {
            super(c);
            icon = Ui.icon(c, iconRes, R.color.accent, 48);
            back = new android.graphics.drawable.ColorDrawable(c.getColor(R.color.tint));
            most = Ui.dp(c, mostDp);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(to, Math.min(Ui.dp(c, 24), to.width() / 5f));
                }
            });
            setClipToOutline(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(Bitmap b) {
            if (b == picture) return;
            picture = b;
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            int side = Math.min(most, Math.min(w, h));
            to.set((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2);
            invalidateOutline();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (to.width() < Ui.dp(getContext(), 40)) return;
            if (picture != null) {
                canvas.drawBitmap(picture, null, to, null);
                return;
            }
            back.setBounds(to);
            back.draw(canvas);
            int half = icon.getBounds().width() / 2;
            canvas.translate(to.centerX() - half, to.centerY() - half);
            icon.draw(canvas);
        }
    }

    /** An icon over a word, which lights up when it is on. */
    static TextView toggle(Context c, int icon, CharSequence word, boolean on, View.OnClickListener click) {
        TextView t = Ui.text(c, word, 13, on ? R.color.accent : R.color.text_dim);
        t.setTypeface(on ? Ui.strong(c) : Ui.regular(c));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(c, 64));
        t.setPadding(Ui.dp(c, 2), Ui.dp(c, 8), Ui.dp(c, 2), Ui.dp(c, 8));
        t.setCompoundDrawablePadding(Ui.dp(c, 4));
        t.setCompoundDrawablesRelative(null, Ui.icon(c, icon, on ? R.color.accent : R.color.text_dim, 24), null, null);
        t.setBackground(on ? Ui.chosen(c, 14) : Ui.round(c, c.getColor(R.color.surface), 14));
        t.setClickable(true);
        t.setFocusable(true);
        t.setSelected(on);
        t.setOnClickListener(click);
        return t;
    }

    /** A round button with a surface; {@code main} is the one in red. */
    static ImageView round(Context c, int icon, CharSequence description, boolean main, float iconDp, View.OnClickListener click) {
        ImageView v = Ui.iconButton(c, icon, description, false, click);
        v.setImageDrawable(Ui.icon(c, icon, main ? R.color.on_accent : R.color.text, iconDp));
        if (main) v.setBackground(Ui.round(c, c.getColor(R.color.action), 999));
        return v;
    }

    /** Buttons side by side that share the width. */
    static LinearLayout side(Context c, View... parts) {
        LinearLayout l = new LinearLayout(c);
        l.setBaselineAligned(false);
        for (int i = 0; i < parts.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) p.setMarginStart(Ui.dp(c, 8));
            l.addView(parts[i], p);
        }
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams margins(Context c, int width, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
        p.setMargins(Ui.dp(c, left), Ui.dp(c, top), Ui.dp(c, right), Ui.dp(c, bottom));
        return p;
    }
}
