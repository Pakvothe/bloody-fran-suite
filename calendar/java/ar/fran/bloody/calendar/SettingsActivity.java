package ar.fran.bloody.calendar;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Lang;
import ar.fran.bloody.Look;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

/** The calendars by account and which of them show, the first day of the week, reminders, and About. */
public final class SettingsActivity extends BloodyActivity {
    private List<Store.Calendar> calendars;
    private Form form;
    private Sheet question;
    private long waiting = -1;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        draw();
    }

    @Override protected void onDestroy() {
        if (question != null) question.dismiss();
        super.onDestroy();
    }

    @Override protected void onStart() {
        super.onStart();
        if (Store.canRead(this)) {
            getContentResolver().registerContentObserver(CalendarContract.CONTENT_URI, true, observer);
        }
        load.run();
        Widget.followTheme(this);
    }

    @Override protected void onStop() {
        getContentResolver().unregisterContentObserver(observer);
        Io.MAIN.removeCallbacks(load);
        super.onStop();
    }

    /** Calendars appear, change or go while an account syncs; bursts are read once. */
    private final ContentObserver observer = new ContentObserver(Io.MAIN) {
        @Override public void onChange(boolean self) {
            Io.MAIN.removeCallbacks(load);
            Io.MAIN.postDelayed(load, 500);
        }
    };

    private final Runnable load = () -> {
        Context app = getApplicationContext();
        Io.load(this, () -> Store.calendars(app), c -> {
            // A redraw for nothing would move the switches under a finger.
            boolean same = calendars != null && key(c).equals(key(calendars));
            calendars = c;
            if (!same) draw();
        });
    };

    private static String key(java.util.List<Store.Calendar> list) {
        StringBuilder b = new StringBuilder();
        for (Store.Calendar k : list) b.append(k.id).append(k.shown).append(k.name).append(k.color).append(k.account).append(';');
        return b.toString();
    }

    private void draw() {
        int at = form == null || form.scroll == null ? 0 : form.scroll.getScrollY();
        Form f = form = new Form(this, getString(R.string.settings));
        f.label(R.string.shown_calendars);
        View notice = calendars == null ? null : Accounts.notice(this, calendars);
        if (notice != null) f.add(notice, 8);
        if (calendars != null && calendars.isEmpty()) f.add(Ui.detail(this, getString(R.string.no_calendars)), 8);
        String account = null;
        LinearLayout card = null;
        if (calendars != null) {
            for (Store.Calendar k : calendars) {
                if (!k.account.equals(account)) {
                    account = k.account;
                    TextView name = f.add(Ui.detail(this, account), 12);
                    name.setPadding(Ui.dp(this, 4), 0, 0, 0);
                    card = f.card();
                }
                Form.into(card, calendar(k));
            }
        }
        LinearLayout actions = f.card();
        ((LinearLayout.LayoutParams) actions.getLayoutParams()).topMargin = Ui.dp(this, 12);
        Form.into(actions, Ui.row(this, R.drawable.b_add, getString(R.string.add_account), null, v -> Accounts.add(this)));
        if (calendars != null && !calendars.isEmpty()) {
            Form.into(actions, Ui.row(this, R.drawable.ic_refresh, getString(R.string.refresh), null,
                    v -> Accounts.refresh(this, calendars)));
        }

        f.label(R.string.first_day);
        int chosen = Store.prefs(this).getInt("first_day", 0);
        Form.into(f.card(), Ui.row(this, R.drawable.ic_week, chosen == 0 ? getString(R.string.automatic) : day(chosen), null,
                v -> {
                    int[] values = {0, 1, 6, 7};
                    Sheet sheet = question = new Sheet(this, getString(R.string.first_day));
                    for (int value : values) {
                        sheet.option(value == 0 ? getString(R.string.automatic) : day(value), value == chosen, () -> {
                            Store.prefs(this).edit().putInt("first_day", value).apply();
                            draw();
                        });
                    }
                    sheet.show();
                }));

        f.label(R.string.reminders);
        Switch s = new Switch(this);
        s.setText(R.string.notify_reminders);
        s.setTextSize(17);
        s.setTextColor(getColor(R.color.text));
        s.setMinHeight(Ui.dp(this, 56));
        s.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        s.setChecked(Reminders.enabled(this));
        s.setOnCheckedChangeListener((v, on) -> {
            Reminders.enable(this, on);
            if (on && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
        });
        Form.into(f.card(), s);
        f.add(Ui.detail(this, getString(R.string.notify_note)), 8).setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);

        f.label(R.string.b_theme);
        f.add(Look.options(this), 8);
        f.label(R.string.b_language);
        f.add(Lang.options(this), 8);
        Form.into(f.card(), Ui.row(this, R.drawable.b_info, getString(R.string.about), null, v -> Ui.about(this)));
        ((LinearLayout.LayoutParams) f.column.getChildAt(f.column.getChildCount() - 1).getLayoutParams()).topMargin =
                Ui.dp(this, 24);
        setScreen(f.build());
        f.scroll.post(() -> f.scroll.scrollTo(0, at));
    }

    /** A calendar's color, its name and the switch that shows it. */
    private View calendar(Store.Calendar k) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        View dot = new View(this);
        dot.setBackground(Ui.shape(this, Colors.mark(this, k.color), 999));
        row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14)));
        Switch s = new Switch(this);
        s.setText(k.name);
        s.setTextSize(17);
        s.setTextColor(getColor(R.color.text));
        s.setMinHeight(Ui.dp(this, 56));
        s.setChecked(k.shown);
        s.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), 0, Ui.dp(this, 8));
        s.setOnCheckedChangeListener((v, on) -> {
            if (Store.canWrite(this)) {
                show(k, on);
            } else if (on != k.shown) {
                // Writing is asked for at the first change; until then the switch goes back.
                waiting = k.id;
                v.setChecked(k.shown);
                requestPermissions(new String[] {Manifest.permission.WRITE_CALENDAR}, 2);
            }
        });
        row.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private void show(Store.Calendar k, boolean on) {
        Context app = getApplicationContext();
        Io.run(() -> {
            try {
                Store.setShown(app, k, on);
            } catch (RuntimeException e) {
                android.util.Log.w("calendar", e);
            }
            Widget.refresh(app);
        });
    }

    @Override protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request, result, data);
        if (request == Accounts.PICKED && result == RESULT_OK && data != null) Accounts.picked(this, data);
    }

    private static String day(int value) {
        return Fmt.capital(DayOfWeek.of(value).getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()));
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (results.length == 0) return;
        boolean granted = results[0] == PackageManager.PERMISSION_GRANTED;
        if (code == 2) {
            if (!granted) Toast.makeText(this, R.string.need_write_calendars, Toast.LENGTH_LONG).show();
            else if (calendars != null) {
                for (Store.Calendar k : calendars) if (k.id == waiting) show(k, !k.shown);
            }
        } else if (!granted) {
            Reminders.enable(this, false);
            Toast.makeText(this, R.string.need_notifications, Toast.LENGTH_LONG).show();
            draw();
        }
    }
}
