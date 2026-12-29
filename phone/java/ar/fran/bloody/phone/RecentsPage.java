package ar.fran.bloody.phone;

import android.Manifest;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Drawable;
import android.content.res.ColorStateList;
import android.provider.CallLog.Calls;
import android.telecom.PhoneAccountHandle;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** The history, newest first, one card for each day. */
final class RecentsPage extends MainActivity.Page {
    /** A day heading, or a group of calls and where it sits in its day's card. */
    private static final class Item {
        String heading;
        List<History.Entry> calls;
        boolean first, last;
    }

    private final MainActivity a;
    private LinearLayout root, segments;
    private ListView list;
    private FrameLayout empty;
    private boolean missed, more, loading;
    private int generation;
    private final List<History.Entry> entries = new ArrayList<>();
    private List<Item> items = new ArrayList<>();
    private List<PhoneAccountHandle> sims = new ArrayList<>();
    private String country = "";

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return items.get(i).heading != null ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return false; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Item item = items.get(i);
            if (item.heading != null) {
                TextView t = (TextView) old;
                if (t == null) {
                    t = Ui.label(a, "");
                    t.setPadding(Ui.dp(a, 28), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 8));
                }
                t.setText(item.heading);
                return t;
            }
            Row row = old == null ? new Row(a) : (Row) old;
            row.bind(item);
            return row;
        }
    };

    RecentsPage(MainActivity a) {
        this.a = a;
    }

    @Override View view() {
        if (root != null) return root;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int width = Math.min(a.getResources().getDisplayMetrics().widthPixels, Ui.dp(a, 640));
        segments = Ui.segments(a, new CharSequence[] {a.getText(R.string.all), a.getText(R.string.missed)}, 0, i -> {
            missed = i == 1;
            entries.clear();
            refresh();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width - Ui.dp(a, 32), -2);
        root.addView(segments, p);
        FrameLayout body = new FrameLayout(a);
        list = new ListView(a);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(a, 12));
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {}

            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                if (more && !loading && total > 0 && first + visible >= total - 10) load(entries.size(), History.PAGE);
            }
        });
        body.addView(list, -1, -1);
        empty = new FrameLayout(a);
        body.addView(empty, -1, -1);
        root.addView(body, new LinearLayout.LayoutParams(width, 0, 1));
        return root;
    }

    @Override void refresh() {
        country = Numbers.country(a);
        sims = Dial.sims(a);
        loading = false;
        // As many as were already read, so that the list does not jump back up.
        load(0, Math.max(History.PAGE, entries.size()));
        if (Dial.isDefault(a)) History.seen(a.getApplicationContext());
    }

    private void load(int offset, int wanted) {
        int asked = ++generation;
        loading = true;
        if (!Dial.has(a, Manifest.permission.READ_CALL_LOG)) {
            entries.clear();
            items = new ArrayList<>();
            adapter.notifyDataSetChanged();
            nothing(R.string.need_log, Ui.primary(a, a.getString(R.string.allow),
                    v -> a.ask(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG, Manifest.permission.READ_CONTACTS)));
            return;
        }
        Context app = a.getApplicationContext();
        boolean only = missed;
        String iso = country;
        List<History.Entry> before = new ArrayList<>(entries.subList(0, Math.min(offset, entries.size())));
        Bg.run(() -> {
            List<History.Entry> all = new ArrayList<>(before);
            boolean further = true;
            for (int at = offset; at < offset + wanted && further; at += History.PAGE) {
                List<History.Entry> page = History.page(app, only, at);
                if (page == null) break;
                all.addAll(page);
                further = page.size() >= History.PAGE;
            }
            List<Item> built = build(app, History.group(all, iso));
            boolean next = further && !all.isEmpty();
            Bg.main.post(() -> {
                if (asked != generation || a.isDestroyed()) return;
                loading = false;
                more = next;
                entries.clear();
                entries.addAll(all);
                items = built;
                adapter.notifyDataSetChanged();
                if (items.isEmpty()) nothing(only ? R.string.no_missed : R.string.no_recents, null);
                else empty.setVisibility(View.GONE);
            });
        });
    }

    private void nothing(int sentence, View action) {
        empty.removeAllViews();
        empty.addView(Ui.empty(a, R.drawable.b_history, a.getString(sentence), action), -1, -1);
        empty.setVisibility(View.VISIBLE);
    }

    private static List<Item> build(Context c, List<List<History.Entry>> groups) {
        List<Item> out = new ArrayList<>(groups.size() + 16);
        long today = LocalDate.now().toEpochDay(), day = Long.MIN_VALUE;
        Item previous = null;
        for (List<History.Entry> g : groups) {
            History.Entry e = g.get(0);
            boolean opens = e.day != day;
            if (opens) {
                day = e.day;
                if (previous != null) previous.last = true;
                Item h = new Item();
                h.heading = day == today ? c.getString(R.string.today) : day == today - 1 ? c.getString(R.string.yesterday)
                        : DateUtils.formatDateTime(c, e.date, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_DATE
                                | DateUtils.FORMAT_ABBREV_MONTH);
                out.add(h);
            }
            Item i = new Item();
            i.calls = g;
            i.first = opens;
            out.add(i);
            previous = i;
        }
        if (previous != null) previous.last = true;
        return out;
    }

    private String title(History.Entry e) {
        if (e.name != null) return e.name;
        if (!e.number.isEmpty()) return Numbers.format(e.number, country);
        return a.getString(e.presentation == Calls.PRESENTATION_RESTRICTED ? R.string.private_number
                : e.presentation == Calls.PRESENTATION_PAYPHONE ? R.string.payphone : R.string.unknown);
    }

    private static int icon(int type) {
        switch (type) {
            case Calls.OUTGOING_TYPE: return R.drawable.ic_out;
            case Calls.MISSED_TYPE: return R.drawable.ic_missed;
            case Calls.REJECTED_TYPE: return R.drawable.ic_rejected;
            case Calls.BLOCKED_TYPE: return R.drawable.ic_block;
            case Calls.VOICEMAIL_TYPE: return R.drawable.ic_voicemail;
            default: return R.drawable.ic_in;
        }
    }

    private static int kind(int type) {
        switch (type) {
            case Calls.OUTGOING_TYPE: return R.string.type_out;
            case Calls.MISSED_TYPE: return R.string.type_missed;
            case Calls.REJECTED_TYPE: return R.string.type_rejected;
            case Calls.BLOCKED_TYPE: return R.string.type_blocked;
            case Calls.VOICEMAIL_TYPE: return R.string.type_voicemail;
            default: return R.string.type_in;
        }
    }

    private String sim(History.Entry e) {
        if (sims.size() < 2 || e.sim == null) return "";
        for (PhoneAccountHandle h : sims) if (e.sim.equals(h.getId())) return Dial.simName(a, h);
        return "";
    }

    /** A line of a day's card: who, what kind of call and when. Touched, it calls back. */
    private final class Row extends FrameLayout {
        private final LinearLayout line;
        private final Avatar face;
        private final TextView name, detail;
        private final View info, rule;
        private Item item;
        private int shape = -1;

        Row(Context c) {
            super(c);
            setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0);
            line = new LinearLayout(c);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(Ui.dp(c, 68));
            line.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 4), Ui.dp(c, 10));
            face = new Avatar(c);
            line.addView(face, Ui.dp(c, 40), Ui.dp(c, 40));
            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(LinearLayout.VERTICAL);
            name = Ui.body(c, "");
            name.setTypeface(Ui.strong(c));
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            detail = Ui.detail(c, "");
            detail.setCompoundDrawablePadding(Ui.dp(c, 6));
            texts.addView(name);
            texts.addView(detail);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMarginStart(Ui.dp(c, 12));
            line.addView(texts, p);
            info = Ui.iconButton(c, R.drawable.b_info, c.getString(R.string.details), false, v -> details(item.calls));
            line.addView(info);
            line.setOnClickListener(v -> {
                History.Entry e = item.calls.get(0);
                if (e.number.isEmpty()) details(item.calls);
                else Dial.call(a, e.number);
            });
            line.setOnLongClickListener(v -> {
                details(item.calls);
                return true;
            });
            addView(line);
            rule = new View(c);
            rule.setBackgroundColor(c.getColor(R.color.hairline));
            FrameLayout.LayoutParams r = new FrameLayout.LayoutParams(-1, Math.max(1, Ui.dp(c, 1)), Gravity.BOTTOM);
            r.setMarginStart(Ui.dp(c, 64));
            r.setMarginEnd(Ui.dp(c, 16));
            addView(rule, r);
        }

        void bind(Item i) {
            item = i;
            History.Entry e = i.calls.get(0);
            int next = (i.first ? 1 : 0) | (i.last ? 2 : 0);
            if (next != shape) {
                shape = next;
                line.setBackground(card(getContext(), i.first, i.last));
                rule.setVisibility(i.last ? GONE : VISIBLE);
            }
            String title = title(e);
            face.set(e.name, e.photo, Ui.dp(a, 40));
            name.setText(i.calls.size() > 1 ? title + " (" + i.calls.size() + ")" : title);
            name.setTextColor(a.getColor(e.missed() ? R.color.accent : R.color.text));
            StringBuilder s = new StringBuilder();
            if (e.label != null && !e.label.isEmpty()) s.append(e.label).append(" · ");
            s.append(DateFormat.getTimeFormat(a).format(new Date(e.date)));
            if (e.duration > 0 && i.calls.size() == 1) s.append(" · ").append(DateUtils.formatElapsedTime(e.duration));
            String sim = sim(e);
            if (!sim.isEmpty()) s.append(" · ").append(sim);
            detail.setText(s);
            detail.setCompoundDrawablesRelative(Ui.icon(a, icon(e.type), e.missed() ? R.color.accent : R.color.dim, 16), null, null, null);
            detail.setContentDescription(a.getString(kind(e.type)) + ", " + s);
        }
    }

    /** One slice of a day's card: rounded only where the card starts and ends. */
    private static Drawable card(Context c, boolean first, boolean last) {
        float r = Ui.dp(c, 14);
        float top = first ? r : 0, bottom = last ? r : 0;
        float[] corners = {top, top, top, top, bottom, bottom, bottom, bottom};
        GradientDrawable fill = Ui.shape(c, c.getColor(R.color.card), 0);
        fill.setCornerRadii(corners);
        GradientDrawable mask = Ui.shape(c, 0xFFFFFFFF, 0);
        mask.setCornerRadii(corners);
        GradientDrawable edge = Ui.shape(c, 0, 0);
        edge.setCornerRadii(corners);
        int w = Math.max(1, Ui.dp(c, 1));
        edge.setStroke(w, c.getColor(R.color.card_line));
        // The edges between two slices of the same card are pushed out of sight.
        LayerDrawable layers = new LayerDrawable(new Drawable[] {fill, edge});
        layers.setLayerInset(1, 0, first ? 0 : -w, 0, last ? 0 : -w);
        return new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.ripple)), layers, mask);
    }

    /** Asks who it is and whether it is blocked away from the screen's thread, and then shows the sheet. */
    private void details(List<History.Entry> calls) {
        History.Entry e = calls.get(0);
        Context app = a.getApplicationContext();
        Bg.run(() -> {
            Numbers.Who who = e.name == null ? null : Numbers.who(app, e.number);
            Boolean blocked = !e.number.isEmpty() && Blocked.available(app) ? Blocked.is(app, e.number) : null;
            Bg.main.post(() -> {
                if (!a.isFinishing() && !a.isDestroyed()) details(calls, who, blocked);
            });
        });
    }

    private void details(List<History.Entry> calls, Numbers.Who who, Boolean blocked) {
        History.Entry e = calls.get(0);
        String number = e.number;
        Sheet s = new Sheet(a, title(e));
        if (!number.isEmpty()) {
            if (e.name != null) s.text(Numbers.format(number, country));
            s.row(R.drawable.ic_call, a.getString(R.string.call), null, () -> Dial.call(a, number));
            if (sims.size() > 1) s.row(R.drawable.ic_call, a.getString(R.string.call_with), null, () -> Dial.choose(a, number));
            s.row(R.drawable.ic_message, a.getString(R.string.send_message), null, () -> Dial.message(a, number));
            if (e.name == null) s.row(R.drawable.ic_person_add, a.getString(R.string.add_contact), null, () -> a.newContact(number));
            else if (who != null) {
                s.row(R.drawable.ic_person, a.getString(R.string.open_contact), null,
                        () -> Dial.start(a, new android.content.Intent(android.content.Intent.ACTION_VIEW, who.contact)));
            }
            s.row(R.drawable.ic_copy, a.getString(R.string.copy_number), null, () -> Ui.copy(a, number));
            if (blocked != null) {
                if (blocked) {
                    s.row(R.drawable.ic_block, a.getString(R.string.unblock), null, () -> Blocked.askUnblock(a, number, () -> {}));
                } else {
                    s.row(R.drawable.ic_block, a.getString(R.string.block), null, () -> Blocked.askBlock(a, number));
                }
            }
        }
        LinearLayout when = new LinearLayout(a);
        when.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < Math.min(calls.size(), 20); i++) {
            History.Entry x = calls.get(i);
            String line = DateUtils.formatDateTime(a, x.date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME
                    | DateUtils.FORMAT_ABBREV_ALL) + " · " + a.getString(kind(x.type));
            if (x.duration > 0) line += " · " + DateUtils.formatElapsedTime(x.duration);
            when.addView(Ui.detail(a, line));
        }
        s.view(when);
        s.danger(R.drawable.b_delete, a.getString(R.string.delete_calls), () -> a.show(
                new Sheet(a, a.getString(R.string.delete_calls)).text(a.getString(R.string.delete_calls_ask))
                        .primary(a.getString(R.string.delete), () -> {
                            Context app = a.getApplicationContext();
                            List<History.Entry> gone = new ArrayList<>(calls);
                            Bg.run(() -> History.delete(app, gone));
                        })));
        a.show(s);
    }
}
