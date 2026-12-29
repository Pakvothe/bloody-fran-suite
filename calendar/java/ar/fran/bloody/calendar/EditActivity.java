package ar.fran.bloody.calendar;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Reminders;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Creates an event or changes one. */
public final class EditActivity extends BloodyActivity {
    private static final class Loaded {
        Store.Details original;
        List<Store.Calendar> writable = new ArrayList<>();
        List<int[]> reminders;
        boolean single;
    }

    private final Writer.Draft draft = new Writer.Draft();
    private Store.Details original;
    private List<Store.Calendar> calendars = new ArrayList<>();
    private long id = -1, begin = -1;
    private boolean single, ruleChanged, changed, ready, saving;
    private Bundle restored;
    private Form form;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        restored = saved;
        Intent i = getIntent();
        if (Intent.ACTION_EDIT.equals(i.getAction()) && i.getData() != null) {
            try {
                id = ContentUris.parseId(i.getData());
            } catch (RuntimeException ignored) { /* a new event, then */ }
        }
        begin = i.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1);
        setScreen(new LinearLayout(this));
        if (Store.canRead(this) && Store.canWrite(this)) load();
        else if (saved == null) requestPermissions(new String[] {Manifest.permission.WRITE_CALENDAR,
                Manifest.permission.READ_CALENDAR}, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code != 1 || results.length == 0) return;
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, R.string.need_write, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
        }
        load();
    }

    private void load() {
        Context app = getApplicationContext();
        long event = id;
        Io.load(this, () -> {
            Loaded l = new Loaded();
            for (Store.Calendar k : Store.calendars(app)) if (k.writable()) l.writable.add(k);
            if (event >= 0) {
                l.original = Store.details(app, event);
                l.reminders = Store.reminders(app, event);
                if (l.original != null) l.single = Writer.canChangeOne(app, l.original);
            }
            return l;
        }, this::start);
    }

    private void start(Loaded l) {
        calendars = l.writable;
        original = l.original;
        single = l.single;
        if (calendars.isEmpty() || (id >= 0 && original == null)) {
            Toast.makeText(this, calendars.isEmpty() ? R.string.no_writable : R.string.gone, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (original != null) fill(l);
        else fillNew(getIntent());
        if (restored != null) restore(restored);
        ready = true;
        // Only asked about when leaving if something was typed or picked.
        catchBack(changed);
        draw();
    }

    private void fill(Loaded l) {
        if (begin < 0 || !original.repeats()) begin = original.dtstart;
        draft.calendarId = original.calendarId;
        draft.title = original.title;
        draft.location = original.location;
        draft.description = original.description;
        draft.allDay = original.allDay;
        draft.zone = original.allDay || original.zone == null ? ZoneId.systemDefault().getId() : original.zone;
        setTimes(begin, begin + original.length());
        draft.rrule = Store.empty(original.rrule) ? null : original.rrule;
        draft.reminders.addAll(l.reminders);
    }

    private void fillNew(Intent i) {
        long last = Store.prefs(this).getLong("last_calendar", -1);
        Store.Calendar pick = null;
        for (Store.Calendar k : calendars) {
            if (k.id == last) pick = k;
        }
        // The account's own calendar, the one its address names.
        if (pick == null) {
            for (Store.Calendar k : calendars) if (k.shown && k.owner.equalsIgnoreCase(k.account)) pick = k;
        }
        draft.calendarId = (pick != null ? pick : calendars.get(0)).id;

        draft.title = extra(i, Events.TITLE);
        draft.location = extra(i, Events.EVENT_LOCATION);
        draft.description = extra(i, Events.DESCRIPTION);
        draft.allDay = i.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false);
        String rule = i.getStringExtra(Events.RRULE);
        draft.rrule = Store.empty(rule) ? null : rule;
        long from = i.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1);
        if (from >= 0) {
            setTimes(from, Math.max(from, i.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME,
                    from + (draft.allDay ? Event.DAY_MS : 3_600_000L))));
        } else {
            String start = i.getStringExtra("start");
            draft.start = start != null ? LocalDateTime.parse(start)
                    : LocalDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0);
            draft.end = draft.start.plusHours(1);
        }
        changed = !draft.title.isEmpty() || !draft.description.isEmpty() || !draft.location.isEmpty();
    }

    private static String extra(Intent i, String name) {
        String s = i.getStringExtra(name);
        return s == null ? "" : s;
    }

    private void setTimes(long from, long to) {
        ZoneId zone = draft.allDay ? ZoneOffset.UTC : draft.zoneId();
        draft.start = LocalDateTime.ofInstant(Instant.ofEpochMilli(from), zone);
        draft.end = LocalDateTime.ofInstant(Instant.ofEpochMilli(to), zone);
        if (draft.allDay) {
            // The stored end is the midnight after the last day.
            draft.end = to > from ? draft.end.minusDays(1) : draft.end;
            // Times to offer if "all day" is switched off.
            draft.start = draft.start.toLocalDate().atTime(9, 0);
            draft.end = draft.end.toLocalDate().atTime(10, 0);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (!ready) return;
        out.putLong("calendar", draft.calendarId);
        out.putString("title", draft.title);
        out.putString("place", draft.location);
        out.putString("description", draft.description);
        out.putString("zone", draft.zone);
        out.putBoolean("all_day", draft.allDay);
        out.putString("start", draft.start.toString());
        out.putString("end", draft.end.toString());
        out.putString("rule", draft.rrule);
        out.putBoolean("rule_changed", ruleChanged);
        out.putBoolean("changed", changed);
        int[] flat = new int[draft.reminders.size() * 2];
        for (int i = 0; i < flat.length; i++) flat[i] = draft.reminders.get(i / 2)[i % 2];
        out.putIntArray("reminders", flat);
    }

    private void restore(Bundle in) {
        if (!in.containsKey("start")) return;
        draft.calendarId = in.getLong("calendar");
        draft.title = in.getString("title");
        draft.location = in.getString("place");
        draft.description = in.getString("description");
        draft.zone = in.getString("zone");
        draft.allDay = in.getBoolean("all_day");
        draft.start = LocalDateTime.parse(in.getString("start"));
        draft.end = LocalDateTime.parse(in.getString("end"));
        draft.rrule = in.getString("rule");
        ruleChanged = in.getBoolean("rule_changed");
        changed = in.getBoolean("changed");
        draft.reminders.clear();
        int[] flat = in.getIntArray("reminders");
        for (int i = 0; i + 1 < flat.length; i += 2) draft.reminders.add(new int[] {flat[i], flat[i + 1]});
    }

    private void touched() {
        if (!changed) {
            changed = true;
            catchBack(true);
        }
    }

    @Override protected void onBack() {
        new AlertDialog.Builder(this).setMessage(R.string.discard_ask)
                .setPositiveButton(R.string.discard, (d, w) -> finish())
                .setNegativeButton(R.string.keep_editing, null).show();
    }

    private Store.Calendar calendar() {
        for (Store.Calendar k : calendars) if (k.id == draft.calendarId) return k;
        return calendars.get(0);
    }

    private void draw() {
        android.view.View focus = getCurrentFocus();
        if (focus != null) focus.clearFocus();
        // The form is rebuilt after a choice: it has to stay where it was.
        int at = form == null || form.scroll == null ? 0 : form.scroll.getScrollY();
        Form f = form = new Form(this, getString(original == null ? R.string.new_event : R.string.edit_event));
        f.bar.addView(Form.action(this, R.string.save, true, v -> save()));

        input(f, R.string.title, draft.title, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> draft.title = s);

        Switch all = new Switch(this);
        all.setText(R.string.all_day);
        all.setTextSize(16);
        all.setChecked(draft.allDay);
        all.setMinHeight(Ui.dp(this, 52));
        all.setOnCheckedChangeListener((b, on) -> {
            draft.allDay = on;
            touched();
            draw();
        });
        f.column.addView(all, new LinearLayout.LayoutParams(-1, -2));
        moment(f, R.string.starts, true);
        moment(f, R.string.ends_at, false);
        if (!draft.allDay) f.field(draft.zone.replace('_', ' '), v -> pickZone()).setContentDescription(
                getString(R.string.time_zone) + ": " + draft.zone);

        if (original == null || !original.hasOriginal) {
            f.label(R.string.repetition);
            boolean custom = draft.rrule != null && Rule.parse(draft.rrule) == null;
            f.field(draft.rrule == null ? getString(R.string.never_repeats)
                    : Repeat.describe(this, draft.rrule, draft.begin(), draft.allDay), v -> {
                // A rule the editor cannot express is kept exactly as it is.
                if (custom) Toast.makeText(this, R.string.custom_kept, Toast.LENGTH_LONG).show();
                else Repeat.ask(this, draft.rrule, draft.start.toLocalDate(), draft.allDay, draft.zoneId(),
                        Store.firstDayOfWeek(this), rule -> {
                            draft.rrule = rule;
                            ruleChanged = true;
                            touched();
                            draw();
                        });
            });
        }

        input(f, R.string.place, draft.location, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> draft.location = s);
        input(f, R.string.description, draft.description,
                InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> draft.description = s);

        f.label(R.string.reminders);
        for (int[] r : draft.reminders) {
            f.field(ar.fran.bloody.calendar.Reminders.describe(this, r[0], draft.allDay) + "   ✕", v -> {
                draft.reminders.remove(r);
                touched();
                draw();
            }).setContentDescription(getString(R.string.remove_reminder,
                    ar.fran.bloody.calendar.Reminders.describe(this, r[0], draft.allDay)));
        }
        if (draft.reminders.size() < 5) f.field(getString(R.string.add_reminder), v -> addReminder());

        f.label(R.string.calendar);
        Store.Calendar k = calendar();
        f.field(k.name + "\n" + k.account, v -> pickCalendar());
        f.show(this::setScreen);
        f.scroll.post(() -> f.scroll.scrollTo(0, at));
    }

    private interface Text {
        void set(String s);
    }

    private void input(Form f, int hint, String value, int type, Text set) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | type);
        e.setText(value);
        e.setMinHeight(Ui.dp(this, 52));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                set.set(s.toString());
                touched();
            }
        });
        f.column.addView(e, new LinearLayout.LayoutParams(-1, -2));
    }

    private void moment(Form f, int label, boolean first) {
        f.label(label);
        LocalDateTime t = first ? draft.start : draft.end;
        LinearLayout row = new LinearLayout(this);
        TextView date = Ui.button(this, Fmt.shortDate(t.toLocalDate().toEpochDay()), 16, R.color.text, R.color.surface, null,
                v -> new DatePickerDialog(this, (p, y, m, d) -> set(first, t.withDayOfMonth(1).withYear(y)
                        .withMonth(m + 1).withDayOfMonth(d)), t.getYear(), t.getMonthValue() - 1, t.getDayOfMonth()).show());
        row.addView(date, new LinearLayout.LayoutParams(0, -2, 1));
        if (!draft.allDay) {
            TextView time = Ui.button(this, Fmt.time(this, t), 16, R.color.text, R.color.surface, null,
                    v -> new TimePickerDialog(this, (p, h, m) -> set(first, t.withHour(h).withMinute(m)), t.getHour(),
                            t.getMinute(), DateFormat.is24HourFormat(this)).show());
            time.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -1);
            p.setMarginStart(Ui.dp(this, 8));
            row.addView(time, p);
        }
        f.column.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Moving the start keeps the length; an end before the start takes the start with it. */
    private void set(boolean first, LocalDateTime value) {
        if (first) {
            Duration length = Duration.between(draft.start, draft.end);
            draft.start = value;
            draft.end = value.plus(length.isNegative() ? Duration.ZERO : length);
        } else {
            draft.end = value;
            if (value.isBefore(draft.start)) draft.start = value;
        }
        touched();
        draw();
    }

    private void pickZone() {
        List<String> all = new ArrayList<>(ZoneId.getAvailableZoneIds());
        Collections.sort(all);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText filter = new EditText(this);
        filter.setHint(R.string.search);
        filter.setSingleLine(true);
        box.addView(filter);
        ListView list = new ListView(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, all);
        list.setAdapter(adapter);
        box.addView(list);
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
                List<String> found = new ArrayList<>();
                for (String z : ZoneId.getAvailableZoneIds()) if (z.toLowerCase(java.util.Locale.ROOT).contains(q)) found.add(z);
                Collections.sort(found);
                adapter.clear();
                adapter.addAll(found);
            }
        });
        AlertDialog d = new AlertDialog.Builder(this).setTitle(R.string.time_zone).setView(box)
                .setNegativeButton(R.string.cancel, null).show();
        list.setOnItemClickListener((p, v, i, n) -> {
            draft.zone = adapter.getItem(i);
            d.dismiss();
            touched();
            draw();
        });
    }

    private void addReminder() {
        // For all-day events, minutes count back from midnight: 420 is 5 pm the day before.
        int[] minutes = draft.allDay ? new int[] {420, 900, 2340, 9540} : new int[] {0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080};
        String[] names = new String[minutes.length];
        for (int i = 0; i < minutes.length; i++) names[i] = ar.fran.bloody.calendar.Reminders.describe(this, minutes[i], draft.allDay);
        new AlertDialog.Builder(this).setTitle(R.string.add_reminder).setItems(names, (d, w) -> {
            for (int[] r : draft.reminders) if (r[0] == minutes[w]) return;
            draft.reminders.add(new int[] {minutes[w], Reminders.METHOD_ALERT});
            touched();
            draw();
        }).show();
    }

    private void pickCalendar() {
        // One occurrence cannot live in another calendar than its series.
        if (original != null && original.hasOriginal) return;
        String[] names = new String[calendars.size()];
        for (int i = 0; i < names.length; i++) names[i] = calendars.get(i).name + "\n" + calendars.get(i).account;
        new AlertDialog.Builder(this).setTitle(R.string.calendar).setItems(names, (d, w) -> {
            draft.calendarId = calendars.get(w).id;
            touched();
            draw();
        }).show();
    }

    private void save() {
        if (saving) return;
        if (!draft.allDay && draft.end_() == draft.begin() && draft.end.isBefore(draft.start)) draft.end = draft.start;
        if (original == null || !original.repeats() || original.hasOriginal) {
            write(Writer.ALL);
            return;
        }
        boolean moved = draft.calendarId != original.calendarId;
        List<Integer> scopes = new ArrayList<>();
        List<String> names = new ArrayList<>();
        // A new repetition or calendar cannot apply to a single occurrence.
        if (single && !ruleChanged && !moved) {
            scopes.add(Writer.ONE);
            names.add(getString(R.string.only_this));
        }
        if (original.rrule != null && begin > original.dtstart) {
            scopes.add(Writer.FOLLOWING);
            names.add(getString(R.string.this_and_following));
        }
        scopes.add(Writer.ALL);
        names.add(getString(R.string.all_events));
        if (scopes.size() == 1) {
            write(Writer.ALL);
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.save_ask_repeat)
                .setItems(names.toArray(new String[0]), (d, w) -> write(scopes.get(w)))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void write(int scope) {
        saving = true;
        Context app = getApplicationContext();
        Store.Details old = original;
        long at = begin;
        boolean rule = ruleChanged;
        Store.prefs(this).edit().putLong("last_calendar", draft.calendarId).apply();
        Io.run(() -> {
            boolean ok = true;
            try {
                if (old == null) Writer.insert(app, draft);
                else Writer.update(app, old, at, draft, scope, rule);
            } catch (RuntimeException e) {
                android.util.Log.w("calendar", e);
                ok = false;
            }
            boolean saved = ok;
            Io.MAIN.post(() -> {
                saving = false;
                if (saved) finish();
                else if (!isDestroyed()) Toast.makeText(this, R.string.not_saved, Toast.LENGTH_LONG).show();
            });
        });
    }
}
