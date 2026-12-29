package ar.fran.bloody.mail;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.util.Calendar;
import java.util.List;

/** Small pieces and words shared by the screens. */
final class Views {
    private Views() {}

    /** Keeps lines readable on wide screens: the content never passes 640dp. */
    static FrameLayout column(Context c, View content) {
        FrameLayout narrow = new FrameLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                int max = Ui.dp(getContext(), 640);
                if (MeasureSpec.getSize(w) > max) w = MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY);
                super.onMeasure(w, h);
            }
        };
        narrow.addView(content, -1, -1);
        FrameLayout outer = new FrameLayout(c);
        outer.addView(narrow, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        return outer;
    }

    private static int daysAgo(long at) {
        Calendar day = Calendar.getInstance();
        day.set(Calendar.HOUR_OF_DAY, 12);
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(at);
        then.set(Calendar.HOUR_OF_DAY, 12);
        return (int) Math.round((day.getTimeInMillis() - then.getTimeInMillis()) / 86_400_000.0);
    }

    /** For the list: the time today, the weekday this week, else the date. */
    static String when(Context c, long at) {
        int days = daysAgo(at);
        if (days == 0) return DateFormat.getTimeFormat(c).format(at);
        if (days > 0 && days < 7) {
            return DateUtils.formatDateTime(c, at, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY);
        }
        return DateUtils.formatDateTime(c, at, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
    }

    static String full(Context c, long at) {
        return DateUtils.formatDateTime(c, at, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME
                | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_YEAR);
    }

    static String size(Context c, long bytes) {
        return android.text.format.Formatter.formatShortFileSize(c, bytes);
    }

    /** A dot of an account's color. */
    static Drawable dot(Context c, int color, float dp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setBounds(0, 0, Ui.dp(c, dp), Ui.dp(c, dp));
        d.setSize(Ui.dp(c, dp), Ui.dp(c, dp));
        return d;
    }

    /** What an account is called where room is short: its name, or what is before the @ when that says enough. */
    static String shortName(Account a, List<Account> all) {
        if (a.name != null && !a.name.equals(a.address) && !a.name.isEmpty()) return a.name;
        String local = a.address.substring(0, Math.max(0, a.address.lastIndexOf('@')));
        for (Account o : all) {
            if (o.id != a.id && o.address.startsWith(local + "@")) return a.address;
        }
        return local.isEmpty() ? a.address : local;
    }

    /** A round choice in a row that scrolls: an account or a category. */
    static TextView pill(Context c, CharSequence name, boolean chosen, int dotColor, View.OnClickListener click) {
        TextView t = Ui.text(c, name, 14, chosen ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.text);
        t.setTypeface(Ui.strong(c));
        t.setGravity(Gravity.CENTER);
        t.setSingleLine();
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        t.setMaxWidth(Ui.dp(c, 220));
        t.setMinHeight(Ui.dp(c, 48));
        t.setMinWidth(Ui.dp(c, 48));
        t.setPadding(Ui.dp(c, 14), Ui.dp(c, 4), Ui.dp(c, 16), Ui.dp(c, 4));
        if (dotColor != 0) {
            t.setCompoundDrawablesRelative(dot(c, dotColor, 10), null, null, null);
            t.setCompoundDrawablePadding(Ui.dp(c, 8));
        }
        // Drawn 40dp tall, touched at 48.
        RippleDrawable back = chosen ? Ui.chosen(c, 999) : Ui.control(c, 999);
        t.setBackground(new InsetDrawable((Drawable) back, 0, Ui.dp(c, 4), 0, Ui.dp(c, 4)));
        t.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8));
        t.setSelected(chosen);
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(click);
        return t;
    }

    /** The first letter of a name in a disc; a drawing, so it keeps its size with large text. */
    static TextView face(Context c, String name, float dp) {
        int first = 0;
        for (int i = 0; name != null && i < name.length(); i += Character.charCount(name.codePointAt(i))) {
            if (Character.isLetterOrDigit(name.codePointAt(i))) {
                first = name.codePointAt(i);
                break;
            }
        }
        TextView t = Ui.text(c, first == 0 ? "@" : new String(Character.toChars(Character.toUpperCase(first))), 18,
                ar.fran.bloody.R.color.accent);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, dp * 0.45f);
        t.setTypeface(Ui.strong(c));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(Ui.shape(c, c.getColor(ar.fran.bloody.R.color.tint), 999));
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    static ImageView icon(Context c, int icon, int colorRes, float dp) {
        ImageView v = new ImageView(c);
        v.setImageDrawable(Ui.icon(c, icon, colorRes, dp));
        v.setScaleType(ImageView.ScaleType.CENTER);
        return v;
    }

    /** The one highlighted action of a bar: a red disc with its picture. */
    static ImageView action(Context c, int icon, CharSequence description, View.OnClickListener click) {
        ImageView v = Ui.iconButton(c, icon, description, false, click);
        v.setImageDrawable(Ui.icon(c, icon, ar.fran.bloody.R.color.on_accent, 22));
        v.setBackground(new InsetDrawable((Drawable) Ui.round(c, c.getColor(ar.fran.bloody.R.color.action), 999),
                Ui.dp(c, 4)));
        v.setPadding(0, 0, 0, 0);
        return v;
    }

    /** A word with its picture right before it, both centered in a wide button, which a side drawable is not. */
    static void picture(TextView t, int icon, int colorRes) {
        android.text.SpannableString s = new android.text.SpannableString("\u00a0 " + t.getText());
        s.setSpan(new android.text.style.ImageSpan(Ui.icon(t.getContext(), icon, colorRes, 22),
                android.text.style.ImageSpan.ALIGN_CENTER), 0, 1, 0);
        t.setContentDescription(t.getText());
        t.setText(s);
    }

    static Drawable ring(Context c, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0);
        d.setStroke(Ui.dp(c, 2), c.getColor(ar.fran.bloody.R.color.text));
        return new LayerDrawable(new Drawable[]{d, new InsetDrawable(dot(c, color, 24), Ui.dp(c, 5))});
    }
}
