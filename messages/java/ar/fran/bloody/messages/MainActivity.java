package ar.fran.bloody.messages;

import android.app.NotificationManager;
import android.content.Intent;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;

/** The conversations, newest first, and the search over their messages. */
public final class MainActivity extends Screen {
    private static final class Row {
        long thread = -1, date;
        int unread;
        boolean draftOnly;
        List<String> addresses;
        String title, text = "", draft;
        Store.Contact contact;
        CharSequence found;
    }

    private List<Row> rows = new ArrayList<>();
    private String query = "";
    private volatile int generation;
    private EditText search;
    private FrameLayout empty;
    private LinearLayout banner;
    private ListView list;
    private TextView write;
    private int shownState = -1;
    private final Runnable searchLater = this::reload;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) query = saved.getString("query", "");
        setScreen(Views.column(this, build()));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("query", query);
    }

    @Override protected void onStart() {
        super.onStart();
        warnings();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setFocusableInTouchMode(true);
        // It holds the focus so the keyboard waits for a tap; it is not something to show as focused.
        column.setDefaultFocusHighlightEnabled(false);
        root.addView(column, -1, -1);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(12), dp(8), dp(8));
        search = Ui.field(new EditText(this));
        search.setHint(largeText() ? android.R.string.search_go : R.string.search_messages);
        search.setSingleLine();
        search.setSaveEnabled(false);
        search.setText(query);
        search.setMinHeight(dp(52));
        search.setCompoundDrawablesRelative(Ui.icon(this, ar.fran.bloody.R.drawable.b_search, ar.fran.bloody.R.color.dim, 20),
                null, null, null);
        search.setCompoundDrawablePadding(dp(12));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String next = s.toString().trim().replace('\n', ' ');
                if (next.equals(query)) return;
                query = next;
                generation++;
                search.removeCallbacks(searchLater);
                search.postDelayed(searchLater, 250);
                catchBack(!query.isEmpty());
            }
        });
        catchBack(!query.isEmpty());
        header.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_settings,
                getString(ar.fran.bloody.R.string.settings), false, v -> settings()));
        column.addView(header, -1, -2);

        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        column.addView(banner, -1, -2);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(8));
        list.setPadding(dp(16), dp(4), dp(16), dp(96));
        list.setClipToPadding(false);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(adapter);
        body.addView(list, -1, -1);
        empty = new FrameLayout(this);
        body.addView(empty, -1, -1);
        // Only seen on a slow phone: with the first rows, or without any, it goes.
        empty.postDelayed(() -> {
            if (shownState == -1 && rows.isEmpty() && empty.getChildCount() == 0) {
                empty.addView(new android.widget.ProgressBar(this), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            }
        }, 400);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        write = Ui.primary(this, getString(R.string.new_message), v -> startActivity(new Intent(this, NewActivity.class)));
        write.setCompoundDrawablesRelative(Ui.icon(this, ar.fran.bloody.R.drawable.b_add, ar.fran.bloody.R.color.on_accent, 24),
                null, null, null);
        write.setCompoundDrawablePadding(dp(8));
        write.setBackground(Ui.round(this, getColor(ar.fran.bloody.R.color.action), 999));
        write.setPadding(dp(20), dp(10), dp(24), dp(10));
        if (largeText()) {
            // The words would cover the list: the button is the plus alone, and still says what it does.
            write.setContentDescription(write.getText());
            write.setText(null);
            write.setCompoundDrawablePadding(0);
            write.setPadding(dp(20), dp(10), dp(20), dp(10));
        }
        write.setElevation(dp(4));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        at.setMargins(0, 0, dp(16), dp(16));
        root.addView(write, at);
        return root;
    }

    @Override protected void onBack() {
        search.setText("");
        search.clearFocus();
    }

    @Override void roleChanged() {
        shownState = -1;
        warnings();
        reload();
    }

    /** What keeps messages from arriving or being seen is said on top. */
    private void warnings() {
        banner.removeAllViews();
        boolean role = Store.isDefault(this);
        write.setVisibility(role ? View.VISIBLE : View.GONE);
        if (!role) {
            if (rows.isEmpty()) return;
            banner(getString(R.string.not_default), getString(R.string.rcs_hint), getString(R.string.make_default), v -> askRole());
        } else if (!getSystemService(NotificationManager.class).areNotificationsEnabled()) {
            banner(getString(R.string.notifications_off), null, getString(ar.fran.bloody.R.string.settings),
                    v -> open(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }
    }

    private void banner(String title, String second, String action, View.OnClickListener click) {
        LinearLayout card = Ui.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        TextView t = Ui.body(this, title);
        t.setTypeface(Ui.strong(this));
        card.addView(t);
        if (second != null) card.addView(Ui.detail(this, second));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(12);
        card.addView(Ui.primary(this, action, click), l);
        l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(dp(16), dp(4), dp(16), dp(8));
        banner.addView(card, l);
    }

    @Override void reload() {
        if (!Store.can(this, android.Manifest.permission.READ_SMS)) {
            show(new ArrayList<>());
            return;
        }
        String wanted = query;
        int mine = ++generation;
        Io.load(this, () -> wanted.isEmpty() ? conversations(mine) : search(wanted, mine), found -> {
            if (found != null && mine == generation) show(found);
        });
    }

    /** Runs off the main thread. A long list is shown once with its first names, and again when all are read. */
    private List<Row> conversations(int mine) {
        List<Store.Thread> threads = Store.threads(this);
        List<String> drafts = Drafts.keys(this);
        List<Row> all = new ArrayList<>(threads.size());
        for (Store.Thread t : threads) {
            if (mine != generation) return null;
            Row r = new Row();
            r.thread = t.id;
            r.date = t.date;
            r.unread = t.unread;
            r.addresses = t.addresses;
            r.text = !t.snippet.isEmpty() ? t.snippet : getString(t.attachment ? R.string.picture : R.string.mms);
            if (!drafts.isEmpty()) {
                String key = Store.key(Store.people(this, t.addresses));
                Drafts.Draft d = Drafts.get(this, key);
                if (d != null) {
                    drafts.remove(key);
                    r.draft = d.text.isEmpty() ? getString(R.string.picture) : d.text;
                }
            }
            all.add(r);
        }
        // Written to someone there is no conversation with yet: kept in sight.
        for (String key : drafts) {
            Drafts.Draft d = Drafts.get(this, key);
            if (d == null) continue;
            Row r = new Row();
            r.draftOnly = true;
            r.date = d.date;
            r.addresses = d.addresses;
            r.draft = d.text.isEmpty() ? getString(R.string.picture) : d.text;
            all.add(0, r);
        }
        for (int i = 0; i < all.size(); i++) {
            if (mine != generation) return null;
            name(all.get(i));
            if (i == 20 && all.size() > 40) {
                List<Row> first = new ArrayList<>(all.subList(0, 20));
                Io.MAIN.post(() -> {
                    if (mine == generation && rows.isEmpty() && !isDestroyed()) show(first);
                });
            }
        }
        return all;
    }

    private void name(Row r) {
        r.title = Store.names(this, r.addresses);
        if (r.addresses.size() == 1) r.contact = Store.contact(this, r.addresses.get(0));
    }

    private List<Row> search(String wanted, int mine) {
        List<Row> all = new ArrayList<>();
        // Conversations with a matching name or number first.
        String low = wanted.toLowerCase(Locale.getDefault());
        // Who is in each conversation, read once: asking again for every match is slow with many of them.
        Map<Long, List<String>> people = new HashMap<>();
        for (Store.Thread t : Store.threads(this)) {
            if (mine != generation) return null;
            people.put(t.id, t.addresses);
            Row r = new Row();
            r.thread = t.id;
            r.date = t.date;
            r.addresses = t.addresses;
            r.text = t.snippet;
            name(r);
            if (r.title.toLowerCase(Locale.getDefault()).contains(low) || String.join(" ", t.addresses).contains(low)) all.add(r);
        }
        for (Store.Hit h : Store.search(this, wanted)) {
            if (mine != generation) return null;
            Row r = new Row();
            r.thread = h.thread;
            r.date = h.date;
            List<String> who = people.get(h.thread);
            r.addresses = who == null || who.isEmpty() ? java.util.Collections.singletonList(h.address) : who;
            name(r);
            r.found = highlight(wanted, h.text);
            all.add(r);
        }
        return all;
    }

    private CharSequence highlight(String wanted, String text) {
        String out = Core.run(Core.SNIPPET, wanted + "\n" + text);
        if (out == null) return text;
        int cut = out.indexOf('\n');
        SpannableString s = new SpannableString(out.substring(cut + 1));
        String[] marks = out.substring(0, cut).split(" ");
        for (int i = 0; i + 1 < marks.length; i += 2) {
            int from = Integer.parseInt(marks[i]), to = Integer.parseInt(marks[i + 1]);
            s.setSpan(new ForegroundColorSpan(getColor(ar.fran.bloody.R.color.accent)), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return s;
    }

    private void show(List<Row> found) {
        boolean wasEmpty = rows.isEmpty();
        rows = found;
        adapter.notifyDataSetChanged();
        boolean role = Store.isDefault(this);
        if (wasEmpty != found.isEmpty()) warnings();
        int state = !found.isEmpty() ? 0 : !role ? 1 : !query.isEmpty() ? 2 : 3;
        if (state == shownState) return;
        shownState = state;
        empty.removeAllViews();
        list.setVisibility(found.isEmpty() ? View.GONE : View.VISIBLE);
        if (state == 1) {
            LinearLayout l = Ui.empty(this, R.drawable.ic_message, getString(R.string.not_default) + "\n\n" + getString(R.string.rcs_hint),
                    Ui.primary(this, getString(R.string.make_default), v -> askRole()));
            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            scroll.setFillViewport(true);
            scroll.addView(l);
            empty.addView(scroll, -1, -1);
        } else if (state == 2) {
            empty.addView(Ui.empty(this, ar.fran.bloody.R.drawable.b_search, getString(R.string.no_match), null), -1, -1);
        } else if (state == 3) {
            empty.addView(Ui.empty(this, R.drawable.ic_message, getString(R.string.no_messages), null), -1, -1);
        }
    }

    // Rows

    private static final class Holder {
        Views.Avatar face;
        TextView name, time, text, count;
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }

        @Override public Object getItem(int i) { return rows.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) old = newRow();
            bind((Holder) old.getTag(), rows.get(i));
            old.setOnClickListener(v -> openRow(rows.get(i)));
            old.setOnLongClickListener(v -> {
                actions(rows.get(i));
                return true;
            });
            return old;
        }
    };

    private boolean largeText() {
        return getResources().getConfiguration().fontScale >= 1.5f;
    }

    private View newRow() {
        Holder h = new Holder();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(12), dp(14), dp(12));
        row.setMinimumHeight(dp(76));
        row.setBackground(Ui.tile(this));
        row.setTag(h);
        h.face = new Views.Avatar(this);
        row.addView(h.face, dp(48), dp(48));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
        l.setMarginStart(dp(12));
        row.addView(texts, l);
        LinearLayout top = new LinearLayout(this);
        h.name = Ui.body(this, "");
        h.name.setSingleLine();
        h.name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(h.name, new LinearLayout.LayoutParams(0, -2, 1));
        h.time = Ui.text(this, "", 12, ar.fran.bloody.R.color.dim);
        texts.addView(top);
        // With large text the date goes under the name: beside it, the name is cut to a few letters.
        if (largeText()) {
            texts.addView(h.time);
        } else {
            l = new LinearLayout.LayoutParams(-2, -2);
            l.setMarginStart(dp(8));
            top.addView(h.time, l);
        }
        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.BOTTOM);
        h.text = Ui.detail(this, "");
        h.text.setMaxLines(2);
        h.text.setEllipsize(TextUtils.TruncateAt.END);
        bottom.addView(h.text, new LinearLayout.LayoutParams(0, -2, 1));
        h.count = Ui.text(this, "", 12, ar.fran.bloody.R.color.on_accent);
        h.count.setTypeface(Ui.strong(this));
        h.count.setGravity(Gravity.CENTER);
        h.count.setMinWidth(dp(22));
        h.count.setMinHeight(dp(22));
        h.count.setPadding(dp(6), 0, dp(6), 0);
        h.count.setBackground(Ui.shape(this, getColor(ar.fran.bloody.R.color.action), 999));
        l = new LinearLayout.LayoutParams(-2, -2);
        l.setMarginStart(dp(8));
        bottom.addView(h.count, l);
        texts.addView(bottom);
        return row;
    }

    private void bind(Holder h, Row r) {
        h.face.show(this, r.title, r.contact, r.addresses.size() > 1);
        h.name.setText(r.title);
        boolean unread = r.unread > 0;
        h.name.setTypeface(unread ? Ui.strong(this) : Ui.regular(this));
        h.time.setText(Views.when(this, r.date));
        h.time.setTextColor(getColor(unread ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.dim));
        h.text.setTextColor(getColor(unread ? ar.fran.bloody.R.color.text : ar.fran.bloody.R.color.text_dim));
        if (r.found != null) {
            h.text.setText(r.found);
        } else if (r.draft != null) {
            String label = getString(R.string.draft);
            SpannableString s = new SpannableString(label + " " + r.draft);
            s.setSpan(new ForegroundColorSpan(getColor(ar.fran.bloody.R.color.accent)), 0, label.length(), 0);
            h.text.setText(s);
        } else {
            h.text.setText(r.text);
        }
        h.count.setVisibility(unread ? View.VISIBLE : View.GONE);
        if (unread) {
            h.count.setText(r.unread > 99 ? "99+" : Integer.toString(r.unread));
            h.count.setContentDescription(getResources().getQuantityString(R.plurals.unread, r.unread, r.unread));
        }
    }

    private void openRow(Row r) {
        Intent i = new Intent(this, ThreadActivity.class);
        if (r.draftOnly) i.putExtra(ThreadActivity.TO, r.addresses.toArray(new String[0]));
        else i.putExtra(ThreadActivity.THREAD, r.thread);
        if (r.found != null) i.putExtra(ThreadActivity.JUMP, r.date);
        startActivity(i);
    }

    private void actions(Row r) {
        Sheet s = new Sheet(this, r.title);
        boolean role = Store.isDefault(this);
        if (r.draftOnly) {
            s.danger(ar.fran.bloody.R.drawable.b_delete, getString(R.string.discard_draft), () -> {
                Drafts.set(this, Store.key(Store.people(this, r.addresses)), r.addresses, "", new ArrayList<>());
                reload();
            }).show();
            return;
        }
        if (r.unread > 0 && role) {
            s.row(ar.fran.bloody.R.drawable.b_check, getString(R.string.mark_read), null, () -> Io.write(() -> {
                Store.markRead(getApplicationContext(), r.thread);
                Notify.cancel(getApplicationContext(), r.thread);
            }));
        }
        if (r.addresses.size() == 1) {
            String address = r.addresses.get(0);
            boolean known = r.contact != null && r.contact.uri != null;
            s.row(R.drawable.ic_person, getString(known ? R.string.view_contact : R.string.add_contact), null,
                    () -> openContact(address));
            if (role) {
                boolean blocked = Store.blocked(this, address);
                s.row(R.drawable.ic_block, getString(blocked ? R.string.unblock : R.string.block), null,
                        () -> block(address, !blocked));
            }
        }
        if (role) {
            s.danger(ar.fran.bloody.R.drawable.b_delete, getString(R.string.delete_conversation),
                    () -> deleteConversation(r.thread, this::reload));
        }
        s.show();
    }

    private void settings() {
        boolean reports = Settings.reports(this);
        Sheet s = new Sheet(this, getString(ar.fran.bloody.R.string.settings));
        s.option(getString(R.string.delivery_reports), reports, () -> {
            Settings.of(this).edit().putBoolean("reports", !reports).apply();
            settings();
        });
        s.row(R.drawable.ic_bell, getString(R.string.notification_settings), null,
                () -> open(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())));
        if (Store.isDefault(this)) {
            s.row(R.drawable.ic_block, getString(R.string.blocked_numbers), null,
                    () -> startActivity(getSystemService(TelecomManager.class).createManageBlockedNumbersIntent()));
        }
        s.row(ar.fran.bloody.R.drawable.b_info, getString(R.string.theme_about), null, () -> Ui.about(this));
        s.show();
    }
}
