package ar.fran.bloody.phone;

import android.Manifest;
import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Recents, contacts and keypad. Watches the providers only while it is on screen. */
public final class MainActivity extends BloodyActivity {
    static final int RECENTS = 0, CONTACTS = 1, KEYPAD = 2;
    private static final int ROLE = 1, PERMISSION = 2;

    /** One of the three screens. */
    abstract static class Page {
        /** Built the first time it is shown. */
        abstract View view();
        /** The data may have changed, or the page has just come into sight. */
        abstract void refresh();
        void contacts(Book book) {}
    }

    private final Page[] pages = new Page[3];
    private int tab = -1;
    private FrameLayout content;
    private LinearLayout bar, notices, tabs;
    Book book;
    private boolean readingBook, started;
    /** The contacts may have changed since they were read. */
    private boolean bookStale;
    private int generation;
    private Sheet sheet;
    private ContentObserver observer;
    private final Runnable changed = () -> {
        History.forget();
        reload();
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        bar = column();
        root.addView(bar, -1, -2);
        notices = column();
        root.addView(notices, new LinearLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels, dp(640)), -2));
        ((LinearLayout.LayoutParams) notices.getLayoutParams()).gravity = android.view.Gravity.CENTER_HORIZONTAL;
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        tabs = Ui.tabs(this, new int[] {R.drawable.b_history, R.drawable.ic_person, R.drawable.ic_keypad},
                new CharSequence[] {getText(R.string.tab_recents), getText(R.string.tab_contacts), getText(R.string.tab_keypad)},
                0, this::open);
        root.addView(tabs, -1, -2);
        setScreen(root);
        int first = saved != null ? saved.getInt("tab") : RECENTS;
        open(first);
        if (saved != null) keypad().restore(saved.getString("number", ""));
        else take(getIntent(), true);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        take(i, true);
    }

    /** What we were opened for. */
    private void take(Intent i, boolean fresh) {
        if (i == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        String action = i.getAction();
        Uri data = i.getData();
        if ("vnd.android.cursor.dir/calls".equals(i.getType())) {
            open(RECENTS);
        } else if (data != null && "tel".equals(data.getScheme())) {
            // Only written: the person presses call.
            open(KEYPAD);
            keypad().paste(data.getSchemeSpecificPart());
        } else if (Intent.ACTION_DIAL.equals(action)) {
            open(KEYPAD);
        } else if (Intent.ACTION_MAIN.equals(action) && fresh && PhoneService.busy()) {
            // Opening the app during a call leads back to it.
            startActivity(new Intent(this, CallActivity.class));
        }
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        observer = new ContentObserver(Bg.main) {
            @Override public void onChange(boolean self) {
                // Several changes in a row are read once.
                Bg.main.removeCallbacks(changed);
                Bg.main.postDelayed(changed, 300);
            }
        };
        watch(CallLog.Calls.CONTENT_URI);
        watch(ContactsContract.AUTHORITY_URI);
        PhoneService.listener = this::banners;
        banners();
        History.forget();
        reload();
    }

    private void watch(Uri u) {
        try {
            getContentResolver().registerContentObserver(u, true, observer);
        } catch (SecurityException ignored) { /* no access yet: read again when it is given */ }
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        getContentResolver().unregisterContentObserver(observer);
        Bg.main.removeCallbacks(changed);
        PhoneService.listener = null;
        if (pages[KEYPAD] != null) keypad().release();
    }

    @Override protected void onDestroy() {
        if (sheet != null) sheet.dismiss();
        super.onDestroy();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            book = null;
            Avatar.drop();
            for (Page p : pages) if (p != null) p.contacts(null);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putString("number", pages[KEYPAD] == null ? "" : keypad().number());
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private KeypadPage keypad() {
        if (pages[KEYPAD] == null) pages[KEYPAD] = new KeypadPage(this);
        return (KeypadPage) pages[KEYPAD];
    }

    private Page page(int i) {
        if (pages[i] == null) pages[i] = i == RECENTS ? new RecentsPage(this) : i == CONTACTS ? new ContactsPage(this) : new KeypadPage(this);
        return pages[i];
    }

    void open(int next) {
        if (next == tab) return;
        tab = next;
        Ui.tab(tabs, next);
        Page p = page(next);
        content.removeAllViews();
        View v = p.view();
        content.addView(v, new FrameLayout.LayoutParams(-1, -1));
        header();
        banners();
        p.contacts(book);
        if (started) {
            // Recents does not need the whole contact list, so it is read on the way to the other two.
            if (tab != RECENTS && (bookStale || book == null)) readBook();
            p.refresh();
        }
    }

    private void header() {
        bar.removeAllViews();
        // The keypad needs all the height it can get.
        if (tab == KEYPAD) return;
        View more = tab == RECENTS ? Ui.iconButton(this, R.drawable.b_more, getString(R.string.b_more), false, v -> more())
                : Ui.iconButton(this, R.drawable.ic_person_add, getString(R.string.new_contact), false, v -> newContact(""));
        bar.addView(Ui.bar(this, getString(tab == RECENTS ? R.string.tab_recents : R.string.tab_contacts), null, more,
                Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false, v -> Ui.about(this))));
    }

    /** Reads again what the page in sight shows, and the contacts it needs. */
    void reload() {
        if (!started) return;
        bookStale = true;
        if (tab != RECENTS) readBook();
        pages[tab].refresh();
    }

    private void readBook() {
        int asked = ++generation;
        if (!Dial.has(this, Manifest.permission.READ_CONTACTS)) return;
        if (readingBook) return;
        readingBook = true;
        bookStale = false;
        android.content.Context app = getApplicationContext();
        Bg.run(() -> {
            Book b = Book.load(app);
            Bg.main.post(() -> {
                readingBook = false;
                if (isDestroyed() || !started) return;
                book = b;
                for (Page p : pages) if (p != null) p.contacts(b);
                // They changed while being read.
                if (asked != generation) readBook();
            });
        });
    }

    // What has to be set right, and the way back to a call

    private void banners() {
        notices.removeAllViews();
        if (PhoneService.busy()) {
            LinearLayout back = Ui.row(this, R.drawable.ic_call, getString(R.string.return_call), null,
                    v -> startActivity(new Intent(this, CallActivity.class)));
            back.setBackground(Ui.chosen(this, 14));
            notices.addView(back, spaced());
        }
        if (tab == KEYPAD) return;
        if (!Dial.isDefault(this)) {
            LinearLayout card = Ui.card(this);
            card.setPadding(dp(16), dp(16), dp(16), dp(16));
            TextView title = Ui.body(this, getString(R.string.make_default));
            title.setTypeface(Ui.strong(this));
            card.addView(title);
            card.addView(Ui.detail(this, getString(R.string.make_default_why)));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(12);
            card.addView(Ui.primary(this, getString(R.string.set_default), v -> askRole()), p);
            notices.addView(card, spaced());
            return;
        }
        fixes();
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), 0, dp(16), dp(12));
        return p;
    }

    private void fix(int sentence, Intent settings) {
        LinearLayout r = Ui.row(this, R.drawable.ic_warning, getString(sentence), getString(R.string.fix),
                v -> Dial.start(this, settings));
        r.setBackground(Ui.tile(this));
        notices.addView(r, spaced());
    }

    /** One small line: a tap opens the settings, and Hide puts it away for good. */
    private void smallNotice(Intent settings, SharedPreferences hidden) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView what = Ui.text(this, getString(R.string.no_backup_dialer), 12, R.color.text_dim);
        Ui.fit(what, 12);
        what.setGravity(android.view.Gravity.CENTER_VERTICAL);
        what.setContentDescription(getString(R.string.fix_system_dialer));
        what.setBackground(Ui.round(this, 0, 10));
        what.setOnClickListener(v -> Dial.start(this, settings));
        line.addView(what, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView hide = Ui.text(this, getString(R.string.hide), 12, R.color.text);
        hide.setTypeface(Ui.strong(this));
        hide.setGravity(android.view.Gravity.CENTER);
        hide.setPadding(dp(12), 0, dp(12), 0);
        hide.setMinWidth(dp(48));
        hide.setBackground(Ui.round(this, 0, 10));
        hide.setOnClickListener(v -> {
            hidden.edit().putBoolean("system_dialer", true).apply();
            notices.removeView(line);
        });
        line.addView(hide, new LinearLayout.LayoutParams(-2, dp(48)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), -dp(8), dp(4), 0);
        notices.addView(line, p);
    }

    /** Things that would make a call go unnoticed. */
    private void fixes() {
        Intent app = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        NotificationManager n = Notices.manager(this);
        android.app.NotificationChannel incoming = n.getNotificationChannel("incoming");
        if (!n.areNotificationsEnabled() || incoming != null && incoming.getImportance() == NotificationManager.IMPORTANCE_NONE) {
            fix(R.string.fix_notifications, app);
        }
        if (Build.VERSION.SDK_INT >= 34 && !n.canUseFullScreenIntent()) {
            fix(R.string.fix_fullscreen, new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName())));
        }
        try {
            String system = getSystemService(TelecomManager.class).getSystemDialerPackage();
            if (system != null) {
                ApplicationInfo a = getPackageManager().getApplicationInfo(system, 0);
                SharedPreferences hidden = getSharedPreferences("hidden", MODE_PRIVATE);
                if (a.enabled) {
                    // Turned off again later, it is worth saying again.
                    if (hidden.contains("system_dialer")) hidden.edit().clear().apply();
                } else if (!hidden.getBoolean("system_dialer", false)) {
                    smallNotice(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + system)), hidden);
                }
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { /* nothing to check */ }
    }

    // Access

    private void askRole() {
        RoleManager r = getSystemService(RoleManager.class);
        if (r == null || !r.isRoleAvailable(RoleManager.ROLE_DIALER)) return;
        try {
            startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_DIALER), ROLE);
        } catch (RuntimeException e) {
            Dial.start(this, new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        }
    }

    void ask(String... permissions) {
        List<String> missing = new ArrayList<>();
        for (String p : permissions) if (!Dial.has(this, p)) missing.add(p);
        if (missing.isEmpty()) return;
        // After two refusals the system no longer asks: its settings are the only way.
        boolean never = getSharedPreferences("asked", MODE_PRIVATE).getBoolean(missing.get(0), false)
                && !shouldShowRequestPermissionRationale(missing.get(0));
        if (never) {
            Dial.start(this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            return;
        }
        getSharedPreferences("asked", MODE_PRIVATE).edit().putBoolean(missing.get(0), true).apply();
        requestPermissions(missing.toArray(new String[0]), PERMISSION);
    }

    private void again() {
        // Registered without access, they did not take.
        getContentResolver().unregisterContentObserver(observer);
        watch(CallLog.Calls.CONTENT_URI);
        watch(ContactsContract.AUTHORITY_URI);
        banners();
        reload();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != ROLE || !Dial.isDefault(this)) return;
        if (Build.VERSION.SDK_INT >= 33) ask(Manifest.permission.POST_NOTIFICATIONS);
        banners();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (started) again();
    }

    @Override protected void onResume() {
        super.onResume();
        banners();
    }

    // Menus

    /** Replaces the sheet that is open, if any. */
    void show(Sheet next) {
        if (sheet != null) sheet.dismiss();
        sheet = next;
        next.show();
    }

    private void more() {
        Sheet s = new Sheet(this, getString(R.string.tab_recents));
        if (Blocked.available(this)) s.row(R.drawable.ic_block, getString(R.string.blocked_numbers), null, () -> Blocked.list(this));
        s.danger(R.drawable.b_delete, getString(R.string.clear_history), () -> show(
                new Sheet(this, getString(R.string.clear_history)).text(getString(R.string.clear_history_ask))
                        .primary(getString(R.string.delete), () -> {
                            android.content.Context app = getApplicationContext();
                            Bg.run(() -> History.clear(app));
                        })));
        show(s);
    }

    void newContact(String number) {
        Intent i = number.isEmpty() ? new Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                // Lets pick a contact to add the number to, or make a new one. The system's editor keeps every field.
                : new Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                        .putExtra(ContactsContract.Intents.Insert.PHONE, number);
        Dial.start(this, i);
    }

    /** A keyboard can dial too. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (tab == KEYPAD && keypad().key(e)) return true;
        return super.dispatchKeyEvent(e);
    }
}
