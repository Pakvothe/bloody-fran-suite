package ar.fran.bloody.gallery;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import ar.fran.bloody.Ui;

/** The keys of this app, and the dark look of the screens that sit over a photo. */
final class Icons {
    private Icons() {}

    /** Viewer and editor are dark whatever the theme: views built with this context resolve the dark colors. */
    static Context dark(Activity a) {
        Configuration c = new Configuration();
        c.uiMode = Configuration.UI_MODE_NIGHT_YES;
        ContextThemeWrapper dark = new ContextThemeWrapper(a, R.style.Bloody);
        dark.applyOverrideConfiguration(c);
        return dark;
    }

    static ImageView button(Context c, int icon, int description, View.OnClickListener click) {
        ImageView b = Ui.iconButton(c, icon, c.getString(description), false, click);
        b.setTooltipText(c.getString(description));
        return b;
    }

    static void set(ImageView b, int icon, int description) {
        b.setImageDrawable(Ui.icon(b.getContext(), icon, R.color.text, 24));
        b.setContentDescription(b.getContext().getString(description));
        b.setTooltipText(b.getContext().getString(description));
    }

    /** A quiet key with an icon over a word, for the bars of actions. */
    static TextView action(Context c, int icon, int word, int color, View.OnClickListener click) {
        TextView t = Ui.button(c, c.getString(word), 12, color, 0, null, click);
        t.setBackground(Ui.control(c, 14));
        t.setMinHeight(Ui.dp(c, 64));
        t.setCompoundDrawablePadding(Ui.dp(c, 4));
        t.setPadding(Ui.dp(c, 2), Ui.dp(c, 10), Ui.dp(c, 2), Ui.dp(c, 8));
        t.setMaxLines(1);
        face(t, icon, word, color);
        return t;
    }

    static void face(TextView t, int icon, int word, int color) {
        Context c = t.getContext();
        t.setText(word);
        t.setTextColor(c.getColor(color));
        t.setCompoundDrawablesRelative(null, Ui.icon(c, icon, color, 24), null, null);
    }

    /** Keys side by side, sharing the width. */
    static LinearLayout bar(Context c, View... keys) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER);
        l.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        for (View k : keys) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
            l.addView(k, p);
        }
        return l;
    }
}
