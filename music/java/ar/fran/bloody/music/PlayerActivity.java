package ar.fran.bloody.music;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import ar.fran.bloody.R;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** What is playing, big. Also opens audio files from other apps. */
public final class PlayerActivity extends MusicActivity {
    private Views.Cover cover;
    private TextView title, under, elapsed, total, chapter;
    private SeekBar bar;
    private ImageView play;
    private LinearLayout toggles;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean started, dragging, built, wasBook, compact;
    private String state = "";
    private final Runnable show = this::show;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) open(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        open(intent);
    }

    /** ACTION_VIEW of an audio file: only content addresses, which come with the right to read them. */
    private void open(Intent intent) {
        if (!Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri u = intent.getData();
        if (u == null || !"content".equals(u.getScheme())) return;
        Song s = new Song();
        s.external = u;
        String last = u.getLastPathSegment();
        s.file = last == null ? "" : last;
        try (Cursor q = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                if (q.getString(0) != null) s.file = q.getString(0);
                s.size = q.getLong(1);
            }
        } catch (RuntimeException e) {
            android.util.Log.w("music", "no name for " + u, e);
        }
        s.title = s.file;
        player().startExternal(s);
        // The tags, read aside: a slow provider must not hold the screen.
        android.content.Context c = getApplicationContext();
        Library.disk().execute(() -> {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(c, u);
                String title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                String artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                String album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                handler.post(() -> {
                    if (title != null && !title.isEmpty()) s.title = title;
                    if (artist != null) s.artist = artist;
                    if (album != null) s.album = album;
                    player().touch();
                });
            } catch (RuntimeException e) {
                android.util.Log.w("music", "no tags in " + u, e);
            } finally {
                try {
                    r.release();
                } catch (Exception ignored) { /* nothing to do */ }
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        player().listen(show, true);
        // After the process was closed the queue comes back with the library.
        if (player().song() == null && Library.allowed(this)) {
            Library.with(this, () -> {
                if (!started) return;
                if (player().song() == null) finish();
                else show();
            });
        } else if (player().song() == null) {
            finish();
            return;
        }
        built = false;
        show();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        player().listen(show, false);
        handler.removeCallbacks(tick);
    }

    @Override void reload() {
        built = false;
        show();
    }

    private void build() {
        Player p = player();
        Song s = p.song();
        boolean book = p.book != null;
        wasBook = book;
        built = true;
        state = "";
        Configuration c = getResources().getConfiguration();
        boolean wide = c.screenWidthDp > c.screenHeightDp && c.screenWidthDp >= 480;

        View queue = Ui.iconButton(this, R.drawable.ic_queue, getString(book ? R.string.chapters : R.string.queue), false,
                v -> startActivity(new Intent(this, QueueActivity.class)));
        View more = Ui.iconButton(this, R.drawable.b_more, getString(R.string.b_more), false, v -> menu());
        // A phone on its side has very little height: tighter, so that nothing hides below.
        compact = wide && c.screenHeightDp < 360;
        LinearLayout root = Views.column(this);
        root.addView(Ui.bar(this, getString(book ? R.string.book : R.string.playing), v -> finish(), queue, more));

        cover = new Views.Cover(this, book ? R.drawable.ic_book : R.drawable.ic_note, 480);

        LinearLayout controls = Views.column(this);
        title = Ui.title(this, "");
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        controls.addView(title, Views.margins(this, -1, -2, 24, compact ? 0 : 8, 24, 0));
        under = Ui.detail(this, "");
        under.setTextSize(16);
        under.setGravity(Gravity.CENTER);
        under.setMaxLines(2);
        under.setEllipsize(TextUtils.TruncateAt.END);
        controls.addView(under, Views.margins(this, -1, -2, 24, compact ? 0 : 2, 24, 0));

        bar = new SeekBar(this);
        bar.setProgressTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setThumbTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(getColor(R.color.dim)));
        bar.setMinimumHeight(Ui.dp(this, 48));
        bar.setKeyProgressIncrement(10_000);
        bar.setContentDescription(getString(R.string.position));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int value, boolean user) {
                if (!user) return;
                elapsed.setText(Core.time(value));
                // Keys and TalkBack move it without a drag.
                if (!dragging) player().seek(value);
            }

            @Override public void onStartTrackingTouch(SeekBar b) {
                dragging = true;
            }

            @Override public void onStopTrackingTouch(SeekBar b) {
                dragging = false;
                player().seek(b.getProgress());
            }
        });
        controls.addView(bar, Views.margins(this, -1, -2, 8, compact ? 0 : 8, 8, 0));
        LinearLayout times = new LinearLayout(this);
        elapsed = Ui.figure(this, "", 14);
        elapsed.setTextColor(getColor(R.color.text_dim));
        total = Ui.figure(this, "", 14);
        total.setTextColor(getColor(R.color.text_dim));
        total.setGravity(Gravity.END);
        times.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(total, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(times, Views.margins(this, -1, -2, 24, -4, 24, 0));
        chapter = Ui.detail(this, "");
        chapter.setGravity(Gravity.CENTER);
        if (book) controls.addView(chapter, Views.margins(this, -1, -2, 24, 4, 24, 0));

        LinearLayout transport = new LinearLayout(this);
        transport.setGravity(Gravity.CENTER);
        play = Views.round(this, R.drawable.ic_play, getString(R.string.play), true, 40, v -> player().toggle());
        if (book) {
            step(transport, R.drawable.ic_back30, R.string.back_30, v -> player().skip(-30_000));
            step(transport, R.drawable.ic_previous, R.string.previous_chapter, v -> player().next(false, false));
        } else {
            step(transport, R.drawable.ic_previous, R.string.previous, v -> player().next(false, false));
        }
        // Five buttons have to fit in 320dp.
        int big = compact ? 64 : book ? 72 : 88;
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Ui.dp(this, big), Ui.dp(this, big));
        l.setMargins(Ui.dp(this, book ? 4 : 24), 0, Ui.dp(this, book ? 4 : 24), 0);
        transport.addView(play, l);
        if (book) {
            step(transport, R.drawable.ic_next, R.string.next_chapter, v -> player().next(true, false));
            step(transport, R.drawable.ic_forward30, R.string.forward_30, v -> player().skip(30_000));
        } else {
            step(transport, R.drawable.ic_next, R.string.next, v -> player().next(true, false));
        }
        transport.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        controls.addView(transport, Views.margins(this, -1, -2, 8, compact ? 0 : 8, 8, compact ? 4 : 8));

        toggles = new LinearLayout(this);
        toggles.setBaselineAligned(false);
        controls.addView(toggles, Views.margins(this, -1, -2, 16, compact ? 0 : 8, 16, compact ? 4 : 16));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        if (wide) {
            LinearLayout sides = new LinearLayout(this);
            LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -1, 4);
            half.setMargins(Ui.dp(this, 16), Ui.dp(this, 8), 0, Ui.dp(this, 16));
            sides.addView(cover, half);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            scroll.addView(controls);
            sides.addView(scroll, new LinearLayout.LayoutParams(0, -1, 6));
            root.addView(sides, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            LinearLayout all = Views.column(this);
            // The cover takes what the controls leave, and gives way on a small screen or with large text.
            all.addView(cover, Views.margins(this, -1, 0, 32, 8, 32, 8));
            ((LinearLayout.LayoutParams) cover.getLayoutParams()).weight = 1;
            all.addView(controls);
            scroll.addView(all);
            root.addView(Views.narrow(this, scroll), new LinearLayout.LayoutParams(-1, 0, 1));
        }
        setScreen(root);
    }

    private void step(LinearLayout row, int icon, int word, View.OnClickListener click) {
        ImageView b = Views.round(this, icon, getString(word), false, 32, click);
        boolean book = player().book != null;
        row.addView(b, new LinearLayout.LayoutParams(Ui.dp(this, book ? 52 : 64), Ui.dp(this, 64)));
    }

    /** The row of switches under the buttons; built again only when one of them changes. */
    private void switches() {
        Player p = player();
        String now = p.shuffle + " " + p.repeat + " " + p.sleep + " " + p.speed;
        if (now.equals(state)) return;
        state = now;
        toggles.removeAllViews();
        TextView sleep = Views.toggle(this, R.drawable.ic_sleep, getString(p.sleep > 0 ? R.string.sleep_on : R.string.sleep),
                p.sleep != 0, v -> Menus.sleep(this));
        View[] all;
        if (p.book != null) {
            all = new View[]{Views.toggle(this, R.drawable.ic_speed, getString(R.string.speed_is, Menus.speed(p.speed)), p.speed != 1,
                    v -> Menus.speedSheet(this)), sleep};
        } else {
            TextView shuffle = Views.toggle(this, R.drawable.ic_shuffle, getString(R.string.shuffle), p.shuffle,
                    v -> player().setShuffle(!player().shuffle));
            int word = p.repeat == Player.REPEAT_ONE ? R.string.repeat_one : p.repeat == Player.REPEAT_ALL ? R.string.repeat_all : R.string.repeat_off;
            TextView repeat = Views.toggle(this, p.repeat == Player.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat,
                    getString(word), p.repeat != Player.REPEAT_OFF, v -> player().setRepeat((player().repeat + 1) % 3));
            all = new View[]{shuffle, repeat, sleep};
        }
        for (int i = 0; i < all.length; i++) {
            if (compact) {
                TextView t = (TextView) all[i];
                t.setMinHeight(Ui.dp(this, 48));
                t.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 4), 0);
                Drawable icon = t.getCompoundDrawablesRelative()[1];
                t.setCompoundDrawablesRelative(icon, null, null, null);
            }
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) l.setMarginStart(Ui.dp(this, 8));
            toggles.addView(all[i], l);
        }
    }

    private void show() {
        if (!started) return;
        Player p = player();
        Song s = p.song();
        if (s == null) {
            if (built) finish();
            return;
        }
        if (!built || wasBook != (p.book != null)) build();
        set(title, s.title);
        boolean book = p.book != null;
        Library l = Library.current;
        String who = s.artist.isEmpty() ? (s.external != null ? "" : getString(R.string.unknown_artist)) : s.artist;
        if (book) {
            Group g = l == null ? null : Library.find(l.books, p.book);
            who = g != null ? g.name : s.album;
            Core.Place place = Core.seek(p.lengths(), p.current, p.position(), 0);
            String at = getString(R.string.chapter_of, p.current + 1, p.queue.size());
            if (place != null && place.total > 0) at += " · " + getString(R.string.time_left, Core.time(place.total - place.elapsed));
            set(chapter, at);
        } else if (!s.album.isEmpty()) {
            who = who.isEmpty() ? s.album : who + " · " + s.album;
        }
        set(under, who);
        cover.set(Covers.get(this).get(s, Math.min(Ui.dp(this, 320), 720), show));
        String word = getString(p.playing ? R.string.pause : R.string.play);
        if (!word.equals(play.getContentDescription())) {
            play.setContentDescription(word);
            play.setImageDrawable(Ui.icon(this, p.playing ? R.drawable.ic_pause : R.drawable.ic_play, R.color.on_accent, 40));
        }
        switches();
        time();
        handler.removeCallbacks(tick);
        if (p.playing) handler.postDelayed(tick, 500);
    }

    private static void set(TextView t, String s) {
        if (!TextUtils.equals(t.getText(), s)) t.setText(s);
    }

    private void time() {
        int length = player().duration();
        if (bar.getMax() != length) bar.setMax(length);
        set(total, length > 0 ? Core.time(length) : "");
        if (dragging) return;
        int at = player().position();
        bar.setProgress(at);
        set(elapsed, Core.time(at));
    }

    /** Only while the screen is showing and something plays. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!started || !player().playing) return;
            time();
            handler.postDelayed(this, 500);
        }
    };

    private void menu() {
        Song s = player().song();
        if (s == null) return;
        Sheet sheet = new Sheet(this, s.title);
        if (s.external == null) {
            sheet.row(R.drawable.ic_list_add, getString(R.string.add_to_playlist), null,
                    () -> Menus.addToPlaylist(this, java.util.List.of(s)));
        }
        sheet.row(R.drawable.b_share, getString(R.string.share), null, () -> Menus.share(this, s));
        sheet.row(R.drawable.b_info, getString(R.string.details), null, () -> Menus.details(this, s));
        if (s.external == null) {
            sheet.danger(R.drawable.b_delete, getString(R.string.delete), () -> delete(new java.util.ArrayList<>(java.util.List.of(s))));
        }
        sheet.show();
    }
}
