package ar.fran.bloody.mail;

import android.app.NotificationManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The inbox of every account together or of one, the other folders, and the search. */
public final class MainActivity extends Screen implements MailList.Gestures {
    /** Rows before the end at which more are asked for, so that they are there on arrival. */
    private static final int PAGE = 50, AHEAD = 20;
    private static final long REFRESH_AGAIN = 60_000;
    private static final String[] CATEGORIES = {"primary", "promotions", "social", "updates", "forums"};
    private static final int[] CATEGORY_NAMES = {R.string.primary, R.string.promotions, R.string.social,
            R.string.updates, R.string.forums};
    private static final String[] FOLDERS = {"inbox", "starred", "sent", "drafts", "archive", "spam", "trash"};
    private static final int[] FOLDER_NAMES = {R.string.inbox, R.string.starred, R.string.sent, R.string.drafts,
            R.string.all_mail, R.string.spam, R.string.trash};
    private static final int[] FOLDER_ICONS = {R.drawable.ic_inbox, R.drawable.ic_star, R.drawable.ic_send,
            R.drawable.ic_drafts, R.drawable.ic_archive, R.drawable.ic_spam, ar.fran.bloody.R.drawable.b_delete};
    /** When each list was last asked for, to not ask again on every return. */
    private static final Map<String, Long> ASKED = new HashMap<>();

    private static final class Data {
        Set<String> inInbox;
        List<Account> accounts;
        List<Conv> conversations;
        List<Pending> outbox;
        String box;
    }

    private long account;
    private String folder = "inbox", folderName, category = "primary";
    private boolean searching, serverSearching, refreshing, more, exhausted, scrolled, batteryAsked;
    private String query = "", refreshError;
    private int limit = PAGE, generation, searchGeneration;
    private List<Account> accounts;
    private final Map<Long, Account> byId = new HashMap<>();
    private List<Conv> rows = new ArrayList<>();
    private Set<String> inInbox = new HashSet<>();
    private boolean loadingLocal;
    private List<Pending> outbox = new ArrayList<>();
    private boolean loaded;
    private String box = "primary";
    private final Map<String, Conv> selected = new LinkedHashMap<>();

