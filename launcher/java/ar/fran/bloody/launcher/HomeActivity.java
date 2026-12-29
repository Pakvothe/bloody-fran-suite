package ar.fran.bloody.launcher;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;

import ar.fran.bloody.launcher.data.Config;
import ar.fran.bloody.launcher.util.Launch;

/** Life cycle, Back and the window (edge to edge, system wallpaper). The screen itself is {@link Stage}. */
public final class HomeActivity extends Activity {
    static final int PICK_EXPORT = 2, PICK_IMPORT = 3;

    private Stage stage;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle savedInstanceState) {
        long t0 = SystemClock.uptimeMillis();
        super.onCreate(null);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        stage = new Stage(this, t0);
        setContentView(stage);
        // A launcher is never closed by Back, so it is always caught.
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, stage::onBack);
        applyWindow(stage.config);
    }

    void applyWindow(Config config) {
        setWallpaperMode(config.background == Config.BG_WALLPAPER);
        setLightBars(config.background == Config.BG_WHITE);
        applyRotation(config.rotation);
    }

    /** Short side under 600 dp. There the launcher is always portrait. */
    boolean isPhone() {
        return getResources().getConfiguration().smallestScreenWidthDp < 600;
    }

    void applyRotation(int r) {
        setRequestedOrientation(isPhone() || r == Config.ROT_PORTRAIT ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : r == Config.ROT_LANDSCAPE ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    /** The window turns transparent and the system composes the wallpaper: it costs this process no memory. */
    void setWallpaperMode(boolean on) {
        if (on) {
            getWindow().setFormat(PixelFormat.TRANSLUCENT);
            getWindow().setBackgroundDrawable(new ColorDrawable(0));
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
            getWindow().setFormat(PixelFormat.OPAQUE);
            // The Stage is opaque: a window background would only be drawn under it.
            getWindow().setBackgroundDrawable(null);
        }
    }

    /** Dark status and navigation icons on the white background. */
    @SuppressWarnings("deprecation")
    void setLightBars(boolean light) {
        // No window before setContentView: onCreate applies it again afterwards.
        if (getWindow().peekDecorView() == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            int m = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            c.setSystemBarsAppearance(light ? m : 0, m);
        } else {
            View d = getWindow().getDecorView();
            int f = d.getSystemUiVisibility();
            d.setSystemUiVisibility(light ? f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    boolean isDefaultHome() {
        RoleManager rm = getSystemService(RoleManager.class);
        return rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && rm.isRoleHeld(RoleManager.ROLE_HOME);
    }

    void requestHome() {
        RoleManager rm = getSystemService(RoleManager.class);
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
            try {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 1);
                return;
            } catch (RuntimeException ignored) {
                // Some builds lack the dialog: the settings screen below does the same.
            }
        }
        Launch.settings(this, android.provider.Settings.ACTION_HOME_SETTINGS);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while on the home screen.
        if (intent != null && intent.hasCategory(Intent.CATEGORY_HOME)) stage.onHome();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result == RESULT_OK && data != null && data.getData() != null) stage.onPicked(request, data.getData());
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        stage.onBack();
    }

    @Override
    protected void onStart() {
        super.onStart();
        stage.onStart();
    }

    @Override
    protected void onStop() {
        stage.onStop();
        super.onStop();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        stage.trim(level);
    }

    /** The Activity is not recreated: rotation, language, density and the rest arrive here. */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        stage.onTimeChanged();
        stage.onConfigChanged();
    }

    @Override
    protected void onDestroy() {
        stage.onDestroy();
        super.onDestroy();
    }
}
