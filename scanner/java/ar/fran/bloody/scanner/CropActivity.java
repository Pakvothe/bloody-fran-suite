package ar.fran.bloody.scanner;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** Correcting the corners of one page. */
public final class CropActivity extends BloodyActivity {
    static final String PAGE = "page";

    private Draft draft;
    private Draft.Page page;
    private CropView view;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        draft = Screen.draft(this);
        page = draft.byId(String.valueOf(getIntent().getStringExtra(PAGE)));
        if (page == null) {
            finish();
            return;
        }
        view = new CropView(this);
        float[] kept = saved == null ? null : saved.getFloatArray("corners");
        System.arraycopy(kept != null && kept.length == 8 ? kept : page.corners, 0, view.corners, 0, 8);
        view.setContentDescription(getString(R.string.corners_view));
        build();
        File file = draft.photo(page);
        int degrees = page.orientation;
        Jobs.run(() -> {
            Bitmap b;
            try {
                b = Images.decode(file, 1200, Bitmap.Config.RGB_565);
            } catch (IOException | RuntimeException bad) {
                Jobs.MAIN.post(() -> {
                    Screen.toast(this, R.string.picture_failed);
                    finish();
                });
                return;
            }
            Jobs.MAIN.post(() -> {
                if (!isDestroyed()) view.show(b, degrees);
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (view != null) out.putFloatArray("corners", view.corners);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    private void build() {
        Screen.detach(view);
        boolean wide = Screen.wide(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.addView(Ui.bar(this, getString(R.string.corners), v -> finish()));
        main.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(main, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        Screen.pad(actions, 12, 8);
        LinearLayout both = Screen.buttons(this,
                Ui.secondary(this, getString(R.string.whole_photo), v -> whole()),
                Ui.secondary(this, getString(R.string.find_sheet), v -> find()));
        actions.addView(both);
        actions.addView(Screen.buttons(this,
                Ui.secondary(this, getString(R.string.retake), v -> retake()),
                Ui.primary(this, getString(R.string.use_this), v -> use())), Screen.margins(this, -1, -2, 0, 8, 0, 0));
        if (wide) {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            actions.setGravity(android.view.Gravity.CENTER_VERTICAL);
            scroll.addView(actions);
            root.addView(scroll, new LinearLayout.LayoutParams(Ui.dp(this, 220), -1));
        } else {
            root.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        }
        setScreen(Screen.centered(root, wide ? 1200 : 720));
    }

    private void whole() {
        System.arraycopy(new float[]{0, 0, 1, 0, 1, 1, 0, 1}, 0, view.corners, 0, 8);
        view.invalidate();
    }

    private void find() {
        File file = draft.photo(page);
        int degrees = page.orientation;
        Jobs.run(() -> {
            float[] found = new float[8];
            boolean sure;
            try {
                sure = Images.findCorners(file, degrees, found);
            } catch (IOException | RuntimeException bad) {
                return;
            }
            boolean ok = sure;
            Jobs.MAIN.post(() -> {
                if (isDestroyed()) return;
                System.arraycopy(found, 0, view.corners, 0, 8);
                view.invalidate();
                if (!ok) Screen.toast(this, R.string.whole_photo);
            });
        });
    }

    private void use() {
        if (!Arrays.equals(page.corners, view.corners)) {
            page.corners = view.corners.clone();
            draft.changed(page);
        }
        finish();
    }

    private void retake() {
        startActivity(new Intent(this, CameraActivity.class).putExtra(CameraActivity.REPLACE, page.id));
        finish();
    }
}
