package ar.fran.bloody.tvlauncher.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.KeyEvent;

/** Lifecycle and key dispatch. No UI logic. */
public final class HomeActivity extends Activity {
    private Stage stage;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        ar.fran.bloody.tvlauncher.util.Typography.preload(base);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        long t0 = SystemClock.uptimeMillis();
        super.onCreate(null);
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        stage = new Stage(this, t0, dm.widthPixels, dm.heightPixels, dm.densityDpi);
        setContentView(stage);
        // The Stage is opaque: a window background would be one extra layer of overdraw.
        getWindow().setBackgroundDrawable(null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while on the home screen: the system re-delivers the HOME intent.
        if (intent != null && intent.hasCategory(Intent.CATEGORY_HOME)) stage.onKey(FocusModel.HOME);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int k = InputRouter.map(keyCode);
        if (k < 0) return super.onKeyDown(keyCode, event);
        if (k == FocusModel.OK) {
            // OK resolves on release, to tell it apart from a long press.
            if (event.getRepeatCount() == 0) event.startTracking();
            return true;
        }
        stage.onKey(k);
        return true;
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (InputRouter.map(keyCode) == FocusModel.OK) {
            stage.onKey(FocusModel.LONG_OK);
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int k = InputRouter.map(keyCode);
        if (k < 0) return super.onKeyUp(keyCode, event);
        if (k == FocusModel.OK && event.isTracking() && !event.isCanceled()) stage.onKey(FocusModel.OK);
        return true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        stage.onStart();
        stage.focusLastApp(false);
    }

    @Override
    protected void onStop() {
        stage.onStop();
        super.onStop();
    }

    /** The Activity is never recreated: configuration changes arrive here. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        stage.onSystemLocaleChanged();
        stage.onTimeChanged();
        stage.syncApps();
    }

    @Override
    protected void onDestroy() {
        stage.onDestroy();
        super.onDestroy();
    }
}
