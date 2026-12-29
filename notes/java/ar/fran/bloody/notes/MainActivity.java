package ar.fran.bloody.notes;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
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
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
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
    private TextView empty, boxName;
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

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(8), dp(4), dp(4), dp(4));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        search = new EditText(this);
        search.setHint(R.string.search);
        search.setSingleLine();
        search.setSaveEnabled(false);
        search.setText(query);
        search.setTextColor(getColor(R.color.text));
        search.setHintTextColor(getColor(R.color.text_dim));
        search.setBackground(Ui.round(this, getColor(R.color.surface), 24));
        search.setPadding(dp(16), 0, dp(16), 0);
        search.setMinHeight(dp(48));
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
        bar.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(Views.icon(this, R.drawable.ic_info, R.string.about, v -> Ui.about(this)));
        bar.addView(Views.icon(this, R.drawable.ic_more, R.string.more, this::menu));
        column.addView(new Views.Column(this, bar), -1, -2);

        boxName = Ui.text(this, "", 20, R.color.text);
        boxName.setPadding(dp(16), dp(4), dp(16), dp(4));
        column.addView(boxName, -1, -2);

        trashBar = new LinearLayout(this);
        trashBar.setGravity(Gravity.CENTER_VERTICAL);
        trashBar.setPadding(dp(16), 0, dp(8), 0);
        TextView kept = Ui.text(this, getString(R.string.trash_kept), 13, R.color.text_dim);
        trashBar.addView(kept, new LinearLayout.LayoutParams(0, -2, 1));
        TextView emptyKey = Ui.button(this, getString(R.string.empty_trash), 15, R.color.accent, 0, null, v -> confirmEmpty());
        emptyKey.setPadding(dp(12), 0, dp(12), 0);
        trashBar.addView(emptyKey, -2, -2);
        column.addView(trashBar, -1, -2);

        chips = new LinearLayout(this);
        chips.setPadding(dp(8), 0, dp(8), 0);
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
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(8));
        grid.setPadding(dp(8), dp(4), dp(8), dp(96));
        grid.setClipToPadding(false);
        grid.setSelector(android.R.color.transparent);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, at, id) -> open(rows.get(at).id));
        grid.setOnItemLongClickListener((p, v, at, id) -> {
            actions(rows.get(at));
            return true;
        });
        body.addView(grid, -1, -1);
        empty = Ui.text(this, "", 16, R.color.text_dim);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), 0, dp(32), dp(64));
        body.addView(empty, -1, -1);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        add = new LinearLayout(this);
        add.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton newList = fab(R.drawable.ic_list, R.string.new_list, R.color.surface_high, R.color.text, Note.LIST);
        add.addView(newList, dp(48), dp(48));
        ImageButton newNote = fab(R.drawable.ic_add, R.string.new_note, R.color.accent, R.color.on_accent, Note.TEXT);
        LinearLayout.LayoutParams big = new LinearLayout.LayoutParams(dp(64), dp(64));
        big.setMarginStart(dp(12));
        add.addView(newNote, big);
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        corner.setMargins(dp(16), dp(16), dp(16), dp(16));
        root.addView(add, corner);
        return root;
    }

    private ImageButton fab(int icon, int description, int background, int tint, int kind) {
        ImageButton b = Views.icon(this, icon, description, v -> startActivity(
                new Intent(this, EditorActivity.class).putExtra(EditorActivity.KIND, kind)));
        b.setBackground(Ui.round(this, getColor(background), 32));
        b.setImageTintList(ColorStateList.valueOf(getColor(tint)));
        b.setElevation(dp(4));
        return b;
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
        box = to;
        color = 0;
        rows = new ArrayList<>();
        shownVersion = -1;
        shownQuery = "";
        chips.removeAllViews();
        adapter.notifyDataSetChanged();
        showBox();
        reload();
    }

    private void showBox() {
        boxName.setText(box == Store.ARCHIVE ? R.string.archive_title : R.string.trash_title);
        boxName.setVisibility(box == Store.NOTES ? View.GONE : View.VISIBLE);
        trashBar.setVisibility(box == Store.TRASH ? View.VISIBLE : View.GONE);
        add.setVisibility(box == Store.NOTES ? View.VISIBLE : View.GONE);
        empty.setVisibility(View.GONE);
        back();
    }

    private void reload() {
        search.removeCallbacks(searchLater);
        int day = (int) LocalDate.now().toEpochDay();
        // Back from a note that was only read: nothing to do.
        if (shownVersion == store.version() && shownBox == box && shownColor == color && shownDay == day
                && shownQuery.equals(query)) return;
        int mine = ++generation, wantedBox = box, wantedColor = color, known = shownVersion;
        String wanted = query;
        // A query that only grew can only match what matched before.
        List<Store.Row> before = !shownQuery.isEmpty() && wanted.startsWith(shownQuery) && shownBox == box
                && shownColor == color && rows.size() <= 500 ? rows : null;
        boolean first = rows.isEmpty() && wanted.isEmpty();
        store.async(() -> {
            if (mine != generation) return;
            int version = store.version();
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
            empty.setText(!wanted.isEmpty() ? R.string.no_match : wantedBox == Store.TRASH ? R.string.trash_empty
                    : wantedBox == Store.ARCHIVE ? R.string.archive_empty : R.string.no_notes);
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
            if (i == 0) {
                TextView all = Ui.button(this, getString(R.string.all), 15, color == 0 ? R.color.on_accent : R.color.text,
                        color == 0 ? R.color.accent : R.color.surface, null, pick);
                all.setPadding(dp(16), 0, dp(16), 0);
                all.setSelected(color == 0);
                chips.addView(all, -2, -2);
                continue;
            }
            View dot = new View(this);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(getColor(Views.COLORS[i]));
            if (color == i) circle.setStroke(dp(3), getColor(R.color.text));
            android.graphics.drawable.InsetDrawable inset = new android.graphics.drawable.InsetDrawable(circle, dp(9));
            dot.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ripple)), inset, null));
            dot.setContentDescription(getString(Views.COLOR_NAMES[i]));
            dot.setSelected(color == i);
            dot.setClickable(true);
            dot.setFocusable(true);
            dot.setOnClickListener(pick);
            chips.addView(dot, dp(48), dp(48));
        }
    }

    // Cards

    static int tint(Context c, int base, int color, float amount) {
        int under = c.getColor(base);
        if (color <= 0 || color >= Views.COLORS.length) return under;
        int over = c.getColor(Views.COLORS[color]), out = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            out |= Math.round((under >> shift & 255) * (1 - amount) + (over >> shift & 255) * amount) << shift;
        }
        return out;
    }

    private static final class Card {
        TextView title, preview, when;
        int color = -1;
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
                view.setPadding(dp(16), dp(12), dp(16), dp(12));
                Card card = new Card();
                card.title = Ui.text(c, "", 17, R.color.text);
                card.title.setTypeface(card.title.getTypeface(), android.graphics.Typeface.BOLD);
                card.title.setSingleLine();
                card.title.setEllipsize(TextUtils.TruncateAt.END);
                card.preview = Ui.text(c, "", 14, R.color.text_dim);
                // The same height for every card keeps the columns even.
                card.preview.setLines(3);
                card.preview.setEllipsize(TextUtils.TruncateAt.END);
                card.when = Ui.text(c, "", 12, R.color.text_dim);
                card.when.setSingleLine();
                card.when.setCompoundDrawablePadding(dp(4));
                view.addView(card.title, -1, -2);
                view.addView(card.preview, -1, -2);
                view.addView(card.when, -1, -2);
                view.setTag(card);
            }
            Card card = (Card) view.getTag();
            Store.Row row = rows.get(at);
            if (card.color != row.color) {
                card.color = row.color;
                view.setBackground(Ui.round(c, tint(c, R.color.surface, row.color, 0.22f), 16));
            }
            card.title.setText(row.title);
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
                if (row.nextAt > 0) row.when += "  ·  ⏰ " + date(row.nextAt);
            }
            card.when.setText(row.when);
            boolean pinned = row.pinned && box != Store.TRASH;
            if (pinned && pinMark == null) {
                pinMark = getDrawable(R.drawable.ic_pinned).mutate();
                pinMark.setTint(getColor(R.color.accent));
                pinMark.setBounds(0, 0, dp(14), dp(14));
            }
            card.when.setCompoundDrawablesRelative(pinned ? pinMark : null, null, null, null);
            card.when.setContentDescription(pinned ? getString(R.string.pinned) + ", " + row.when : row.when);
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
        List<String> names = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (box == Store.TRASH) {
            names.add(getString(R.string.restore));
            runs.add(() -> change(() -> store.restore(id)));
            names.add(getString(R.string.delete_forever));
            runs.add(() -> new AlertDialog.Builder(this).setMessage(R.string.delete_forever_ask)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete, (d, w) -> change(() -> store.delete(id))).show());
        } else {
            names.add(getString(row.pinned ? R.string.unpin : R.string.pin));
            runs.add(() -> change(() -> store.pin(id, !row.pinned)));
            names.add(getString(R.string.color));
            runs.add(() -> pickColor(row));
            names.add(getString(box == Store.ARCHIVE ? R.string.unarchive : R.string.archive));
            runs.add(() -> change(() -> store.archive(id, box != Store.ARCHIVE)));
            names.add(getString(R.string.delete));
            runs.add(() -> change(() -> store.trash(id)));
        }
        new AlertDialog.Builder(this).setTitle(row.title)
                .setItems(names.toArray(new String[0]), (d, which) -> runs.get(which).run()).show();
    }

    private void pickColor(Store.Row row) {
        String[] names = new String[Views.COLOR_NAMES.length];
        for (int i = 0; i < names.length; i++) names[i] = getString(Views.COLOR_NAMES[i]);
        new AlertDialog.Builder(this).setTitle(R.string.color)
                .setSingleChoiceItems(names, row.color, (d, which) -> {
                    change(() -> store.color(row.id, which));
                    d.dismiss();
                }).show();
    }

    private void change(Runnable work) {
        store.async(work);
        reload();
    }

    private void confirmEmpty() {
        if (rows.isEmpty()) return;
        new AlertDialog.Builder(this).setMessage(R.string.empty_trash_ask)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, w) -> change(store::emptyTrash)).show();
    }

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        if (box != Store.NOTES) m.getMenu().add(0, 1, 0, R.string.notes_title);
        if (box != Store.ARCHIVE) m.getMenu().add(0, 2, 0, R.string.archive_title);
        if (box != Store.TRASH) m.getMenu().add(0, 3, 0, R.string.trash_title);
        m.getMenu().add(0, 4, 0, R.string.export);
        m.getMenu().add(0, 5, 0, R.string.import_notes);
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: go(Store.NOTES); break;
                case 2: go(Store.ARCHIVE); break;
                case 3: go(Store.TRASH); break;
                case 4: pickFile(EXPORT); break;
                default: pickFile(IMPORT); break;
            }
            return true;
        });
        m.show();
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
