package ar.fran.bloody.calendar;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Events;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.LongSparseArray;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Finds events by title, place or description, from a year ago to two years ahead. */
public final class SearchActivity extends BloodyActivity {
    private static final class Index {
        final List<Event> events = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
    }

    private EditText query;
    private EventList adapter;
    private View nothing;
    private Index index;
    private volatile int generation;
    private final Runnable search = this::search;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        bar.addView(Ui.iconButton(this, R.drawable.b_back, getString(R.string.b_back), false, v -> finish()));
        query = Ui.field(new EditText(this));
        query.setHint(R.string.search_hint);
        query.setSingleLine(true);
        query.setInputType(InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, -2, 1);
        q.setMarginStart(Ui.dp(this, 4));
        bar.addView(query, q);
        root.addView(bar);
        ListView list = new ListView(this);
        list.setDivider(null);
        adapter = new EventList(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            Event e = adapter.rows.get(i).event;
            if (e == null) return;
            startActivity(new Intent(this, DetailActivity.class)
                    .setData(ContentUris.withAppendedId(Events.CONTENT_URI, e.id))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end));
        });
        nothing = Ui.empty(this, R.drawable.b_search, getString(R.string.no_results), null);
        nothing.setVisibility(View.GONE);
        FrameLayout center = new FrameLayout(this);
        center.addView(list, new FrameLayout.LayoutParams(Form.width(this), -1, Gravity.CENTER_HORIZONTAL));
        center.addView(nothing);
        root.addView(center, new LinearLayout.LayoutParams(-1, 0, 1));
        setScreen(root);
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                Io.MAIN.removeCallbacks(search);
                Io.MAIN.postDelayed(search, 250);
            }
        });
        query.requestFocus();
    }

    @Override protected void onStart() {
        super.onStart();
        Context app = getApplicationContext();
        Io.load(this, () -> index(app), i -> {
            index = i;
            search();
        });
    }

    @Override protected void onStop() {
        Io.MAIN.removeCallbacks(search);
        index = null;
        super.onStop();
    }

    private static Index index(Context c) {
        Index out = new Index();
        if (!Store.canRead(c)) return out;
        LongSparseArray<String> descriptions = new LongSparseArray<>();
        try (Cursor q = c.getContentResolver().query(Events.CONTENT_URI, new String[] {Events._ID, Events.DESCRIPTION},
                Events.DESCRIPTION + "!=''", null, null)) {
            while (q != null && q.moveToNext()) {
                String d = Store.string(q, 1);
                descriptions.put(q.getLong(0), d.length() > 600 ? d.substring(0, 600) : d);
            }
        }
        long today = Fmt.today();
        for (Event e : Store.events(c, today - 366, today + 730)) {
            out.events.add(e);
            out.texts.add((e.title + " " + e.location + " " + descriptions.get(e.id, "")).replace('\u001e', ' '));
        }
        return out;
    }

    private void search() {
        if (index == null) return;
        String words = query.getText().toString().replace('\u001e', ' ');
        int mine = ++generation;
        Index i = index;
        Context app = getApplicationContext();
        Io.load(this, () -> mine == generation, () -> find(app, i, words), rows -> {
            if (mine != generation) return;
            adapter.rows.clear();
            adapter.rows.addAll(rows);
            adapter.notifyDataSetChanged();
            nothing.setVisibility(rows.isEmpty() && !words.trim().isEmpty() ? View.VISIBLE : View.GONE);
        });
    }

    private static List<EventList.Row> find(Context c, Index index, String words) {
        List<EventList.Row> out = new ArrayList<>();
        if (words.trim().isEmpty()) return out;
        long today = Fmt.today();
        // One row per event: its next occurrence, or else the last one.
        LongSparseArray<Event> best = new LongSparseArray<>();
        for (int from = 0; from < index.texts.size(); from += 500) {
            StringBuilder in = new StringBuilder(words);
            for (int i = from; i < Math.min(from + 500, index.texts.size()); i++) in.append('\u001e').append(index.texts.get(i));
            String found = Core.call(Core.SEARCH, in.toString());
            if (found == null || found.isEmpty()) continue;
            for (String n : found.split(",")) {
                Event e = index.events.get(from + Integer.parseInt(n));
                Event had = best.get(e.id);
                if (had == null || had.endDay < today) best.put(e.id, e);
            }
        }
        List<Event> next = new ArrayList<>(), past = new ArrayList<>();
        for (int i = 0; i < best.size(); i++) (best.valueAt(i).endDay >= today ? next : past).add(best.valueAt(i));
        next.sort((a, b) -> Long.compare(a.begin, b.begin));
        past.sort((a, b) -> Long.compare(b.begin, a.begin));
        add(c, out, next);
        if (!past.isEmpty()) {
            out.add(EventList.note(c.getString(R.string.past), 0, null));
            add(c, out, past);
        }
        return out;
    }

    private static void add(Context c, List<EventList.Row> out, List<Event> events) {
        long day = Long.MIN_VALUE;
        for (Event e : events) {
            if (e.startDay != day) {
                day = e.startDay;
                out.add(EventList.headingRow(c, day));
            }
            out.add(EventList.event(e, day));
        }
    }
}
