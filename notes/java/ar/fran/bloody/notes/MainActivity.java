package ar.fran.bloody.notes;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.style.BackgroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** The list of notes, the archive and the trash. */
public final class MainActivity extends BloodyActivity {
    private static final int EXPORT = 1, IMPORT = 2;

    private Store store;
    private int box = Store.NOTES, color, colors;
    private String query = "";
    private volatile int generation;
    private List<Store.Row> rows = new ArrayList<>();
    /** What {@link #rows} answers, to skip reading it again; version -1 when they are not complete. */
    private int shownVersion = -1, shownBox, shownColor, shownDay;
    private String shownQuery = "";
    private android.graphics.drawable.Drawable pinMark;
    /** How many cards are read first, so a long list shows at once. */
    private static final int FIRST = 40;

    private EditText search;
    private LinearLayout chips, trashBar, add;
    private View chipScroll;
    private FrameLayout empty;
    private LinearLayout tabs;
    private Sheet sheet;
    private final android.graphics.drawable.Drawable[] dots = new android.graphics.drawable.Drawable[Views.COLORS.length];
    private GridView grid;
    private final Runnable searchLater = this::reload;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = Store.get(this);
        if (saved != null) {
            box = saved.getInt("box");
            color = saved.getInt("color");
            query = saved.getString("query", "");
        } else {
            store.async(() -> {
                store.purge();
                store.reschedule();
            });
        }
        setScreen(build());
        showBox();
    }

    @Override protected void onDestroy() {
        if (sheet != null) sheet.dismiss();
        super.onDestroy();
    }

    @Override protected void onStart() {
        super.onStart();
        reload();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("box", box);
        out.putInt("color", color);
        out.putString("query", query);
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setFocusableInTouchMode(true);
        root.addView(column, -1, -1);

        search = Ui.field(new EditText(this));
        search.setHint(R.string.search);
        search.setSingleLine();
        search.setSaveEnabled(false);
        search.setText(query);
        search.setMinHeight(dp(52));
        search.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.b_search, R.color.dim, 20), null, null, null);
        search.setCompoundDrawablePadding(dp(12));
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String next = s.toString().trim().replace('\n', ' ');
                if (next.equals(query)) return;
                query = next;
                // Stops the search that is running.
                generation++;
                search.removeCallbacks(searchLater);
                search.postDelayed(searchLater, 200);
                back();
            }
        });
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(12), dp(8), dp(8));
        header.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(Views.icon(this, R.drawable.b_more, R.string.b_more, v -> menu()));
        header.addView(Views.icon(this, R.drawable.b_settings, R.string.settings, v -> Ui.about(this)));
        column.addView(header, -1, -2);

        trashBar = new LinearLayout(this);
        trashBar.setGravity(Gravity.CENTER_VERTICAL);
        trashBar.setPadding(dp(20), dp(4), dp(16), dp(4));
        trashBar.addView(Ui.detail(this, getString(R.string.trash_kept)), new LinearLayout.LayoutParams(0, -2, 1));
        TextView emptyKey = Ui.button(this, getString(R.string.empty_trash), 15, R.color.danger, 0, null, v -> confirmEmpty());
        emptyKey.setTypeface(Ui.strong(this));
        emptyKey.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.b_delete, R.color.danger, 20), null, null, null);
        emptyKey.setCompoundDrawablePadding(dp(8));
        emptyKey.setPadding(dp(12), 0, dp(12), 0);
        trashBar.addView(emptyKey, -2, -2);
        column.addView(trashBar, -1, -2);

        chips = new LinearLayout(this);
        chips.setPadding(dp(16), dp(4), dp(16), 0);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(chips);
        chipScroll = scroll;
        column.addView(scroll, -1, -2);

        FrameLayout body = new FrameLayout(this);
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(280));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setPadding(dp(16), dp(8), dp(16), dp(104));
        grid.setClipToPadding(false);
        grid.setSelector(android.R.color.transparent);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, at, id) -> open(rows.get(at).id));
        grid.setOnItemLongClickListener((p, v, at, id) -> {
            actions(rows.get(at));
            return true;
        });
        body.addView(grid, -1, -1);
        empty = new FrameLayout(this);
        body.addView(empty, -1, -1);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        tabs = Ui.tabs(this, new int[]{R.drawable.ic_note, R.drawable.ic_archive, R.drawable.b_delete},
                new CharSequence[]{getString(R.string.notes_title), getString(R.string.archive_title),
                        getString(R.string.trash_title)}, box, this::go);
        column.addView(tabs, -1, -2);

        add = new LinearLayout(this);
        add.setGravity(Gravity.CENTER_VERTICAL);
        ImageView newList = Ui.iconButton(this, R.drawable.ic_list, getString(R.string.new_list), true, v -> write(Note.LIST));
        // It floats over cards of its own shade: the line tells them apart.
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(getColor(R.color.surface_high));
        ring.setStroke(dp(1), getColor(R.color.hairline));
        newList.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ripple)), ring, null));
        newList.setElevation(dp(3));
        add.addView(newList, dp(52), dp(52));
        ImageView newNote = Ui.iconButton(this, R.drawable.b_add, getString(R.string.new_note), false, v -> write(Note.TEXT));
        newNote.setImageDrawable(Ui.icon(this, R.drawable.b_add, R.color.on_accent, 30));
        newNote.setBackground(Ui.round(this, getColor(R.color.action), 999));
        newNote.setElevation(dp(4));
        LinearLayout.LayoutParams big = new LinearLayout.LayoutParams(dp(64), dp(64));
        big.setMarginStart(dp(12));
        add.addView(newNote, big);
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        corner.setMargins(dp(16), dp(16), dp(16), dp(16));
        body.addView(add, corner);
        return root;
    }

    private void write(int kind) {
        startActivity(new Intent(this, EditorActivity.class).putExtra(EditorActivity.KIND, kind));
    }

    private void open(long id) {
        startActivity(new Intent(this, EditorActivity.class).putExtra(EditorActivity.ID, id));
    }

    private void back() {
        catchBack(box != Store.NOTES || !query.isEmpty());
    }

    @Override protected void onBack() {
        if (!query.isEmpty()) {
            search.setText("");
            search.clearFocus();
        } else {
            go(Store.NOTES);
        }
    }

    private void go(int to) {
        if (to == box) return;
        box = to;
        color = 0;
        rows = new ArrayList<>();
        shownVersion = -1;
        shownQuery = "";
        chips.removeAllViews();
        empty.removeAllViews();
        adapter.notifyDataSetChanged();
        showBox();
        reload();
    }

    private void showBox() {
        Ui.tab(tabs, box);
        trashBar.setVisibility(View.GONE);
        add.setVisibility(box == Store.NOTES ? View.VISIBLE : View.GONE);
        empty.setVisibility(View.GONE);
        back();
    }

    private void reload() {
        search.removeCallbacks(searchLater);
        int day = (int) LocalDate.now().toEpochDay();
        boolean sameView = shownBox == box && shownColor == color && shownDay == day && shownQuery.equals(query);
        int mine = ++generation, wantedBox = box, wantedColor = color, known = shownVersion;
        String wanted = query;
        // A query that only grew can only match what matched before.
        List<Store.Row> before = !shownQuery.isEmpty() && wanted.startsWith(shownQuery) && shownBox == box
                && shownColor == color && rows.size() <= 500 ? rows : null;
        boolean first = rows.isEmpty() && wanted.isEmpty();
        store.async(() -> {
            if (mine != generation) return;
            // Asked here, after every write still queued. Back from a note that was only read: nothing to do.
            int version = store.version();
            if (sameView && version == known) return;
            int used = store.colors(wantedBox);
            // A filter with nothing left to show goes away.
            int filter = (used & 1 << wantedColor) != 0 ? wantedColor : 0;
            if (first) {
                show(mine, -1, day, wantedBox, filter, used, wanted,
                        store.list(wantedBox, filter, wanted, null, FIRST, () -> mine != generation));
            }
            List<Store.Row> found = store.list(wantedBox, filter, wanted, version == known ? before : null, 0,
                    () -> mine != generation);
            show(mine, version, day, wantedBox, filter, used, wanted, found);
        });
    }

    private void show(int mine, int version, int day, int wantedBox, int filter, int used, String wanted,
                      List<Store.Row> found) {
        runOnUiThread(() -> {
            if (mine != generation || isDestroyed()) return;
            boolean sameChips = used == colors && filter == color && chips.getChildCount() > 0;
            color = filter;
            colors = used;
            rows = found;
            shownVersion = version;
            shownBox = wantedBox;
            shownColor = filter;
            shownDay = day;
            shownQuery = wanted;
            adapter.notifyDataSetChanged();
            if (!sameChips) showChips();
            trashBar.setVisibility(wantedBox == Store.TRASH && !rows.isEmpty() ? View.VISIBLE : View.GONE);
            empty.removeAllViews();
            if (rows.isEmpty()) {
                int icon = !wanted.isEmpty() ? R.drawable.b_search : wantedBox == Store.TRASH ? R.drawable.b_delete
                        : wantedBox == Store.ARCHIVE ? R.drawable.ic_archive : R.drawable.ic_note;
                int sentence = !wanted.isEmpty() ? R.string.no_match : wantedBox == Store.TRASH ? R.string.trash_empty
                        : wantedBox == Store.ARCHIVE ? R.string.archive_empty : R.string.no_notes;
                empty.addView(Ui.empty(this, icon, getString(sentence), null), -1, -1);
            }
            empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        });
    }

    /** Out of sight and short of memory: the rows are read again on the way back. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_BACKGROUND) return;
        generation++;
        rows = new ArrayList<>();
        shownVersion = -1;
        shownQuery = "";
        adapter.notifyDataSetChanged();
    }

    private void showChips() {
        chips.removeAllViews();
        chipScroll.setVisibility((colors & ~1) != 0 ? View.VISIBLE : View.GONE);
        if ((colors & ~1) == 0) return;
        for (int i = 0; i < Views.COLORS.length; i++) {
            if (i > 0 && (colors & 1 << i) == 0) continue;
            int which = i;
            View.OnClickListener pick = v -> {
                color = which;
                reload();
            };
            if (i > 0) {
                chips.addView(Views.swatch(this, i, color == i, pick));
                continue;
            }
            TextView all = Ui.button(this, getString(R.string.all), 15, color == 0 ? R.color.accent : R.color.text, 0, null, pick);
            all.setTypeface(Ui.strong(this));
            all.setBackground(color == 0 ? Ui.chosen(this, 999) : Ui.control(this, 999));
            all.setPadding(dp(18), 0, dp(18), 0);
            all.setSelected(color == 0);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
            p.setMarginEnd(dp(4));
            chips.addView(all, p);
        }
    }

    // Cards

    private static final class Card {
        TextView title, preview, when;
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }

        @Override public Object getItem(int at) { return rows.get(at); }

        @Override public long getItemId(int at) { return rows.get(at).id; }

        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int at, View old, ViewGroup parent) {
            Context c = MainActivity.this;
            LinearLayout view = (LinearLayout) old;
            if (view == null) {
                view = new LinearLayout(c);
                view.setOrientation(LinearLayout.VERTICAL);
                view.setPadding(dp(16), dp(14), dp(16), dp(14));
                view.setBackground(Ui.control(c, 14));
                Card card = new Card();
                card.title = Ui.body(c, "");
                card.title.setTypeface(Ui.strong(c));
                card.title.setSingleLine();
                card.title.setEllipsize(TextUtils.TruncateAt.END);
                card.preview = Ui.detail(c, "");
                card.preview.setEllipsize(TextUtils.TruncateAt.END);
                card.preview.setPadding(0, dp(4), 0, 0);
                card.preview.setLineSpacing(0, 1.1f);
                card.when = Ui.text(c, "", 12, R.color.dim);
                card.when.setSingleLine();
                card.when.setCompoundDrawablePadding(dp(8));
                card.when.setPadding(0, dp(10), 0, 0);
                view.addView(card.title, -1, -2);
                view.addView(card.preview, -1, -2);
                view.addView(card.when, -1, -2);
                view.setTag(card);
            }
            Card card = (Card) view.getTag();
            Store.Row row = rows.get(at);
            card.title.setText(row.title);
            // In columns every card is as tall as the others; alone, only as tall as its text.
            if (grid.getNumColumns() > 1) card.preview.setLines(3);
            else {
                card.preview.setMinLines(0);
                card.preview.setMaxLines(3);
                card.preview.setVisibility(row.preview.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if (row.marks == null) {
                card.preview.setText(row.preview);
            } else {
                SpannableString s = new SpannableString(row.preview);
                for (int i = 0; i + 1 < row.marks.length; i += 2) {
                    if (row.marks[i] >= 0 && row.marks[i] < row.marks[i + 1] && row.marks[i + 1] <= s.length()) {
                        s.setSpan(new BackgroundColorSpan(getColor(R.color.mark)), row.marks[i], row.marks[i + 1],
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                card.preview.setText(s);
            }
            if (row.when == null) {
                row.when = date(row.updated);
                if (row.nextAt > 0) row.when += "  ·  " + getString(R.string.reminder) + " " + date(row.nextAt);
            }
            card.when.setText(row.when);
            boolean pinned = row.pinned && box != Store.TRASH;
            if (pinned && pinMark == null) pinMark = Ui.icon(c, R.drawable.ic_pinned, R.color.accent, 16);
            if (row.color > 0 && row.color < dots.length && dots[row.color] == null) dots[row.color] = Views.dot(c, row.color, 10);
            card.when.setCompoundDrawablesRelative(row.color > 0 && row.color < dots.length ? dots[row.color] : null, null,
                    pinned ? pinMark : null, null);
            String said = pinned ? getString(R.string.pinned) + ", " + row.when : row.when;
            if (row.color > 0 && row.color < dots.length) said = getString(Views.COLOR_NAMES[row.color]) + ", " + said;
            card.when.setContentDescription(said);
            return view;
        }
    };

    private String date(long at) {
        LocalDate day = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        LocalDate today = LocalDate.now();
        int flags = day.equals(today) ? DateUtils.FORMAT_SHOW_TIME
                : DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL
                | (day.getYear() == today.getYear() ? DateUtils.FORMAT_NO_YEAR : DateUtils.FORMAT_SHOW_YEAR);
        return DateUtils.formatDateTime(this, at, flags);
    }

    // Actions

    private void actions(Store.Row row) {
        long id = row.id;
        Sheet s = new Sheet(this, row.title);
        if (box == Store.TRASH) {
            s.row(R.drawable.ic_restore, getString(R.string.restore), null, () -> change(() -> store.restore(id)));
            s.danger(R.drawable.b_delete, getString(R.string.delete_forever), () -> show(new Sheet(this,
                    getString(R.string.delete_forever_ask))
                    .danger(R.drawable.b_delete, getString(R.string.delete_forever), () -> change(() -> store.delete(id)))));
        } else {
            s.view(Views.colorPicker(this, row.color, which -> {
                change(() -> store.color(id, which));
                sheet.dismiss();
            }));
            s.row(row.pinned ? R.drawable.ic_pinned : R.drawable.ic_pin, getString(row.pinned ? R.string.unpin : R.string.pin),
                    null, () -> change(() -> store.pin(id, !row.pinned)));
            s.row(R.drawable.ic_archive, getString(box == Store.ARCHIVE ? R.string.unarchive : R.string.archive), null,
                    () -> change(() -> store.archive(id, box != Store.ARCHIVE)));
            s.danger(R.drawable.b_delete, getString(R.string.delete), () -> change(() -> store.trash(id)));
        }
        show(s);
    }

    private void show(Sheet s) {
        sheet = s;
        s.show();
    }

    private void change(Runnable work) {
        store.async(work);
        reload();
    }

    private void confirmEmpty() {
        if (rows.isEmpty()) return;
        show(new Sheet(this, getString(R.string.empty_trash_ask))
                .danger(R.drawable.b_delete, getString(R.string.empty_trash), () -> change(store::emptyTrash)));
    }

    private void menu() {
        Sheet s = new Sheet(this, getString(R.string.app_name));
        s.row(R.drawable.ic_export, getString(R.string.export), null, () -> pickFile(EXPORT));
        s.row(R.drawable.ic_import, getString(R.string.import_notes), null, () -> pickFile(IMPORT));
        show(s);
    }

    private void pickFile(int what) {
        Intent i = new Intent(what == EXPORT ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (what == EXPORT) {
            i.setType("application/zip").putExtra(Intent.EXTRA_TITLE, "bloody-notes-" + LocalDate.now() + ".zip");
        } else {
            i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "text/*",
                    "application/octet-stream"});
        }
        try {
            startActivityForResult(i, what);
        } catch (ActivityNotFoundException e) {
            android.widget.Toast.makeText(this, R.string.no_file_picker, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        Uri uri = data == null ? null : data.getData();
        if (result != RESULT_OK || uri == null) return;
        if (request == EXPORT) Transfer.export(this, uri);
        else Transfer.load(this, uri, () -> {
            if (!isDestroyed()) reload();
        });
    }
}
