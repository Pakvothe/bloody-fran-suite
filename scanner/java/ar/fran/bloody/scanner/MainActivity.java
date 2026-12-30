package ar.fran.bloody.scanner;

import android.content.Intent;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** The two things the app does, and below them the documents made with it. */
public final class MainActivity extends BloodyActivity {
    private final List<Library.Doc> docs = new ArrayList<>();
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(48);
    private final Set<String> pending = new HashSet<>();
    private ListView list;
    private LinearLayout header;
    private Draft draft;
    /** 0 loading, 1 listed, 2 failed. */
    private int state;
    private ContentObserver watching;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        draft = Screen.draft(this);
        build();
        watching = new ContentObserver(Jobs.MAIN) {
            @Override public void onChange(boolean self) {
                Jobs.MAIN.removeCallbacks(reload);
                Jobs.MAIN.postDelayed(reload, 400);
            }
        };
        getContentResolver().registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, watching);
    }

    @Override protected void onDestroy() {
        getContentResolver().unregisterContentObserver(watching);
        Jobs.MAIN.removeCallbacks(reload);
        super.onDestroy();
    }

    private final Runnable reload = this::load;

    @Override protected void onResume() {
        super.onResume();
        fillHeader();
        load();
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        Docs.result(this, request, results);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        int at = list.getFirstVisiblePosition();
        build();
        list.setSelection(at);
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.bar(this, getString(R.string.title), null,
                Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false, v -> Ui.about(this))));
        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.addHeaderView(header, null, false);
        list.setAdapter(adapter);
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 16));
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        fillHeader();
        setScreen(Screen.centered(root, 720));
    }

    /** A big action: a drawing, what it does and, smaller, what for. */
    private View action(int icon, int title, int hint, boolean main, View.OnClickListener click) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setMinimumHeight(Ui.dp(this, 112));
        Screen.pad(l, 12, 16);
        l.setBackground(main ? Ui.round(this, getColor(R.color.action), 14) : Ui.tile(this));
        int color = main ? R.color.on_accent : R.color.text;
        ImageView i = new ImageView(this);
        i.setImageDrawable(Ui.icon(this, icon, main ? R.color.on_accent : R.color.accent, 36));
        l.addView(i, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        TextView t = Ui.text(this, getString(title), 19, color);
        t.setTypeface(Ui.strong(this));
        t.setGravity(Gravity.CENTER);
        l.addView(t, Screen.margins(this, -2, -2, 0, 8, 0, 0));
        TextView h = Ui.text(this, getString(hint), 14, main ? R.color.on_accent : R.color.text_dim);
        h.setGravity(Gravity.CENTER);
        l.addView(h);
        l.setFocusable(true);
        l.setClickable(true);
        l.setOnClickListener(click);
        l.setContentDescription(getString(title) + ". " + getString(hint));
        return l;
    }

    private void fillHeader() {
        header.removeAllViews();
        LinearLayout actions = new LinearLayout(this);
        boolean wide = Screen.wide(this);
        actions.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        View scan = action(R.drawable.ic_scan, R.string.scan_document, R.string.scan_document_hint, true, v -> scan());
        View read = action(R.drawable.ic_qr, R.string.read_code, R.string.read_code_hint, false,
                v -> startActivity(new Intent(this, CameraActivity.class).putExtra(CameraActivity.CODE, true)));
        actions.addView(scan, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : -2, wide ? 1 : 0));
        actions.addView(read, Screen.margins(this, wide ? 0 : -1, wide ? -1 : -2, wide ? 8 : 0, wide ? 0 : 8, 0, 0));
        if (wide) ((LinearLayout.LayoutParams) read.getLayoutParams()).weight = 1;
        header.addView(actions, Screen.margins(this, -1, -2, 0, 4, 0, 0));
        if (!draft.pages.isEmpty()) header.addView(unfinished(), Screen.margins(this, -1, -2, 0, 12, 0, 0));
        TextView label = Ui.label(this, getString(R.string.saved_documents));
        header.addView(label, Screen.margins(this, -1, -2, 4, 20, 4, 8));
        // Under the two actions there is little room: a sentence, without a drawing.
        if (state == 2 || state == 1 && docs.isEmpty()) {
            TextView none = Ui.text(this, getString(state == 2 ? R.string.list_failed : R.string.no_documents), 16, R.color.text_dim);
            none.setGravity(Gravity.CENTER);
            header.addView(none, Screen.margins(this, -1, -2, 16, 16, 16, 12));
            if (state == 2) header.addView(Ui.secondary(this, getString(R.string.retry), v -> load()));
        }
    }

    private View unfinished() {
        LinearLayout card = Ui.card(this);
        int n = draft.pages.size();
        card.addView(Ui.row(this, R.drawable.ic_pdf, getString(R.string.unfinished),
                getResources().getQuantityString(R.plurals.pages, n, n), null));
        LinearLayout both = Screen.buttons(this,
                Ui.primary(this, getString(R.string.continue_), v -> startActivity(new Intent(this, PagesActivity.class))),
                Ui.secondary(this, getString(R.string.discard), v -> discard(null)));
        card.addView(both, Screen.margins(this, -1, -2, 12, 0, 12, 12));
        return card;
    }

    private void discard(Runnable then) {
        new Sheet(this, getString(R.string.discard_document)).text(getString(R.string.discard_ask))
                .primary(getString(R.string.discard), () -> {
                    draft.clear();
                    fillHeader();
                    if (then != null) then.run();
                })
                .secondary(getString(R.string.cancel), () -> {})
                .show();
    }

    private void shoot() {
        startActivity(new Intent(this, CameraActivity.class));
    }

    private void scan() {
        if (draft.pages.isEmpty()) {
            shoot();
            return;
        }
        int n = draft.pages.size();
        new Sheet(this, getString(R.string.unfinished))
                .text(getResources().getQuantityString(R.plurals.pages, n, n))
                .primary(getString(R.string.continue_), () -> startActivity(new Intent(this, PagesActivity.class)))
                .secondary(getString(R.string.discard_document), () -> discard(this::shoot))
                .show();
    }

    private void load() {
        Jobs.run(() -> {
            List<Library.Doc> found = Library.list(this);
            Jobs.MAIN.post(() -> {
                if (isDestroyed()) return;
                boolean wasEmpty = docs.isEmpty();
                int before = state;
                docs.clear();
                state = found == null ? 2 : 1;
                if (found != null) docs.addAll(found);
                if (before != state || wasEmpty != docs.isEmpty()) fillHeader();
                adapter.notifyDataSetChanged();
            });
        });
    }

    private static String key(Library.Doc d) { return d.id + "_" + d.modified / 1000; }

    /** The first page, small, and the number of pages: from the cache, or made once. */
    private void thumb(Library.Doc d) {
        String key = key(d);
        if (!pending.add(key)) return;
        Jobs.run(() -> {
            File folder = new File(getCacheDir(), "thumbs");
            folder.mkdirs();
            Bitmap b = null;
            int pages = 0;
            File[] kept = folder.listFiles((f, name) -> name.startsWith(key + "_"));
            if (kept != null && kept.length > 0) {
                b = BitmapFactory.decodeFile(kept[0].getPath());
                String[] parts = kept[0].getName().split("[_.]");
                if (b != null) pages = Integer.parseInt(parts[2]);
            }
            if (b == null) {
                try (PdfRenderer pdf = Library.open(this, d.uri())) {
                    pages = pdf.getPageCount();
                    if (pages > 0) b = Library.page(pdf, 0, Ui.dp(this, 44) * 2);
                    File[] old = folder.listFiles((f, name) -> name.startsWith(d.id + "_"));
                    if (old != null) for (File f : old) f.delete();
                    if (b != null) try (OutputStream out = new FileOutputStream(new File(folder, key + "_" + pages + ".jpg"))) {
                        b.compress(Bitmap.CompressFormat.JPEG, 80, out);
                    }
                } catch (IOException | RuntimeException unreadable) {
                    pages = -1;
                }
            }
            Bitmap made = b;
            int count = pages;
            Jobs.MAIN.post(() -> {
                if (made != null) {
                    thumbs.put(key, made);
                    // It may be let go, or the list read again: then it is asked for once more. A broken one is not.
                    pending.remove(key);
                }
                d.pages = count;
                adapter.notifyDataSetChanged();
            });
        });
    }

    private String about(Library.Doc d) {
        String s = DateUtils.formatDateTime(this, d.modified, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
        if (d.pages > 0) s += " · " + getResources().getQuantityString(R.plurals.pages, d.pages, d.pages);
        return s + " · " + Formatter.formatShortFileSize(this, d.size);
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return docs.size(); }
        @Override public Object getItem(int i) { return docs.get(i); }
        @Override public long getItemId(int i) { return docs.get(i).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, 0, 0, Ui.dp(MainActivity.this, 8));
                row.addView(new DocRow(MainActivity.this), new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(Ui.iconButton(MainActivity.this, R.drawable.b_more, getString(R.string.options), false, null));
            }
            Library.Doc d = docs.get(i);
            Bitmap b = thumbs.get(key(d));
            if (b == null || d.pages == 0) thumb(d);
            DocRow face = (DocRow) row.getChildAt(0);
            face.set(d.id, d.title(), about(d), b);
            face.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, DocumentActivity.class)
                    .setData(d.uri()).putExtra(DocumentActivity.ID, d.id)));
            row.getChildAt(1).setOnClickListener(v -> Docs.menu(MainActivity.this, d, MainActivity.this::load, MainActivity.this::load));
            return row;
        }
    };
}
