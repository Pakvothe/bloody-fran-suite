package ar.fran.bloody.tvlauncher.media;

import android.service.notification.NotificationListenerService;

/**
 * Empty on purpose: it neither reads nor stores notifications. It exists only because getActiveSessions() requires a
 * listener enabled by the user to see what is playing. Nothing leaves the TV.
 */
public final class MediaAccessService extends NotificationListenerService {
    /** Set by the Stage: if the Activity started before the system connected the listener, it retries here. */
    public static Runnable onConnected;

    @Override
    public void onListenerConnected() {
        Runnable r = onConnected;
        if (r != null) r.run();
        // Access has to be granted, not connected. While connected, the system counts this process as in use: it would
        // never ask it for memory, and 9 MB of graphics stayed behind every other app (measured on a 1.7 GB television).
        requestUnbind();
    }
}
