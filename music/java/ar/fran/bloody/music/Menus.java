package ar.fran.bloody.music;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.text.format.Formatter;
import android.widget.EditText;
import android.widget.Toast;

import ar.fran.bloody.R;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

import java.util.ArrayList;
import java.util.List;

/** The sheets of songs and lists of songs. */
final class Menus {
    private Menus() {}

    /** The options of any song: the caller puts its own rows first. */
    static void song(MusicActivity a, Sheet s, Song song) {
        List<Song> one = new ArrayList<>(List.of(song));
        s.row(R.drawable.ic_play_next, a.getString(R.string.play_next), null, () -> added(a, () -> a.player().playNext(one)));
        s.row(R.drawable.ic_queue, a.getString(R.string.add_to_queue), null, () -> added(a, () -> a.player().add(one)));
        if (song.external == null) {
            s.row(R.drawable.ic_list_add, a.getString(R.string.add_to_playlist), null, () -> addToPlaylist(a, one));
        }
        s.row(R.drawable.b_share, a.getString(R.string.share), null, () -> share(a, song));
        s.row(R.drawable.b_info, a.getString(R.string.details), null, () -> details(a, song));
        if (song.external == null) s.danger(R.drawable.b_delete, a.getString(R.string.delete), () -> a.delete(one));
    }

    private static void added(MusicActivity a, Runnable add) {
        boolean waiting = a.player().song() != null;
        add.run();
        if (waiting) Toast.makeText(a, R.string.added, Toast.LENGTH_SHORT).show();
    }

    static void queueRows(MusicActivity a, Sheet s, List<Song> songs) {
        s.row(R.drawable.ic_play_next, a.getString(R.string.play_next), null, () -> added(a, () -> a.player().playNext(songs)));
        s.row(R.drawable.ic_queue, a.getString(R.string.add_to_queue), null, () -> added(a, () -> a.player().add(songs)));
        s.row(R.drawable.ic_list_add, a.getString(R.string.add_to_playlist), null, () -> addToPlaylist(a, songs));
    }

    static void addToPlaylist(MusicActivity a, List<Song> songs) {
        List<String> paths = new ArrayList<>(songs.size());
        for (Song s : songs) paths.add(s.path());
        Sheet sheet = new Sheet(a, a.getString(R.string.add_to_playlist));
        sheet.row(R.drawable.b_add, a.getString(R.string.new_playlist), null, () -> newPlaylist(a, paths));
        for (Store.Playlist p : Store.playlists(a)) {
            sheet.row(R.drawable.ic_list, p.name, count(a, p.paths.size()), () -> {
                // Read again: the whole list as it is now, with what is missing from the phone too.
                Store.Playlist now = Store.playlist(a, p.key());
                if (now == null) return;
                now.paths.addAll(paths);
                Toast.makeText(a, now.save() ? R.string.added : R.string.cannot_save, Toast.LENGTH_SHORT).show();
                a.reload();
            });
        }
        sheet.show();
    }

    static void newPlaylist(MusicActivity a, List<String> paths) {
        name(a, a.getString(R.string.new_playlist), "", name -> {
            if (Store.create(a, name, paths) == null) Toast.makeText(a, R.string.cannot_save, Toast.LENGTH_LONG).show();
            a.reload();
        });
    }

    interface Named { void named(String name); }

    static void name(MusicActivity a, String title, String now, Named then) {
        EditText field = Ui.field(new EditText(a));
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setHint(R.string.name);
        field.setText(now);
        field.setSelectAllOnFocus(true);
        field.requestFocus();
        new Sheet(a, title).view(field).primary(a.getString(R.string.save), () -> {
            String name = field.getText().toString().replace('\n', ' ').trim();
            if (!name.isEmpty()) then.named(name);
        }).keyboard().show();
    }

    static String count(MusicActivity a, int n) {
        return a.getResources().getQuantityString(R.plurals.songs, n, n);
    }

    static void share(MusicActivity a, Song s) {
        Uri u = s.uri();
        Intent send = new Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(s.title, u));
        a.startActivity(Intent.createChooser(send, a.getString(R.string.share)));
    }

    static void details(MusicActivity a, Song s) {
        StringBuilder t = new StringBuilder();
        line(a, t, R.string.file, s.file);
        line(a, t, R.string.folder, s.folder);
        line(a, t, R.string.artist, s.artist);
        line(a, t, R.string.album, s.album);
        if (s.duration > 0) line(a, t, R.string.length, Core.time(s.duration));
        if (s.size > 0) {
            line(a, t, R.string.size, Formatter.formatShortFileSize(a, s.size));
            if (s.duration > 0) line(a, t, R.string.bitrate, (s.size * 8 / s.duration) + " kbps");
        }
        new Sheet(a, s.title).text(t.toString().trim()).show();
    }

    private static void line(MusicActivity a, StringBuilder t, int label, String value) {
        if (!value.isEmpty()) t.append(a.getString(label)).append(": ").append(value).append('\n');
    }

    /** Sleep timer: minutes, the end of the track, or off. */
    static void sleep(MusicActivity a) {
        Player p = a.player();
        Sheet s = new Sheet(a, a.getString(R.string.sleep_timer));
        if (p.sleep > 0) s.text(a.getString(R.string.sleep_left, Core.time(p.sleepLeft())));
        for (int minutes : new int[]{10, 15, 30, 45, 60, 90}) {
            s.option(a.getResources().getQuantityString(R.plurals.minutes, minutes, minutes), p.sleep == minutes,
                    () -> p.setSleep(minutes));
        }
        s.option(a.getString(R.string.end_of_track), p.sleep == Player.SLEEP_END, () -> p.setSleep(Player.SLEEP_END));
        s.option(a.getString(R.string.off), p.sleep == 0, () -> p.setSleep(0));
        s.show();
    }

    static String speed(float v) {
        return (v == (int) v ? Integer.toString((int) v) : Float.toString(v)) + "×";
    }

    static void speedSheet(MusicActivity a) {
        Player p = a.player();
        Sheet s = new Sheet(a, a.getString(R.string.speed));
        for (float v : Player.SPEEDS) s.option(speed(v), p.speed == v, () -> p.setSpeed(v));
        s.show();
    }
}
