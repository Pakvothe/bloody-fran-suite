package ar.fran.bloody.alarm;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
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
        root.addView(withEmpty(list(adapter), R.string.no_cities), new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(wide(R.string.add_city, v -> {
            if (Store.get(a).cities.size() < Store.MAX_CITIES) a.open(new CityScreen(a));
        }));
        return root;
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
        TextView name, about, remove;
        TextClock clock;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return Store.get(a).cities.size(); }
        @Override public Object getItem(int i) { return Store.get(a).cities.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) {
                Holder h = new Holder();
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout text = column();
                h.name = Ui.text(a, "", 18, R.color.text);
                h.about = Ui.text(a, "", 13, R.color.text_dim);
                text.addView(h.name);
                text.addView(h.about);
                row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                h.clock = new TextClock(a);
                h.clock.setTextSize(30);
                h.clock.setTextColor(a.getColor(R.color.text));
                row.addView(h.clock);
                h.remove = Ui.button(a, "✕", 16, R.color.text_dim, 0, a.getString(R.string.delete), null);
                row.addView(h.remove);
                old = card(row);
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
