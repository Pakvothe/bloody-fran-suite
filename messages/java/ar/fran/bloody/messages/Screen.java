package ar.fran.bloody.messages;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.Uri;
import android.provider.ContactsContract;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import java.util.ArrayList;
import java.util.List;

/**
 * What the screens share: the role of SMS app, watching the provider only while on screen, and the things done with a
 * conversation.
 */
abstract class Screen extends BloodyActivity {
    private static final int ROLE = 100, ASKED = 101;
    private boolean started;
    private final Runnable changed = this::reload;
    private final ContentObserver messages = new ContentObserver(Io.MAIN) {
        @Override public void onChange(boolean self) { later(); }
    };
    private final ContentObserver contacts = new ContentObserver(Io.MAIN) {
        @Override public void onChange(boolean self) {
            Store.forgetContacts();
            later();
        }
    };

    /** Reads again what is shown. */
    abstract void reload();

    /** Many changes at once are one reload. */
    void later() {
        if (!started) return;
        Io.MAIN.removeCallbacks(changed);
        Io.MAIN.postDelayed(changed, 300);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        watch();
        if (Store.isDefault(this)) Io.write(() -> Sender.heal(getApplicationContext()));
        reload();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        Io.MAIN.removeCallbacks(changed);
        getContentResolver().unregisterContentObserver(messages);
        getContentResolver().unregisterContentObserver(contacts);
    }

    private void watch() {
        getContentResolver().unregisterContentObserver(messages);
        getContentResolver().unregisterContentObserver(contacts);
        if (Store.can(this, Manifest.permission.READ_SMS)) getContentResolver().registerContentObserver(Store.ALL, true, messages);
        if (Store.can(this, Manifest.permission.READ_CONTACTS)) {
            getContentResolver().registerContentObserver(ContactsContract.AUTHORITY_URI, true, contacts);
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) Views.trim();
    }

    // The role comes before any permission: with it the system grants the SMS ones.

    void askRole() {
        startActivityForResult(getSystemService(RoleManager.class).createRequestRoleIntent(RoleManager.ROLE_SMS), ROLE);
    }

    /** The permissions the role may not bring: names and, from Android 13, notifications. */
    private void askRest() {
        List<String> missing = new ArrayList<>();
        for (String p : new String[]{Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE}) {
            if (!Store.can(this, p)) missing.add(p);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && !Store.can(this, "android.permission.POST_NOTIFICATIONS")) {
            missing.add("android.permission.POST_NOTIFICATIONS");
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), ASKED);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != ROLE) return;
        if (result == RESULT_OK) {
            Notify.manager(this);
            askRest();
        }
        watch();
        roleChanged();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        Store.forgetContacts();
        watch();
        roleChanged();
    }

    void roleChanged() {
        reload();
    }

    void open(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    void openContact(String address) {
        Store.Contact k = Store.contact(this, address);
        if (k.uri != null) {
            open(new Intent(Intent.ACTION_VIEW, k.uri));
        } else {
            open(new Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                    .putExtra(address.indexOf('@') >= 0 ? ContactsContract.Intents.Insert.EMAIL
                            : ContactsContract.Intents.Insert.PHONE, address));
        }
    }

    /** Asks, saying how many messages there are, and deletes those and no others. */
    void confirmDelete(Store.Doomed doomed, Runnable after) {
        int n = doomed.size();
        if (n == 0) return;
        new Sheet(this, getResources().getQuantityString(R.plurals.delete_ask, n, n))
                .text(getString(R.string.delete_warning))
                .primary(getString(ar.fran.bloody.R.string.delete), () -> Io.write(() -> {
                    Store.delete(getApplicationContext(), doomed);
                    Io.MAIN.post(() -> {
                        if (after != null) after.run();
                        later();
                    });
                })).show();
    }

    void deleteConversation(long thread, Runnable after) {
        Io.load(this, () -> Store.messagesOf(this, thread), doomed -> confirmDelete(doomed, () -> {
            Notify.cancel(this, thread);
            if (after != null) after.run();
        }));
    }

    /** Blocks or unblocks, after asking to block. */
    void block(String address, boolean on) {
        if (!on) {
            Io.write(() -> Store.block(getApplicationContext(), address, false));
            return;
        }
        new Sheet(this, getString(R.string.block_ask, Store.name(this, address)))
                .text(getString(R.string.block_text))
                .primary(getString(R.string.block), () -> Io.write(() -> {
                    Store.block(getApplicationContext(), address, true);
                    Io.MAIN.post(() -> Toast.makeText(this, R.string.blocked, Toast.LENGTH_SHORT).show());
                })).show();
    }

    static Uri tel(String address) {
        return Uri.fromParts("tel", address, null);
    }
}
