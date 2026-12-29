package ar.fran.bloody.calendar;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

/** Which calendars show, the first day of the week, reminders, and About. */
public final class SettingsActivity extends BloodyActivity {
    private List<Store.Calendar> calendars;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        draw();
    }

    @Override protected void onStart() {
        super.onStart();
        Context app = getApplicationContext();
        Io.load(this, () -> Store.calendars(app), c -> {
            calendars = c;
            draw();
        });
    }

    private void draw() {
        Form f = new Form(this, getString(R.string.settings));
        f.label(R.string.shown_calendars);
        if (calendars != null && calendars.isEmpty()) f.text(getString(R.string.no_calendars), 15, R.color.text_dim);
        String account = null;
        if (calendars != null) {
            for (Store.Calendar k : calendars) {
                if (!k.account.equals(account)) {
                    account = k.account;
                    f.text(account, 13, R.color.text_dim);
                }
                CheckBox b = new CheckBox(this);
                b.setText(k.name);
                b.setTextSize(16);
                b.setChecked(k.shown);
                b.setButtonTintList(ColorStateList.valueOf(k.color));
                b.setMinHeight(Ui.dp(this, 52));
                b.setOnCheckedChangeListener((v, on) -> {
                    k.shown = on;
                    Store.setShown(this, k.id, on);
                    Widget.refresh(this);
                });
                f.column.addView(b, new LinearLayout.LayoutParams(-1, -2));
            }
        }

        f.label(R.string.first_day);
        int chosen = Store.prefs(this).getInt("first_day", 0);
        f.field(chosen == 0 ? getString(R.string.automatic) : day(chosen), v -> {
            int[] values = {0, 1, 6, 7};
            String[] names = {getString(R.string.automatic), day(1), day(6), day(7)};
            new AlertDialog.Builder(this).setTitle(R.string.first_day).setItems(names, (d, w) -> {
                Store.prefs(this).edit().putInt("first_day", values[w]).apply();
                draw();
            }).show();
        });

        f.label(R.string.reminders);
        Switch s = new Switch(this);
        s.setText(R.string.notify_reminders);
        s.setTextSize(16);
        s.setMinHeight(Ui.dp(this, 52));
        s.setChecked(Reminders.enabled(this));
        s.setOnCheckedChangeListener((v, on) -> {
            Reminders.enable(this, on);
            if (on && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
        });
        f.column.addView(s, new LinearLayout.LayoutParams(-1, -2));
        f.text(getString(R.string.notify_note), 13, R.color.text_dim);

        f.label(R.string.about);
        f.field(getString(R.string.about), v -> Ui.about(this));
        f.show(this::setScreen);
    }

    private static String day(int value) {
        return Fmt.capital(DayOfWeek.of(value).getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()));
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (results.length > 0 && results[0] != PackageManager.PERMISSION_GRANTED) {
            Reminders.enable(this, false);
            Toast.makeText(this, R.string.need_notifications, Toast.LENGTH_LONG).show();
            draw();
        }
    }
}
