package ar.fran.bloody.launcher;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/**
 * Lets the launcher see what is playing and counts notifications per app for the dots. It reads no notification
 * content, only the app and whether it can be dismissed, and nothing leaves the phone.
 *
 * The count is kept from the events themselves: asking the system for every active notification on each one (a music
 * or download notification updates every second) would copy all their contents each time.
 */
public final class MediaAccessService extends NotificationListenerService {
    public interface Listener {
        /** A copy: app (see AppEntry.dotKey) to number of notifications. */
        void onDots(Map<String, Integer> counts);

        void onConnected();
    }

    /** A burst of notifications becomes one update of the screen. */
    private static final long COALESCE_MS = 250;

    private static MediaAccessService connected;
    private static Listener listener;

    /** Notification key to app, only those that count. */
    private final Map<String, String> counted = new HashMap<>();
    private Map<String, Integer> sent = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable publish = this::publish;
    private boolean queued;

    /** The screen that is showing, or null when it is not: then nothing is computed for it. Main thread. */
    static void listen(Listener l) {
        listener = l;
        if (l != null && connected != null) {
            connected.sent = connected.counts();
            l.onDots(connected.sent);
        }
    }

    // NotificationListenerService calls all of these on the main thread.

    @Override
    public void onListenerConnected() {
        connected = this;
        counted.clear();
        try {
            StatusBarNotification[] all = getActiveNotifications();
            if (all != null) for (StatusBarNotification n : all) if (counts(n)) counted.put(n.getKey(), app(n));
        } catch (RuntimeException ignored) {
            // Disconnected in between: the next connection reads them again.
        }
        if (listener != null) listener.onConnected();
        changed();
    }

    @Override
    public void onListenerDisconnected() {
        connected = null;
    }

    @Override
    public void onDestroy() {
        connected = null;
        main.removeCallbacks(publish);
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification n) {
        if (n == null) return;
        if (counts(n)) {
            String app = app(n);
            if (!app.equals(counted.put(n.getKey(), app))) changed();
        } else if (counted.remove(n.getKey()) != null) {
            changed();
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification n) {
        if (n != null && counted.remove(n.getKey()) != null) changed();
    }

    /** Ongoing ones (music, downloads) are not news: no dot. */
    private static boolean counts(StatusBarNotification n) {
        return !n.isOngoing() && n.isClearable();
    }

    private String app(StatusBarNotification n) {
        if (n.getUser().equals(Process.myUserHandle())) return n.getPackageName();
        UserManager um = getSystemService(UserManager.class);
        return n.getPackageName() + "#" + um.getSerialNumberForUser(n.getUser());
    }

    private Map<String, Integer> counts() {
        Map<String, Integer> m = new HashMap<>();
        for (String app : counted.values()) m.merge(app, 1, Integer::sum);
        return m;
    }

    private void changed() {
        if (listener == null || queued) return;
        queued = true;
        main.postDelayed(publish, COALESCE_MS);
    }

    private void publish() {
        queued = false;
        Listener l = listener;
        if (l == null) return;
        Map<String, Integer> now = counts();
        if (now.equals(sent)) return;
        sent = now;
        l.onDots(now);
    }
}
