package ar.fran.bloody.messages;

import android.Manifest;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Who to write to: a contact or a typed number; several make a group. */
public final class NewActivity extends Screen {
    private static final class Pick {
        String name, number;
        Store.Contact contact;
    }

    private final ArrayList<String> chosen = new ArrayList<>(), names = new ArrayList<>();
    private List<Pick> found = new ArrayList<>();
    private EditText field;
    private LinearLayout chips;
    private View chipScroll;
    private TextView go;
    private LinearLayout access;
    private ListView list;
    private int generation;

    private int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            chosen.addAll(saved.getStringArrayList("to"));
            names.addAll(saved.getStringArrayList("names"));
        }
        setScreen(Views.column(this, build()));
        chips();
        field.requestFocus();
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList("to", chosen);
        out.putStringArrayList("names", names);
    }

    private View build() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(Ui.bar(this, getString(R.string.new_message), v -> finish()), -1, -2);

        field = Ui.field(new EditText(this));
        field.setHint(R.string.to_hint);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { later(); }
        });
        field.setOnEditorActionListener((v, action, event) -> {
            String typed = typed();
            if (typed != null) pick(typed, typed);
            return true;
        });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(dp(16), 0, dp(16), dp(8));
        column.addView(field, l);

        chips = new LinearLayout(this);
        chips.setPadding(dp(16), 0, dp(8), dp(8));
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(chips);
        chipScroll = scroll;
        column.addView(scroll, -1, -2);

        access = Ui.card(this);
        access.setPadding(dp(16), dp(12), dp(16), dp(16));
        access.addView(Ui.detail(this, getString(R.string.contacts_why)));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(-1, -2);
        a.topMargin = dp(12);
        access.addView(Ui.secondary(this, getString(R.string.allow_contacts),
                v -> requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 1)), a);
        a = new LinearLayout.LayoutParams(-1, -2);
        a.setMargins(dp(16), 0, dp(16), dp(8));
        column.addView(access, a);

        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(adapter);
        column.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        go = Ui.primary(this, getString(R.string.write_message), v -> open(chosen));
        l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(dp(16), dp(8), dp(16), dp(12));
        column.addView(go, l);
        return column;
    }

    /** What is in the box, when it is a number or an address by itself. */
    private String typed() {
        String s = field.getText().toString().trim();
        if (s.matches("[+*#]?[0-9 ().*#-]{2,}") && s.matches(".*[0-9].*")) return s;
        return s.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") ? s : null;
    }

    private void chips() {
        chips.removeAllViews();
        for (int i = 0; i < chosen.size(); i++) {
            int k = i;
            TextView chip = Ui.button(this, names.get(i), 15, ar.fran.bloody.R.color.accent, 0,
                    getString(R.string.remove_person, names.get(i)), v -> {
                        chosen.remove(k);
                        names.remove(k);
                        chips();
                    });
            chip.setBackground(Ui.chosen(this, 999));
            chip.setPadding(dp(16), 0, dp(12), 0);
            chip.setCompoundDrawablesRelative(null, null, Ui.icon(this, ar.fran.bloody.R.drawable.b_close,
                    ar.fran.bloody.R.color.accent, 16), null);
            chip.setCompoundDrawablePadding(dp(8));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
            l.setMarginEnd(dp(8));
            chips.addView(chip, l);
        }
        chipScroll.setVisibility(chosen.isEmpty() ? View.GONE : View.VISIBLE);
        go.setVisibility(chosen.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void add(String number, String name) {
        if (!chosen.contains(number)) {
            chosen.add(number);
            names.add(name);
        }
        field.setText("");
        chips();
    }

    /** With nobody chosen yet, a tap goes straight to the conversation. */
    private void pick(String number, String name) {
        if (chosen.isEmpty()) open(java.util.Collections.singletonList(number));
        else add(number, name);
    }

    private void open(List<String> to) {
        Intent from = getIntent();
        Intent i = new Intent(this, ThreadActivity.class).putExtra(ThreadActivity.TO, to.toArray(new String[0]));
        i.putExtra(ThreadActivity.TEXT, from.getStringExtra(ThreadActivity.TEXT));
        ArrayList<Uri> attachments = from.getParcelableArrayListExtra(ThreadActivity.ATTACHMENTS);
        if (attachments != null && !attachments.isEmpty()) {
            i.putParcelableArrayListExtra(ThreadActivity.ATTACHMENTS, attachments);
            i.setClipData(from.getClipData());
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(i);
        finish();
    }

    @Override void reload() {
        boolean allowed = Store.can(this, Manifest.permission.READ_CONTACTS);
        access.setVisibility(allowed ? View.GONE : View.VISIBLE);
        String wanted = field.getText().toString().trim(), typed = typed();
        int mine = ++generation;
        Io.load(this, () -> {
            List<Pick> all = new ArrayList<>();
            if (typed != null) {
                Pick p = new Pick();
                p.number = typed;
                all.add(p);
            }
            if (!allowed) return all;
            Uri uri = wanted.isEmpty() ? Phone.CONTENT_URI : Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(wanted));
            uri = uri.buildUpon().appendQueryParameter(ContactsContract.LIMIT_PARAM_KEY, "100")
                    .appendQueryParameter(ContactsContract.REMOVE_DUPLICATE_ENTRIES, "true").build();
            try (Cursor q = Store.query(this, uri, new String[]{Phone.DISPLAY_NAME, Phone.NUMBER, Phone.PHOTO_THUMBNAIL_URI,
                    Phone.CONTACT_ID}, null, null, Phone.SORT_KEY_PRIMARY)) {
                while (q != null && q.moveToNext()) {
                    Pick p = new Pick();
                    p.name = q.getString(0);
                    p.number = q.getString(1);
                    p.contact = new Store.Contact(p.name, q.getString(2),
                            ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, q.getLong(3)));
                    if (p.number != null) all.add(p);
                }
            }
            return all;
        }, all -> {
            if (mine != generation) return;
            found = all;
            adapter.notifyDataSetChanged();
        });
    }

    private static final class Holder {
        Views.Avatar face;
        TextView name, number;
        ImageView more;
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return found.size(); }

        @Override public Object getItem(int i) { return found.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) old = newRow();
            Holder h = (Holder) old.getTag();
            Pick p = found.get(i);
            String name = p.name != null ? p.name : getString(R.string.send_to, p.number);
            h.face.show(NewActivity.this, p.name, p.contact, false);
            h.name.setText(name);
            h.number.setText(p.name != null ? p.number : null);
            h.number.setVisibility(p.name != null ? View.VISIBLE : View.GONE);
            old.setOnClickListener(v -> pick(p.number, p.name != null ? p.name : p.number));
            h.more.setContentDescription(getString(R.string.add_to_group, p.name != null ? p.name : p.number));
            h.more.setOnClickListener(v -> add(p.number, p.name != null ? p.name : p.number));
            return old;
        }
    };

    private View newRow() {
        Holder h = new Holder();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(68));
        row.setPadding(dp(16), dp(8), dp(8), dp(8));
        row.setBackground(Ui.round(this, 0, 14));
        row.setTag(h);
        h.face = new Views.Avatar(this);
        row.addView(h.face, dp(44), dp(44));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        h.name = Ui.body(this, "");
        h.name.setMaxLines(2);
        h.name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(h.name);
        h.number = Ui.detail(this, "");
        texts.addView(h.number);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
        l.setMarginStart(dp(14));
        row.addView(texts, l);
        h.more = Ui.iconButton(this, ar.fran.bloody.R.drawable.b_add, "", false, null);
        h.more.setImageDrawable(Ui.icon(this, ar.fran.bloody.R.drawable.b_add, ar.fran.bloody.R.color.text_dim, 24));
        h.more.setFocusable(false);
        row.addView(h.more, dp(48), dp(48));
        return row;
    }
}
