package ar.fran.bloody.calendar;

import android.Manifest;
import android.app.DatePickerDialog;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Look;
import ar.fran.bloody.Ui;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/** The calendar: agenda, day, week and month. */
public final class MainActivity extends BloodyActivity {
    private static final int AGENDA = 0, DAY = 1, WEEK = 2, MONTH = 3;
    /**
     * Days the agenda loads at a time: a month, so a busy calendar costs no more than it shows; half a year once a month
     * came up empty. A reload of more than {@code KEEP} days starts over from the one on top.
     */
    private static final int CHUNK = 31, QUIET_CHUNK = 180, KEEP = 200;

    private int mode;
    private long day, lastToday;
    private TextView title;
    private LinearLayout tabs;
    private FrameLayout notice;
    private boolean noCalendars;
    private int theme;
    private SwipeFrame body;
    private View add;
    private ListView list;
    private EventList adapter;
    private MonthView month;
    private TimeView time;
    private boolean allowed, started, loading;
    private volatile int generation;
    private int scrollY = -1, emptyChunks;
    private long agendaFrom, agendaTo;

    private final ContentObserver observer = new ContentObserver(Io.MAIN) {
        @Override public void onChange(boolean self) {
            // A sync writes many rows: read once, when it pauses.
            long now = SystemClock.uptimeMillis();
            if (changedSince == 0) changedSince = now;
            Io.MAIN.removeCallbacks(reload);
            Io.MAIN.postDelayed(reload, now - changedSince > 2000 ? 0 : 400);
        }
    };
    private long changedSince;
    private final Runnable reload = () -> {
        changedSince = 0;
        load();
        checkAccounts();
    };
    private final BroadcastReceiver clock = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Fmt.today() != lastToday || !Intent.ACTION_TIME_TICK.equals(i.getAction())) {
                lastToday = Fmt.today();
                load();
            } else if (time != null) {
                time.tick();
            }
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        theme = Look.get(this);
        mode = Store.prefs(this).getInt("mode", AGENDA);
        day = lastToday = Fmt.today();
        if (saved != null) {
            day = saved.getLong("day", day);
            mode = saved.getInt("mode", mode);
            scrollY = saved.getInt("scroll", -1);
        } else {
            open(getIntent());
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = Ui.bar(this, "", null,
                Ui.iconButton(this, R.drawable.ic_today, getString(R.string.today), false, v -> go(Fmt.today())),
                Ui.iconButton(this, R.drawable.b_search, getString(R.string.search), false,
                        v -> startActivity(new Intent(this, SearchActivity.class))),
                Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false,
                        v -> startActivity(new Intent(this, SettingsActivity.class))));
        // The month is the way to any date. It shrinks rather than lose its year on narrow screens.
        title = (TextView) bar.getChildAt(0);
        Ui.fit(title, 22);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setClickable(true);
        title.setFocusable(true);
        title.setBackground(Ui.round(this, 0, 14));
        title.getLayoutParams().height = Ui.dp(this, 48 * Math.max(1, getResources().getConfiguration().fontScale));
        title.setOnClickListener(v -> pickDate());
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        notice = new FrameLayout(this);
        root.addView(notice, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout stack = new FrameLayout(this);
        body = new SwipeFrame(this);
        stack.addView(body, new FrameLayout.LayoutParams(-1, -1));
        ImageView plus = new ImageView(this);
        plus.setImageDrawable(Ui.icon(this, R.drawable.b_add, R.color.on_accent, 24));
        plus.setScaleType(ImageView.ScaleType.CENTER);
        plus.setBackground(Ui.round(this, getColor(R.color.action), 999));
        plus.setElevation(Ui.dp(this, 4));
        plus.setContentDescription(getString(R.string.new_event));
        plus.setFocusable(true);
        plus.setOnClickListener(v -> create(defaultStart()));
        add = plus;
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.BOTTOM | Gravity.END);
        at.setMargins(0, 0, Ui.dp(this, 16), Ui.dp(this, 16));
        stack.addView(plus, at);
        root.addView(stack, new LinearLayout.LayoutParams(-1, 0, 1));

        tabs = Ui.tabs(this, new int[] {R.drawable.ic_agenda, R.drawable.ic_day, R.drawable.ic_week, R.drawable.ic_month},
                new CharSequence[] {getString(R.string.agenda), getString(R.string.day), getString(R.string.week),
                        getString(R.string.month)}, mode, this::setMode);
        for (int i = 0; i < 4; i++) {
            TextView t = (TextView) tabs.getChildAt(i);
            if (getResources().getConfiguration().fontScale > 1.3f) t.setTextSize(14 * 1.3f / getResources().getConfiguration().fontScale);
        }
        root.addView(tabs, new LinearLayout.LayoutParams(-1, -2));
        setScreen(root);
        build();
        if (!Store.canRead(this) && saved == null) requestPermissions(new String[] {Manifest.permission.READ_CALENDAR}, 1);
    }

    /** Links to a date, and the launcher or another app asking for the calendar. */
    private void open(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (u == null || !"com.android.calendar".equals(u.getAuthority())) return;
        List<String> path = u.getPathSegments();
        if (path.size() == 2 && "time".equals(path.get(0))) {
            try {
                day = Fmt.dayOf(ContentUris.parseId(u), false);
                mode = i.getBooleanExtra("agenda", false) ? AGENDA : DAY;
            } catch (RuntimeException ignored) { /* a link that is not a time */ }
        }
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        open(i);
        build();
        load();
    }

    /** The theme may have been changed in settings, over this screen; before Android 12 only that screen was redone. */
    @Override protected void onRestart() {
        super.onRestart();
        if (Look.get(this) != theme) recreate();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        boolean now = Store.canRead(this);
        if (now != allowed) build();
        observe();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        registerReceiver(clock, f);
        lastToday = Fmt.today();
        load();
        checkAccounts();
        Widget.followTheme(this);
    }

    private void observe() {
        if (Store.canRead(this)) {
            getContentResolver().unregisterContentObserver(observer);
            getContentResolver().registerContentObserver(CalendarContract.CONTENT_URI, true, observer);
        }
    }

    @Override protected void onStop() {
        started = false;
        getContentResolver().unregisterContentObserver(observer);
        unregisterReceiver(clock);
        Io.MAIN.removeCallbacks(reload);
        changedSince = 0;
        // Nothing read while away is worth showing: onStart reads again.
        generation++;
        if (time != null) scrollY = time.scrollPosition();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("day", day);
        out.putInt("mode", mode);
        out.putInt("scroll", time == null ? -1 : time.scrollPosition());
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) return;
        build();
        if (started) {
            observe();
            load();
        }
    }

    private void setMode(int m) {
        if (mode == m) return;
        mode = m;
        scrollY = -1;
        Store.prefs(this).edit().putInt("mode", m).apply();
        build();
        load();
    }

    private void go(long to) {
        day = to;
        if (mode == AGENDA && to >= agendaFrom && to <= agendaTo) {
            list.setSelection(adapter.position(to));
            heading();
            return;
        }
        load();
    }

    private void step(int direction) {
        LocalDate d = LocalDate.ofEpochDay(day);
        if (mode == MONTH) go(d.plusMonths(direction).toEpochDay());
        else if (mode == WEEK) go(day + 7L * direction);
        else if (mode == DAY) go(day + direction);
    }

    private void pickDate() {
        LocalDate d = LocalDate.ofEpochDay(day);
        new DatePickerDialog(this, (v, y, m, n) -> go(LocalDate.of(y, m + 1, n).toEpochDay()), d.getYear(),
                d.getMonthValue() - 1, d.getDayOfMonth()).show();
    }

    private LocalDateTime defaultStart() {
        int hour = day == Fmt.today() ? Math.min(23, LocalTime.now().getHour() + 1) : 9;
        return LocalDate.ofEpochDay(day).atTime(hour, 0);
    }

    private void create(LocalDateTime at) {
        startActivity(new Intent(this, EditActivity.class).putExtra("start", at.toString()));
    }

    private void show(Event e) {
        startActivity(new Intent(this, DetailActivity.class)
                .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end));
    }

    private ListView list() {
        ListView l = new ListView(this);
        adapter = new EventList(this);
        l.setAdapter(adapter);
        l.setDivider(null);
        // Room to scroll the last row above the add button.
        l.setClipToPadding(false);
        l.setPadding(0, 0, 0, Ui.dp(this, 88));
        l.setOnItemClickListener((p, v, i, id) -> {
            EventList.Row r = adapter.rows.get(i);
            if (r.event != null) show(r.event);
            else if (r.action != null) r.action.run();
        });
        return l;
    }

    /** The views of the current mode, empty until the events arrive. */
    private void build() {
        body.removeAllViews();
        body.onSwipe = null;
        list = null;
        month = null;
        time = null;
        monthEvents = null;
        agendaFrom = 1;
        agendaTo = 0;
        Ui.tab(tabs, mode);
        allowed = Store.canRead(this);
        tabs.setVisibility(allowed ? View.VISIBLE : View.GONE);
        add.setVisibility(allowed ? View.VISIBLE : View.GONE);
        if (!allowed) {
            notice.removeAllViews();
            ask();
            return;
        }
        if (noCalendars) {
            tabs.setVisibility(View.GONE);
            add.setVisibility(View.GONE);
            noAccount();
            return;
        }
        if (mode == AGENDA) {
            list = list();
            list.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override public void onScrollStateChanged(AbsListView v, int state) {}

                @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                    if (total > 0 && first + visible >= total - 3 && emptyChunks < 4) more();
                }
            });
            body.addView(centered(list));
        } else if (mode == MONTH) {
            Configuration size = getResources().getConfiguration();
            boolean beside = size.screenWidthDp >= 720 || (size.screenWidthDp > size.screenHeightDp && size.screenWidthDp >= 560);
            LinearLayout both = new LinearLayout(this);
            both.setOrientation(beside ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            month = new MonthView(this);
            month.onDay = d -> {
                boolean other = LocalDate.ofEpochDay(d).getMonthValue() != LocalDate.ofEpochDay(day).getMonthValue();
                day = d;
                if (other) {
                    load();
                } else {
                    month.select(d);
                    selectedDay();
                }
            };
            SwipeFrame swipe = new SwipeFrame(this);
            swipe.onSwipe = this::step;
            swipe.addView(month);
            list = list();
            if (beside) {
                both.addView(swipe, new LinearLayout.LayoutParams(0, -1, 3));
                both.addView(list, new LinearLayout.LayoutParams(0, -1, 2));
            } else {
                // With very large text the list would squeeze the month flat: it gets less of the height.
                boolean large = size.fontScale > 1.3f;
                both.addView(swipe, new LinearLayout.LayoutParams(-1, 0, large ? 4 : 3));
                both.addView(list, new LinearLayout.LayoutParams(-1, 0, large ? 1 : 2));
            }
            body.addView(both);
        } else {
            time = new TimeView(this);
            time.onEvent = this::show;
            time.onSlot = this::create;
            time.onDay = d -> {
                day = d;
                if (mode == DAY) pickDate();
                else setMode(DAY);
            };
            time.restoreScroll(scrollY);
            body.onSwipe = this::step;
            body.addView(time);
        }
    }

    /** Lists and texts stay readable on tablets. */
    private View centered(View v) {
        FrameLayout f = new FrameLayout(this);
        int width = getResources().getConfiguration().screenWidthDp;
        f.addView(v, new FrameLayout.LayoutParams(width > 640 ? Ui.dp(this, 640) : -1, -1, Gravity.CENTER_HORIZONTAL));
        return f;
    }

    private void ask() {
        android.view.View allow = Ui.primary(this, getString(R.string.allow), v -> {
            // Once refused for good, only the system settings can grant it.
            if (Store.prefs(this).getBoolean("asked", false)
                    && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } else {
                Store.prefs(this).edit().putBoolean("asked", true).apply();
                requestPermissions(new String[] {Manifest.permission.READ_CALENDAR}, 1);
            }
        });
        body.addView(Ui.empty(this, R.drawable.ic_today, getString(R.string.need_access), allow));
        title.setText(R.string.app_name);
    }

    /** Nothing to show and nowhere to write: the way out is an account, and the sync that fills it. */
    private void noAccount() {
        String why = getString(Accounts.googleSyncMissing(this) ? R.string.no_google_sync_why : R.string.no_calendars);
        body.addView(Ui.empty(this, R.drawable.ic_today, why,
                Ui.primary(this, getString(R.string.add_account), v -> Accounts.add(this))));
        title.setText(R.string.app_name);
    }

    /** Whether there are calendars at all, and whether their changes can arrive. */
    private void checkAccounts() {
        if (!allowed) return;
        Context app = getApplicationContext();
        Io.load(this, () -> Store.calendars(app), calendars -> {
            if (noCalendars != calendars.isEmpty()) {
                noCalendars = calendars.isEmpty();
                build();
                load();
            }
            notice.removeAllViews();
            View line = noCalendars ? null : Accounts.notice(this, calendars);
            notice.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), line == null ? 0 : Ui.dp(this, 8));
            if (line != null) notice.addView(line);
        });
    }

    private void heading() {
        LocalDate d = LocalDate.ofEpochDay(day);
        if (mode == DAY || mode == AGENDA) {
            title.setText(Fmt.month(d));
        } else if (mode == MONTH) {
            title.setText(Fmt.month(d));
        } else {
            long from = weekStart();
            title.setText(Fmt.dayMonth(from) + " – " + Fmt.dayMonth(from + 6));
        }
    }

    private long weekStart() {
        return day - Math.floorMod(LocalDate.ofEpochDay(day).getDayOfWeek().getValue() - Store.firstDayOfWeek(this), 7);
    }

    /** Reads the days on screen, and a margin, away from the main thread. */
    private void load() {
        if (!allowed || noCalendars || !Store.canRead(this)) return;
        int mine = ++generation;
        loading = false;
        heading();
        Context app = getApplicationContext();
        if (mode == AGENDA) {
            boolean keep = day >= agendaFrom && day <= agendaTo;
            long anchor = day;
            // After scrolling through many months, reading them all again on each return would cost more every time.
            if (keep && agendaTo - agendaFrom >= KEEP) {
                keep = false;
                int top = list.getFirstVisiblePosition();
                long shown = top < adapter.rows.size() ? adapter.rows.get(top).day : day;
                if (shown >= agendaFrom && shown <= agendaTo) anchor = day = shown;
            }
            boolean same = keep;
            long from = keep ? agendaFrom : day, to = keep ? agendaTo : day + CHUNK - 1;
            int first = keep ? list.getFirstVisiblePosition() : 0;
            View top = keep ? list.getChildAt(0) : null;
            long on = anchor;
            int offset = top == null ? 0 : top.getTop() - list.getPaddingTop();
            Io.load(this, () -> mine == generation, () -> agenda(app, from, to, on), rows -> {
                if (mine != generation || list == null) return;
                agendaFrom = from;
                agendaTo = to;
                emptyChunks = 0;
                adapter.rows.clear();
                adapter.rows.add(earlier());
                adapter.rows.addAll(rows);
                adapter.rows.add(later());
                adapter.notifyDataSetChanged();
                if (same) list.setSelectionFromTop(first, offset);
                else list.setSelection(1);
            });
            return;
        }
        long from, to;
        if (mode == MONTH) {
            int[] grid = MonthView.grid(LocalDate.ofEpochDay(day), Store.firstDayOfWeek(this));
            from = grid[0];
            to = from + grid[1] * 7L - 1;
        } else {
            from = mode == WEEK ? weekStart() : day;
            to = mode == WEEK ? from + 6 : from;
        }
        Io.load(this, () -> mine == generation, () -> Store.events(app, from, to), events -> {
            if (mine != generation) return;
            if (month != null) {
                month.show(LocalDate.ofEpochDay(day), day, Store.firstDayOfWeek(this), events);
                monthEvents = events;
                selectedDay();
            } else if (time != null) {
                time.show(from, (int) (to - from + 1), events);
            }
        });
    }

    private List<Event> monthEvents;

    private void selectedDay() {
        if (monthEvents == null) return;
        adapter.rows.clear();
        List<EventList.Row> rows = EventList.grouped(this, monthEvents, day, day);
        if (rows.isEmpty()) {
            adapter.rows.add(EventList.headingRow(this, day));
            adapter.rows.add(EventList.note(getString(R.string.no_events), day, null));
        } else {
            adapter.rows.addAll(rows);
        }
        adapter.notifyDataSetChanged();
    }

    /** Today, or the day asked for, is listed even when it has nothing. */
    private static List<EventList.Row> agenda(Context c, long from, long to, long anchor) {
        List<EventList.Row> rows = EventList.grouped(c, Store.events(c, from, to), from, to);
        if (anchor >= from && anchor <= to) {
            int at = 0;
            while (at < rows.size() && rows.get(at).day < anchor) at++;
            if (at == rows.size() || rows.get(at).day != anchor) {
                rows.add(at, EventList.headingRow(c, anchor));
                rows.add(at + 1, EventList.note(c.getString(R.string.no_events), anchor, null));
            }
        }
        return rows;
    }

    private EventList.Row earlier() {
        return EventList.note(getString(R.string.earlier), Long.MIN_VALUE, () -> {
            if (loading) return;
            loading = true;
            int mine = generation;
            long to = agendaFrom - 1, from = to - CHUNK + 1;
            Context app = getApplicationContext();
            Io.load(this, () -> mine == generation, () -> EventList.grouped(app, Store.events(app, from, to), from, to), rows -> {
                if (mine != generation || list == null) return;
                loading = false;
                agendaFrom = from;
                adapter.rows.addAll(1, rows);
                adapter.notifyDataSetChanged();
                // What was on top stays in place, under the new rows.
                list.setSelection(Math.max(0, rows.size() - 4));
            });
        });
    }

    private EventList.Row later() {
        return EventList.note(getString(R.string.later, Fmt.shortDate(agendaTo)), Long.MAX_VALUE, this::more);
    }

    private void more() {
        if (loading || list == null || agendaTo < agendaFrom) return;
        loading = true;
        int mine = generation;
        long from = agendaTo + 1, to = from + (emptyChunks > 0 ? QUIET_CHUNK : CHUNK) - 1;
        Context app = getApplicationContext();
        Io.load(this, () -> mine == generation, () -> EventList.grouped(app, Store.events(app, from, to), from, to), rows -> {
            if (mine != generation || list == null) return;
            loading = false;
            agendaTo = to;
            emptyChunks = rows.isEmpty() ? emptyChunks + 1 : 0;
            adapter.rows.remove(adapter.rows.size() - 1);
            adapter.rows.addAll(rows);
            adapter.rows.add(later());
            adapter.notifyDataSetChanged();
        });
    }
}
