package ar.fran.bloody.files;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.Ui;

/** The running operation, at the foot of the screen: browsing goes on, and it can't be closed by accident. */
final class JobPanel extends LinearLayout {
    private final TextView title, percent, name;
    private final Bar bar;

    JobPanel(Context c, Runnable cancel) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12));
        setBackground(Ui.shape(c, c.getColor(R.color.surface_high), 14));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(VERTICAL);
        LinearLayout head = new LinearLayout(c);
        title = Ui.body(c, "");
        title.setTypeface(Ui.strong(c));
        head.addView(title, new LayoutParams(0, -2, 1));
        percent = Ui.figure(c, "", 17);
        head.addView(percent);
        texts.addView(head);
        name = Ui.detail(c, "");
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(name);
        bar = new Bar(c);
        LayoutParams l = new LayoutParams(-1, -2);
        l.topMargin = Ui.dp(c, 8);
        texts.addView(bar, l);
        addView(texts, new LayoutParams(0, -2, 1));
        LayoutParams x = new LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48));
        x.setMarginStart(Ui.dp(c, 8));
        addView(Ui.iconButton(c, R.drawable.b_close, c.getString(R.string.cancel), false, v -> cancel.run()), x);
        setVisibility(View.GONE);
    }

    void show(Job job) {
        set(title, getContext().getString(job.title));
        set(name, job.name);
        set(percent, job.total > 0 ? Math.min(100, job.bytes * 100 / job.total) + "%" : "");
        bar.set(job.total > 0 ? (float) job.bytes / job.total : 0);
        setVisibility(View.VISIBLE);
    }

    // Setting the same text would lay the panel out again for nothing.
    private static void set(TextView t, String s) {
        if (!TextUtils.equals(t.getText(), s)) t.setText(s);
    }
}
