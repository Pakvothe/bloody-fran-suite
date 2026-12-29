package ar.fran.bloody.gallery;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.ImageButton;

import ar.fran.bloody.Ui;

/** Icon keys of 48dp, described for TalkBack. */
final class Icons {
    private Icons() {}

    /** A key for the dark screens of the viewer and the editor. */
    static ImageButton button(Context c, int icon, int description, View.OnClickListener click) {
        return button(c, icon, description, 0xFFFFFFFF, click);
    }

    static ImageButton button(Context c, int icon, int description, int tint, View.OnClickListener click) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setBackground(Ui.round(c, 0, 24));
        b.setMinimumWidth(Ui.dp(c, 48));
        b.setMinimumHeight(Ui.dp(c, 48));
        b.setContentDescription(c.getString(description));
        b.setTooltipText(c.getString(description));
        b.setOnClickListener(click);
        return b;
    }

    static void set(ImageButton b, int icon, int description) {
        b.setImageResource(icon);
        b.setContentDescription(b.getContext().getString(description));
        b.setTooltipText(b.getContext().getString(description));
    }
}
