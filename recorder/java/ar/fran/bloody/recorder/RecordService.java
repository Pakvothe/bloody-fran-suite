package ar.fran.bloody.recorder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lives only while recording and saving. The system's recorder does the work and writes to the file by itself; every
 * couple of seconds the service looks at calls and free space, and puts what was written on the card. Everything here
 * runs on the main thread except syncing and saving.
 */
public final class RecordService extends Service {
    static final String START = "start", PAUSE = "pause", RESUME = "resume", STOP = "stop";
    private static final String QUALITY = "quality", MAX_BYTES = "max";
    private static final String CHANNEL = "recording", SAVED_CHANNEL = "saved";
    private static final long TICK = 2000;
    private static final int TICKS_PER_SYNC = 5;

    /** Why the recording ended or could not start, for the screen to say. 0: the user stopped it. */
    static final int BY_USER = 0, FULL = 1, NO_MICROPHONE = 2, NO_SPACE = 3, FAILED = 4, LIMIT_REACHED = 5;

    interface Listener {
        /** Started, paused, resumed, saving, or ended. */
        void changed();
    }

    /** What the screen has not yet told the user. */
    static final class Outcome {
        Drafts.Saved saved;
        int why;
    }

    static RecordService active;
    static Listener listener;
    static Outcome outcome;
    /** The draft being written, which recovery must leave alone. */
    static volatile long liveId;

    boolean paused, byCall, silenced, saving;
    final java.util.ArrayList<Long> marks = new java.util.ArrayList<>();
    private MediaRecorder recorder;
    private FileOutputStream out;
    private long id, before, since, maxBytes;
    private int quality, ticks, lastMode;
    private AudioFocusRequest focus;
    private ExecutorService disk;
    /** Only the disk thread moves it. */
    private Drafts.Position position;
    private StringBuilder markList;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager.AudioRecordingCallback watching;

    static void start(Context c, int quality, long maxBytes) {
        outcome = null;
        c.startForegroundService(new Intent(c, RecordService.class).setAction(START)
                .putExtra(QUALITY, quality).putExtra(MAX_BYTES, maxBytes));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (START.equals(action)) {
            if (active == null) begin(intent.getIntExtra(QUALITY, Quality.VOICE), intent.getLongExtra(MAX_BYTES, 0));
        } else if (PAUSE.equals(action)) {
            pause(false);
        } else if (RESUME.equals(action)) {
            resume();
        } else if (STOP.equals(action)) {
            stop(BY_USER);
        }
        // A stale notification action after the process died: nothing to do here; the draft is recovered on open.
        if (active == null) stopSelf(startId);
        return START_NOT_STICKY;
    }

