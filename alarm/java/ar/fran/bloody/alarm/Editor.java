package ar.fran.bloody.alarm;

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
import ar.fran.bloody.Sheet;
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
        // Nothing to delete while the alarm is new. A bare View as a placeholder would stretch over the whole screen.
        View[] buttons = isNew ? new View[0] : new View[]{
                Ui.iconButton(a, R.drawable.b_delete, a.getString(R.string.delete), false, v -> delete())};
        root.addView(Ui.bar(a, a.getString(isNew ? R.string.new_alarm : R.string.alarm), v -> a.closePanel(), buttons));
        LinearLayout form = column();
        form.setPadding(dp(16), 0, dp(16), dp(8));

        time = figure(96, 7);
        time.setGravity(Gravity.CENTER);
        time.setPadding(0, dp(low() ? 4 : 16), 0, dp(low() ? 4 : 16));
        time.setBackground(Ui.control(a, 14));
        time.setClickable(true);
        time.setFocusable(true);
        time.setOnClickListener(v -> pickTime());
        form.addView(time, new LinearLayout.LayoutParams(-1, -2));
        showTime();

        LinearLayout days = new LinearLayout(a);
        for (int d : AlarmsScreen.week()) {
            TextView chip = Ui.button(a, AlarmsScreen.dayName(d, TextStyle.NARROW_STANDALONE), 15, R.color.text, 0,
                    AlarmsScreen.dayName(d, TextStyle.FULL), null);
            chip.setMinWidth(0);
            chip.setOnClickListener(v -> {
                draft.mask ^= 1 << d;
                draft.skip = 0;
                paint(chip, (draft.mask & 1 << d) != 0);
            });
            paint(chip, (draft.mask & 1 << d) != 0);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1);
            p.setMargins(dp(1), 0, dp(1), 0);
            days.addView(chip, p);
        }
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, -2);
        // Out to the edges, so that seven days keep a finger wide each.
        dp.setMargins(dp(-9), dp(12), dp(-9), dp(12));
        form.setClipChildren(false);
        form.setClipToPadding(false);
        form.addView(days, dp);

        EditText label = Ui.field(new EditText(a));
        label.setHint(R.string.label);
        label.setText(draft.label);
        label.setSingleLine();
        label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        label.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        label.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void afterTextChanged(Editable s) { draft.label = Store.clean(s.toString()); }
        });
        form.addView(label, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout card = Ui.card(a);
        tone = choice(card, R.string.sound, v -> pickTone());
        showTone();
        snooze = choice(card, R.string.snooze, v -> pickSnooze());
        showSnooze();
        option(card, R.string.vibrate, draft.vibrate, on -> draft.vibrate = on);
        option(card, R.string.gradual, draft.gradual, on -> draft.gradual = on);
        option(card, R.string.hold_option, draft.hold, on -> draft.hold = on);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(-1, -2);
        c.topMargin = dp(12);
        form.addView(card, c);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(action(R.string.save, v -> save()));
        return root;
    }

    @Override void start() {
        // A new alarm starts by asking the time.
        if (isNew && !asked) pickTime();
        asked = true;
    }

    private void paint(TextView chip, boolean on) {
        chip.setBackground(on ? Ui.chosen(a, 999) : Ui.control(a, 999));
        chip.setTextColor(a.getColor(on ? R.color.accent : R.color.text));
        chip.setSelected(on);
    }

    /** A row that shows a value and opens a chooser; returns the value. */
    private TextView choice(LinearLayout to, int name, View.OnClickListener click) {
        LinearLayout row = Ui.row(a, 0, a.getString(name), " ", click);
        to.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return (TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(1);
    }

    private interface Toggle {
        void set(boolean on);
    }

    private void option(LinearLayout to, int label, boolean on, Toggle set) {
        Switch s = new Switch(a);
        s.setText(label);
        s.setTextSize(17);
        s.setTypeface(Ui.regular(a));
        s.setTextColor(a.getColor(R.color.text));
        s.setChecked(on);
        s.setMinHeight(dp(56));
        s.setPadding(dp(16), 0, dp(12), 0);
        s.setOnCheckedChangeListener((v, checked) -> set.set(checked));
        to.addView(s, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showTime() {
        time.setText(smallMarker(AlarmsScreen.time(a, draft.minute)));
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
        tone.setText(name);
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
        snooze.setText(a.getString(R.string.minutes_short, (long) draft.snooze));
    }

    private void pickSnooze() {
        Sheet sheet = new Sheet(a, a.getString(R.string.snooze));
        for (int m : SNOOZES) {
            sheet.option(a.getString(R.string.minutes_short, (long) m), m == draft.snooze, () -> {
                draft.snooze = m;
                showSnooze();
            });
        }
        sheet.show();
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
