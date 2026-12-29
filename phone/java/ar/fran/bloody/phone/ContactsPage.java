package ar.fran.bloody.phone;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.ContactsContract;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Favorites as tiles, then everybody by name. Editing is the system's contacts app's job. */
final class ContactsPage extends MainActivity.Page {
    private final MainActivity a;
    private LinearLayout root;
    private EditText search;
    private FrameLayout empty;
    private LinearLayout favorites;
    private Book book;
    private List<Book.Person> people = new ArrayList<>();
    /** Null where the letter is the same as above. */
    private String[] letters = new String[0];

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return people.size(); }
        @Override public Object getItem(int i) { return people.get(i); }
        @Override public long getItemId(int i) { return people.get(i).id; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return false; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Row row = old == null ? new Row(a) : (Row) old;
            row.bind(people.get(i), letters[i]);
            return row;
        }
    };

    ContactsPage(MainActivity a) {
        this.a = a;
    }

    @Override View view() {
        if (root != null) return root;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int width = Math.min(a.getResources().getDisplayMetrics().widthPixels, Ui.dp(a, 640));
        search = Ui.field(new EditText(a));
        search.setHint(R.string.search);
        search.setSingleLine();
        search.setMinHeight(Ui.dp(a, 52));
        search.setCompoundDrawablesRelative(Ui.icon(a, R.drawable.b_search, R.color.dim, 20), null, null, null);
        search.setCompoundDrawablePadding(Ui.dp(a, 12));
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void afterTextChanged(Editable s) { fill(); }
        });
        root.addView(search, new LinearLayout.LayoutParams(width - Ui.dp(a, 32), -2));
        FrameLayout body = new FrameLayout(a);
        ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setFastScrollEnabled(false);
        favorites = new LinearLayout(a);
        favorites.setOrientation(LinearLayout.VERTICAL);
        list.addHeaderView(favorites, null, false);
        list.setAdapter(adapter);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(a, 12));
        body.addView(list, -1, -1);
        empty = new FrameLayout(a);
        body.addView(empty, -1, -1);
        root.addView(body, new LinearLayout.LayoutParams(width, 0, 1));
        return root;
    }

    @Override void refresh() {
        if (!Dial.has(a, Manifest.permission.READ_CONTACTS)) {
            book = null;
            fill();
            nothing(R.string.need_contacts, Ui.primary(a, a.getString(R.string.allow), v -> a.ask(Manifest.permission.READ_CONTACTS)));
        }
    }

    @Override void contacts(Book b) {
        // Forgetting them when memory is short keeps what is drawn until they are read again.
        if (b == null || root == null) return;
        book = b;
        fill();
    }

    private void nothing(int sentence, View action) {
        empty.removeAllViews();
        empty.addView(Ui.empty(a, R.drawable.ic_people, a.getString(sentence), action), -1, -1);
        empty.setVisibility(View.VISIBLE);
    }

    private void fill() {
        String query = search.getText().toString().trim();
        people = book == null ? new ArrayList<>() : book.find(query);
        letters = new String[people.size()];
        String last = "";
        for (int i = 0; i < letters.length; i++) {
            String name = people.get(i).name;
            int c = name.codePointAt(0);
            String letter = Character.isLetter(c) ? Book.fold(new String(Character.toChars(c))).toUpperCase(java.util.Locale.ROOT) : "#";
            if (!letter.equals(last)) letters[i] = last = letter;
        }
        favorites(query.isEmpty());
        adapter.notifyDataSetChanged();
        if (book != null && people.isEmpty()) nothing(query.isEmpty() ? R.string.no_contacts : R.string.no_match, null);
        else if (book != null) empty.setVisibility(View.GONE);
    }

    private void favorites(boolean shown) {
        favorites.removeAllViews();
        if (!shown || book == null) return;
        List<Book.Person> starred = new ArrayList<>();
        for (Book.Person p : book.people) if (p.starred && starred.size() < 24) starred.add(p);
        if (starred.isEmpty()) return;
        TextView label = Ui.label(a, a.getString(R.string.favorites));
        label.setPadding(Ui.dp(a, 28), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 8));
        favorites.addView(label);
        int screen = Math.min(a.getResources().getConfiguration().screenWidthDp, 640);
        float scale = a.getResources().getConfiguration().fontScale;
        int columns = Math.max(2, (int) ((screen - 32) / (104 * Math.max(1, scale))));
        for (int i = 0; i < starred.size(); i += columns) {
            LinearLayout line = new LinearLayout(a);
            line.setBaselineAligned(false);
            line.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 8));
            for (int k = 0; k < columns; k++) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
                if (k > 0) p.setMarginStart(Ui.dp(a, 8));
                line.addView(i + k < starred.size() ? tile(starred.get(i + k)) : new android.widget.Space(a), p);
            }
            favorites.addView(line, -1, -2);
        }
    }

    private View tile(Book.Person person) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 12));
        t.setBackground(Ui.tile(a));
        Avatar face = new Avatar(a);
        face.set(person.name, person.thumbnail, Ui.dp(a, 52));
        t.addView(face, Ui.dp(a, 52), Ui.dp(a, 52));
        TextView name = Ui.text(a, person.name, 14, R.color.text);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Ui.dp(a, 8);
        t.addView(name, p);
        t.setClickable(true);
        t.setFocusable(true);
        t.setContentDescription(a.getString(R.string.call_who, person.name));
        t.setOnClickListener(v -> call(a, person));
        t.setOnLongClickListener(v -> {
            numbers(a, person);
            return true;
        });
        return t;
    }

    static void call(MainActivity a, Book.Person p) {
        String only = p.only();
        if (only != null) Dial.call(a, only);
        else numbers(a, p);
    }

    /** Every number of a person, the default one first, plus the way to their card. */
    static void numbers(MainActivity a, Book.Person p) {
        Sheet s = new Sheet(a, p.name);
        for (Book.Number n : p.numbers) {
            String second = n.main && p.numbers.size() > 1 ? (n.label + " · " + a.getString(R.string.default_number)) : n.label;
            s.row(R.drawable.ic_call, Numbers.format(n.number, Numbers.country(a)), second, () -> Dial.call(a, n.number));
        }
        if (p.numbers.size() == 1) {
            String only = p.numbers.get(0).number;
            s.row(R.drawable.ic_message, a.getString(R.string.send_message), null, () -> Dial.message(a, only));
        }
        if (Dial.sims(a).size() > 1 && p.only() != null) {
            s.row(R.drawable.ic_call, a.getString(R.string.call_with), null, () -> Dial.choose(a, p.only()));
        }
        s.row(R.drawable.ic_person, a.getString(R.string.open_contact), null, () -> view(a, p));
        a.show(s);
    }

    private static void view(Context c, Book.Person p) {
        Uri u = ContactsContract.Contacts.getLookupUri(p.id, p.key);
        Dial.start(c, new Intent(Intent.ACTION_VIEW, u));
    }

    /** A letter in the margin, a face and a name. Touched, it calls; the button shows the rest. */
    private final class Row extends LinearLayout {
        private final TextView letter, name;
        private final Avatar face;
        private Book.Person person;

        Row(Context c) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(Ui.dp(c, 60));
            setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4));
            setBackground(Ui.round(c, 0, 14));
            letter = Ui.label(c, "");
            letter.setGravity(Gravity.CENTER);
            addView(letter, Ui.dp(c, 32), -2);
            face = new Avatar(c);
            addView(face, Ui.dp(c, 40), Ui.dp(c, 40));
            name = Ui.body(c, "");
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams p = new LayoutParams(0, -2, 1);
            p.setMarginStart(Ui.dp(c, 12));
            addView(name, p);
            addView(Ui.iconButton(c, R.drawable.b_info, c.getString(R.string.details), false, v -> numbers(a, person)));
            setOnClickListener(v -> call(a, person));
        }

        void bind(Book.Person p, String initial) {
            person = p;
            letter.setText(initial == null ? "" : initial);
            face.set(p.name, p.thumbnail, Ui.dp(a, 40));
            name.setText(p.name);
        }
    }
}
