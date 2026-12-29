package ar.fran.bloody.calendar;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** The shape of the other screens: a top bar and one column, no wider than 640dp. */
final class Form {
    final LinearLayout root, bar, column;
    final TextView title;
    private final Activity activity;

    Form(Activity a, CharSequence name) {
        activity = a;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 8), 0);
        bar.addView(icon(R.drawable.ic_back, R.string.back, v -> a.onBackPressed()));
        title = Ui.text(a, name, 20, R.color.text);
        title.setPadding(Ui.dp(a, 8), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 24));
    }

    ScrollView scroll;

    /** Puts the column in a scroller and on screen. */
    void show(BloodyScreen screen) {
        scroll = new ScrollView(activity);
        FrameLayout center = new FrameLayout(activity);
        int width = activity.getResources().getConfiguration().screenWidthDp;
        center.addView(column, new FrameLayout.LayoutParams(width > 640 ? Ui.dp(activity, 640) : -1, -2, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        screen.accept(root);
    }

    interface BloodyScreen {
        void accept(View root);
    }

    ImageButton icon(int drawable, int description, View.OnClickListener click) {
        ImageButton b = new ImageButton(activity);
        b.setImageResource(drawable);
        b.setBackground(Ui.round(activity, 0, 24));
        b.setContentDescription(activity.getString(description));
        b.setOnClickListener(click);
        b.setMinimumWidth(Ui.dp(activity, 48));
        b.setMinimumHeight(Ui.dp(activity, 48));
        return b;
    }

    TextView text(CharSequence s, float sp, int color) {
        TextView t = Ui.text(activity, s, sp, color);
        t.setPadding(0, Ui.dp(activity, 6), 0, Ui.dp(activity, 6));
        column.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    /** A small heading over a part of the form. */
    void label(int text) {
        TextView t = text(activity.getString(text), 13, R.color.text_dim);
        t.setPadding(0, Ui.dp(activity, 14), 0, 0);
        t.setAccessibilityHeading(true);
    }

    /** A wide, tappable line that shows a value. */
    TextView field(CharSequence value, View.OnClickListener click) {
        TextView t = Ui.button(activity, value, 16, R.color.text, R.color.surface, null, click);
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        t.setPadding(Ui.dp(activity, 12), Ui.dp(activity, 8), Ui.dp(activity, 12), Ui.dp(activity, 8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Ui.dp(activity, 6);
        column.addView(t, p);
        return t;
    }

    static TextView action(BloodyActivity a, int text, boolean main, View.OnClickListener click) {
        TextView t = Ui.button(a, a.getString(text), 15, main ? R.color.on_accent : R.color.accent,
                main ? R.color.accent : R.color.surface, null, click);
        t.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 8));
        return t;
    }
}
