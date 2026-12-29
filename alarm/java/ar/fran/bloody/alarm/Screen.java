package ar.fran.bloody.alarm;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Ui;

/** One tab, or a panel over it. Its views are built each time it is shown. */
abstract class Screen {
    final MainActivity a;

    Screen(MainActivity activity) {
        a = activity;
    }

    abstract View create();

    /** While the screen is visible. */
    void start() {}

    void stop() {}

    /** Something changed outside, like an alarm ringing. */
    void refresh() {}

    /** A minute went by: only screens that show relative times care. */
    void minute() {}

    final int dp(float v) {
        return Ui.dp(a, v);
    }

    final LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** The width the content gets, in dp. */
    final int width() {
        android.content.res.Configuration c = a.getResources().getConfiguration();
        return Math.min(640, c.screenWidthDp - (c.screenWidthDp > c.screenHeightDp ? 88 : 0));
    }

    final boolean low() {
        return a.getResources().getConfiguration().screenHeightDp < 500;
    }

    /** A number that leads, sized for the screen and not for the font setting: it is already as big as it fits. */
    final TextView figure(float largest, float charactersWide) {
        TextView t = Ui.figure(a, "", largest);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,
                Math.min(low() ? largest * 0.75f : largest, (width() - 64) / (charactersWide * 0.58f)));
        return t;
    }

    /** "7:00 AM" with the AM small. */
    static CharSequence smallMarker(String time) {
        SpannableString s = new SpannableString(time);
        for (int from = 0, i = 0; i <= time.length(); i++) {
            boolean part = i < time.length() && (Character.isDigit(time.charAt(i)) || time.charAt(i) == ':');
            if (i == time.length() || part) {
                if (i > from && !time.substring(from, i).equals(".")) {
                    s.setSpan(new RelativeSizeSpan(0.45f), from, i, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                from = i + 1;
            }
        }
        return s;
    }

    final ListView list(BaseAdapter adapter) {
        ListView l = new ListView(a);
        l.setDivider(null);
        l.setSelector(android.R.color.transparent);
        l.setItemsCanFocus(true);
        l.setAdapter(adapter);
        l.setClipToPadding(false);
        l.setPadding(0, 0, 0, dp(8));
        return l;
    }

    /** A list, or while it has nothing a quiet icon and a sentence. */
    final View withEmpty(ListView list, int icon, int help) {
        FrameLayout f = new FrameLayout(a);
        View none = Ui.empty(a, icon, a.getString(help), null);
        f.addView(list);
        f.addView(none);
        list.setEmptyView(none);
        return f;
    }

    /** The one red action, at the bottom. */
    final TextView action(int label, View.OnClickListener click) {
        TextView t = Ui.primary(a, a.getString(label), click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), dp(8), dp(16), dp(12));
        t.setLayoutParams(p);
        return t;
    }

    /** A card that is read, not touched: a step darker than the controls on it, so they stand out. */
    final LinearLayout panel() {
        LinearLayout l = column();
        l.setBackground(Ui.shape(a, a.getColor(R.color.surface), 14));
        return l;
    }

    /** Margins around a card in a list. */
    final FrameLayout spaced(View card) {
        FrameLayout f = new FrameLayout(a);
        f.setPadding(dp(16), dp(6), dp(16), dp(6));
        f.addView(card, new FrameLayout.LayoutParams(-1, -2));
        return f;
    }
}
