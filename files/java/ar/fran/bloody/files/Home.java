package ar.fran.bloody.files;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The first screen: how full each volume is, the usual folders as cards, and the tools. */
final class Home {
    interface Go {
        void folder(File dir);
        void space();
        void duplicates();
        void trash();
    }

    private Home() {}

    private static LinearLayout.LayoutParams below(Context c, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = Ui.dp(c, top);
        return l;
    }

    private static void section(Context c, LinearLayout into, int title) {
        TextView t = Ui.label(c, c.getString(title));
        t.setPadding(Ui.dp(c, 4), 0, 0, 0);
        into.addView(t, below(c, 24));
    }

    static void fill(Context c, LinearLayout into, List<Storage.Volume> volumes, int widthDp, Go go) {
        into.removeAllViews();
        for (Storage.Volume v : volumes) into.addView(volume(c, v, go), below(c, into.getChildCount() == 0 ? 0 : 12));

        section(c, into, R.string.folders);
        File main = Environment.getExternalStorageDirectory();
        String[] dirs = {Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DCIM, Environment.DIRECTORY_PICTURES,
                Environment.DIRECTORY_DOCUMENTS, Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_MOVIES};
        int[] names = {R.string.downloads, R.string.camera, R.string.pictures, R.string.documents, R.string.music,
                R.string.videos};
        int[] icons = {R.drawable.ic_folder, R.drawable.ic_image, R.drawable.ic_image, R.drawable.ic_file,
                R.drawable.ic_audio, R.drawable.ic_video};
        List<View> cards = new ArrayList<>();
        for (int i = 0; i < dirs.length; i++) {
            File dir = new File(main, dirs[i]);
            if (dir.isDirectory()) cards.add(card(c, icons[i], c.getString(names[i]), () -> go.folder(dir)));
        }
        // Pairs on a phone, more where there is room.
        float text = c.getResources().getConfiguration().fontScale;
        int columns = Math.max(text > 1.5f ? 1 : 2, Math.min(4, (int) (widthDp / (200 * text))));
        for (int i = 0; i < cards.size(); i += columns) {
            LinearLayout line = new LinearLayout(c);
            // A card left alone on the last line takes all of it.
            int places = i > 0 && cards.size() - i == 1 ? 1 : columns;
            for (int k = 0; k < places; k++) {
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -1, 1);
                if (k > 0) l.setMarginStart(Ui.dp(c, 12));
                line.addView(i + k < cards.size() ? cards.get(i + k) : new View(c), l);
            }
            into.addView(line, below(c, i == 0 ? 8 : 12));
        }

        section(c, into, R.string.tools);
        LinearLayout tools = Ui.card(c);
        tools.addView(Ui.row(c, R.drawable.ic_space, c.getString(R.string.space), c.getString(R.string.space_hint),
                x -> go.space()));
        tools.addView(Ui.row(c, R.drawable.ic_copies, c.getString(R.string.duplicates),
                c.getString(R.string.duplicates_hint), x -> go.duplicates()));
        tools.addView(Ui.row(c, R.drawable.ic_trash, c.getString(R.string.trash), null, x -> go.trash()));
        into.addView(tools, below(c, 8));
    }

    private static View volume(Context c, Storage.Volume v, Go go) {
        long total = 0, free = 0;
        try {
            StatFs fs = new StatFs(v.root.getPath());
            total = fs.getTotalBytes();
            free = fs.getAvailableBytes();
        } catch (IllegalArgumentException ignored) { /* just removed */ }
        LinearLayout card = Ui.card(c);
        card.setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16));
        card.addView(Ui.label(c, v.name));
        // The number and its unit stay on one line.
        float text = c.getResources().getConfiguration().fontScale;
        TextView used = Ui.figure(c, Format.size(total - free), 40 / Math.max(1, text / 1.25f));
        card.addView(used, below(c, 4));
        card.addView(Ui.detail(c, c.getString(R.string.of_total, Format.size(total), Format.size(free))));
        Bar bar = new Bar(c);
        bar.set(total == 0 ? 0 : (float) (total - free) / total);
        card.addView(bar, below(c, 12));
        card.setForeground(Ui.round(c, 0, 14));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(x -> go.folder(v.root));
        return card;
    }

    private static View card(Context c, int icon, String name, Runnable open) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 14));
        card.setBackground(Ui.control(c, 14));
        ImageView i = new ImageView(c);
        i.setImageDrawable(Ui.icon(c, icon, R.color.text_dim, 24));
        card.addView(i, new LinearLayout.LayoutParams(Ui.dp(c, 24), Ui.dp(c, 24)));
        TextView t = Ui.body(c, name);
        t.setGravity(Gravity.START);
        card.addView(t, below(c, 12));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(x -> open.run());
        return card;
    }
}
