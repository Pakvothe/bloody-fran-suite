package ar.fran.bloody.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * In the foreground while something plays, and a few minutes after pausing: the notification, the buttons of the lock
 * screen, headphones and Bluetooth through a MediaSession, and the library as a tree for Android Auto.
 */
public final class PlaybackService extends MediaBrowserService {
    static final String PLAY = "play";
    private static final String TOGGLE = "toggle", NEXT = "next", PREVIOUS = "previous", BACK = "back", FORWARD = "forward";
    private static final int SKIP = 30_000;
    private static final String CHANNEL = "playback";

    private MediaSession session;
    private Player player;
    private boolean started, foreground;
    private Song described;
    private Bitmap art;

    static void start(Context c) {
        PlaybackService s = Player.get(c).service;
        if (s != null && s.foreground) return;
        try {
            c.startForegroundService(new Intent(c, PlaybackService.class));
        } catch (RuntimeException refused) {
            Log.w("music", "cannot go to the foreground", refused);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        player = Player.get(this);
        session = new MediaSession(this, "music");
        session.setCallback(callback);
        session.setSessionActivity(screen());
        setSessionToken(session.getSessionToken());
        // Who the system wakes for a play button once this service is gone.
        ComponentName button = new ComponentName(this, ButtonReceiver.class);
        if (Build.VERSION.SDK_INT >= 31) session.setMediaButtonBroadcastReceiver(button);
        else session.setMediaButtonReceiver(PendingIntent.getBroadcast(this, 0,
                new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(button), 0));
        player.service = this;
        update();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        started = true;
        // A started service owes the system its notification right away.
        show();
        if (PLAY.equals(action)) {
            // The queue may have to be read first; until then the notification stays.
            Library.with(this, () -> {
                if (!player.playing) player.play();
                if (!player.playing) shutdown();
            });
            return START_NOT_STICKY;
        }
        if (TOGGLE.equals(action)) player.toggle();
        else if (NEXT.equals(action)) player.next(true, false);
        else if (PREVIOUS.equals(action)) player.next(false, false);
        else if (BACK.equals(action)) player.skip(-SKIP);
        else if (FORWARD.equals(action)) player.skip(SKIP);
        // Nothing to do: a button of an old notification, or a start that was refused the right to sound.
        if (!player.playing && player.song() == null) shutdown();
        // Killed means gone: music must not start by itself later.
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent root) {
        if (!player.playing) {
            player.release();
            shutdown();
        }
    }

    @Override public void onDestroy() {
        if (player.service == this) player.service = null;
        session.release();
        super.onDestroy();
    }

    /** Leaves the foreground and takes the notification with it. */
    void shutdown() {
        session.setActive(false);
        if (foreground) stopForeground(true);
        foreground = false;
        described = null;
        art = null;
        if (started) stopSelf();
        started = false;
    }

    /** The session and the notification say what the player is doing. */
    void update() {
        Song s = player.song();
        if (s != described) {
            described = s;
            art = null;
            if (s != null) art = Covers.get(this).get(s, 256, artReady);
        }
        PlaybackState.Builder state = new PlaybackState.Builder();
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_STOP | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH;
        if (player.book != null) {
            actions |= PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD;
            state.addCustomAction(BACK, getString(R.string.back_30), R.drawable.ic_back30);
            state.addCustomAction(FORWARD, getString(R.string.forward_30), R.drawable.ic_forward30);
        }
        state.setActions(actions);
        state.setState(player.playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                player.position(), player.playing ? player.speed : 0, SystemClock.elapsedRealtime());
        session.setPlaybackState(state.build());
        MediaMetadata.Builder m = new MediaMetadata.Builder();
        if (s != null) {
            m.putString(MediaMetadata.METADATA_KEY_TITLE, s.title).putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, s.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, player.duration());
            if (art != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        }
        session.setMetadata(m.build());
        if (player.playing) {
            session.setActive(true);
            show();
        } else if (foreground) {
            show();
        }
    }

    private final Runnable artReady = () -> {
        described = null;
        if (player.service == this) update();
    };

    private void show() {
        Notification n = notification();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(1, n);
            foreground = true;
        } catch (RuntimeException refused) {
            // Android 12+ refuses it to an app that is not on screen.
            Log.w("music", "cannot show the notification in the foreground", refused);
            getSystemService(NotificationManager.class).notify(1, n);
        }
    }