    private FrameLayout bar, body, welcome, pullSpinner;
    private MailList list;
    private LinearLayout banners, footer;
    private HorizontalScrollView chips, categories;
    private String chipsShown = "", categoriesShown = "", bannersShown = "", footerShown = "", barShown = "";
    private TextView write;
    private EditText search;
    private final Runnable searchLater = this::runSearch;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            account = saved.getLong("account");
            folder = saved.getString("folder", "inbox");
            folderName = saved.getString("folderName");
            category = saved.getString("category", "primary");
            searching = saved.getBoolean("searching");
            query = saved.getString("query", "");
            limit = saved.getInt("limit", PAGE);
            batteryAsked = saved.getBoolean("batteryAsked");
        } else {
            account = getIntent().getLongExtra(Notify.ACCOUNT, 0);
        }
        setColumn(build());
        if (searching && !query.isEmpty()) runSearch();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("account", account);
        out.putString("folder", folder);
        out.putString("folderName", folderName);
        out.putString("category", category);
        out.putBoolean("searching", searching);
        out.putString("query", query);
        out.putInt("limit", limit);
        out.putBoolean("batteryAsked", batteryAsked);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!intent.hasExtra(Notify.ACCOUNT)) return;
        account = intent.getLongExtra(Notify.ACCOUNT, 0);
        folder = "inbox";
        endSearch();
        selected.clear();
        reload();
    }

    @Override protected void onStart() {
        super.onStart();
        Mail.showing(this, true);
        reload();
        refresh(false);
        askBattery();
    }

    @Override protected void onStop() {
        super.onStop();
        Mail.showing(this, false);
    }

    @Override void changed() { reload(); }

    // The frame

    private View build() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        // It holds the focus so the keyboard waits for a tap.
        column.setFocusableInTouchMode(true);
        column.setDefaultFocusHighlightEnabled(false);
        bar = new FrameLayout(this);
        column.addView(bar, -1, -2);

        body = new FrameLayout(this);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        list = new MailList(this, this);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setPadding(dp(12), 0, dp(12), dp(96));
        list.setClipToPadding(false);
        list.setSelector(android.R.color.transparent);
        chips = scroller();
        categories = scroller();
        banners = new LinearLayout(this);
        banners.setOrientation(LinearLayout.VERTICAL);
        footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        list.addHeaderView(wrap(chips), null, false);
        list.addHeaderView(wrap(categories), null, false);
        list.addHeaderView(wrap(banners), null, false);
        list.addFooterView(wrap(footer), null, false);
        list.setHeaderDividersEnabled(false);
        list.setFooterDividersEnabled(false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, at, id) -> {
            Conv c = at(at);
            if (c == null) return;
            if (selected.isEmpty()) openRow(c);
            else toggle(c);
        });
        list.setOnItemLongClickListener((p, v, at, id) -> {
            Conv c = at(at);
            if (c == null) return false;
            toggle(c);
            return true;
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {
                if (state != SCROLL_STATE_TOUCH_SCROLL) return;
                scrolled = true;
                // A list too short to move says nothing else.
                onScroll(v, v.getFirstVisiblePosition(), v.getChildCount(), v.getCount());
            }

            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                if (loaded && !searching && total > 0 && first + visible >= total - AHEAD && !rows.isEmpty()) loadMore();
            }
        });
        body.addView(list, -1, -1);

        welcome = new FrameLayout(this);
        welcome.setVisibility(View.GONE);
        body.addView(welcome, -1, -1);

        pullSpinner = new FrameLayout(this);
        pullSpinner.setBackground(Ui.cardShape(this));
        pullSpinner.setElevation(dp(4));
        pullSpinner.addView(new ProgressBar(this), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        pullSpinner.setVisibility(View.GONE);
        pullSpinner.setContentDescription(getString(R.string.refreshing));
        body.addView(pullSpinner, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        write = Ui.primary(this, getString(R.string.write), v -> WriteActivity.write(this, account));
        write.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_drafts, ar.fran.bloody.R.color.on_accent, 22),
                null, null, null);
        write.setCompoundDrawablePadding(dp(8));
        write.setBackground(Ui.round(this, color(ar.fran.bloody.R.color.action), 999));
        write.setPadding(dp(20), dp(10), dp(24), dp(10));
        if (largeText()) {
            // The word would cover the list: the pencil alone, which still says what it does.
            write.setContentDescription(write.getText());
            write.setText(null);
            write.setCompoundDrawablePadding(0);
            write.setPadding(dp(18), dp(10), dp(18), dp(10));
        }
        write.setElevation(dp(4));
        write.setVisibility(View.GONE);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        at.setMargins(0, 0, dp(16), dp(16));
        body.addView(write, at);
        buildBar();
        return column;
    }

    /** A header of the list: a ListView only takes plain layout parameters. */
    private View wrap(View v) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(v, -1, -2);
        return l;
    }

    private HorizontalScrollView scroller() {
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        s.addView(row);
        s.setVisibility(View.GONE);
        return s;
    }

    private String title() {
        if (folder.startsWith("label:")) return folderName != null ? folderName : folder.substring(6);
        for (int i = 0; i < FOLDERS.length; i++) if (FOLDERS[i].equals(folder)) return getString(FOLDER_NAMES[i]);
        return getString(R.string.inbox);
    }

    private void buildBar() {
        String now = !selected.isEmpty() ? "sel" + selected.size() + folder : searching ? "search"
                : "list" + title() + (accounts != null && accounts.isEmpty());
        if (now.equals(barShown)) return;
        barShown = now;
        bar.removeAllViews();
        catchBack(searching || !selected.isEmpty() || !folder.equals("inbox"));
        if (!selected.isEmpty()) selectionBar();
        else if (searching) searchBar();
        else {
            boolean none = accounts != null && accounts.isEmpty();
            View folders = none ? new View(this) : Ui.iconButton(this, R.drawable.ic_menu,
                    getString(R.string.folders), false, v -> folders());
            View find = none ? new View(this) : Ui.iconButton(this, ar.fran.bloody.R.drawable.b_search,
                    getString(ar.fran.bloody.R.string.search), false, v -> startSearch());
            bar.addView(Ui.bar(this, none ? getString(R.string.app_name) : title(), null, find, folders,
                    Ui.iconButton(this, ar.fran.bloody.R.drawable.b_settings, getString(ar.fran.bloody.R.string.settings),
                            false, v -> settings())));
        }
    }

    private void searchBar() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(64));
        l.setPadding(dp(4), dp(6), dp(8), dp(6));
        l.addView(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_back, getString(ar.fran.bloody.R.string.b_back),
                false, v -> onBack()));
        search = Ui.field(new EditText(this));
        search.setHint(largeText() ? getString(ar.fran.bloody.R.string.search) : getString(R.string.search_hint));
        search.setSingleLine();
        search.setMinHeight(dp(52));
        search.setSaveEnabled(false);
        search.setText(query);
        search.setSelection(query.length());
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}

            @Override public void afterTextChanged(Editable s) {
                String next = s.toString().trim();
                if (next.equals(query)) return;
                query = next;
                searchGeneration++;
                MAIN.removeCallbacks(searchLater);
                // The server is asked once the person stops typing.
                MAIN.postDelayed(searchLater, 600);
            }
        });
        search.setOnEditorActionListener((v, action, event) -> {
            MAIN.removeCallbacks(searchLater);
            runSearch();
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMarginStart(dp(8));
        l.addView(search, p);
        bar.addView(l);
        if (query.isEmpty()) {
            search.requestFocus();
            search.post(() -> getSystemService(InputMethodManager.class).showSoftInput(search, 0));
        }
    }

    private void startSearch() {
        searching = true;
        query = "";
        rows = new ArrayList<>();
        serverSearching = false;
        buildBar();
        show();
    }

    private void endSearch() {
        if (!searching) return;
        searching = false;
        query = "";
        searchGeneration++;
        MAIN.removeCallbacks(searchLater);
        if (search != null) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
        rows = new ArrayList<>();
        loaded = false;
        barShown = "";
        reload();
    }

    private void runSearch() {
        int mine = ++searchGeneration;
        if (query.isEmpty()) {
            rows = new ArrayList<>();
            serverSearching = false;
            show();
            return;
        }
        serverSearching = true;
        boolean[] first = {true};
        show();
        Mail.search(this, account, query, (found, error) -> {
            if (isDestroyed() || mine != searchGeneration || !searching) return;
            serverSearching = first[0];
            first[0] = false;
            if (found != null) {
                rows = new ArrayList<>(found);
                reload();
            }
            refreshError = error;
            show();
        });
    }

    @Override protected void onBack() {
        if (!selected.isEmpty()) {
            selected.clear();
            show();
        } else if (searching) {
            endSearch();
        } else if (!folder.equals("inbox")) {
            go("inbox", null);
        }
    }

    // Reading

    private void reload() {
        int mine = ++generation;
        long who = account;
        String where = folder, kind = category;
        int most = limit;
        boolean find = searching;
        List<Conv> found = find ? new ArrayList<>(rows) : null;
        load(() -> {
            Data d = new Data();
            d.accounts = Mail.accounts(this);
            d.box = boxOf(d.accounts, who, where, kind);
            if (!find) d.conversations = Mail.list(this, who, d.box, most);
            d.outbox = Mail.outbox(this);
            if (find) d.inInbox = inboxOf(found);
            return d;
        }, d -> {
            if (mine != generation) return;
            loadingLocal = false;
            if (d.inInbox != null) inInbox = d.inInbox;
            accounts = d.accounts;
            byId.clear();
            for (Account a : accounts) byId.put(a.id, a);
            if (account != 0 && !byId.containsKey(account)) {
                account = 0;
                reload();
                return;
            }
            box = d.box;
            outbox = d.outbox;
            if (!find && !searching) {
                rows = d.conversations;
                loaded = true;
            }
            keepSelection();
            show();
            showUndo();
        });
    }

    /** Which of these conversations have something in an inbox. */
    private Set<String> inboxOf(List<Conv> some) {
        Set<String> in = new HashSet<>();
        if (some.isEmpty()) return in;
        List<Long> threads = new ArrayList<>();
        for (Conv c : some) threads.add(c.id);
        try (android.database.Cursor q = Store.db(this).rawQuery("SELECT DISTINCT m.account, m.thread FROM msg m JOIN "
                + "mbox b ON b.id=m.mbox WHERE b.role='inbox' AND m.hidden=0 AND m.thread IN " + Store.in(threads),
                null)) {
            while (q.moveToNext()) in.add(q.getLong(0) + "/" + q.getLong(1));
        }
        return in;
    }

    private static boolean gmail(List<Account> accounts, long who) {
        for (Account a : accounts) if (a.gmail && (who == 0 || a.id == who)) return true;
        return false;
    }

    private static String boxOf(List<Account> accounts, long who, String folder, String category) {
        return folder.equals("inbox") && gmail(accounts, who) ? category : folder;
    }

    private void keepSelection() {
        if (selected.isEmpty()) return;
        Map<String, Conv> still = new LinkedHashMap<>();
        for (Conv c : rows) if (selected.containsKey(key(c))) still.put(key(c), c);
        selected.clear();
        selected.putAll(still);
    }

    private void refresh(boolean asked) {
        if (searching) return;
        // Which box is read depends on the accounts: known after the first read, and the inbox covers categories.
        String what = folder.equals("inbox") ? "inbox" : folder;
        String key = account + "/" + what;
        Long last = ASKED.get(key);
        long now = SystemClock.elapsedRealtime();
        if (!asked && last != null && now - last < REFRESH_AGAIN) return;
        ASKED.put(key, now);
        refreshing = true;
        refreshError = null;
        spinner(1);
        Mail.refresh(this, account, what, (nothing, error) -> {
            refreshing = false;
            if (isDestroyed()) return;
            if (error != null) ASKED.remove(key);
            refreshError = error;
            spinner(-1);
            reload();
        });
    }

    private void loadMore() {
        if (more || loadingLocal) return;
        if (rows.size() >= limit) {
            loadingLocal = true;
            limit += PAGE;
            reload();
            return;
        }
        // Once per movement of the finger: a list with little in it would bring the whole mailbox by itself.
        if (exhausted || refreshing || !scrolled) return;
        scrolled = false;
        more = true;
        long who = account;
        String where = box;
        Mail.more(this, who, where, (left, error) -> {
            if (isDestroyed()) return;
            more = false;
            // The answer may be about a list that is no longer the one on screen.
            if (who == account && where.equals(box)) {
                limit += PAGE;
                // After an error the next movement tries again.
                exhausted = error == null && !Boolean.TRUE.equals(left);
                refreshError = error;
            }
            reload();
        });
        show();
    }

    // Showing

    private void show() {
        buildBar();
        boolean none = accounts != null && accounts.isEmpty();
        welcome.setVisibility(none ? View.VISIBLE : View.GONE);
        list.setVisibility(none ? View.GONE : View.VISIBLE);
        write.setVisibility(!none && accounts != null && selected.isEmpty() && !searching ? View.VISIBLE : View.GONE);
        if (none) {
            if (welcome.getChildCount() == 0) {
                LinearLayout empty = Ui.empty(this, R.drawable.ic_mail, getString(R.string.welcome), Ui.primary(this,
                        getString(R.string.add_account), v -> startActivity(new Intent(this, AccountActivity.class))));
                android.widget.ScrollView scroll = new android.widget.ScrollView(this);
                scroll.setFillViewport(true);
                scroll.addView(empty);
                welcome.addView(scroll, -1, -1);
            }
            return;
        }
        if (accounts == null) return;
        showChips();
        showCategories();
        showBanners();
        showFooter();
        adapter.notifyDataSetChanged();
    }

    private void showChips() {
        StringBuilder key = new StringBuilder().append(account).append(searching && !query.isEmpty());
        for (Account a : accounts) key.append('|').append(a.id).append(a.name).append(a.color);
        if (key.toString().equals(chipsShown)) return;
        chipsShown = key.toString();
        chips.setVisibility(accounts.size() > 1 ? View.VISIBLE : View.GONE);
        LinearLayout row = (LinearLayout) chips.getChildAt(0);
        row.removeAllViews();
        chip(row, getString(R.string.all), account == 0, 0, null, v -> pick(0));
        for (Account a : accounts) {
            chip(row, Views.shortName(a, accounts), account == a.id, a.color, a.address, v -> pick(a.id));
            row.getChildAt(row.getChildCount() - 1).setOnLongClickListener(v -> {
                edit(a.id);
                return true;
            });
        }
    }

    private void chip(LinearLayout row, String name, boolean on, int color, String description,
            View.OnClickListener click) {
        TextView t = Views.pill(this, name, on, color, click);
        if (description != null) t.setContentDescription(description);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        if (row.getChildCount() > 0) l.setMarginStart(dp(8));
        row.addView(t, l);
    }

    private void pick(long id) {
        if (account == id) return;
        account = id;
        exhausted = false;
        limit = PAGE;
        refreshError = null;
        selected.clear();
        if (searching) {
            show();
            runSearch();
            return;
        }
        rows = new ArrayList<>();
        loaded = false;
        list.setSelection(0);
        show();
        reload();
        refresh(false);
    }

    private void showCategories() {
        boolean wanted = !searching && folder.equals("inbox") && gmail(accounts, account);
        String key = wanted + category;
        if (key.equals(categoriesShown)) return;
        categoriesShown = key;
        categories.setVisibility(wanted ? View.VISIBLE : View.GONE);
        LinearLayout row = (LinearLayout) categories.getChildAt(0);
        row.removeAllViews();
        if (!wanted) return;
        for (int i = 0; i < CATEGORIES.length; i++) {
            String id = CATEGORIES[i];
            boolean on = id.equals(category);
            // Words over a line, quieter than the accounts above.
            TextView t = Ui.text(this, getString(CATEGORY_NAMES[i]), 14,
                    on ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.text_dim);
            t.setTypeface(on ? Ui.strong(this) : Ui.regular(this));
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(48));
            t.setMinWidth(dp(48));
            t.setPadding(dp(10), dp(6), dp(10), dp(6));
            android.graphics.drawable.GradientDrawable under = Ui.shape(this,
                    color(on ? ar.fran.bloody.R.color.accent : android.R.color.transparent), 2);
            android.graphics.drawable.LayerDrawable mark = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{under});
            mark.setLayerGravity(0, Gravity.BOTTOM);
            mark.setLayerHeight(0, dp(3));
            mark.setLayerInset(0, dp(10), 0, dp(10), 0);
            t.setBackground(mark);
            t.setForeground(Ui.round(this, 0, 14));
            t.setSelected(on);
            t.setClickable(true);
            t.setFocusable(true);
            t.setOnClickListener(v -> {
                if (category.equals(id)) return;
                category = id;
                limit = PAGE;
                exhausted = false;
                selected.clear();
                rows = new ArrayList<>();
                loaded = false;
                show();
                reload();
            });
            row.addView(t);
        }
    }

    private void showBanners() {
        StringBuilder key = new StringBuilder();
        for (Account a : accounts) key.append(a.id).append(a.error).append(a.notice);
        for (Pending p : outbox) key.append('|').append(p.id).append(':').append(p.state).append(p.error);
        boolean muted = !getSystemService(NotificationManager.class).areNotificationsEnabled() && wantsNotices();
        key.append(refreshError).append(muted);
        if (key.toString().equals(bannersShown)) return;
        bannersShown = key.toString();
        banners.removeAllViews();
        for (Pending p : outbox) if (p.state == SendFlow.FAILED || p.state == SendFlow.HELD) stuck(p);
        for (Account a : accounts) {
            if (a.error == null) continue;
            LinearLayout card = banner(Views.shortName(a, accounts), a.error);
            card.addView(Ui.primary(this, getString(R.string.fix), v -> edit(a.id)), gapped());
        }
        int leaving = 0;
        long waiting = 0;
        for (Pending p : outbox) {
            if (p.state == SendFlow.FAILED || p.state == SendFlow.HELD) continue;
            leaving++;
            if (p.state == SendFlow.WAITING) waiting = p.id;
        }
        if (leaving > 0) {
            long id = waiting;
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(48));
            line.setPadding(dp(4), 0, 0, 0);
            line.addView(Ui.detail(this, getResources().getQuantityString(R.plurals.sending, leaving, leaving)),
                    new LinearLayout.LayoutParams(0, -2, 1));
            if (leaving == 1 && id != 0) {
                TextView stop = Ui.button(this, getString(R.string.cancel_send), 14, ar.fran.bloody.R.color.accent, 0,
                        null, v -> edit(id, true));
                stop.setPadding(dp(12), 0, dp(12), 0);
                line.addView(stop);
            }
            banners.addView(line);
        }
        if (muted) {
            LinearLayout card = banner(getString(R.string.notifications_off), null);
            card.addView(Ui.secondary(this, getString(ar.fran.bloody.R.string.settings),
                    v -> notificationSettings()), gapped());
        }
        if (refreshError != null) {
            LinearLayout card = banner(refreshError, null);
            card.addView(Ui.secondary(this, getString(R.string.try_again), v -> {
                if (searching) runSearch();
                else refresh(true);
                refreshError = null;
                show();
            }), gapped());
        }
    }

    private boolean wantsNotices() {
        for (Account a : accounts) if (a.notice != Account.OPEN) return true;
        return false;
    }

    private LinearLayout.LayoutParams gapped() {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(12);
        return l;
    }

    private LinearLayout banner(String title, String second) {
        LinearLayout card = Ui.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView t = Ui.body(this, title);
        t.setTypeface(Ui.strong(this));
        card.addView(t);
        if (second != null) card.addView(Ui.detail(this, second));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(0, dp(4), 0, dp(8));
        banners.addView(card, l);
        return card;
    }

    /** A message that did not leave, or that may have: said in words, with what can be done. */
    private void stuck(Pending p) {
        boolean held = p.state == SendFlow.HELD;
        String subject = p.subject == null || p.subject.isEmpty() ? getString(R.string.no_subject) : p.subject;
        LinearLayout card = banner(getString(held ? R.string.maybe_sent : R.string.not_sent), subject + " · " + p.to);
        LinearLayout head = new LinearLayout(this);
        TextView title = (TextView) card.getChildAt(0);
        title.setTextColor(color(ar.fran.bloody.R.color.danger));
        title.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_alert, ar.fran.bloody.R.color.danger, 20), null,
                null, null);
        title.setCompoundDrawablePadding(dp(8));
        TextView why = Ui.detail(this, held ? getString(R.string.maybe_sent_why) : p.error == null ? "" : p.error);
        why.setTextColor(color(ar.fran.bloody.R.color.text));
        card.addView(why);
        boolean tall = largeText();
        head.setOrientation(tall ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        head.setBaselineAligned(false);
        TextView retry = small(getString(held ? R.string.send_again : R.string.retry), v -> {
            if (!held) {
                Mail.retry(this, p.id);
                return;
            }
            new Sheet(this, getString(R.string.send_again_ask)).text(getString(R.string.send_again_why))
                    .primary(getString(R.string.send_again), () -> Mail.retry(this, p.id)).show();
        });
        TextView change = small(getString(R.string.edit), v -> edit(p.id, false));
        // One that may have arrived is closed by saying that it did: there is nothing left to throw away.
        TextView drop = small(getString(held ? R.string.was_sent : R.string.discard), v -> new Sheet(this,
                getString(held ? R.string.was_sent_ask : R.string.discard_ask)).text(subject)
                .primary(getString(held ? R.string.was_sent : R.string.discard), () -> {
                    if (held) Mail.wasSent(this, p.id);
                    else Mail.discard(this, p.id);
                })
                .show());
        if (!held) drop.setTextColor(color(ar.fran.bloody.R.color.danger));
        for (TextView b : new TextView[]{retry, change, drop}) {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(tall ? -1 : 0, -2, tall ? 0 : 1);
            if (head.getChildCount() > 0) {
                if (tall) l.topMargin = dp(8);
                else l.setMarginStart(dp(8));
            }
            head.addView(b, l);
        }
        card.addView(head, gapped());
    }

    private TextView small(String s, View.OnClickListener click) {
        TextView t = Ui.secondary(this, s, click);
        t.setTextSize(15);
        t.setMinHeight(dp(48));
        t.setPadding(dp(8), dp(8), dp(8), dp(8));
        return t;
    }

    /** Opens what waits in the outbox; {@code stop}: it was about to leave and is held back first. */
    private void edit(long out, boolean stop) {
        if (stop && !Mail.unsend(this, out)) {
            toast(getString(R.string.already_gone));
            return;
        }
        WriteActivity.draft(this, out);
    }

    private void showFooter() {
        String state;
        if (searching) {
            state = query.isEmpty() ? "none" : serverSearching ? "server" : rows.isEmpty() ? "nothing" : "none";
        } else if (!rows.isEmpty()) {
            state = more ? "spin" : "none";
        } else {
            state = !loaded || refreshing ? "spin" : "empty";
        }
        if ((state + folder).equals(footerShown)) return;
        footerShown = state + folder;
        footer.removeAllViews();
        switch (state) {
            case "server": {
                LinearLayout line = new LinearLayout(this);
                line.setGravity(Gravity.CENTER);
                line.setPadding(0, dp(16), 0, dp(16));
                line.addView(new ProgressBar(this), dp(24), dp(24));
                TextView t = Ui.detail(this, getString(R.string.searching_server));
                t.setPadding(dp(12), 0, 0, 0);
                line.addView(t);
                footer.addView(line);
                break;
            }
            case "nothing":
                footer.addView(Ui.empty(this, ar.fran.bloody.R.drawable.b_search, getString(R.string.no_match), null));
                break;
            case "spin": {
                LinearLayout line = new LinearLayout(this);
                line.setGravity(Gravity.CENTER);
                line.setPadding(0, dp(32), 0, dp(32));
                line.addView(new ProgressBar(this), dp(32), dp(32));
                footer.addView(line);
                break;
            }
            case "empty":
                footer.addView(Ui.empty(this, folder.equals("drafts") ? R.drawable.ic_drafts : folder.equals("trash")
                        ? ar.fran.bloody.R.drawable.b_delete : R.drawable.ic_inbox,
                        getString(folder.equals("inbox") ? R.string.empty_inbox : R.string.empty_folder), null));
                break;
            default:
        }
    }

    private void spinner(float amount) {
        if (amount < 0) {
            if (!refreshing) pullSpinner.setVisibility(View.GONE);
            return;
        }
        pullSpinner.setVisibility(View.VISIBLE);
        float a = Math.min(1, amount);
        pullSpinner.setTranslationY(dp(-40) + a * dp(52));
        pullSpinner.setAlpha(a);
    }

    @Override public boolean canSwipe(int position) {
        Conv c = at(position);
        // A search finds mail wherever it is: only what is in the inbox can be archived from there.
        return c != null && selected.isEmpty() && c.id > 0 && archivable(c.box)
                && (!searching || inInbox.contains(key(c)));
    }

    private boolean archivable(String where) {
        return where == null || !(where.equals("archive") || where.equals("trash") || where.equals("spam")
                || where.equals("sent") || where.equals("drafts"));
    }

    @Override public void swiped(Object item) {
        if (!(item instanceof Conv)) return;
        List<Conv> one = new ArrayList<>();
        one.add((Conv) item);
        apply(one, Mail.ARCHIVE, null);
    }

    @Override public void pull(float amount) {
        if (searching) return;
        spinner(amount);
    }

    @Override public void pulled() { refresh(true); }

    // Rows

    private Conv at(int position) {
        int i = position - list.getHeaderViewsCount();
        return i >= 0 && i < rows.size() ? rows.get(i) : null;
    }

    private static String key(Conv c) { return c.account + "/" + c.id; }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }

        @Override public Object getItem(int i) { return rows.get(i); }

        @Override public long getItemId(int i) {
            Conv c = rows.get(i);
            return c.id * 31 + c.account;
        }

        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            RowView row = old instanceof RowView ? (RowView) old : new RowView(MainActivity.this);
            row.setTranslationX(0);
            Conv c = rows.get(i);
            Account a = byId.get(c.account);
            boolean mixed = account == 0 && byId.size() > 1;
            String who = c.who == null || c.who.isEmpty() ? getString(R.string.no_recipient) : c.who;
            if (c.id < 0) who = getString(R.string.draft) + (c.who == null || c.who.isEmpty() ? "" : " · " + c.who);
            row.set(c, who, Views.when(MainActivity.this, c.date), mixed && a != null ? a.color : 0,
                    mixed && a != null ? a.address : "", selected.containsKey(key(c)));
            return row;
        }
    };

    private void openRow(Conv c) {
        if (c.id < 0) {
            WriteActivity.draft(this, -c.id);
            return;
        }
        startActivity(new Intent(this, ThreadActivity.class).putExtra(Notify.ACCOUNT, c.account)
                .putExtra(Notify.THREAD, c.id).putExtra(ThreadActivity.BOX, c.box)
                .putExtra(ThreadActivity.SUBJECT, c.subject));
    }

    private void toggle(Conv c) {
        if (selected.remove(key(c)) == null) selected.put(key(c), c);
        show();
    }

    private void selectionBar() {
        List<Conv> now = new ArrayList<>(selected.values());
        ImageView close = Ui.iconButton(this, ar.fran.bloody.R.drawable.b_close,
                getString(R.string.end_selection), false, v -> onBack());
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(64));
        l.setPadding(dp(4), dp(8), dp(8), dp(8));
        l.addView(close);
        TextView count = Ui.title(this, Integer.toString(now.size()));
        count.setContentDescription(getResources().getQuantityString(R.plurals.selected, now.size(), now.size()));
        count.setPadding(dp(12), 0, 0, 0);
        l.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        if (folder.equals("trash") || folder.equals("spam") || folder.equals("archive")) {
            l.addView(Ui.iconButton(this, R.drawable.ic_inbox, getString(R.string.to_inbox), false,
                    v -> apply(new ArrayList<>(selected.values()), Mail.INBOX, null)));
        } else if (archivable(folder.equals("inbox") ? "inbox" : folder)) {
            l.addView(Ui.iconButton(this, R.drawable.ic_archive, getString(R.string.archive), false,
                    v -> apply(new ArrayList<>(selected.values()), Mail.ARCHIVE, null)));
        }
        if (!folder.equals("trash")) {
            l.addView(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_delete,
                    getString(ar.fran.bloody.R.string.delete), false, v -> delete()));
        }
        l.addView(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_more, getString(ar.fran.bloody.R.string.b_more),
                false, v -> selectionMore()));
        bar.addView(l);
    }

    private void delete() {
        List<Conv> all = new ArrayList<>(selected.values());
        boolean drafts = false;
        for (Conv c : all) drafts |= c.id < 0;
        // A draft that only this phone has cannot come back.
        if (drafts) {
            new Sheet(this, getString(R.string.discard_ask))
                    .primary(getString(R.string.discard), () -> apply(all, Mail.TRASH, null)).show();
        } else {
            apply(all, Mail.TRASH, null);
        }
    }

    private void selectionMore() {
        List<Conv> all = new ArrayList<>(selected.values());
        boolean unread = false, starred = false;
        long one = all.get(0).account;
        for (Conv c : all) {
            unread |= c.unread;
            starred |= c.starred;
            if (c.account != one) one = 0;
        }
        boolean markRead = unread, unstar = starred;
        long only = one;
        Sheet s = new Sheet(this, getResources().getQuantityString(R.plurals.selected, all.size(), all.size()));
        s.row(markRead ? R.drawable.ic_mail_open : R.drawable.ic_mail,
                getString(markRead ? R.string.mark_read : R.string.mark_unread), null,
                () -> apply(all, markRead ? Mail.READ : Mail.UNREAD, null));
        s.row(unstar ? R.drawable.ic_star : R.drawable.ic_star_full, getString(unstar ? R.string.unstar : R.string.star),
                null, () -> apply(all, unstar ? Mail.UNSTAR : Mail.STAR, null));
        if (only != 0) {
            s.row(R.drawable.ic_label, getString(R.string.add_label), null, () -> labels(only, all, Mail.LABEL));
            s.row(R.drawable.ic_label, getString(R.string.remove_label), null, () -> labels(only, all, Mail.UNLABEL));
        }
        if (folder.equals("spam")) {
            s.row(R.drawable.ic_inbox, getString(R.string.not_spam), null, () -> apply(all, Mail.INBOX, null));
        } else {
            s.row(R.drawable.ic_spam, getString(R.string.report_spam), null, () -> apply(all, Mail.SPAM, null));
        }
        s.row(ar.fran.bloody.R.drawable.b_check, getString(R.string.select_all), null, () -> {
            for (Conv c : rows) selected.put(key(c), c);
            show();
        });
        s.show();
    }

    private void labels(long of, List<Conv> all, int action) {
        load(() -> Mail.labels(this, of), labels -> {
            Sheet s = new Sheet(this, getString(action == Mail.LABEL ? R.string.add_label : R.string.remove_label));
            int shown = 0;
            for (Label l : labels) {
                if (l.system) continue;
                shown++;
                s.row(R.drawable.ic_label, l.name, null, () -> apply(all, action, l.id));
            }
            if (shown == 0) s.text(getString(R.string.no_labels));
            s.show();
        });
    }

    private void apply(List<Conv> all, int action, String label) {
        long token = Mail.act(this, all, action, label);
        selected.clear();
        int n = all.size();
        boolean leaves = action == Mail.ARCHIVE || action == Mail.TRASH || action == Mail.SPAM || action == Mail.INBOX
                && !folder.equals("inbox") || action == Mail.UNLABEL && folder.equals("label:" + label);
        if (leaves) {
            List<Conv> still = new ArrayList<>(rows);
            still.removeAll(all);
            rows = still;
        }
        boolean local = false;
        for (Conv c : all) local |= c.id < 0;
        if (!local) {
            int what = action == Mail.ARCHIVE ? R.plurals.archived : action == Mail.TRASH ? R.plurals.trashed
                    : action == Mail.SPAM ? R.plurals.spammed : action == Mail.INBOX ? R.plurals.to_inbox
                    : R.plurals.changed;
            offer(getResources().getQuantityString(what, n, n), Mail.UNDO_ACT_MS, s -> Mail.undo(s, token));
            showUndo();
        }
        show();
    }

    @Override void lift(boolean up) {
        write.animate().translationY(up ? -dp(largeText() ? 96 : 68) : 0).setDuration(200);
    }

    // Folders and settings

    private void go(String to, String name) {
        folder = to;
        folderName = name;
        limit = PAGE;
        exhausted = false;
        refreshError = null;
        rows = new ArrayList<>();
        loaded = false;
        list.setSelection(0);
        show();
        reload();
        refresh(false);
    }

    private void folders() {
        long who = account;
        List<Account> all = accounts == null ? new ArrayList<>() : accounts;
        load(() -> {
            Map<String, Label> labels = new LinkedHashMap<>();
            for (Account a : all) {
                if (who != 0 && a.id != who) continue;
                for (Label l : Mail.labels(this, a.id)) if (!l.system) labels.putIfAbsent(l.id, l);
            }
            return labels;
        }, labels -> {
            Sheet s = new Sheet(this, getString(R.string.folders));
            for (int i = 0; i < FOLDERS.length; i++) {
                String id = FOLDERS[i];
                folderRow(s, FOLDER_ICONS[i], getString(FOLDER_NAMES[i]), id, null);
            }
            if (!labels.isEmpty()) s.view(Ui.label(this, getString(R.string.labels)));
            for (Label l : labels.values()) folderRow(s, R.drawable.ic_label, l.name, "label:" + l.id, l.name);
            s.row(R.drawable.ic_refresh, getString(R.string.refresh), null, () -> refresh(true));
            s.show();
        });
    }

    private void folderRow(Sheet s, int icon, String name, String id, String label) {
        boolean on = id.equals(folder);
        LinearLayout r = Ui.row(this, icon, name, null, null);
        if (on) {
            ImageView check = Views.icon(this, ar.fran.bloody.R.drawable.b_check, ar.fran.bloody.R.color.accent, 24);
            r.addView(check, dp(24), dp(24));
        }
        r.setSelected(on);
        r.setBackground(Ui.round(this, 0, 14));
        r.setClickable(true);
        r.setFocusable(true);
        r.setOnClickListener(v -> {
            s.dismiss();
            go(id, label);
        });
        s.item(r);
    }

    private void edit(long id) {
        startActivity(new Intent(this, AccountActivity.class).putExtra(Notify.ACCOUNT, id));
    }

    private void settings() {
        Sheet s = new Sheet(this, getString(ar.fran.bloody.R.string.settings));
        if (accounts != null && !accounts.isEmpty()) {
            s.view(Ui.label(this, getString(R.string.accounts)));
            String[] notices = getResources().getStringArray(R.array.notices_short);
            for (Account a : accounts) {
                LinearLayout r = Ui.row(this, R.drawable.ic_mail, a.address, notices[a.notice], null);
                ((ImageView) r.getChildAt(0)).setImageDrawable(Views.dot(this, a.color, 14));
                ((ImageView) r.getChildAt(0)).setScaleType(ImageView.ScaleType.CENTER);
                r.setBackground(Ui.round(this, 0, 14));
                r.setClickable(true);
                r.setFocusable(true);
                r.setOnClickListener(v -> {
                    s.dismiss();
                    edit(a.id);
                });
                s.item(r);
            }
        }
        s.row(ar.fran.bloody.R.drawable.b_add, getString(R.string.add_account), null,
                () -> startActivity(new Intent(this, AccountActivity.class)));
        android.content.SharedPreferences saved = getSharedPreferences("settings", 0);
        boolean on = saved.getBoolean("images", true);
        LinearLayout images = Ui.row(this, R.drawable.ic_image, getString(R.string.images_always),
                getString(R.string.images_always_why), null);
        android.widget.Switch w = new android.widget.Switch(this);
        w.setChecked(on);
        w.setClickable(false);
        w.setFocusable(false);
        images.addView(w);
        images.setBackground(Ui.round(this, 0, 14));
        images.setClickable(true);
        images.setFocusable(true);
        images.setContentDescription(getString(R.string.images_always) + ". " + getString(on ? R.string.on : R.string.off));
        images.setOnClickListener(v -> {
            w.toggle();
            saved.edit().putBoolean("images", w.isChecked()).apply();
            images.setContentDescription(getString(R.string.images_always) + ". "
                    + getString(w.isChecked() ? R.string.on : R.string.off));
        });
        s.item(images);
        s.row(R.drawable.ic_alert, getString(R.string.notification_settings), null, this::notificationSettings);
        s.row(ar.fran.bloody.R.drawable.b_info, getString(R.string.theme_about), null, () -> Ui.about(this));
        s.show();
    }

    private void notificationSettings() {
        open(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }

    /** Only for accounts that want mail at once, and only once, saying why first. */
    private void askBattery() {
        if (batteryAsked) return;
        load(() -> Mail.shouldAskBattery(this), should -> {
            if (!should || batteryAsked || !started()) return;
            batteryAsked = true;
            // Closing it is an answer too.
            getSharedPreferences("settings", 0).edit().putBoolean("askedBattery", true).apply();
            new Sheet(this, getString(R.string.battery_title)).text(getString(R.string.battery_why))
                    .primary(getString(R.string.allow), () -> Mail.askBattery(this)).show();
        });
    }
}
