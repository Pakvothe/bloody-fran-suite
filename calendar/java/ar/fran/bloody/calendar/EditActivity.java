package ar.fran.bloody.calendar;

import android.Manifest;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Reminders;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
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
    private Sheet question;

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
        // The primary calendar of the first Google account, else of any account.
        for (Store.Calendar k : calendars) {
            if (pick == null && k.primary && k.shown && Accounts.GOOGLE.equals(k.accountType)) pick = k;
        }
        for (Store.Calendar k : calendars) {
            if (pick == null && k.primary && k.shown) pick = k;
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
        question = new Sheet(this, getString(R.string.discard_ask))
                .danger(R.drawable.b_delete, getString(R.string.discard), this::finish)
                .secondary(getString(R.string.keep_editing), () -> {});
        question.show();
    }

    @Override protected void onDestroy() {
        if (question != null) question.dismiss();
        super.onDestroy();
    }

    private Store.Calendar calendar() {
        for (Store.Calendar k : calendars) if (k.id == draft.calendarId) return k;
        return calendars.get(0);
    }

    private void draw() {
        View focus = getCurrentFocus();
        if (focus != null) focus.clearFocus();
        // The form is rebuilt after a choice: it has to stay where it was.
        int at = form == null || form.scroll == null ? 0 : form.scroll.getScrollY();
        Form f = form = new Form(this, getString(original == null ? R.string.new_event : R.string.edit_event));
        f.footer(Ui.primary(this, getString(R.string.save), v -> save()));

        input(f, R.string.title, draft.title, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> draft.title = s);

        LinearLayout when = f.card();
        Switch all = new Switch(this);
        all.setText(R.string.all_day);
        all.setTextSize(17);
        all.setTextColor(getColor(R.color.text));
        all.setChecked(draft.allDay);
        all.setMinHeight(Ui.dp(this, 56));
        all.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        all.setOnCheckedChangeListener((b, on) -> {
            draft.allDay = on;
            touched();
            draw();
        });
        Form.into(when, all);
        moment(when, R.string.starts, true);
        moment(when, R.string.ends_at, false);
        if (!draft.allDay) {
            Form.into(when, Ui.row(this, R.drawable.ic_globe, draft.zone.replace('_', ' '), getString(R.string.time_zone),
                    v -> pickZone()));
        }

        if (original == null || !original.hasOriginal) {
            boolean custom = draft.rrule != null && Rule.parse(draft.rrule) == null;
            Form.into(f.card(), Ui.row(this, R.drawable.ic_repeat, draft.rrule == null ? getString(R.string.never_repeats)
                    : Repeat.describe(this, draft.rrule, draft.begin(), draft.allDay), getString(R.string.repetition), v -> {
                // A rule the editor cannot express is kept exactly as it is.
                if (custom) Toast.makeText(this, R.string.custom_kept, Toast.LENGTH_LONG).show();
                else Repeat.ask(this, draft.rrule, draft.start.toLocalDate(), draft.allDay, draft.zoneId(),
                        Store.firstDayOfWeek(this), rule -> {
                            draft.rrule = rule;
                            ruleChanged = true;
                            touched();
                            draw();
                        });
            }));
        }

        input(f, R.string.place, draft.location, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> draft.location = s);
        input(f, R.string.description, draft.description,
                InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> draft.description = s);

        f.label(R.string.reminders);
        LinearLayout alerts = f.card();
        for (int[] r : draft.reminders) {
            String text = ar.fran.bloody.calendar.Reminders.describe(this, r[0], draft.allDay);
            LinearLayout row = Ui.row(this, R.drawable.ic_bell, text, null, null);
            row.setPaddingRelative(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            row.addView(Ui.iconButton(this, R.drawable.b_close, getString(R.string.remove_reminder, text), false, v -> {
                draft.reminders.remove(r);
                touched();
                draw();
            }));
            Form.into(alerts, row);
        }
        if (draft.reminders.size() < 5) {
            Form.into(alerts, Ui.row(this, R.drawable.b_add, getString(R.string.add_reminder), null, v -> addReminder()));
        }

        f.label(R.string.calendar);
        Store.Calendar k = calendar();
        Form.into(f.card(), Form.calendarRow(this, k.color, k.name, k.account, v -> pickCalendar()));
        setScreen(f.build());
        f.scroll.post(() -> f.scroll.scrollTo(0, at));
    }

    private interface Text {
        void set(String s);
    }

    private void input(Form f, int hint, String value, int type, Text set) {
        EditText e = Ui.field(new EditText(this));
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | type);
        e.setText(value);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                set.set(s.toString());
                touched();
            }
        });
        f.add(e, 12);
    }

    /** "Starts" or "Ends" over its date and, unless it takes the whole day, its time. */
    private void moment(LinearLayout card, int label, boolean first) {
        LocalDateTime t = first ? draft.start : draft.end;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        box.addView(Ui.detail(this, getString(label)));
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, Ui.dp(this, 4), 0, 0);
        // Aligning by baseline would push the mono time out of the row.
        row.setBaselineAligned(false);
        // Date over time when they do not fit side by side.
        Configuration screen = getResources().getConfiguration();
        boolean stacked = screen.fontScale > 1.15f && screen.screenWidthDp < 600;
        if (stacked) row.setOrientation(LinearLayout.VERTICAL);
        TextView date = Ui.secondary(this, Fmt.shortDate(t.toLocalDate().toEpochDay()),
                v -> new DatePickerDialog(this, (p, y, m, d) -> set(first, t.withDayOfMonth(1).withYear(y)
                        .withMonth(m + 1).withDayOfMonth(d)), t.getYear(), t.getMonthValue() - 1, t.getDayOfMonth()).show());
        date.setContentDescription(getString(label) + ": " + date.getText());
        row.addView(date, stacked ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
        if (!draft.allDay) {
            TextView time = Ui.secondary(this, Fmt.time(this, t),
                    v -> new TimePickerDialog(this, (p, h, m) -> set(first, t.withHour(h).withMinute(m)), t.getHour(),
                            t.getMinute(), DateFormat.is24HourFormat(this)).show());
            time.setTypeface(Ui.mono(this));
            time.setContentDescription(getString(label) + ": " + time.getText());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(stacked ? -1 : -2, -2);
            if (stacked) p.topMargin = Ui.dp(this, 8);
            else p.setMarginStart(Ui.dp(this, 8));
            row.addView(time, p);
        }
        box.addView(row);
        Form.into(card, box);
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
        EditText filter = Ui.field(new EditText(this));
        filter.setHint(R.string.search);
        filter.setSingleLine(true);
        box.addView(filter);
        ListView list = new ListView(this);
        list.setDivider(null);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, all) {
            @Override public View getView(int i, View old, ViewGroup parent) {
                TextView t = (TextView) super.getView(i, old, parent);
                t.setTypeface(Ui.regular(getContext()));
                return t;
            }
        };
        list.setAdapter(adapter);
        // A list inside the sheet needs a height of its own.
        list.setNestedScrollingEnabled(true);
        box.addView(list, new LinearLayout.LayoutParams(-1,
                Math.min(Ui.dp(this, 360), getResources().getDisplayMetrics().heightPixels / 2)));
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
        Sheet sheet = question = new Sheet(this, getString(R.string.time_zone)).view(box);
        list.setOnItemClickListener((p, v, i, n) -> {
            draft.zone = adapter.getItem(i);
            sheet.dismiss();
            touched();
            draw();
        });
        sheet.show();
    }

    private void addReminder() {
        // For all-day events, minutes count back from midnight: 420 is 5 pm the day before.
        int[] minutes = draft.allDay ? new int[] {420, 900, 2340, 9540} : new int[] {0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080};
        Sheet sheet = question = new Sheet(this, getString(R.string.add_reminder));
        for (int m : minutes) {
            sheet.row(0, ar.fran.bloody.calendar.Reminders.describe(this, m, draft.allDay), null, () -> {
                for (int[] r : draft.reminders) if (r[0] == m) return;
                draft.reminders.add(new int[] {m, Reminders.METHOD_ALERT});
                touched();
                draw();
            });
        }
        sheet.show();
    }

    private void pickCalendar() {
        // One occurrence cannot live in another calendar than its series.
        if (original != null && original.hasOriginal) return;
        Sheet sheet = question = new Sheet(this, getString(R.string.calendar));
        for (Store.Calendar k : calendars) {
            LinearLayout row = Form.calendarRow(this, k.color, k.name, k.account, v -> {
                sheet.dismiss();
                draft.calendarId = k.id;
                touched();
                draw();
            });
            if (k.id == draft.calendarId) {
                row.setSelected(true);
                ImageView check = new ImageView(this);
                check.setImageDrawable(Ui.icon(this, R.drawable.b_check, R.color.accent, 24));
                row.addView(check);
            }
            sheet.view(row);
        }
        sheet.show();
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
        Sheet sheet = question = new Sheet(this, getString(R.string.save_ask_repeat));
        for (int i = 0; i < scopes.size(); i++) {
            int scope = scopes.get(i);
            sheet.row(0, names.get(i), null, () -> write(scope));
        }
        sheet.show();
    }

    private void write(int scope) {
        saving = true;
        Context app = getApplicationContext();
        Store.Details old = original;
        long at = begin;
        boolean rule = ruleChanged;
        Store.prefs(this).edit().putLong("last_calendar", draft.calendarId).apply();
        Io.run(() -> {
            int problem = 0;
            try {
                if (old == null) Writer.insert(app, draft);
                else Writer.update(app, old, at, draft, scope, rule);
            } catch (RuntimeException e) {
                android.util.Log.w("calendar", e);
                problem = e instanceof Writer.CannotMove ? R.string.cannot_move : R.string.not_saved;
            }
            int message = problem;
            Io.MAIN.post(() -> {
                saving = false;
                if (message == 0) finish();
                else if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            });
        });
    }
}