    private PendingIntent screen() {
        return PendingIntent.getActivity(this, 0, new Intent(this, PlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Action button(int icon, int label, String action) {
        PendingIntent p = PendingIntent.getService(this, 0, new Intent(this, PlaybackService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), p).build();
    }

    private Notification notification() {
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.playback),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Song s = player.song();
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(s == null ? getString(R.string.app_name) : s.title)
                .setContentText(s == null ? "" : s.artist.isEmpty() ? s.album : s.artist)
                .setLargeIcon(art)
                .setContentIntent(screen())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setOngoing(player.playing);
        boolean book = player.book != null;
        b.addAction(book ? button(R.drawable.ic_back30, R.string.back_30, BACK)
                : button(R.drawable.ic_previous, R.string.previous, PREVIOUS));
        b.addAction(player.playing ? button(R.drawable.ic_pause, R.string.pause, TOGGLE)
                : button(R.drawable.ic_play, R.string.play, TOGGLE));
        b.addAction(book ? button(R.drawable.ic_forward30, R.string.forward_30, FORWARD)
                : button(R.drawable.ic_next, R.string.next, NEXT));
        b.setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    private final MediaSession.Callback callback = new MediaSession.Callback() {
        @Override public void onPlay() {
            player.play();
        }

        @Override public void onPause() {
            player.pause();
        }

        @Override public void onStop() {
            player.pause();
            player.release();
        }

        @Override public void onSkipToNext() {
            player.next(true, false);
        }

        @Override public void onSkipToPrevious() {
            player.next(false, false);
        }

        @Override public void onRewind() {
            player.skip(-SKIP);
        }

        @Override public void onFastForward() {
            player.skip(SKIP);
        }

        @Override public void onSeekTo(long ms) {
            player.seek((int) ms);
        }

        @Override public void onCustomAction(String action, Bundle extras) {
            if (BACK.equals(action)) player.skip(-SKIP);
            else if (FORWARD.equals(action)) player.skip(SKIP);
        }

        @Override public void onPlayFromMediaId(String id, Bundle extras) {
            Library.with(PlaybackService.this, () -> Tree.play(PlaybackService.this, id));
        }

        @Override public void onPlayFromSearch(String query, Bundle extras) {
            Library.with(PlaybackService.this, () -> Tree.search(PlaybackService.this, query));
        }
    };

    // The tree of the library

    @Override public BrowserRoot onGetRoot(String client, int uid, Bundle hints) {
        return trusted(client, uid) ? new BrowserRoot(Tree.ROOT, null) : null;
    }

    /**
     * Who may browse: this app, the system, apps that came with the phone or may control any media, and Android Auto.
     * The package has to belong to the caller.
     */
    private boolean trusted(String client, int uid) {
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return true;
        PackageManager pm = getPackageManager();
        String[] own = pm.getPackagesForUid(uid);
        if (own == null || !java.util.Arrays.asList(own).contains(client)) return false;
        if ("com.google.android.projection.gearhead".equals(client)) return true;
        if (pm.checkPermission("android.permission.MEDIA_CONTENT_CONTROL", client) == PackageManager.PERMISSION_GRANTED) return true;
        try {
            return (pm.getApplicationInfo(client, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException gone) {
            return false;
        }
    }

    @Override public void onLoadChildren(String parent, Result<List<MediaBrowser.MediaItem>> result) {
        result.detach();
        Library.with(this, () -> {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            for (Tree.Item i : Tree.children(this, parent)) {
                items.add(new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId(i.id).setTitle(i.title)
                        .setSubtitle(i.subtitle).build(), i.browsable ? MediaBrowser.MediaItem.FLAG_BROWSABLE
                        : MediaBrowser.MediaItem.FLAG_PLAYABLE));
            }
            result.sendResult(items);
        });
    }
}
