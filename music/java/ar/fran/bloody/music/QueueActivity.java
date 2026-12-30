package ar.fran.bloody.music;

import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ListView;

import ar.fran.bloody.R;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

import java.util.ArrayList;
import java.util.List;

/** What is going to play, in order: play, move and remove. */
public final class QueueActivity extends MusicActivity {
    private ListView list;
    private boolean started;
    private final Runnable changed = this::changed;

    private final Rows rows = new Rows() {
        @Override public int getCount() {
            return player().queue.size();
        }

        @Override void bind(RowView row, int i) {
            Player p = player();
            Song s = p.queue.get(i);
            boolean active = i == p.current;
            row.set(s.title, s.artist.isEmpty() ? getString(R.string.unknown_artist) : s.artist,
                    s.duration > 0 ? Core.time(s.duration) : "", active, false, () -> menu(i));
            row.number(String.valueOf(i + 1));
        }

        @Override void click(int i) {
            player().jump(i);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = Views.column(this);
        android.view.View save = Ui.iconButton(this, R.drawable.ic_list_add, getString(R.string.save_as_playlist), false, v -> {
            List<String> paths = new ArrayList<>();
            for (Song s : player().queue) if (s.external == null) paths.add(s.path());
            if (!paths.isEmpty()) Menus.newPlaylist(this, paths);
        });
        root.addView(Ui.bar(this, getString(player().book != null ? R.string.chapters : R.string.queue), v -> finish(), save));
        list = rows.list(this, null);
        root.addView(Views.narrow(this, list), new LinearLayout.LayoutParams(-1, 0, 1));
        setScreen(root);
        if (saved == null) list.setSelection(Math.max(0, player().current - 2));
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        player().listen(changed, true);
        changed();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        player().listen(changed, false);
    }

    private String shown = "";

    private void changed() {
        if (!started) return;
        Player p = player();
        if (p.queue.isEmpty()) {
            finish();
            return;
        }
        // Playing and pausing change nothing here.
        StringBuilder now = new StringBuilder().append(p.current);
        for (Song s : p.queue) now.append(',').append(s.id);
        if (shown.contentEquals(now)) return;
        shown = now.toString();
        rows.notifyDataSetChanged();
    }

    private void menu(int i) {
        Player p = player();
        if (i >= p.queue.size()) return;
        Song s = p.queue.get(i);
        Sheet sheet = new Sheet(this, s.title);
        sheet.row(R.drawable.ic_play, getString(R.string.play), null, () -> p.jump(i));
        if (p.book == null) {
            if (i > 0) sheet.row(R.drawable.ic_up, getString(R.string.move_up), null, () -> p.move(i, i - 1));
            if (i < p.queue.size() - 1) sheet.row(R.drawable.ic_down, getString(R.string.move_down), null, () -> p.move(i, i + 1));
            if (i != p.current && i != p.current + 1) {
                sheet.row(R.drawable.ic_play_next, getString(R.string.play_next), null,
                        () -> p.move(i, i < p.current ? p.current : p.current + 1));
            }
            sheet.row(R.drawable.b_close, getString(R.string.remove_from_queue), null, () -> p.remove(i));
        }
        if (s.external == null) {
            sheet.row(R.drawable.ic_list_add, getString(R.string.add_to_playlist), null, () -> Menus.addToPlaylist(this, List.of(s)));
        }
        sheet.row(R.drawable.b_info, getString(R.string.details), null, () -> Menus.details(this, s));
        sheet.show();
    }
}
