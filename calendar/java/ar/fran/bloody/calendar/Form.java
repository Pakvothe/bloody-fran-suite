package ar.fran.bloody.calendar;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** The shape of the other screens: a top bar, one column no wider than 640dp, and maybe an action under it. */
final class Form {
    final LinearLayout root, bar, column;
    ScrollView scroll;
    private final Activity activity;
    private View footer;

    Form(BloodyActivity a, CharSequence name) {
        activity = a;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        bar = Ui.bar(a, name, v -> a.onBackPressed());
        root.addView(bar);
        column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 24));
    }

    static int width(Activity a) {
        return a.getResources().getConfiguration().screenWidthDp > 640 ? Ui.dp(a, 640) : -1;
    }

    /** The one highlighted action of the screen, always in reach. */
    void footer(View v) {
        FrameLayout f = new FrameLayout(activity);
        f.setPadding(Ui.dp(activity, 16), Ui.dp(activity, 8), Ui.dp(activity, 16), Ui.dp(activity, 16));
        f.addView(v, new FrameLayout.LayoutParams(width(activity), -2, Gravity.CENTER_HORIZONTAL));
        footer = f;
    }

    /** Puts the column in a scroller and returns the screen. */
    View build() {
        scroll = new ScrollView(activity);
        FrameLayout center = new FrameLayout(activity);
        center.addView(column, new FrameLayout.LayoutParams(width(activity), -2, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (footer != null) root.addView(footer);
        return root;
    }

    /** Adds a view with {@code above} dp over it. */
    <T extends View> T add(T v, int above) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Ui.dp(activity, above);
        column.addView(v, p);
        return v;
    }

    void label(int text) {
        add(Ui.label(activity, activity.getString(text)), 24).setPadding(Ui.dp(activity, 4), 0, 0, 0);
    }

    LinearLayout card() {
        return add(card(activity), 8);
    }

    /** A card; on a light screen a thin border is what shows it. */
    static LinearLayout card(Activity a) {
        LinearLayout c = Ui.card(a);
        if (a.getResources().getBoolean(R.bool.light_bars)) {
            ((GradientDrawable) c.getBackground()).setStroke(Math.max(1, Ui.dp(a, 1)), a.getColor(R.color.hairline));
        }
        return c;
    }

    /** Puts a row in a card, with a line between it and the one before. */
    static <T extends View> T into(LinearLayout card, T row) {
        if (card.getChildCount() > 0) {
            View line = new View(card.getContext());
            line.setBackgroundColor(card.getContext().getColor(R.color.hairline));
            card.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(card.getContext(), 1))));
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** A line of text after a dot of the calendar's color. */
    static LinearLayout calendarRow(Activity a, int color, CharSequence name, CharSequence second, View.OnClickListener click) {
        LinearLayout r = Ui.row(a, 0, name, second, click);
        View dot = new View(a);
        dot.setBackground(Ui.shape(a, Colors.mark(a, color), 999));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14));
        p.setMargins(Ui.dp(a, 5), 0, Ui.dp(a, 21), 0);
        r.addView(dot, 0, p);
        return r;
    }

    /** Text with air inside a card. */
    static TextView padded(TextView t) {
        int p = Ui.dp(t.getContext(), 16);
        t.setPadding(p, p, p, p);
        return t;
    }
}
