package ar.fran.bloody.mail;

import android.accounts.AccountManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/**
 * Adding an account, a step at a time for someone who has never heard of an app password; and changing one that is
 * already there.
 */
public final class AccountActivity extends Screen {
    private static final int CHOOSE = 1, NOTIFY = 2;
    private static final int START = 0, GOOGLE = 1, OTHER = 2, DONE = 3, EDIT = 4;
    private static final String PASSWORDS = "https://myaccount.google.com/apppasswords";
    private static final String TWO_STEP = "https://myaccount.google.com/signinoptions/two-step-verification";
    private static final int[] COLORS = {0xFFC8202C, 0xFF1F6FEB, 0xFF12805C, 0xFFB35C00, 0xFF7A3FB5, 0xFF00809D};

    private int step = START;
    private long id;
    private Account account;
    private String address = "", error;
    private boolean typing, servers, workspace, busy, gone, went;
    private String imapHost = "", smtpHost = "", imapPort = "", smtpPort = "";
    private LinearLayout page, barHolder;
    private EditText addressField, password, name, imapField, smtpField, imapPortField, smtpPortField;
    private TextView main;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        id = getIntent().getLongExtra(Notify.ACCOUNT, 0);
        if (id != 0) step = EDIT;
        if (saved != null) {
            step = saved.getInt("step", step);
            id = saved.getLong("id", id);
            address = saved.getString("address", "");
            typing = saved.getBoolean("typing");
            went = saved.getBoolean("went");
            servers = saved.getBoolean("servers");
            workspace = saved.getBoolean("workspace");
            imapHost = saved.getString("imapHost", "");
            smtpHost = saved.getString("smtpHost", "");
            imapPort = saved.getString("imapPort", "");
            smtpPort = saved.getString("smtpPort", "");
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        barHolder = new LinearLayout(this);
        root.addView(barHolder);
        ScrollView scroll = new ScrollView(this);
        scroll.setId(R.id.scroll_account);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), 0, dp(16), dp(24));
        page.setFocusableInTouchMode(true);
        page.setDefaultFocusHighlightEnabled(false);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setColumn(root);
        // An attempt to connect that was going on when the screen was turned is taken up again.
        Attempt going = attempt;
        if (saved != null && going != null && going.number == saved.getInt("attempt")) {
            going.screen = this;
            trying = going;
            busy = true;
        }
        if (step == DONE || step == EDIT) read();
        else show();
        if (trying != null) {
            if (password != null) password.setText(trying.typed);
            if (trying.done) trying.screen.ended(trying);
        }
    }

    @Override protected void onDestroy() {
        if (trying != null && trying.screen == this) trying.screen = null;
        super.onDestroy();
    }

    /** A connection being tried. It outlives the screen that asked for it, and is never written anywhere. */
    private static final class Attempt {
        private static int last;
        final int number = ++last;
        AccountActivity screen;
        boolean done, google, pasted, password;
        String typed, failed;
        Account added;

        void end(Account account, String why) {
            done = true;
            added = account;
            failed = why;
            if (screen != null) screen.ended(this);
        }
    }

    private static Attempt attempt;
    private Attempt trying;

    private Attempt begin(String typed, boolean google) {
        Attempt a = attempt = new Attempt();
        a.screen = this;
        a.typed = typed;
        a.google = google;
        trying = a;
        return a;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        remember();
        out.putInt("step", step);
        if (trying != null) out.putInt("attempt", trying.number);
        out.putLong("id", id);
        out.putString("address", address);
        out.putBoolean("typing", typing);
        out.putBoolean("went", went);
        out.putBoolean("servers", servers);
        out.putBoolean("workspace", workspace);
        out.putString("imapHost", imapHost);
        out.putString("smtpHost", smtpHost);
        out.putString("imapPort", imapPort);
        out.putString("smtpPort", smtpPort);
    }

    /** What was typed, kept while the page is redrawn or the person is in the browser. Never the password. */
    private void remember() {
        if (addressField != null) address = addressField.getText().toString().trim();
        if (imapField != null) {
            imapHost = imapField.getText().toString().trim();
            smtpHost = smtpField.getText().toString().trim();
            imapPort = imapPortField.getText().toString().trim();
            smtpPort = smtpPortField.getText().toString().trim();
        }
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        // Back from the browser, maybe with the password copied.
        if (focus && step == GOOGLE) mainButton();
    }

    @Override protected void onBack() {
        if (busy) return;
        if (step == GOOGLE || step == OTHER) {
            step = START;
            error = null;
            typing = went = false;
            show();
        } else {
            finish();
        }
    }

    @Override protected void onStop() {
        super.onStop();
        if (step == EDIT && account != null && name != null && !gone) {
            String now = name.getText().toString().trim();
            if (now.isEmpty()) now = account.address;
            if (!now.equals(account.name)) {
                account.name = now;
                Mail.save(this, account);
            }
        }
    }

    private void read() {
        load(() -> {
            for (Account a : Mail.accounts(this)) if (a.id == id) return a;
            return null;
        }, a -> {
            account = a;
            if (a == null) finish();
            else show();
        });
    }

    // Drawing

    private void show() {
        remember();
        catchBack(step == GOOGLE || step == OTHER);
        barHolder.removeAllViews();
        int heading = step == EDIT ? R.string.account : step == DONE ? R.string.account_added : R.string.add_account;
        barHolder.addView(Ui.bar(this, getString(heading), v -> {
            if (step == GOOGLE || step == OTHER) onBack();
            else finish();
        }), new LinearLayout.LayoutParams(-1, -2));
        page.removeAllViews();
        addressField = password = name = imapField = smtpField = imapPortField = smtpPortField = null;
        main = null;
        if (step == START) start();
        else if (step == GOOGLE) google();
        else if (step == OTHER) other();
        else if (step == DONE) done();
        else edit();
    }

    private void add(View v, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(top);
        page.addView(v, l);
    }

    private void picture(int icon) {
        ImageView i = Views.icon(this, icon, ar.fran.bloody.R.color.accent, 36);
        i.setBackground(Ui.shape(this, color(ar.fran.bloody.R.color.tint), 999));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(80), dp(80));
        l.gravity = Gravity.CENTER_HORIZONTAL;
        l.topMargin = dp(12);
        l.bottomMargin = dp(8);
        // On a short screen the drawing gives way to what has to be read.
        if (getResources().getConfiguration().screenHeightDp >= 520) page.addView(i, l);
    }

    private TextView centered(String text, int size, int colorRes) {
        TextView t = Ui.text(this, text, size, colorRes);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    private void start() {
        picture(R.drawable.ic_mail);
        add(centered(getString(R.string.which_account), 17, ar.fran.bloody.R.color.text_dim), 8);
        add(Ui.primary(this, getString(R.string.google_account), v -> choose()), 24);
        add(Ui.secondary(this, getString(R.string.another_email), v -> {
            step = OTHER;
            workspace = false;
            show();
        }), 8);
    }

    private void choose() {
        boolean google = false;
        for (android.accounts.AuthenticatorDescription d : AccountManager.get(this).getAuthenticatorTypes()) {
            google |= "com.google".equals(d.type);
        }
        try {
            // A phone without Google services has nothing to choose from: the address is typed.
            if (!google) throw new ActivityNotFoundException();
            startActivityForResult(AccountManager.newChooseAccountIntent(null, null, new String[]{"com.google"}, null,
                    null, null, null), CHOOSE);
        } catch (ActivityNotFoundException e) {
            // No Google services: the address is typed.
            step = GOOGLE;
            address = "";
            show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != CHOOSE) return;
        if (result != RESULT_OK || data == null) return;
        String chosen = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        if (chosen == null) return;
        address = chosen;
        step = GOOGLE;
        error = null;
        typing = went = false;
        addressField = null;
        show();
    }

    private void google() {
        picture(R.drawable.ic_key);
        if (address.isEmpty() || addressField != null) {
            addressField = email();
            add(addressField, 8);
        } else {
            add(centered(address, 17, ar.fran.bloody.R.color.text), 8);
        }
        TextView why = centered(getString(R.string.password_why), 14, ar.fran.bloody.R.color.text_dim);
        add(why, 4);
        LinearLayout steps = Ui.card(this);
        steps.setPadding(dp(16), dp(8), dp(16), dp(8));
        int[] lines = {R.string.step_name, R.string.step_copy, R.string.step_back};
        for (int i = 0; i < lines.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            TextView n = Views.face(this, Integer.toString(i + 1), 28);
            row.addView(n, dp(28), dp(28));
            TextView t = Ui.text(this, getString(lines[i]), 15, ar.fran.bloody.R.color.text);
            t.setPadding(dp(12), 0, 0, 0);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            steps.addView(row);
        }
        add(steps, 16);
        problem();
        main = Ui.primary(this, "", null);
        add(main, 16);
        mainButton();
        if (typing) {
            password = secret();
            password.setHint(R.string.sixteen_letters);
            add(password, 12);
            add(Ui.secondary(this, getString(R.string.connect), v -> connect(password.getText().toString())), 8);
        } else {
            add(link(getString(R.string.type_it), v -> {
                typing = true;
                show();
                password.requestFocus();
            }), 8);
        }
        add(link(getString(R.string.no_option), v -> noOption()), 0);
    }

    private TextView link(String text, View.OnClickListener click) {
        TextView t = Ui.button(this, text, 15, ar.fran.bloody.R.color.accent, 0, null, click);
        t.setPadding(dp(8), dp(8), dp(8), dp(8));
        return t;
    }

    private void problem() {
        if (busy) {
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER);
            line.addView(new ProgressBar(this), dp(28), dp(28));
            TextView t = Ui.detail(this, getString(R.string.connecting));
            t.setPadding(dp(12), 0, 0, 0);
            line.addView(t);
            add(line, 16);
        } else if (error != null) {
            TextView t = Ui.body(this, error);
            t.setTextColor(color(ar.fran.bloody.R.color.danger));
            t.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_alert, ar.fran.bloody.R.color.danger, 20), null,
                    null, null);
            t.setCompoundDrawablePadding(dp(10));
            t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            add(t, 16);
        }
    }

    /** Whether something with words was copied, without reading it. */
    private boolean copied() {
        ClipDescription d = getSystemService(ClipboardManager.class).getPrimaryClipDescription();
        return d != null && d.hasMimeType("text/*");
    }

    private void mainButton() {
        if (main == null) return;
        // Only after the trip to Google: whatever was copied before it is something else.
        boolean paste = went && copied();
        main.setText(paste ? R.string.paste_connect : R.string.create_password);
        main.setEnabled(!busy);
        main.setAlpha(busy ? 0.4f : 1);
        main.setOnClickListener(v -> {
            if (paste) paste();
            else createPassword();
        });
        // Once something is copied, the way back to Google stays at hand.
        LinearLayout holder = (LinearLayout) main.getParent();
        View again = holder.findViewWithTag("again");
        if (paste && again == null) {
            TextView t = link(getString(R.string.open_google_again), v -> createPassword());
            t.setTag("again");
            holder.addView(t, holder.indexOfChild(main) + 1);
        } else if (!paste && again != null) {
            holder.removeView(again);
        }
    }

    private void createPassword() {
        remember();
        if (address.isEmpty()) {
            error = getString(R.string.error_address);
            show();
            return;
        }
        went = true;
        toast(getString(R.string.use_account, address));
        open(new Intent(Intent.ACTION_VIEW, Uri.parse(PASSWORDS + "?authuser=" + Uri.encode(address))));
    }

    /** The only time the clipboard is read: because the person asked for it. */
    private void paste() {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(this);
        String letters = text == null || text.length() > 100 ? "" : text.toString().replaceAll("[\\s\\u00a0]", "");
        if (!letters.matches("[A-Za-z]{16}")) {
            error = getString(R.string.not_the_letters);
            typing = true;
            show();
            return;
        }
        connect(letters, true);
    }

    private void noOption() {
        new Sheet(this, getString(R.string.no_option))
                .text(getString(R.string.no_option_two_step))
                .text(getString(R.string.no_option_work))
                .primary(getString(R.string.turn_on_two_step), () -> open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(TWO_STEP + (address.isEmpty() ? "" : "?authuser=" + Uri.encode(address))))))
                .show();
    }

    private EditText email() {
        EditText e = Ui.field(new EditText(this));
        e.setHint(R.string.email_address);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        e.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setSaveEnabled(false);
        e.setText(address);
        return e;
    }

    private EditText secret() {
        EditText e = Ui.field(new EditText(this));
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setTypeface(Ui.regular(this));
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setOnEditorActionListener((v, action, key) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            if (step == EDIT) newPassword();
            else connect(e.getText().toString());
            return true;
        });
        return e;
    }

    private void other() {
        addressField = email();
        add(addressField, 8);
        password = secret();
        password.setHint(R.string.password);
        add(password, 8);
        if (workspace) {
            LinearLayout r = Ui.row(this, 0, getString(R.string.workspace), getString(R.string.workspace_why), null);
            r.setBackground(Ui.control(this, 14));
            r.setClickable(true);
            r.setFocusable(true);
            r.setOnClickListener(v -> {
                remember();
                step = GOOGLE;
                error = null;
                addressField = null;
                show();
            });
            add(r, 12);
        }
        if (servers) {
            add(Ui.label(this, getString(R.string.servers)), 20);
            imapField = host(R.string.imap_host, imapHost);
            add(imapField, 8);
            imapPortField = port(R.string.imap_port, imapPort, "993");
            add(imapPortField, 8);
            smtpField = host(R.string.smtp_host, smtpHost);
            add(smtpField, 8);
            smtpPortField = port(R.string.smtp_port, smtpPort, "465");
            add(smtpPortField, 8);
        }
        problem();
        main = Ui.primary(this, getString(R.string.connect), v -> connect(password.getText().toString()));
        main.setEnabled(!busy);
        main.setAlpha(busy ? 0.4f : 1);
        add(main, 16);
    }

    private EditText host(int hint, String value) {
        EditText e = email();
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setText(value);
        return e;
    }

    private EditText port(int hint, String value, String usual) {
        EditText e = host(hint, value.isEmpty() ? usual : value);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        return e;
    }

    private static int number(String s) {
        return s.matches("[0-9]{1,5}") && Integer.parseInt(s) < 65536 ? Integer.parseInt(s) : 0;
    }

    private void connect(String secret) { connect(secret, false); }

    private void connect(String secret, boolean pasted) {
        if (busy) return;
        remember();
        if (address.isEmpty() || secret.trim().isEmpty()) {
            error = getString(address.isEmpty() ? R.string.error_address : R.string.no_password);
            show();
            return;
        }
        busy = true;
        error = null;
        hideKeyboard();
        String kept = password == null ? "" : password.getText().toString();
        show();
        if (password != null) password.setText(kept);
        boolean google = step == GOOGLE;
        Attempt a = begin(kept, google);
        a.pasted = pasted;
        // A work account of Google has its own domain, and its mail is still Google's.
        String imap = google ? "imap.gmail.com" : imapHost, smtp = google ? "smtp.gmail.com" : smtpHost;
        ClipboardManager clipboard = getApplicationContext().getSystemService(ClipboardManager.class);
        Mail.add(this, address, secret, imap, google ? 993 : number(imapPort), smtp, google ? 465 : number(smtpPort),
                (added, failed) -> {
                    // Only what our own button took from it is taken away.
                    if (added != null && a.pasted) clear(clipboard);
                    a.end(added, failed);
                });
    }

    /** The attempt is over, and this is the screen that is there to say how. */
    private void ended(Attempt a) {
        attempt = null;
        trying = null;
        busy = false;
        Account added = a.added;
        String failed = a.failed;
        if (a.password) {
            error = failed;
            if (added != null) toast(getString(R.string.connected, added.address));
            read();
            return;
        }
        if (added != null) {
            id = added.id;
            account = added;
            step = DONE;
            error = null;
            show();
            askNotices();
            return;
        }
        boolean google = a.google;
        error = failed;
        if (!google && (failed.equals(getString(R.string.error_host))
                || failed.equals(getString(R.string.error_network))
                || failed.equals(getString(R.string.error_secure)))) {
            servers = true;
            workspace = true;
            if (imapHost.isEmpty()) imapHost = Mail.guess(address).imapHost;
            if (smtpHost.isEmpty()) smtpHost = Mail.guess(address).smtpHost;
            imapField = null;
        }
        if (google) {
            error = failed + "\n\n" + getString(R.string.google_hints);
            typing = true;
        }
        show();
        if (password != null) password.setText(a.typed);
    }

    private static void clear(ClipboardManager c) {
        if (Build.VERSION.SDK_INT >= 28) c.clearPrimaryClip();
        else c.setPrimaryClip(ClipData.newPlainText("", ""));
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private void askNotices() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, NOTIFY);
        }
    }

    /** One line for each of the four ways of being told. */
    private void notices() {
        String[] names = getResources().getStringArray(R.array.notices);
        String[] why = getResources().getStringArray(R.array.notices_why);
        add(Ui.label(this, getString(R.string.new_mail_notices)), 20);
        LinearLayout card = Ui.card(this);
        for (int i = 0; i < names.length; i++) {
            int k = i;
            boolean on = account.notice == i;
            LinearLayout r = Ui.row(this, 0, names[i], why[i], null);
            ImageView mark = new ImageView(this);
            if (on) mark.setImageDrawable(Ui.icon(this, ar.fran.bloody.R.drawable.b_check, ar.fran.bloody.R.color.accent, 24));
            r.addView(mark, dp(24), dp(24));
            r.setBackground(on ? Ui.chosen(this, 14) : Ui.round(this, 0, 14));
            r.setSelected(on);
            r.setClickable(true);
            r.setFocusable(true);
            r.setOnClickListener(v -> {
                if (account.notice == k) return;
                account.notice = k;
                Mail.save(this, account);
                show();
                if (k == Account.INSTANT) askBattery();
            });
            card.addView(r);
        }
        add(card, 8);
    }

    private void askBattery() {
        // The choice is saved on another thread; what it asks for is known here.
        if (getSharedPreferences("settings", 0).getBoolean("askedBattery", false)
                || getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) return;
        new Sheet(this, getString(R.string.battery_title)).text(getString(R.string.battery_why))
                .primary(getString(R.string.allow), () -> Mail.askBattery(this)).show();
    }

    private void done() {
        picture(ar.fran.bloody.R.drawable.b_check);
        add(centered(getString(R.string.connected, account.address), 17, ar.fran.bloody.R.color.text), 8);
        notices();
        add(Ui.primary(this, getString(R.string.done), v -> finish()), 24);
        add(Ui.secondary(this, getString(R.string.add_another), v -> {
            step = START;
            id = 0;
            account = null;
            address = "";
            typing = servers = workspace = went = false;
            imapHost = smtpHost = imapPort = smtpPort = "";
            show();
        }), 8);
    }

    private void edit() {
        add(centered(account.address, 17, ar.fran.bloody.R.color.text_dim), 4);
        if (account.error != null) {
            LinearLayout card = Ui.card(this);
            card.setPadding(dp(16), dp(14), dp(16), dp(16));
            TextView t = Ui.body(this, account.error);
            t.setTextColor(color(ar.fran.bloody.R.color.danger));
            card.addView(t);
            password = secret();
            password.setHint(R.string.new_password);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
            l.topMargin = dp(12);
            card.addView(password, l);
            l = new LinearLayout.LayoutParams(-1, -2);
            l.topMargin = dp(8);
            card.addView(Ui.primary(this, getString(R.string.connect), v -> newPassword()), l);
            if (account.gmail) {
                card.addView(link(getString(R.string.create_password), v -> {
                    address = account.address;
                    open(new Intent(Intent.ACTION_VIEW, Uri.parse(PASSWORDS + "?authuser=" + Uri.encode(address))));
                }));
            }
            add(card, 16);
            if (error != null || busy) problem();
        }
        TextView label = Ui.label(this, getString(R.string.name));
        add(label, 20);
        name = Ui.field(new EditText(this));
        name.setId(View.generateViewId());
        label.setLabelFor(name.getId());
        name.setSingleLine();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        name.setText(account.name.equals(account.address) ? "" : account.name);
        name.setHint(account.address);
        name.setSaveEnabled(false);
        add(name, 8);
        add(Ui.label(this, getString(R.string.color)), 20);
        LinearLayout colors = new LinearLayout(this);
        String[] colorNames = getResources().getStringArray(R.array.colors);
        for (int i = 0; i < COLORS.length; i++) {
            int c = COLORS[i];
            ImageView v = new ImageView(this);
            v.setImageDrawable(c == account.color ? Views.ring(this, c) : Views.dot(this, c, 28));
            v.setScaleType(ImageView.ScaleType.CENTER);
            if (c == account.color) {
                v.setScaleType(ImageView.ScaleType.FIT_CENTER);
                v.setPadding(dp(5), dp(5), dp(5), dp(5));
            }
            v.setContentDescription(colorNames[i]);
            v.setSelected(c == account.color);
            v.setClickable(true);
            v.setFocusable(true);
            v.setOnClickListener(x -> {
                if (name != null) account.name = name.getText().toString().trim().isEmpty() ? account.address
                        : name.getText().toString().trim();
                account.color = c;
                Mail.save(this, account);
                show();
            });
            colors.addView(v, new LinearLayout.LayoutParams(0, dp(48), 1));
        }
        add(colors, 8);
        notices();
        if (account.gmail) {
            LinearLayout r = Ui.row(this, 0, getString(R.string.all_notices), getString(R.string.all_notices_why), null);
            android.widget.Switch s = new android.widget.Switch(this);
            s.setChecked(account.allNotices);
            s.setClickable(false);
            s.setFocusable(false);
            r.addView(s);
            r.setBackground(Ui.control(this, 14));
            r.setClickable(true);
            r.setFocusable(true);
            r.setContentDescription(getString(R.string.all_notices) + ". "
                    + getString(account.allNotices ? R.string.on : R.string.off));
            r.setOnClickListener(v -> {
                account.allNotices = !account.allNotices;
                Mail.save(this, account);
                show();
            });
            add(r, 12);
        }
        TextView remove = Ui.secondary(this, getString(R.string.remove_account), v ->
                guard(new Sheet(this, getString(R.string.remove_ask, account.address)).text(getString(R.string.remove_why))
                        .primary(getString(R.string.remove_account), () -> {
                            gone = true;
                            Mail.remove(this, account.id);
                            finish();
                        })));
        remove.setTextColor(color(ar.fran.bloody.R.color.danger));
        Views.picture(remove, ar.fran.bloody.R.drawable.b_delete, ar.fran.bloody.R.color.danger);
        add(remove, 32);
    }

    private void newPassword() {
        String typed = password.getText().toString();
        if (busy || typed.trim().isEmpty()) return;
        busy = true;
        error = null;
        hideKeyboard();
        show();
        Attempt a = begin(typed, false);
        a.password = true;
        Mail.password(this, account.id, typed, a::end);
    }
}
