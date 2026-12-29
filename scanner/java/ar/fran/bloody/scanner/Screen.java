package ar.fran.bloody.scanner;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import ar.fran.bloody.Ui;

/** Small things several screens share. */
final class Screen {
    private Screen() {}

    private static Draft shared;

    /** The one draft of the app. Changed only on the main thread. */
    static Draft draft(Context c) {
        if (shared == null) shared = new Draft(new java.io.File(c.getFilesDir(), "draft"));
        return shared;
    }

    static boolean wide(Context c) {
        Configuration f = c.getResources().getConfiguration();
        return f.screenWidthDp > f.screenHeightDp;
    }

    static void toast(Context c, int text) {
        Toast.makeText(c, text, Toast.LENGTH_SHORT).show();
    }

    /** Keeps the content readable on a tablet: never wider than {@code dp}, and centered. */
    static View centered(View content, int dp) {
        Context c = content.getContext();
        FrameLayout box = new FrameLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                int most = Ui.dp(c, dp), width = MeasureSpec.getSize(w);
                content.getLayoutParams().width = width > most ? most : -1;
                super.onMeasure(w, h);
            }
        };
        box.addView(content, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        return box;
    }

    /** A wheel with a word, over everything, while a job runs. It takes the touches. */
    static View working(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.addView(new ProgressBar(c));
        TextView t = Ui.body(c, c.getString(R.string.working));
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = Ui.dp(c, 12);
        l.addView(t, p);
        l.setBackgroundColor(c.getColor(R.color.bg) & 0x00FFFFFF | 0xD0000000);
        l.setClickable(true);
        l.setVisibility(View.GONE);
        return l;
    }

    /** Buttons that share a line, or go one under another when they would not fit. */
    static LinearLayout buttons(Context c, View... children) {
        LinearLayout l = new LinearLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                float need = 0;
                for (int i = 0; i < getChildCount(); i++) {
                    TextView t = (TextView) getChildAt(i);
                    need = Math.max(need, t.getPaint().measureText(t.getText().toString()) + Ui.dp(c, 32));
                }
                boolean across = need * getChildCount() <= MeasureSpec.getSize(w);
                setOrientation(across ? HORIZONTAL : VERTICAL);
                for (int i = 0; i < getChildCount(); i++) {
                    LayoutParams p = (LayoutParams) getChildAt(i).getLayoutParams();
                    p.width = across ? 0 : -1;
                    p.weight = across ? 1 : 0;
                    p.setMarginStart(across && i > 0 ? Ui.dp(c, 8) : 0);
                    p.topMargin = !across && i > 0 ? Ui.dp(c, 8) : 0;
                }
                super.onMeasure(w, h);
            }
        };
        for (View v : children) l.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    /** Opens the phone's own picture chooser; no permission is needed for what it returns. */
    static void choosePicture(Activity a, int request) {
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            a.startActivityForResult(i, request);
        } catch (ActivityNotFoundException none) {
            toast(a, R.string.no_picker);
        }
    }

    static boolean start(Context c, Intent i) {
        try {
            c.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException none) {
            toast(c, R.string.no_app);
            return false;
        }
    }

    static void pad(View v, int horizontal, int vertical) {
        Context c = v.getContext();
        v.setPadding(Ui.dp(c, horizontal), Ui.dp(c, vertical), Ui.dp(c, horizontal), Ui.dp(c, vertical));
    }

    static LinearLayout.LayoutParams margins(Context c, int w, int h, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(Ui.dp(c, left), Ui.dp(c, top), Ui.dp(c, right), Ui.dp(c, bottom));
        return p;
    }

    static void detach(View v) {
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
    }
}
