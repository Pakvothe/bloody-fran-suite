package ar.fran.bloody.gallery;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import ar.fran.bloody.Ui;

/** Plays one video with the framework's player. It exists only while a video is open. */
final class VideoPane extends FrameLayout implements TextureView.SurfaceTextureListener {
    private final Activity activity;
    private final Uri uri;
    private final Runnable tapped;
    private final TextureView texture;
    private final LinearLayout controls;
    private final ImageView play, mute;
    private final TextView now, total;
    private final SeekBar bar;
    private MediaPlayer player;
    private Surface surface;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private boolean ready, muted, landscape, dragging;
    private int resumeAt, width, height;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player == null || !ready) return;
            progress();
            if (player.isPlaying()) postDelayed(this, 250);
        }
    };

    VideoPane(Activity a, Uri uri, int from, Runnable tapped) {
        super(Icons.dark(a));
        activity = a;
        this.uri = uri;
        resumeAt = from;
        this.tapped = tapped;
        setBackgroundColor(0xFF000000);
        setClickable(true);
        setContentDescription(a.getString(R.string.video));
        setOnClickListener(v -> tapped.run());
        texture = new TextureView(a);
        texture.setSurfaceTextureListener(this);
        addView(texture, new LayoutParams(-1, -1, Gravity.CENTER));

        controls = new LinearLayout(getContext());
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setBackgroundColor(0xB009090B);
        LinearLayout line = new LinearLayout(a);
        line.setGravity(Gravity.CENTER_VERTICAL);
        now = label();
        total = label();
        bar = new SeekBar(getContext());
        bar.setMinimumHeight(Ui.dp(a, 48));
        bar.setContentDescription(a.getString(R.string.position));
        line.addView(now);
        line.addView(bar, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(total);
        controls.addView(line);
        LinearLayout buttons = new LinearLayout(a);
        buttons.setGravity(Gravity.CENTER);
        mute = Icons.button(getContext(), R.drawable.ic_volume, R.string.mute, v -> mute());
        play = Icons.button(getContext(), R.drawable.ic_play, R.string.play, v -> toggle());
        ImageView full = Icons.button(getContext(), R.drawable.ic_fullscreen, R.string.full_screen, v -> fullScreen());
        buttons.addView(mute);
        buttons.addView(play);
        buttons.addView(full);
        controls.addView(buttons);
        addView(controls, new LayoutParams(-1, -2, Gravity.BOTTOM));

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int value, boolean fromUser) {
                if (fromUser && ready) {
                    player.seekTo(value, MediaPlayer.SEEK_CLOSEST_SYNC);
                    now.setText(PhotoGrid.time(value));
                }
            }

            @Override public void onStartTrackingTouch(SeekBar s) {
                dragging = true;
            }

            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                if (ready) player.seekTo(s.getProgress(), MediaPlayer.SEEK_CLOSEST);
            }
        });

        audio = a.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setOnAudioFocusChangeListener(change -> {
                    if (change < 0) pause();
                }).build();
    }

    private TextView label() {
        TextView t = Ui.figure(getContext(), "0:00", 14);
        t.setPadding(Ui.dp(activity, 12), 0, Ui.dp(activity, 12), 0);
        return t;
    }

    /** Shows or hides the controls with the rest of the bars. */
    void bars(boolean on, int left, int right, int bottom) {
        controls.setVisibility(on ? VISIBLE : GONE);
        controls.setPadding(left, 0, right, bottom);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
        surface = new Surface(t);
        open();
    }

    private void open() {
        player = new MediaPlayer();
        try {
            player.setDataSource(activity, uri);
            player.setSurface(surface);
            player.setOnVideoSizeChangedListener((p, w, h) -> {
                width = w;
                height = h;
                fitVideo();
            });
            player.setOnPreparedListener(p -> {
                ready = true;
                bar.setMax(p.getDuration());
                total.setText(PhotoGrid.time(p.getDuration()));
                if (muted) p.setVolume(0, 0);
                if (resumeAt > 0) p.seekTo(resumeAt, MediaPlayer.SEEK_CLOSEST);
                start();
            });
            player.setOnCompletionListener(p -> stopped());
            player.setOnErrorListener((p, what, extra) -> {
                Toast.makeText(activity, R.string.cannot_play, Toast.LENGTH_SHORT).show();
                ready = false;
                stopped();
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            Toast.makeText(activity, R.string.cannot_play, Toast.LENGTH_SHORT).show();
        }
    }

    private void fitVideo() {
        if (width == 0 || height == 0 || getWidth() == 0) return;
        float scale = Math.min(getWidth() / (float) width, getHeight() / (float) height);
        texture.setLayoutParams(new LayoutParams(Math.round(width * scale), Math.round(height * scale), Gravity.CENTER));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        post(this::fitVideo);
    }

    private void start() {
        audio.requestAudioFocus(focus);
        player.start();
        setKeepScreenOn(true);
        Icons.set(play, R.drawable.ic_pause, R.string.pause);
        removeCallbacks(tick);
        post(tick);
    }

    private void stopped() {
        setKeepScreenOn(false);
        removeCallbacks(tick);
        audio.abandonAudioFocusRequest(focus);
        Icons.set(play, R.drawable.ic_play, R.string.play);
        if (ready) progress();
    }

    private void progress() {
        if (dragging) return;
        bar.setProgress(player.getCurrentPosition());
        now.setText(PhotoGrid.time(player.getCurrentPosition()));
    }

    void pause() {
        if (player != null && ready && player.isPlaying()) {
            player.pause();
            stopped();
        }
    }

    private void toggle() {
        if (!ready) return;
        if (player.isPlaying()) pause();
        else start();
    }

    private void mute() {
        muted = !muted;
        if (player != null) player.setVolume(muted ? 0 : 1, muted ? 0 : 1);
        Icons.set(mute, muted ? R.drawable.ic_mute : R.drawable.ic_volume, muted ? R.string.unmute : R.string.mute);
    }

    /** Sideways and without bars, or back. */
    private void fullScreen() {
        landscape = !landscape;
        activity.setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        tapped.run();
    }

    /** Frees the player; the screen can open it again where it was. */
    int release() {
        removeCallbacks(tick);
        setKeepScreenOn(false);
        int at = ready ? player.getCurrentPosition() : resumeAt;
        if (player != null) player.release();
        player = null;
        ready = false;
        audio.abandonAudioFocusRequest(focus);
        if (landscape) activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        return at;
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
        if (player != null) {
            resumeAt = ready ? player.getCurrentPosition() : resumeAt;
            player.release();
            player = null;
            ready = false;
            stopped();
        }
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {}

    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}
}
