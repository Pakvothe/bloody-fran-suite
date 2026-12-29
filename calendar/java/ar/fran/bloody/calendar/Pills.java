package ar.fran.bloody.calendar;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.Ui;

/** Choices in rows of equal pills, for more options than fit one line of segments. */
final class Pills {
    private Pills() {}

    /** Returns the pills in the order given; {@code tap} decides what being chosen means. */
    static TextView[] grid(LinearLayout into, CharSequence[] names, int perRow, java.util.function.IntConsumer tap) {
        Context c = into.getContext();
        TextView[] out = new TextView[names.length];
        LinearLayout line = null;
        for (int i = 0; i < names.length; i++) {
            if (i % perRow == 0) {
                line = new LinearLayout(c);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) p.topMargin = Ui.dp(c, 8);
                into.addView(line, p);
            }
            int k = i;
            TextView t = Ui.text(c, names[i], 15, R.color.text);
            t.setTypeface(Ui.strong(c));
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(Ui.dp(c, 48));
            Ui.fit(t, 15);
            t.setFocusable(true);
            t.setOnClickListener(v -> tap.accept(k));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.dp(c, 48), 1);
            if (i % perRow > 0) p.setMarginStart(Ui.dp(c, 8));
            line.addView(t, p);
            out[i] = t;
        }
        for (int n = line.getChildCount(); n < perRow; n++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 0, 1);
            p.setMarginStart(Ui.dp(c, 8));
            line.addView(new View(c), p);
        }
        return out;
    }

    static void choose(TextView pill, boolean on) {
        Context c = pill.getContext();
        pill.setSelected(on);
        pill.setBackground(on ? Ui.chosen(c, 14) : Ui.control(c, 14));
        pill.setTextColor(c.getColor(on ? R.color.accent : R.color.text));
    }
}
