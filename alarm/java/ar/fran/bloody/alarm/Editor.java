package ar.fran.bloody.alarm;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.Ui;
import java.time.format.TextStyle;

/** Creates or changes one alarm. Nothing is kept until Save. */
final class Editor extends Screen {
    private static final int[] SNOOZES = {1, 5, 10, 15, 20, 30};

    final Store.Alarm draft;
    final boolean isNew;
    private TextView time, tone, snooze;
    private boolean asked;

    Editor(MainActivity a, Store.Alarm draft, boolean isNew) {
        super(a);
        this.draft = draft;
        this.isNew = isNew;
    }

    @Override View create() {
        LinearLayout root = column();
        LinearLayout form = column();
        form.setPadding(dp(16), 0, dp(16), 0);

        time = Ui.button(a, "", 56, R.color.text, R.color.surface, null, v -> pickTime());
        form.addView(time, new LinearLayout.LayoutParams(-1, -2));
        showTime();

        Flow days = new Flow(a);
        days.setPadding(0, dp(12), 0, dp(4));
        for (int d : AlarmsScreen.week()) {
            TextView chip = Ui.button(a, AlarmsScreen.dayName(d, TextStyle.SHORT), 14, R.color.text, R.color.surface,
                    AlarmsScreen.dayName(d, TextStyle.FULL), null);
            chip.setPadding(dp(8), 0, dp(8), 0);
            chip.setOnClickListener(v -> {
                draft.mask ^= 1 << d;
                draft.skip = 0;
                paint(chip, (draft.mask & 1 << d) != 0);
            });
            paint(chip, (draft.mask & 1 << d) != 0);
            days.addView(chip);
        }
        form.addView(days);

        EditText label = new EditText(a);
        label.setHint(R.string.label);
        label.setText(draft.label);
        label.setSingleLine();
        label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        label.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        label.setTextColor(a.getColor(R.color.text));
        label.setMinHeight(dp(56));
        label.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void afterTextChanged(Editable s) { draft.label = Store.clean(s.toString()); }
        });
        form.addView(label, new LinearLayout.LayoutParams(-1, -2));

        tone = choice(form, v -> pickTone());
        showTone();
        option(form, R.string.vibrate, draft.vibrate, on -> draft.vibrate = on);
        option(form, R.string.gradual, draft.gradual, on -> draft.gradual = on);
        snooze = choice(form, v -> pickSnooze());
        showSnooze();

        if (!isNew) {
            form.addView(Ui.button(a, a.getString(R.string.delete), 16, R.color.accent, 0, null, v -> delete()));
        }

        ScrollView scroll = new ScrollView(a);
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(a);
        bar.setPadding(dp(16), dp(8), dp(16), dp(8));
        bar.addView(Ui.button(a, a.getString(R.string.cancel), 18, R.color.text, R.color.surface_high, null,
                v -> a.closePanel()), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMarginStart(dp(12));
        bar.addView(Ui.button(a, a.getString(R.string.save), 18, R.color.on_accent, R.color.accent, null, v -> save()), p);
        root.addView(bar);
        return root;
    }

    @Override void start() {
        // A new alarm starts by asking the time.
        if (isNew && !asked) pickTime();
        asked = true;
    }

    private void paint(TextView chip, boolean on) {
        chip.setBackground(Ui.round(a, a.getColor(on ? R.color.accent : R.color.surface), 24));
        chip.setTextColor(a.getColor(on ? R.color.on_accent : R.color.text));
        chip.setSelected(on);
    }

    private TextView choice(LinearLayout to, View.OnClickListener click) {
        TextView t = Ui.button(a, "", 16, R.color.text, 0, null, click);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        t.setPadding(dp(4), dp(8), dp(4), dp(8));
        to.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    private interface Toggle {
        void set(boolean on);
    }

    private void option(LinearLayout to, int label, boolean on, Toggle set) {
        Switch s = new Switch(a);
        s.setText(label);
        s.setTextSize(16);
        s.setTextColor(a.getColor(R.color.text));
        s.setChecked(on);
        s.setMinHeight(dp(52));
        s.setPadding(dp(4), 0, dp(4), 0);
        s.setOnCheckedChangeListener((v, checked) -> set.set(checked));
        to.addView(s, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showTime() {
        time.setText(AlarmsScreen.time(a, draft.minute));
    }

    private void pickTime() {
        new TimePickerDialog(a, (v, h, m) -> {
            draft.minute = h * 60 + m;
            draft.skip = 0;
            // The screen may have been rebuilt while the dialog was open.
            if (a.panel == this) showTime();
        }, draft.minute / 60, draft.minute % 60, DateFormat.is24HourFormat(a)).show();
    }

    private void showTone() {
        String name;
        if (draft.ringtone.equals(Store.SILENT)) {
            name = a.getString(R.string.silent);
        } else if (draft.ringtone.isEmpty()) {
            name = a.getString(R.string.default_tone);
        } else {
            Ringtone r = RingtoneManager.getRingtone(a, Uri.parse(draft.ringtone));
            name = r == null ? a.getString(R.string.default_tone) : r.getTitle(a);
        }
        tone.setText(a.getString(R.string.ringtone, name));
    }

    private void pickTone() {
        Uri usual = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        Uri now = draft.ringtone.equals(Store.SILENT) ? null : draft.ringtone.isEmpty() ? usual : Uri.parse(draft.ringtone);
        Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, usual)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, now);
        try {
            a.startActivityForResult(i, MainActivity.PICK_TONE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(a, R.string.no_picker, Toast.LENGTH_SHORT).show();
        }
    }

    void picked(Intent data) {
        Uri u = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
        draft.ringtone = u == null ? Store.SILENT
                : u.equals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)) ? "" : u.toString();
        showTone();
    }

    private void showSnooze() {
        snooze.setText(a.getString(R.string.snooze_length, draft.snooze));
    }

    private void pickSnooze() {
        String[] names = new String[SNOOZES.length];
        for (int i = 0; i < names.length; i++) names[i] = a.getString(R.string.minutes_short, (long) SNOOZES[i]);
        new AlertDialog.Builder(a).setItems(names, (d, i) -> {
            draft.snooze = SNOOZES[i];
            if (a.panel == this) showSnooze();
        }).show();
    }

    private void save() {
        Store s = Store.get(a);
        Store.Alarm x = isNew ? null : s.alarm(draft.id);
        if (x == null) {
            draft.id = s.newAlarmId();
            s.alarms.add(draft);
        } else {
            s.alarms.set(s.alarms.indexOf(x), draft);
        }
        draft.enabled = true;
        Clockwork.set(a, draft);
        a.closePanel();
        a.askNotifications();
        Toast.makeText(a, AlarmsScreen.until(a, draft.at), Toast.LENGTH_SHORT).show();
    }

    private void delete() {
        Store s = Store.get(a);
        Store.Alarm x = s.alarm(draft.id);
        a.closePanel();
        if (x == null) return;
        int position = s.alarms.indexOf(x);
        Clockwork.remove(a, x);
        a.refresh();
        a.offerUndo(R.string.alarm_deleted, () -> Clockwork.restore(a, x, position));
    }
}
