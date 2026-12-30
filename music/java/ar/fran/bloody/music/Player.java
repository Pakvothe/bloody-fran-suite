package ar.fran.bloody.music;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The one player of the process: the queue, the MediaPlayer and the one after it for gapless playing, audio focus and
 * the sleep timer. Everything runs on the main thread. While paused for a while it lets all of it go; the queue and the
 * position are on disk.
 */
final class Player {
    static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;
    static final int SLEEP_END = -1;
    static final float[] SPEEDS = {0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};

    private static final long IDLE = 5 * 60_000, IDLE_IN_CALL = 60 * 60_000, SAVE_EVERY = 15_000, FADE = 10_000;

    private static Player instance;

    static Player get(Context c) {
        if (instance == null) instance = new Player(c.getApplicationContext());
        return instance;
    }

    final List<Song> queue = new ArrayList<>();
    private int[] ranks = new int[0];
    int current;
    boolean shuffle;
    int repeat;
    /** The key of the book playing; null when it is music. */
    String book;
    float speed = 1;
    /** Wants to sound; it may still be preparing. */
    boolean playing;

    private final Context c;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Runnable> listeners = new ArrayList<>();
    PlaybackService service;

    private MediaPlayer mp, after;
    private boolean prepared, afterAttached;
    private int afterIndex = -1;
    /** Where to start, while there is no prepared player; or the target of a seek not yet done. */
    private int position, seeking = -1;
    private int failures;
    private boolean restored, external;

    private final AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    private AudioFocusRequest focus;
    private boolean resumeOnFocus, noisyOn;
    private final PowerManager.WakeLock between;

    /** Minutes of the running sleep timer, {@link #SLEEP_END}, or 0. */
    int sleep;
    private long sleepAt;
    private float volume = 1;

    private Player(Context c) {
        this.c = c;
        // MediaPlayer keeps the processor awake while it plays; this one covers the gap from one file to the next.
        between = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bloody:next");
        between.setReferenceCounted(false);
        SharedPreferences s = c.getSharedPreferences("state", 0);
        shuffle = s.getBoolean("shuffle", false);
        repeat = s.getInt("repeat", REPEAT_OFF);
    }

    void listen(Runnable r, boolean on) {
        if (on) listeners.add(r);
        else listeners.remove(r);
    }

    private void changed() {
        if (service != null) service.update();
        for (int i = 0; i < listeners.size(); i++) listeners.get(i).run();
    }

    Song song() {
        return current >= 0 && current < queue.size() ? queue.get(current) : null;
    }

    int position() {
        if (seeking >= 0) return seeking;
        return prepared ? mp.getCurrentPosition() : position;
    }

    int duration() {
        Song s = song();
        if (s == null) return 0;
        return s.duration > 0 || !prepared ? s.duration : Math.max(0, mp.getDuration());
    }

    /** The text of what is playing changed. */
    void touch() {
        changed();
    }

    boolean isExternal() {
        return external;
    }

    // Starting

    /** Replaces the queue. With {@code from} negative, a shuffled queue starts anywhere. */
    void start(List<Song> songs, int from, boolean shuffled, String bookKey, int at) {
        if (songs.isEmpty()) return;
        saveBook();
        dropPlayers();
        external = false;
        restored = true;
        book = bookKey;
        speed = bookKey == null ? 1 : Store.book(c, bookKey).speed;
        queue.clear();
        queue.addAll(songs);
        ranks = new int[queue.size()];
        for (int i = 0; i < ranks.length; i++) ranks[i] = i;
        current = from >= 0 ? from : (int) (Math.random() * queue.size());
        shuffle = shuffled && bookKey == null;
        if (shuffle) edit(Core.SHUFFLE, 0, null);
        position = at;
        failures = 0;
        saveQueue();
        play();
        save();
    }

    /** A file from another app: it plays alone and leaves what was saved as it was. */
    void startExternal(Song s) {
        saveBook();
        save();
        dropPlayers();
        external = true;
        book = null;
        speed = 1;
        shuffle = false;
        queue.clear();
        queue.add(s);
        ranks = new int[]{0};
        current = 0;
        position = 0;
        failures = 0;
        play();
    }

    /** A book where it was left. */
    void startBook(Library l, Group b) {
        List<Song> chapters = l.songs(b.songs);
        Store.Mark m = Store.book(c, b.key);
        int at = 0, ms = 0;
        for (int i = 0; i < chapters.size(); i++) {
            if (chapters.get(i).path().equals(m.path)) {
                at = i;
                ms = m.position;
                break;
            }
        }
        if (b.key.equals(book) && !external && song() != null) play();
        else start(chapters, at, false, b.key, ms);
    }

