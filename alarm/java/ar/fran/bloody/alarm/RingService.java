package ar.fran.bloody.alarm;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/**
 * Lives only while something rings: plays the sound, vibrates, and keeps the processor awake. Whatever rings at the
 * same time shares one screen, and Stop or Snooze applies to all of it.
 */
public final class RingService extends Service {
    private static final String STOP = "stop", SNOOZE = "snooze";
    private static final long SILENCE_AFTER = 10 * 60_000, RAMP = 40_000;

    /** Set while ringing; everything runs on the main thread. */
    static RingService active;

    final List<Ring> rings = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AudioAttributes audio = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    private PowerManager.WakeLock lock;
    private MediaPlayer player;
    private AudioTrack beep;
    private Vibrator vibrator;
    private AudioFocusRequest focus;
    private boolean sounding, vibrating, inCall;
    private long since;
    private float volume = -1;
    /** The phone's alarm volume while ringing: it may go up, not down. */
    private int loudness;

    /** Android cancels vibrations when the screen goes off; the power button must not quiet an alarm. */
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            handler.removeCallbacks(vibrateAgain);
            // The cancellation may come a moment after this broadcast.
            if (vibrating) handler.postDelayed(vibrateAgain, 700);
        }
    };
    private final Runnable vibrateAgain = () -> {
        if (!vibrating) return;
        vibrating = false;
        startVibrating();
    };

    static void ring(Context c, Ring ring) {
        try {
            c.startForegroundService(ring.put(new Intent(c, RingService.class)));
        } catch (RuntimeException refused) {
            Log.e("alarm", "cannot start ringing", refused);
            Notes.fallback(c, ring.label);
            AlarmReceiver.releaseBridge();
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bloody:ringing");
        lock.setReferenceCounted(false);
        vibrator = getSystemService(Vibrator.class);
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action)) {
            stop();
        } else if (SNOOZE.equals(action)) {
            snooze();
        } else if (intent != null) {
            add(new Ring(intent));
        }
        if (rings.isEmpty()) stopSelf();
        // If the system kills the process while ringing, ring again.
        return START_REDELIVER_INTENT;
    }

    private void add(Ring ring) {
        lock.acquire(SILENCE_AFTER + 60_000);
        AlarmReceiver.releaseBridge();
        rings.removeIf(r -> r.timer == ring.timer && r.id == ring.id);
        rings.add(ring);
        active = this;
        try {
            startForeground(1, notification(RingActivity.inFront()));
        } catch (RuntimeException refused) {
            Log.e("alarm", "cannot ring in the foreground", refused);
            Notes.fallback(this, ring.label);
            end();
            return;
        }
        handler.removeCallbacks(silence);
        handler.postDelayed(silence, SILENCE_AFTER);
        if (!sounding && !Store.SILENT.equals(ring.tone)) startSound(ring.tone);
        if (ring.vibrate || Store.SILENT.equals(ring.tone)) startVibrating();
        if (since == 0) {
            since = SystemClock.elapsedRealtime();
            loudness = getSystemService(AudioManager.class).getStreamVolume(AudioManager.STREAM_ALARM);
        }
        handler.removeCallbacks(tick);
        tick.run();
        RingActivity.refresh();
    }

    /**
     * While our screen is in front the notification goes quiet, so no banner covers it; when it is left, it is loud
     * again, so the buttons are at hand. Only the look changes: the sound is ours.
     */
    void onScreen(boolean shown) {
        if (rings.isEmpty()) return;
        try {
            startForeground(1, notification(shown));
        } catch (RuntimeException e) {
            Log.w("alarm", "cannot update the ringing notification", e);
        }
    }

    private Notification notification(boolean quiet) {
        Ring first = rings.get(rings.size() - 1);
        PendingIntent screen = PendingIntent.getActivity(this, 0, new Intent(this, RingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Notes.channels(this);
        Notification.Builder b = Notes.builder(this, quiet ? Notes.SHOWN : Notes.RINGING, title(), MainActivity.ALARMS)
                .setContentText(labels()).setContentIntent(screen).setFullScreenIntent(screen, true)
                .setCategory(Notification.CATEGORY_ALARM).setOngoing(true);
        // Without buttons, a tap opens the screen, where they have to be held.
        if (!mustHold()) {
            b.addAction(button(first.timer ? R.string.plus_minute : R.string.snooze, SNOOZE))
                    .addAction(button(R.string.stop, STOP));
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    private Notification.Action button(int label, String action) {
        PendingIntent p = PendingIntent.getService(this, 0, new Intent(this, RingService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder((android.graphics.drawable.Icon) null, getString(label), p).build();
    }

    boolean mustHold() {
        for (Ring r : rings) if (r.hold) return true;
        return false;
    }

    String title() {
        boolean alarm = false;
        for (Ring r : rings) alarm |= !r.timer;
        return getString(alarm ? R.string.alarm : R.string.time_up);
    }

    String labels() {
        StringBuilder s = new StringBuilder();
        for (Ring r : rings) if (!r.label.isEmpty()) s.append(s.length() > 0 ? " · " : "").append(r.label);
        return s.toString();
    }

    void stop() {
        for (Ring r : rings) if (!r.timer) Notes.cancelSnooze(this, r.id);
        end();
    }

    void snooze() {
        for (Ring r : rings) {
            if (r.timer) {
                Store.Timer t = Store.get(this).timer(r.id);
                if (t != null) {
                    t.left = 60_000;
                    Clockwork.start(this, t);
                }
            } else {
                Clockwork.snooze(this, r.id);
            }
        }
        end();
        MainActivity.refreshIfOpen();
    }

    private final Runnable silence = () -> {
        for (Ring r : rings) {
            Notes.missed(this, r.timer ? 1_000_000 + r.id : r.id, r.label,
                    Notes.time(this, System.currentTimeMillis() - SILENCE_AFTER));
        }
        end();
    };

    private void end() {
        rings.clear();
        active = null;
        handler.removeCallbacksAndMessages(null);
        stopSound();
        if (vibrating) vibrator.cancel();
        vibrating = false;
        if (lock.isHeld()) lock.release();
        AlarmReceiver.releaseBridge();
        stopForeground(true);
        stopSelf();
        RingActivity.refresh();
    }

    @Override public void onDestroy() {
        if (!rings.isEmpty() || sounding || vibrating) end();
        unregisterReceiver(screenOff);
        super.onDestroy();
    }

    // Sound

    /** Half a second at a time: raises the volume and follows phone calls. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            int mode = getSystemService(AudioManager.class).getMode();
            inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION;
            // During a call: quiet, and felt more than heard.
            if (inCall) startVibrating();
            keepLoud();
            applyVolume();
            handler.postDelayed(this, SystemClock.elapsedRealtime() - since < RAMP ? 500 : 2000);
        }
    };

    /** The volume keys reach the system when our screen is not in front: undo what they lower. */
    private void keepLoud() {
        AudioManager am = getSystemService(AudioManager.class);
        int now = am.getStreamVolume(AudioManager.STREAM_ALARM);
        if (now >= loudness) {
            loudness = now;
            return;
        }
        try {
            am.setStreamVolume(AudioManager.STREAM_ALARM, loudness, 0);
        } catch (SecurityException refused) {
            Log.w("alarm", "cannot put the volume back", refused);
        }
    }

    private void applyVolume() {
        boolean gradual = !rings.isEmpty() && rings.get(rings.size() - 1).gradual;
        float v = inCall ? 0.12f : !gradual ? 1f
                : Math.min(1f, 0.05f + 0.95f * (SystemClock.elapsedRealtime() - since) / RAMP);
        if (v == volume) return;
        volume = v;
        if (player != null) player.setVolume(v, v);
        if (beep != null) beep.setVolume(v);
    }

    private void startSound(String tone) {
        sounding = true;
        AudioManager am = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(audio)
                .setOnAudioFocusChangeListener(change -> { /* an alarm keeps playing */ }).build();
        am.requestAudioFocus(focus);
        List<Uri> choices = new ArrayList<>();
        if (!tone.isEmpty()) choices.add(Uri.parse(tone));
        choices.add(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));
        play(choices, 0);
    }

    /** Tries each sound in turn; when none works, beeps. */
    private void play(List<Uri> choices, int i) {
        releasePlayer();
        if (!sounding) return;
        if (i >= choices.size() || choices.get(i) == null) {
            beep();
            return;
        }
        MediaPlayer p = new MediaPlayer();
        player = p;
        Runnable next = () -> {
            if (player == p) play(choices, i + 1);
        };
        try {
            p.setAudioAttributes(audio);
            p.setDataSource(this, choices.get(i));
            p.setLooping(true);
            p.setOnErrorListener((m, what, extra) -> {
                next.run();
                return true;
            });
            p.setOnPreparedListener(m -> {
                if (player != p) return;
                volume = -1;
                applyVolume();
                p.start();
            });
            p.prepareAsync();
            // A sound that never gets ready must not mean silence.
            handler.postDelayed(() -> {
                if (player == p && !p.isPlaying()) next.run();
            }, 4000);
        } catch (Exception e) {
            Log.w("alarm", "cannot play " + choices.get(i), e);
            next.run();
        }
    }

    /** Four short beeps a second, made here: it needs no file. */
    private void beep() {
        int rate = 16000;
        short[] wave = new short[rate];
        for (int i = 0; i < rate * 8 / 10; i++) {
            if (i % (rate / 5) < rate / 10) wave[i] = (short) (i * 2000 % rate < rate / 2 ? 14000 : -14000);
        }
        try {
            beep = new AudioTrack(audio, new AudioFormat.Builder().setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    wave.length * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
            beep.write(wave, 0, wave.length);
            beep.setLoopPoints(0, wave.length, -1);
            volume = -1;
            applyVolume();
            beep.play();
        } catch (RuntimeException e) {
            Log.e("alarm", "cannot beep", e);
            startVibrating();
        }
    }

    private void releasePlayer() {
        if (player != null) player.release();
        player = null;
    }

    private void stopSound() {
        sounding = false;
        since = 0;
        volume = -1;
        releasePlayer();
        if (beep != null) beep.release();
        beep = null;
        if (focus != null) getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus = null;
    }

    private void startVibrating() {
        if (vibrating || vibrator == null || !vibrator.hasVibrator()) return;
        vibrating = true;
        VibrationEffect wave = VibrationEffect.createWaveform(new long[]{0, 600, 600}, 0);
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(wave, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM));
        } else {
            vibrator.vibrate(wave, audio);
        }
    }
}
