package ar.fran.bloody;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

/** Small pieces shared by the screens, built in code: no layout files to inflate. */
public final class Ui {
    private Ui() {}

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static RippleDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(c, radiusDp));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(c, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.ripple)), shape, mask);
    }

    public static TextView text(Context c, CharSequence s, float sp, int colorRes) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(c.getColor(colorRes));
        return t;
    }

    /** A text button; at least 48dp tall, readable by TalkBack through {@code description}. */
    public static TextView button(Context c, CharSequence s, float sp, int textColor, int background,
                                  CharSequence description, View.OnClickListener click) {
        TextView t = text(c, s, sp, textColor);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setMinWidth(dp(c, 48));
        t.setBackground(round(c, background == 0 ? 0 : c.getColor(background), 18));
        t.setClickable(true);
        t.setFocusable(true);
        if (description != null) t.setContentDescription(description);
        t.setOnClickListener(click);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(v, i);
                i.setClassName("android.widget.Button");
            }
        });
        return t;
    }

    public static void copy(Context c, CharSequence s) {
        c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", s));
        // Android 13 shows its own notice.
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(c, R.string.copied, Toast.LENGTH_SHORT).show();
    }
}