    // Controls

    void toggle() {
        if (playing) pause();
        else play();
    }

    void play() {
        resumeOnFocus = false;
        if (queue.isEmpty()) {
            // A headset button or a car, before anything was read.
            if (!restored) Library.with(c, () -> {
                if (!queue.isEmpty()) play();
            });
            return;
        }
        if (!focus()) {
            Toast.makeText(c, R.string.cannot_now, Toast.LENGTH_SHORT).show();
            return;
        }
        playing = true;
        handler.removeCallbacks(idle);
        if (mp == null) prepare();
        else if (prepared) begin();
        noisy(true);
        PlaybackService.start(c);
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, SAVE_EVERY);
        scheduleSleep();
        changed();
    }

    void pause() {
        resumeOnFocus = false;
        stop(IDLE);
    }

    private void stop(long idleFor) {
        playing = false;
        if (prepared && mp.isPlaying()) mp.pause();
        restoreVolume();
        noisy(false);
        handler.removeCallbacks(periodic);
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(idle);
        handler.postDelayed(idle, idleFor);
        scheduleSleep();
        save();
        changed();
    }

    /** Paused long enough, or swiped away: the service, the players and the focus go. */
    final Runnable idle = this::release;

    void release() {
        if (playing) return;
        position = position();
        dropPlayers();
        abandon();
        resumeOnFocus = false;
        sleep = 0;
        handler.removeCallbacksAndMessages(null);
        if (service != null) service.shutdown();
        changed();
    }

    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            if (!playing) return;
            // It really sounds. Being ready is not enough: a damaged file may fail right after, round and round.
            if (position() > 0) failures = 0;
            save();
            handler.postDelayed(this, SAVE_EVERY);
        }
    };

    /** To the next or the previous one; {@code ended}: the file finished by itself. */
    void next(boolean forward, boolean ended) {
        if (queue.isEmpty()) return;
        // Back goes to the start of what is playing first, but not in a book, where the thirty seconds do that.
        if (!forward && book == null && position() > 3000) {
            seek(0);
            return;
        }
        int to = Core.step(queue.size(), current, repeat, forward, ended);
        if (to < 0) {
            finished();
        } else {
            go(to, 0);
        }
    }

    /** The queue ran out: back to its start, paused. */
    private void finished() {
        dropPlayers();
        position = 0;
        current = 0;
        stop(IDLE);
        if (book != null && !external) {
            // Heard to the end: the next time it starts over, and it is not offered as "continue".
            Store.Mark m = Store.book(c, book);
            m.path = "";
            m.position = 0;
            m.played = System.currentTimeMillis();
            Store.book(c, book, m);
        }
    }

    void go(int index, int at) {
        if (index < 0 || index >= queue.size()) return;
        saveBook();
        dropPlayers();
        current = index;
        position = at;
        if (playing) {
            prepare();
            scheduleSleep();
        } else {
            handler.removeCallbacks(idle);
            handler.postDelayed(idle, IDLE);
        }
        save();
        changed();
    }

    /** Plays entry {@code index} of the queue. */
    void jump(int index) {
        failures = 0;
        if (index != current) go(index, 0);
        play();
    }

    void seek(int ms) {
        ms = Math.max(0, duration() > 0 ? Math.min(ms, duration()) : ms);
        if (prepared) {
            seeking = ms;
            mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
            // What follows may no longer be right with a sleep timer at the end of this track.
            scheduleSleep();
        } else {
            position = ms;
        }
        save();
        changed();
    }

    /** Thirty seconds back or forward; in a book it crosses from one chapter to another. */
    void skip(int delta) {
        if (song() == null) return;
        if (book == null) {
            seek(position() + delta);
            return;
        }
        int[] lengths = lengths();
        Core.Place p = Core.seek(lengths, current, position(), delta);
        if (p == null) return;
        if (p.chapter == current) seek(p.position);
        else go(p.chapter, p.position);
    }

    int[] lengths() {
        int[] r = new int[queue.size()];
        for (int i = 0; i < r.length; i++) r[i] = queue.get(i).duration;
        return r;
    }

    void setSpeed(float to) {
        speed = to;
        if (book != null) {
            Store.Mark m = Store.book(c, book);
            m.speed = to;
            Store.book(c, book, m);
        }
        if (prepared && playing) applySpeed(mp);
        prepareAfter();
        scheduleSleep();
        changed();
    }

    // The queue

    void setShuffle(boolean on) {
        if (book != null) return;
        shuffle = on;
        if (!queue.isEmpty()) edit(on ? Core.SHUFFLE : Core.UNSHUFFLE, 0, null);
        queueChanged();
    }

    void setRepeat(int to) {
        repeat = to;
        if (prepared) mp.setLooping(to == REPEAT_ONE && sleep != SLEEP_END);
        prepareAfter();
        save();
        changed();
    }

    void playNext(List<Song> songs) {
        add(Core.PLAY_NEXT, songs);
    }

    void add(List<Song> songs) {
        add(Core.ADD, songs);
    }

    private void add(int action, List<Song> songs) {
        if (songs.isEmpty()) return;
        // Music added to a book, or anything to a borrowed file, starts its own queue.
        if (queue.isEmpty() || book != null || external) {
            start(songs, 0, false, null, 0);
            return;
        }
        edit(action, 0, songs);
        queueChanged();
    }

    void remove(int index) {
        boolean wasCurrent = index == current;
        if (wasCurrent) dropPlayers();
        edit(Core.REMOVE, index, null);
        if (queue.isEmpty()) {
            position = 0;
            stop(IDLE);
        } else if (wasCurrent) {
            position = 0;
            if (playing) prepare();
        }
        queueChanged();
    }

    void move(int from, int to) {
        if (to < 0 || to >= queue.size()) return;
        edit(Core.MOVE, from, to, null);
        queueChanged();
    }

    private void queueChanged() {
        prepareAfter();
        saveQueue();
        save();
        changed();
    }

    private void edit(int action, int a, List<Song> added) {
        edit(action, a, added == null ? 0 : added.size(), added);
    }

    private void edit(int action, int a, int b, List<Song> added) {
        Core.Edit e = Core.queue(action, a, b, shuffle, System.nanoTime(), current, ranks);
        if (e == null) return;
        List<Song> old = new ArrayList<>(queue);
        queue.clear();
        for (int from : e.from) queue.add(from < 0 ? added.get(from - Core.NEW) : old.get(from));
        ranks = e.rank;
        current = e.current;
    }

    /** A folder was marked as a book: what is playing from it leaves the music queue. */
    void forget(String folder) {
        for (int i = queue.size() - 1; i >= 0; i--) if (i < queue.size() && queue.get(i).folder.startsWith(folder)) remove(i);
    }

    /** The library was read again: the same files, as they are now. What is gone leaves the queue. */
    static void libraryChanged(Context c, Library l, boolean readable) {
        // Without access an empty library is not the truth.
        if (!readable) return;
        Player p = get(c);
        if (p.external) return;
        if (!p.restored) p.restore(l);
        else p.refresh(l);
        p.changed();
    }

    private void refresh(Library l) {
        Song playingNow = song();
        boolean dropped = false;
        for (int i = queue.size() - 1; i >= 0; i--) {
            Song now = l.byPath(queue.get(i).path());
            if (now != null) {
                queue.set(i, now);
            } else if (i != current) {
                edit(Core.REMOVE, i, null);
                dropped = true;
            }
        }
        // The one playing is gone too.
        if (playingNow != null && l.byPath(playingNow.path()) == null) {
            remove(current);
        } else if (dropped) {
            prepareAfter();
            saveQueue();
            save();
        }
    }

    private void restore(Library l) {
        restored = true;
        SharedPreferences s = c.getSharedPreferences("state", 0);
        String path = s.getString("path", "");
        List<String> lines = Store.read(queueFile());
        if (lines == null) return;
        List<Integer> rank = new ArrayList<>();
        current = 0;
        position = 0;
        int saved = s.getInt("index", 0), line = 0;
        boolean found = false;
        for (String entry : lines) {
            int tab = entry.indexOf('\t');
            Song song = tab < 0 ? null : l.byPath(entry.substring(tab + 1));
            if (song != null) {
                int r;
                try {
                    r = Integer.parseInt(entry.substring(0, tab));
                } catch (NumberFormatException e) {
                    r = line;
                }
                // The same file may be in the queue twice: the saved index tells which.
                if (song.path().equals(path) && (!found || line <= saved)) {
                    current = queue.size();
                    position = s.getInt("position", 0);
                    found = true;
                }
                queue.add(song);
                rank.add(r);
            }
            line++;
        }
        ranks = new int[rank.size()];
        for (int i = 0; i < ranks.length; i++) ranks[i] = rank.get(i);
        book = s.getString("book", null);
        if (book != null && Library.find(l.books, book) == null) book = null;
        speed = book == null ? 1 : Store.book(c, book).speed;
    }

    // Saving

    private File queueFile() {
        return new File(c.getFilesDir(), "queue");
    }

    private void saveQueue() {
        if (external || !restored) return;
        List<String> lines = new ArrayList<>(queue.size());
        for (int i = 0; i < queue.size(); i++) lines.add(ranks[i] + "\t" + queue.get(i).path());
        File f = queueFile();
        Library.disk().execute(() -> Store.write(f, lines));
    }

    void save() {
        if (external || !restored) return;
        Song s = song();
        c.getSharedPreferences("state", 0).edit()
                .putBoolean("shuffle", shuffle).putInt("repeat", repeat).putString("book", book)
                .putInt("index", current).putString("path", s == null ? "" : s.path()).putInt("position", position())
                .apply();
        saveBook();
    }

    private void saveBook() {
        Song s = song();
        if (external || !restored || book == null || s == null) return;
        int at = position();
        Store.Mark m = Store.book(c, book);
        // Nothing heard yet: opening a book is not having listened to it, and a finished one stays finished.
        if (!playing && at == 0 && m.path.isEmpty()) return;
        m.path = s.path();
        m.position = at;
        m.speed = speed;
        m.played = System.currentTimeMillis();
        Store.book(c, book, m);
    }

    // The MediaPlayers

    private MediaPlayer open(Song s) throws java.io.IOException {
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(attributes);
            p.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK);
            p.setDataSource(c, s.uri());
        } catch (java.io.IOException | RuntimeException e) {
            p.release();
            throw e;
        }
        return p;
    }

    private void prepare() {
        Song s = song();
        if (s == null) return;
        between.acquire(15_000);
        try {
            MediaPlayer p = open(s);
            mp = p;
            listenTo(p);
            p.setOnPreparedListener(m -> {
                if (mp != m) return;
                prepared = true;
                handler.removeCallbacks(watchdog);
                int length = m.getDuration();
                if (s.duration <= 0 && length > 0) s.duration = length;
                if (position > 0) {
                    seeking = position;
                    m.seekTo(position, MediaPlayer.SEEK_CLOSEST);
                }
                if (playing) begin();
                changed();
            });
            p.prepareAsync();
            handler.removeCallbacks(watchdog);
            handler.postDelayed(watchdog, 10_000);
        } catch (java.io.IOException | RuntimeException e) {
            Log.w("music", "cannot play " + s.path(), e);
            // Not from inside the caller, which may still be setting things up.
            handler.post(failed);
        }
    }

    /** A file that never gets ready is a damaged one. */
    private final Runnable watchdog = () -> {
        if (mp != null && !prepared && playing) failed();
    };

    private final Runnable failed = this::failed;

    private void listenTo(MediaPlayer p) {
        p.setOnErrorListener((m, what, extra) -> {
            Log.w("music", "player error " + what + " " + extra);
            if (m == mp) failed();
            else if (m == after) dropAfter();
            return true;
        });
        p.setOnCompletionListener(m -> {
            if (m == mp) completed();
        });
        p.setOnSeekCompleteListener(m -> {
            if (m != mp) return;
            seeking = -1;
            changed();
        });
    }

    /** Say it and go on to the next; after a few in a row, stop: never round and round. */
    private void failed() {
        Song s = song();
        dropPlayers();
        position = 0;
        if (s == null) return;
        Toast.makeText(c, c.getString(R.string.cannot_play, s.title), Toast.LENGTH_SHORT).show();
        failures++;
        int to = Core.step(queue.size(), current, repeat == REPEAT_ONE ? REPEAT_OFF : repeat, true, true);
        if (to < 0 || failures >= Math.min(queue.size(), 5)) {
            failures = 0;
            stop(IDLE);
        } else {
            go(to, 0);
        }
    }

    private void begin() {
        mp.setLooping(repeat == REPEAT_ONE && sleep != SLEEP_END);
        mp.setVolume(volume, volume);
        mp.start();
        applySpeed(mp);
        if (!afterAttached) prepareAfter();
    }

    /** Only while playing: on a paused player, setting a speed starts it. */
    private void applySpeed(MediaPlayer p) {
        try {
            if (p.getPlaybackParams().getSpeed() != speed) p.setPlaybackParams(p.getPlaybackParams().setSpeed(speed));
        } catch (RuntimeException unsupported) {
            Log.w("music", "cannot change the speed", unsupported);
        }
    }

    /** Gets the next file ready so that it starts on its own, without a gap. Not at other speeds than one. */
    private void prepareAfter() {
        dropAfter();
        if (!prepared || speed != 1 || repeat == REPEAT_ONE || sleep == SLEEP_END) return;
        int to = Core.step(queue.size(), current, repeat, true, true);
        if (to < 0) return;
        try {
            MediaPlayer p = open(queue.get(to));
            after = p;
            afterIndex = to;
            listenTo(p);
            p.setOnPreparedListener(m -> {
                if (after != m || mp == null) return;
                try {
                    mp.setNextMediaPlayer(m);
                    afterAttached = true;
                } catch (RuntimeException refused) {
                    Log.w("music", "no gapless", refused);
                    dropAfter();
                }
            });
            p.prepareAsync();
        } catch (java.io.IOException | RuntimeException e) {
            // It will be told when its turn comes.
            dropAfter();
        }
    }

    private void completed() {
        between.acquire(15_000);
        failures = 0;
        if (sleep == SLEEP_END) {
            sleep = 0;
            int to = Core.step(queue.size(), current, repeat == REPEAT_ONE ? REPEAT_OFF : repeat, true, true);
            if (to < 0) {
                finished();
            } else {
                stop(IDLE);
                go(to, 0);
            }
            return;
        }
        if (afterAttached && playing) {
            // The next one is already sounding.
            mp.release();
            mp = after;
            current = afterIndex;
            after = null;
            afterAttached = false;
            afterIndex = -1;
            seeking = -1;
            mp.setVolume(volume, volume);
            prepareAfter();
            scheduleSleep();
            save();
            changed();
            return;
        }
        position = 0;
        int to = Core.step(queue.size(), current, repeat, true, true);
        if (to < 0) finished();
        else go(to, 0);
    }

    private void dropAfter() {
        if (after == null) return;
        if (afterAttached && mp != null) {
            try {
                mp.setNextMediaPlayer(null);
            } catch (RuntimeException ignored) { /* releasing it is enough */ }
        }
        after.release();
        after = null;
        afterAttached = false;
        afterIndex = -1;
    }

    private void dropPlayers() {
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(failed);
        dropAfter();
        if (mp != null) mp.release();
        mp = null;
        prepared = false;
        seeking = -1;
    }

    // Focus and headphones

    private boolean focus() {
        AudioManager am = c.getSystemService(AudioManager.class);
        if (focus != null) am.abandonAudioFocusRequest(focus);
        AudioAttributes a = book == null ? attributes : new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(a)
                // A spoken book waits for a notification to end; music only gets quieter, which the system does.
                .setWillPauseWhenDucked(book != null)
                .setOnAudioFocusChangeListener(this::focusChanged, handler).build();
        return am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandon() {
        if (focus != null) c.getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus = null;
    }

    private void focusChanged(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_GAIN:
                if (resumeOnFocus) play();
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                if (playing || resumeOnFocus) pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && book == null) break;
                if (playing) {
                    stop(IDLE_IN_CALL);
                    resumeOnFocus = true;
                }
                break;
            default:
                break;
        }
    }

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) pause();
        }
    };

    private void noisy(boolean on) {
        if (on == noisyOn) return;
        noisyOn = on;
        if (!on) {
            c.unregisterReceiver(noisyReceiver);
            return;
        }
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(noisyReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(noisyReceiver, f);
    }

    // Sleep timer

    /** {@code minutes}, {@link #SLEEP_END} for the end of this track, or 0 to turn it off. */
    void setSleep(int minutes) {
        sleep = minutes;
        sleepAt = SystemClock.elapsedRealtime() + minutes * 60_000L;
        restoreVolume();
        if (prepared) mp.setLooping(repeat == REPEAT_ONE && minutes != SLEEP_END);
        prepareAfter();
        scheduleSleep();
        changed();
    }

    /** Milliseconds left of a timer in minutes. */
    long sleepLeft() {
        return Math.max(0, sleepAt - SystemClock.elapsedRealtime());
    }

    private void scheduleSleep() {
        handler.removeCallbacks(fade);
        if (sleep != 0) fade.run();
    }

    private final Runnable fade = new Runnable() {
        @Override public void run() {
            if (sleep == 0) return;
            long left;
            if (sleep == SLEEP_END) {
                // Nothing to count while paused: it is set again on play.
                if (!playing || !prepared) return;
                left = (long) ((duration() - position()) / speed);
            } else {
                left = sleepLeft();
                if (left <= 0) {
                    sleep = 0;
                    if (playing) pause();
                    else restoreVolume();
                    changed();
                    return;
                }
            }
            if (left > FADE) {
                restoreVolume();
                handler.postDelayed(this, left - FADE);
                return;
            }
            volume = Math.max(0.05f, left / (float) FADE);
            if (prepared) mp.setVolume(volume, volume);
            handler.postDelayed(this, 250);
        }
    };

    private void restoreVolume() {
        if (volume == 1) return;
        volume = 1;
        if (prepared) mp.setVolume(1, 1);
    }
}
