package ar.fran.bloody.scanner;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/**
 * What a code says, shown before anything is done with it. Nothing is opened, joined, called or sent by itself, and
 * nothing is kept.
 */
public final class ResultActivity extends BloodyActivity {
    static final String TEXT = "text", FORMAT = "format";

    private String text;
    private Core.Meaning meaning;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        text = getIntent().getStringExtra(TEXT);
        if (text == null) {
            finish();
            return;
        }
        meaning = Core.meaning(getIntent().getIntExtra(FORMAT, 0), text);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.bar(this, getString(R.string.result), v -> finish()));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        Screen.pad(body, 12, 4);
        body.addView(what());
        fields(body);
        actions(body);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setScreen(Screen.centered(root, 560));
    }

    private static final int[][] KINDS = {
            {R.string.kind_text, R.drawable.ic_text}, {R.string.kind_link, R.drawable.ic_link},
            {R.string.kind_wifi, R.drawable.ic_wifi}, {R.string.kind_contact, R.drawable.ic_person},
            {R.string.kind_phone, R.drawable.ic_phone}, {R.string.kind_sms, R.drawable.ic_message},
            {R.string.kind_email, R.drawable.ic_mail}, {R.string.kind_place, R.drawable.ic_place},
            {R.string.kind_product, R.drawable.ic_product}};

    private String field(int id) { return meaning.first(id); }

    /** The kind, what matters most of it in large letters, and everything the code says. */
    private View what() {
        int kind = meaning.kind >= 0 && meaning.kind < KINDS.length ? meaning.kind : Core.TEXT;
        LinearLayout card = Ui.card(this);
        Screen.pad(card, 16, 16);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(Ui.icon(this, KINDS[kind][1], R.color.accent, 24));
        head.addView(icon, Screen.margins(this, 24, 24, 0, 0, 10, 0));
        head.addView(Ui.label(this, getString(KINDS[kind][0])), new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(head);
        String large = null;
        if (kind == Core.LINK) large = field(Core.HOST);
        else if (kind == Core.WIFI) large = field(Core.SSID);
        else if (kind == Core.CONTACT) large = field(Core.NAME);
        else if (kind == Core.PHONE || kind == Core.SMS) large = field(Core.NUMBER);
        else if (kind == Core.EMAIL) large = field(Core.MAIL);
        if (large != null && !large.isEmpty()) {
            TextView t = Ui.title(this, large);
            t.setTextIsSelectable(true);
            card.addView(t, Screen.margins(this, -1, -2, 0, 12, 0, 0));
        }
        // All of it, as it is written: nothing is hidden behind a name.
        if (kind == Core.LINK) card.addView(Ui.detail(this, getString(R.string.full_address)), Screen.margins(this, -1, -2, 0, 12, 0, 0));
        TextView all = Ui.body(this, text);
        all.setTextIsSelectable(true);
        if (kind == Core.PRODUCT) {
            all.setTypeface(Ui.mono(this));
            all.setTextSize(24);
        }
        if (kind == Core.WIFI || kind == Core.CONTACT) {
            all.setTextColor(getColor(R.color.text_dim));
            all.setTextSize(14);
        }
        card.addView(all, Screen.margins(this, -1, -2, 0, kind == Core.LINK ? 2 : 12, 0, 0));
        return card;
    }

    private void fields(LinearLayout body) {
        LinearLayout card = Ui.card(this);
        if (meaning.kind == Core.WIFI) {
            line(card, R.string.f_network, field(Core.SSID));
            String password = field(Core.PASSWORD);
            line(card, R.string.f_password, password == null || password.isEmpty() ? getString(R.string.f_open_network) : password);
            line(card, R.string.f_security, field(Core.SECURITY));
            if (field(Core.HIDDEN) != null) line(card, R.string.f_hidden, field(Core.SSID));
        } else {
            for (int i = 0; i < meaning.ids.size(); i++) {
                int label = label(meaning.ids.get(i)[0]);
                if (label != 0) line(card, label, meaning.values.get(i));
            }
        }
        if (card.getChildCount() > 0) body.addView(card, Screen.margins(this, -1, -2, 0, 12, 0, 0));
    }

    private static int label(int id) {
        switch (id) {
            case Core.NAME: return R.string.f_name;
            case Core.NUMBER: return R.string.f_phone;
            case Core.MAIL: return R.string.f_email;
            case Core.COMPANY: return R.string.f_company;
            case Core.ADDRESS: return R.string.f_address;
            case Core.WEB: return R.string.f_web;
            case Core.NOTE: return R.string.f_note;
            case Core.MESSAGE: return R.string.f_message;
            case Core.SUBJECT: return R.string.f_subject;
            default: return 0;
        }
    }

    private void line(LinearLayout card, int label, String value) {
        if (value == null || value.isEmpty()) return;
        LinearLayout row = Ui.row(this, 0, value, getString(label), v -> Ui.copy(this, value));
        row.setContentDescription(getString(label) + ": " + value + ". " + getString(R.string.copy));
        card.addView(row);
    }

    private void actions(LinearLayout body) {
        List<TextView> buttons = new ArrayList<>();
        // Only what the core built from a known shape is ever opened.
        String uri = field(Core.ACTION);
        switch (meaning.kind) {
            case Core.LINK:
                open(buttons, R.string.open_link, Intent.ACTION_VIEW, uri);
                break;
            case Core.WIFI: {
                String password = field(Core.PASSWORD);
                if (password != null && !password.isEmpty()) {
                    buttons.add(Ui.primary(this, getString(R.string.copy_password), v -> Ui.copy(this, password)));
                }
                buttons.add(Ui.secondary(this, getString(R.string.wifi_settings),
                        v -> Screen.start(this, new Intent(Settings.ACTION_WIFI_SETTINGS))));
                break;
            }
            case Core.CONTACT:
                buttons.add(Ui.primary(this, getString(R.string.add_contact), v -> contact()));
                break;
            case Core.PHONE:
                open(buttons, R.string.dial, Intent.ACTION_DIAL, uri);
                break;
            case Core.SMS:
                open(buttons, R.string.write_message, Intent.ACTION_SENDTO, uri);
                break;
            case Core.EMAIL:
                open(buttons, R.string.write_email, Intent.ACTION_SENDTO, uri);
                break;
            case Core.PLACE:
                open(buttons, R.string.show_map, Intent.ACTION_VIEW, uri);
                break;
            default:
        }
        TextView copy = Ui.secondary(this, getString(R.string.copy), v -> Ui.copy(this, text));
        if (buttons.isEmpty()) copy = Ui.primary(this, getString(R.string.copy), v -> Ui.copy(this, text));
        buttons.add(copy);
        buttons.add(Ui.secondary(this, getString(R.string.share), v -> Screen.start(this, Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))));
        boolean first = true;
        for (TextView b : buttons) {
            body.addView(b, Screen.margins(this, -1, -2, 0, first ? 16 : 8, 0, 0));
            first = false;
        }
    }

    private void open(List<TextView> buttons, int label, String action, String uri) {
        if (uri == null || uri.isEmpty()) return;
        buttons.add(Ui.primary(this, getString(label), v -> Screen.start(this, new Intent(action, Uri.parse(uri)))));
    }

    /** Opens the contacts app with the fields filled in; the user saves it or not. */
    private void contact() {
        Intent i = new Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE);
        extra(i, ContactsContract.Intents.Insert.NAME, Core.NAME);
        extra(i, ContactsContract.Intents.Insert.PHONE, Core.NUMBER);
        extra(i, ContactsContract.Intents.Insert.EMAIL, Core.MAIL);
        extra(i, ContactsContract.Intents.Insert.COMPANY, Core.COMPANY);
        extra(i, ContactsContract.Intents.Insert.POSTAL, Core.ADDRESS);
        extra(i, ContactsContract.Intents.Insert.NOTES, Core.NOTE);
        Screen.start(this, i);
    }

    private void extra(Intent i, String key, int id) {
        String v = field(id);
        if (v != null && !v.isEmpty()) i.putExtra(key, v);
    }
}
