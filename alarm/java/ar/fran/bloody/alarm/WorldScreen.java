package ar.fran.bloody.alarm;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextClock;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

/** A few cities. The clocks are the system's own, which update once a minute. */
final class WorldScreen extends Screen {
    private final Rows adapter = new Rows();

    WorldScreen(MainActivity a) {
        super(a);
    }

    @Override View create() {
        LinearLayout root = column();
        ListView list = list(adapter);
        // The time here leads and scrolls with the cities.
        LinearLayout hero = column();
        hero.setPadding(dp(24), dp(low() ? 0 : 16), dp(24), dp(low() ? 8 : 20));
        TextClock here = clock(figure(80, 5.6f).getTextSize(), true);
        hero.addView(here);
        TextClock date = new TextClock(a);
        String pattern = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "EEEEdMMMM");
        date.setFormat12Hour(pattern);
        date.setFormat24Hour(pattern);
        date.setTextSize(14);
        date.setTypeface(Ui.regular(a));
        date.setTextColor(a.getColor(R.color.text_dim));
        hero.addView(date);
        list.addHeaderView(hero, null, false);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(action(R.string.add_city, v -> {
            if (Store.get(a).cities.size() < Store.MAX_CITIES) a.open(new CityScreen(a, ""));
        }));
        return root;
    }

    /** A system clock in our digits, with a small AM or PM. */
    private TextClock clock(float px, boolean small) {
        TextClock c = new TextClock(a);
        c.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
        c.setTypeface(Ui.mono(a));
        c.setLetterSpacing(-0.04f);
        c.setTextColor(a.getColor(R.color.text));
        c.setSingleLine();
        android.text.SpannableStringBuilder twelve = new android.text.SpannableStringBuilder("h:mm a");
        twelve.setSpan(new android.text.style.RelativeSizeSpan(0.45f), 4, 6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        c.setFormat12Hour(twelve);
        c.setFormat24Hour("HH:mm");
        return c;
    }

    @Override void refresh() {
        adapter.notifyDataSetChanged();
    }

    @Override void minute() {
        refresh();
    }

    /** "Tomorrow · +3 h" compared with the phone's own time. */
    private String difference(ZoneId zone) {
        ZonedDateTime here = ZonedDateTime.now(), there = here.withZoneSameInstant(zone);
        long days = ChronoUnit.DAYS.between(here.toLocalDate(), there.toLocalDate());
        int minutes = (there.getOffset().getTotalSeconds() - here.getOffset().getTotalSeconds()) / 60;
        String s = days > 0 ? a.getString(R.string.tomorrow) + " · " : days < 0 ? a.getString(R.string.yesterday) + " · " : "";
        if (minutes == 0) return s + a.getString(R.string.same_time);
        int m = Math.abs(minutes);
        String hours = a.getString(R.string.hours_short, (long) (m / 60));
        if (m % 60 != 0) hours += " " + a.getString(R.string.minutes_short, (long) (m % 60));
        return s + (minutes > 0 ? "+" : "−") + hours;
    }

    private static final class Holder {
        TextView name, about;
        ImageView remove;
        TextClock clock;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return Store.get(a).cities.size(); }
        @Override public Object getItem(int i) { return Store.get(a).cities.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) {
                Holder h = new Holder();
                LinearLayout row = panel();
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(10), dp(4), dp(10));
                LinearLayout text = column();
                h.name = Ui.body(a, "");
                h.about = Ui.detail(a, "");
                text.addView(h.name);
                text.addView(h.about);
                row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                h.clock = clock(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 28,
                        a.getResources().getDisplayMetrics()), true);
                row.addView(h.clock);
                h.remove = Ui.iconButton(a, R.drawable.b_close, a.getString(R.string.delete), false, null);
                row.addView(h.remove);
                old = spaced(row);
                old.setTag(h);
            }
            Holder h = (Holder) old.getTag();
            String id = Store.get(a).cities.get(i);
            h.name.setText(Cities.name(id));
            h.clock.setTimeZone(id);
            try {
                h.about.setText(difference(ZoneId.of(id)));
            } catch (java.time.DateTimeException unknown) {
                h.about.setText("");
            }
            h.remove.setOnClickListener(v -> {
                Store s = Store.get(a);
                int at = s.cities.indexOf(id);
                if (at < 0) return;
                s.cities.remove(at);
                s.save();
                refresh();
                a.offerUndo(R.string.city_removed, () -> {
                    s.cities.add(Math.min(at, s.cities.size()), id);
                    s.save();
                });
            });
            return old;
        }
    }
}
