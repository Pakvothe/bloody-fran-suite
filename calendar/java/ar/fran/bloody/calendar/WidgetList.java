package ar.fran.bloody.calendar;

import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** The rows of the widget; the launcher asks for them only when it draws it. */
public final class WidgetList extends RemoteViewsService {
    private static final int DAYS = 14, ROWS = 25;

    @Override public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Rows(getApplicationContext());
    }

    private static final class Rows implements RemoteViewsFactory {
        private final Context context;
        private List<Event> events = new ArrayList<>();

        Rows(Context c) {
            context = c;
        }

        @Override public void onCreate() {}

        /** Runs on a binder thread, where reading the provider is fine. */
        @Override public void onDataSetChanged() {
            long today = Fmt.today(), now = System.currentTimeMillis();
            ZoneId zone = ZoneId.systemDefault();
            List<Event> out = new ArrayList<>();
            long next = LocalDate.ofEpochDay(today + 1).atStartOfDay(zone).toInstant().toEpochMilli();
            long identity = android.os.Binder.clearCallingIdentity();
            try {
                if (Store.canRead(context)) {
                    for (Event e : Store.events(context, today, today + DAYS)) {
                        long end = e.localEnd(zone);
                        if (end <= now || out.size() >= ROWS) continue;
                        out.add(e);
                        next = Math.min(next, end);
                    }
                }
            } finally {
                android.os.Binder.restoreCallingIdentity(identity);
            }
            events = out;
            Widget.schedule(context, next + 1000);
        }

        @Override public void onDestroy() {}
        @Override public int getCount() { return events.size(); }

        @Override public RemoteViews getViewAt(int i) {
            if (i >= events.size()) return null;
            Event e = events.get(i);
            long today = Fmt.today(), day = Math.max(today, e.startDay);
            Context themed = Widget.themed(context);
            RemoteViews v = new RemoteViews(context.getPackageName(),
                    themed == null ? R.layout.widget_row : R.layout.widget_row_fixed);
            if (themed != null) {
                v.setTextColor(R.id.title, themed.getColor(R.color.text));
                v.setTextColor(R.id.detail, themed.getColor(R.color.dim));
            }
            v.setInt(R.id.bar, "setColorFilter", Colors.mark(themed == null ? context : themed, e.color));
            v.setTextViewText(R.id.title, e.title.isEmpty() ? context.getString(R.string.no_title) : e.title);
            String when = day == today ? context.getString(R.string.today)
                    : day == today + 1 ? context.getString(R.string.tomorrow) : Fmt.shortDate(day);
            v.setTextViewText(R.id.detail, when + " · " + Fmt.span(context, e, day));
            v.setOnClickFillInIntent(R.id.row, Widget.row(e));
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean hasStableIds() { return false; }
    }
}
