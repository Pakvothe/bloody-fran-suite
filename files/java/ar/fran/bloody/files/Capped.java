package ar.fran.bloody.files;

import android.content.Context;
import android.widget.LinearLayout;
import ar.fran.bloody.Ui;

/** A column no wider than 640dp, for tablets and unfolded phones. */
final class Capped extends LinearLayout {
    Capped(Context c) {
        super(c);
        setOrientation(VERTICAL);
    }

    @Override protected void onMeasure(int width, int height) {
        int max = Ui.dp(getContext(), 640);
        if (MeasureSpec.getSize(width) > max) width = MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY);
        super.onMeasure(width, height);
    }
}