    private void begin(int q, long max) {
        active = this;
        // The same service may record again before the system destroys it.
        paused = byCall = silenced = saving = false;
        marks.clear();
        markList = new StringBuilder();
        before = since = ticks = 0;
        quality = q;
        maxBytes = max;
        channels();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(1, notification());
            }
        } catch (RuntimeException refused) {
            Log.e("recorder", "no foreground", refused);
            end(FAILED);
            return;
        }
        if (Core.room(getFilesDir().getUsableSpace(), 0, Quality.bitRate(q) / 8) < 10) {
            end(NO_SPACE);
            return;
        }
        id = System.currentTimeMillis();
        liveId = id;
        boolean started = open(q, q == Quality.HIGH ? 2 : 1);
        // A phone with a single microphone may refuse stereo.
        if (!started && q == Quality.HIGH) started = open(q, 1);
        if (!started) {
            Drafts.discard(this, id);
            end(NO_MICROPHONE);
            return;
        }
        since = SystemClock.elapsedRealtime();
        AudioManager am = getSystemService(AudioManager.class);
        lastMode = am.getMode();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(change -> checkCall(), handler).build();
        am.requestAudioFocus(focus);
        disk = Executors.newSingleThreadExecutor();
        position = new Drafts.Position();
        handler.postDelayed(tick, TICK);
        changed();
    }

    private boolean open(int q, int channels) {
        try {
            out = new FileOutputStream(Drafts.audio(this, id));
            recorder = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(channels);
            recorder.setAudioSamplingRate(Quality.sampleRate(q));
            recorder.setAudioEncodingBitRate(Quality.bitRate(q));
            recorder.setOutputFile(out.getFD());
            recorder.setOnErrorListener((r, what, extra) -> {
                Log.e("recorder", "recorder error " + what + " " + extra);
                stop(FAILED);
            });
            recorder.prepare();
            watch();
            recorder.start();
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w("recorder", "cannot record with " + channels + " channels", e);
            release();
            return false;
        }
    }

    /** Android silences a recorder while another app holds the microphone; it says so here. */
    private void watch() {
        watching = new AudioManager.AudioRecordingCallback() {
            @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                if (recorder == null || paused || configs.isEmpty()) return;
                boolean now = configs.get(0).isClientSilenced();
                if (now == silenced) return;
                silenced = now;
                checkCall();
                update();
            }
        };
        recorder.registerAudioRecordingCallback(getMainExecutor(), watching);
    }

    /** A call that starts while recording pauses it; one that was already there is the user's choice. */
    private void checkCall() {
        if (recorder == null) return;
        int mode = getSystemService(AudioManager.class).getMode();
        boolean call = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION;
        boolean was = lastMode == AudioManager.MODE_IN_CALL || lastMode == AudioManager.MODE_IN_COMMUNICATION;
        lastMode = mode;
        if (call && !was && !paused) pause(true);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (recorder == null) return;
            checkCall();
            if (!paused) {
                long used = Drafts.audio(RecordService.this, id).length();
                if (Core.room(getFilesDir().getUsableSpace(), used, Quality.bitRate(quality) / 8) <= 0) {
                    stop(FULL);
                    return;
                }
                if (maxBytes > 0 && used >= maxBytes - Quality.bitRate(quality) / 8 * TICK / 1000) {
                    stop(LIMIT_REACHED);
                    return;
                }
                if (++ticks % TICKS_PER_SYNC == 0) sync();
            }
            handler.postDelayed(this, TICK);
        }
    };

    /** What a dead battery can lose is only what came after this. */
    private void sync() {
        FileOutputStream o = out;
        Drafts.Position p = position;
        java.io.File f = Drafts.audio(this, id);
        disk.execute(() -> {
            try {
                o.getFD().sync();
            } catch (IOException e) {
                Log.w("recorder", "cannot sync", e);
            }
            // A little at a time, so that a mark late in a long recording has little left to read.
            position(f, p);
        });
    }

    /** Where in the sound the file is, or -1. */
    private static long position(java.io.File f, Drafts.Position p) {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            Drafts.advance(r, p);
            return p.ms();
        } catch (IOException e) {
            Log.w("recorder", "cannot read", e);
            return -1;
        }
    }

    long elapsed() {
        return before + (paused || since == 0 ? 0 : SystemClock.elapsedRealtime() - since);
    }

    /** Loudest sample since the last call. */
    int amplitude() {
        if (recorder == null || paused) return 0;
        try {
            return recorder.getMaxAmplitude();
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    void pause(boolean call) {
        if (recorder == null || paused) return;
        try {
            recorder.pause();
        } catch (IllegalStateException e) {
            Log.w("recorder", "cannot pause", e);
            return;
        }
        before = elapsed();
        paused = true;
        byCall = call;
        silenced = false;
        sync();
        update();
    }

    void resume() {
        if (recorder == null || !paused) return;
        try {
            recorder.resume();
        } catch (IllegalStateException e) {
            Log.w("recorder", "cannot resume", e);
            stop(FAILED);
            return;
        }
        since = SystemClock.elapsedRealtime();
        paused = false;
        byCall = false;
        update();
    }

    /** A mark is a place in the sound, so it is measured on what was written and not on the clock. */
    void mark() {
        if (recorder == null) return;
        long clock = elapsed(), markId = id;
        java.io.File f = Drafts.audio(this, id);
        Drafts.Position p = position;
        StringBuilder list = markList;
        // Written by the disk thread itself, so a save asked right after finds it.
        disk.execute(() -> {
            long at = position(f, p), ms = at < 0 ? clock : at;
            list.append(list.length() > 0 ? "," : "").append(ms);
            Drafts.marks(this, markId, list.toString());
            handler.post(() -> {
                if (id != markId) return;
                marks.add(ms);
                changed();
            });
        });
    }

    /** Saves what there is. */
    void stop(int why) {
        if (recorder == null) return;
        if (!paused) before = elapsed();
        paused = true;
        saving = true;
        boolean sound = true;
        try {
            recorder.stop();
        } catch (RuntimeException nothing) {
            // Stopped before the first sample; what is on disk still decides.
            sound = false;
        }
        release();
        handler.removeCallbacks(tick);
        abandonFocus();
        changed();
        // The service stays in the foreground until the file is stored.
        update();
        long saveId = id;
        boolean something = sound;
        disk.execute(() -> {
            Drafts.Saved saved = Drafts.finish(this, saveId);
            if (!something && saved != null && saved.uri == null) Log.w("recorder", "nothing was recorded");
            handler.post(() -> {
                Outcome o = new Outcome();
                o.saved = saved;
                o.why = why;
                finish(o);
            });
        });
    }

    void discard() {
        if (recorder == null) return;
        try {
            recorder.stop();
        } catch (RuntimeException nothing) { /* it goes anyway */ }
        release();
        Drafts.discard(this, id);
        end(BY_USER);
    }

    private void end(int why) {
        Outcome o = null;
        if (why != BY_USER) {
            o = new Outcome();
            o.why = why;
        }
        finish(o);
    }

    private void finish(Outcome o) {
        handler.removeCallbacksAndMessages(null);
        abandonFocus();
        release();
        if (disk != null) disk.shutdown();
        disk = null;
        active = null;
        liveId = 0;
        outcome = o;
        stopForeground(true);
        stopSelf();
        // Ended on its own while nobody was looking.
        if (listener == null && o != null) tell(o);
        changed();
    }

    private void tell(Outcome o) {
        boolean stored = o.saved != null && o.saved.uri != null;
        getSystemService(NotificationManager.class).notify(2, new Notification.Builder(this, SAVED_CHANNEL)
                .setSmallIcon(R.drawable.ic_mic).setColor(getColor(R.color.accent))
                .setContentTitle(getString(stored ? R.string.saved : R.string.not_saved_yet))
                .setContentText(stored ? o.saved.name : getString(R.string.open_to_finish))
                .setContentIntent(open()).setAutoCancel(true).build());
    }

    private void release() {
        if (recorder != null) {
            if (watching != null) recorder.unregisterAudioRecordingCallback(watching);
            recorder.release();
            recorder = null;
        }
        watching = null;
        if (out != null) {
            try {
                out.close();
            } catch (IOException e) {
                Log.w("recorder", "close", e);
            }
            out = null;
        }
    }

    private void abandonFocus() {
        if (focus != null) getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus = null;
    }

    @Override public void onDestroy() {
        // The system is taking the service away: close the file; the draft is saved on the next open.
        if (recorder != null) {
            release();
            handler.removeCallbacksAndMessages(null);
            active = null;
            liveId = 0;
        }
        super.onDestroy();
    }

    private void changed() {
        if (listener != null) listener.changed();
    }

    private void update() {
        if (active != this) return;
        getSystemService(NotificationManager.class).notify(1, notification());
        changed();
    }

    private void channels() {
        NotificationManager m = getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.channel_recording),
                NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(SAVED_CHANNEL, getString(R.string.channel_saved),
                NotificationManager.IMPORTANCE_DEFAULT));
        m.cancel(2);
    }

    private PendingIntent open() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Action button(int icon, int label, String action) {
        PendingIntent p = PendingIntent.getService(this, 0, new Intent(this, RecordService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), p).build();
    }

    /** The clock in it is drawn by the system: it costs nothing while it runs. */
    private Notification notification() {
        int title = saving ? R.string.saving : byCall ? R.string.paused_by_call : paused ? R.string.paused
                : silenced ? R.string.mic_taken_short : R.string.recording;
        Notification.Builder b = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mic)
                .setColor(getColor(R.color.accent)).setContentTitle(getString(title)).setContentIntent(open())
                .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (!saving) {
            if (paused) {
                b.setContentText(Core.time(elapsed())).setShowWhen(false);
                b.addAction(button(R.drawable.ic_mic, R.string.resume, RESUME));
            } else {
                b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() - elapsed());
                b.addAction(button(R.drawable.ic_pause, R.string.pause, PAUSE));
            }
            b.addAction(button(R.drawable.ic_stop, R.string.stop_save, STOP));
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }
}
