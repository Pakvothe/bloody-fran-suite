package ar.fran.bloody.alarm;

import android.view.View;
import android.widget.BaseAdapter;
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

    final ListView list(BaseAdapter adapter) {
        ListView l = new ListView(a);
        l.setDivider(null);
        l.setSelector(android.R.color.transparent);
        l.setItemsCanFocus(true);
        l.setAdapter(adapter);
        return l;
    }

    /** A list with a line of help in the middle while it has nothing. */
    final View withEmpty(ListView list, int help) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(a);
        TextView none = Ui.text(a, a.getString(help), 16, R.color.text_dim);
        none.setGravity(android.view.Gravity.CENTER);
        none.setPadding(dp(32), 0, dp(32), 0);
        f.addView(list);
        f.addView(none);
        list.setEmptyView(none);
        return f;
    }

    final TextView wide(int label, View.OnClickListener click) {
        TextView t = Ui.button(a, a.getString(label), 18, R.color.on_accent, R.color.accent, null, click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), dp(8), dp(16), dp(8));
        t.setLayoutParams(p);
        return t;
    }

    /** The rounded card behind a row. */
    final LinearLayout card(LinearLayout inside) {
        LinearLayout outer = new LinearLayout(a);
        outer.setPadding(dp(12), dp(4), dp(12), dp(4));
        inside.setBackground(Ui.round(a, a.getColor(R.color.surface), 18));
        inside.setPadding(dp(16), dp(8), dp(8), dp(8));
        outer.addView(inside, new LinearLayout.LayoutParams(-1, -2));
        return outer;
    }
}
