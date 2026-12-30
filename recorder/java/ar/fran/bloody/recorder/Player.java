package ar.fran.bloody.recorder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** The sheet of one recording: listen to it, jump to a mark, share, rename or delete it. Closing it stops. */
final class Player {
    private static final float[] SPEEDS = {0.75f, 1f, 1.5f, 2f};

    private final MainActivity a;
    private final Recording r;
    private final Sheet sheet;
    private final SeekBar bar;
    private final TextView now, total, problem;
    private final ImageView toggle;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private MediaPlayer player;
    private boolean ready, playing, wanted, dragging, closed;
    private int speed, length;
    private long shown = -1;
    /** Headphones pulled out: a private recording must not go on through the speaker. */
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    Player(MainActivity activity, Recording recording, boolean playNow) {
        a = activity;
        r = recording;
        wanted = playNow;
        length = (int) r.duration;
        speed = a.getSharedPreferences("recorder", 0).getInt("speed", 1);
        if (speed < 0 || speed >= SPEEDS.length) speed = 1;
        audio = a.getSystemService(AudioManager.class);
        AudioAttributes what = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(what)
                .setOnAudioFocusChangeListener(change -> {
                    if (change < 0) pause();
                }, handler).build();

        sheet = new Sheet(a, r.name);
        LinearLayout times = new LinearLayout(a);
        now = Ui.figure(a, Core.time(0), 24);
        total = Ui.figure(a, Core.time(length), 24);
        total.setTextColor(a.getColor(ar.fran.bloody.R.color.text_dim));
        total.setGravity(Gravity.END);
        times.addView(now, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(total, new LinearLayout.LayoutParams(0, -2, 1));
        sheet.view(times);

        bar = new SeekBar(a);
        bar.setMax(Math.max(1, length));
        bar.setMinimumHeight(dp(48));
        bar.setKeyProgressIncrement(10_000);
        bar.setContentDescription(a.getString(R.string.position));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean byUser) {
                if (byUser) {
                    show(progress);
                    if (!dragging) seek(progress);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }

            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                seek(s.getProgress());
            }
        });
        sheet.view(bar);

        LinearLayout controls = new LinearLayout(a);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setBaselineAligned(false);
        TextView back = jump(R.string.back_10, R.string.back_10_long, -10_000);
        TextView ahead = jump(R.string.forward_10, R.string.forward_10_long, 10_000);
        toggle = new ImageView(a);
        toggle.setScaleType(ImageView.ScaleType.FIT_CENTER);
        toggle.setPadding(dp(20), dp(20), dp(20), dp(20));
        toggle.setBackground(Ui.round(a, a.getColor(ar.fran.bloody.R.color.action), 999));
        toggle.setFocusable(true);
        toggle.setOnClickListener(v -> {
            if (playing) pause();
            else play();
        });
        controls.addView(back, new LinearLayout.LayoutParams(0, dp(56), 1));
        LinearLayout.LayoutParams round = new LinearLayout.LayoutParams(dp(72), dp(72));
        round.setMargins(dp(16), 0, dp(16), 0);
        controls.addView(toggle, round);
        controls.addView(ahead, new LinearLayout.LayoutParams(0, dp(56), 1));
        sheet.view(controls);
        problem = Ui.detail(a, a.getString(R.string.cannot_play));
        problem.setTextColor(a.getColor(ar.fran.bloody.R.color.danger));
        problem.setVisibility(View.GONE);
        sheet.view(problem);
        draw();

        CharSequence[] speeds = {"0.75×", "1×", "1.5×", "2×"};
        sheet.view(Ui.segments(a, speeds, speed, i -> {
            speed = i;
            a.getSharedPreferences("recorder", 0).edit().putInt("speed", i).apply();
            if (playing) applySpeed();
        }));

        long[] marks = Library.marks(a, r.id);
        if (marks.length > 0) {
            sheet.view(Ui.label(a, a.getString(R.string.marks_title)));
            String[] labels = Core.times(marks);
            LinearLayout line = new LinearLayout(a);
            for (int i = 0; i < marks.length; i++) {
                int at = (int) marks[i];
                TextView chip = Ui.button(a, labels[i], 16, ar.fran.bloody.R.color.text, 0,
                        a.getString(R.string.go_to_mark, labels[i]), v -> {
                            seek(at);
                            play();
                        });
                chip.setTypeface(Ui.mono(a));
                chip.setBackground(Ui.control(a, 999));
                chip.setPadding(dp(16), 0, dp(16), 0);
                chip.setCompoundDrawablesRelative(Ui.icon(a, R.drawable.ic_flag, ar.fran.bloody.R.color.accent, 16),
                        null, null, null);
                chip.setCompoundDrawablePadding(dp(6));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
                p.setMarginEnd(dp(8));
                line.addView(chip, p);
            }
            HorizontalScrollView scroll = new HorizontalScrollView(a);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.addView(line);
            sheet.view(scroll);
        }
        sheet.row(ar.fran.bloody.R.drawable.b_share, a.getString(ar.fran.bloody.R.string.share), null, () -> a.share(r));
        sheet.row(ar.fran.bloody.R.drawable.b_edit, a.getString(R.string.rename), null, () -> a.rename(r, r.name));
        sheet.danger(ar.fran.bloody.R.drawable.b_delete, a.getString(ar.fran.bloody.R.string.delete), () -> a.askDelete(r));
        sheet.onClose(this::release);
        sheet.show();
        a.registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        open(what);
    }

    long id() { return r.id; }

    private int dp(float v) { return Ui.dp(a, v); }

    private TextView jump(int label, int description, int by) {
        TextView t = Ui.button(a, a.getString(label), 17, ar.fran.bloody.R.color.text, 0, a.getString(description),
                v -> seek(position() + by));
        t.setTypeface(Ui.strong(a));
        t.setBackground(Ui.control(a, 14));
        Ui.fit(t, 17);
        return t;
    }

    private void open(AudioAttributes what) {
        player = new MediaPlayer();
        try {
            player.setAudioAttributes(what);
            player.setDataSource(a, Library.uri(r.id));
            player.setOnPreparedListener(m -> {
                if (closed) return;
                ready = true;
                if (m.getDuration() > 0) {
                    length = m.getDuration();
                    bar.setMax(length);
                    total.setText(Core.time(length));
                }
                if (bar.getProgress() > 0) seek(bar.getProgress());
                if (wanted) play();
            });
            player.setOnCompletionListener(m -> {
                playing = false;
                wanted = false;
                handler.removeCallbacks(step);
                audio.abandonAudioFocusRequest(focus);
                bar.setProgress(length);
                show(length);
                draw();
            });
            player.setOnErrorListener((m, kind, extra) -> {
                failed();
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            Log.w("recorder", "cannot play", e);
            failed();
        }
    }

    private void failed() {
        ready = false;
        playing = false;
        handler.removeCallbacks(step);
        problem.setVisibility(View.VISIBLE);
        draw();
    }

    private void play() {
        wanted = true;
        if (!ready) return;
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
        // From the end, again from the start.
        if (player.getCurrentPosition() >= length - 100) player.seekTo(0);
        player.start();
        playing = true;
        applySpeed();
        draw();
        handler.removeCallbacks(step);
        step.run();
    }

    private void pause() {
        wanted = false;
        if (!playing) return;
        player.pause();
        playing = false;
        handler.removeCallbacks(step);
        draw();
    }

    /** Setting a speed on a paused player starts it, so only while playing. */
    private void applySpeed() {
        try {
            player.setPlaybackParams(new PlaybackParams().setSpeed(SPEEDS[speed]));
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.w("recorder", "cannot change speed", e);
        }
    }

    private int position() {
        return bar.getProgress();
    }

    private void seek(int to) {
        int at = Math.max(0, Math.min(length, to));
        bar.setProgress(at);
        show(at);
        if (ready) player.seekTo(at, MediaPlayer.SEEK_CLOSEST);
    }

    private void show(long ms) {
        if (ms / 1000 == shown) return;
        shown = ms / 1000;
        now.setText(Core.time(ms));
    }

    private void draw() {
        // Leaving stops the sound, and so would the screen timing out.
        toggle.setKeepScreenOn(playing);
        toggle.setImageDrawable(Ui.icon(a, playing ? R.drawable.ic_pause : R.drawable.ic_play,
                ar.fran.bloody.R.color.on_accent, 32));
        toggle.setContentDescription(a.getString(playing ? R.string.pause : R.string.play));
    }

    private final Runnable step = new Runnable() {
        @Override public void run() {
            if (!playing) return;
            if (!dragging) {
                int at = player.getCurrentPosition();
                bar.setProgress(at);
                show(at);
            }
            handler.postDelayed(this, 250);
        }
    };

    void close() {
        sheet.dismiss();
        release();
    }

    private void release() {
        if (closed) return;
        closed = true;
        playing = false;
        handler.removeCallbacksAndMessages(null);
        a.unregisterReceiver(unplugged);
        audio.abandonAudioFocusRequest(focus);
        if (player != null) player.release();
        player = null;
        ready = false;
        a.closed(this);
    }
}
