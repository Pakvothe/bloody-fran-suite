package ar.fran.bloody.scanner;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** The document being made: its pages, how they look, and saving it. */
public final class PagesActivity extends BloodyActivity {
    static final String CROP = "crop";

    private Draft draft;
    private String current;
    private ImageView preview;
    private TextView number, save;
    private LinearLayout strip, looks;
    private View waiting, working;
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(40);
    private final Set<String> failed = new HashSet<>();
    private boolean rendering, busy, visible, covered;
    private String shown = "";
    /** The last picture shown, to put back at once when the screen is laid out again. */
    private Bitmap picture;
    private String pictureName = "";

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        draft = Screen.draft(this);
        if (saved != null) current = saved.getString("current");
        build();
        if (saved == null) crop(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        crop(i);
    }

    /** A page just taken: its corners are shown first. */
    private void crop(Intent i) {
        String id = i.getStringExtra(CROP);
        if (id == null || draft.byId(id) == null) return;
        current = id;
        // Nothing is made under the corners screen: they may change.
        covered = true;
        startActivity(new Intent(this, CropActivity.class).putExtra(CropActivity.PAGE, id));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("current", current);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = !covered;
        covered = false;
        failed.clear();
        refresh();
    }

    @Override protected void onPause() {
        visible = false;
        super.onPause();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
        refresh();
    }

    private Draft.Page page() {
        Draft.Page p = current == null ? null : draft.byId(current);
        if (p == null && !draft.pages.isEmpty()) p = draft.pages.get(draft.pages.size() - 1);
        current = p == null ? null : p.id;
        return p;
    }

    private void build() {
        boolean wide = Screen.wide(this);
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        shown = "";
        // The bar spans the screen; below it the page and the controls, side by side on a wide one.
        LinearLayout all0 = new LinearLayout(this);
        all0.setOrientation(LinearLayout.VERTICAL);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.VERTICAL);
        all0.addView(Ui.bar(this, getString(R.string.document), v -> finish(),
                Ui.iconButton(this, R.drawable.ic_rotate, getString(R.string.rotate), false, v -> rotate()),
                Ui.iconButton(this, R.drawable.ic_corners, getString(R.string.adjust_corners), false, v -> adjust()),
                Ui.iconButton(this, R.drawable.b_more, getString(R.string.options), false, v -> more())));
        FrameLayout stage = new FrameLayout(this);
        stage.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        waiting = new android.widget.ProgressBar(this);
        stage.addView(waiting, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        Screen.pad(stage, 16, 4);
        first.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        number = Ui.detail(this, "");
        number.setGravity(Gravity.CENTER);
        first.addView(number);
        root.addView(first, new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1));

        LinearLayout second = new LinearLayout(this);
        second.setOrientation(LinearLayout.VERTICAL);
        second.setGravity(Gravity.CENTER_VERTICAL);
        strip = new LinearLayout(this);
        Screen.pad(strip, 8, 4);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(strip);
        second.addView(scroll);
        looks = Ui.segments(this, new CharSequence[]{getString(R.string.look_original), getString(R.string.look_color),
                getString(R.string.look_gray), getString(R.string.look_black)}, Draft.COLOR, this::look);
        second.addView(looks, Screen.margins(this, -1, -2, 12, 4, 12, 0));
        save = Ui.primary(this, getString(R.string.save_pdf), v -> save());
        second.addView(save, Screen.margins(this, -1, -2, 12, 12, 12, 12));
        if (wide) {
            ScrollView side = new ScrollView(this);
            side.setFillViewport(true);
            side.addView(second);
            int width = Math.max(Ui.dp(this, 280), Math.min(Ui.dp(this, 400),
                    getResources().getDisplayMetrics().widthPixels * 2 / 5));
            root.addView(side, new LinearLayout.LayoutParams(width, -1));
        } else {
            root.addView(second, new LinearLayout.LayoutParams(-1, -2));
        }

        all0.addView(root, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout all = new FrameLayout(this);
        all.addView(Screen.centered(all0, wide ? 1200 : 720));
        working = Screen.working(this);
        working.setVisibility(busy ? View.VISIBLE : View.GONE);
        all.addView(working);
        setScreen(all);
    }

    private void refresh() {
        Draft.Page p = page();
        if (p == null) {
            finish();
            return;
        }
        Ui.choose(looks, p.look);
        number.setText(getString(R.string.page_of, draft.indexOf(p.id) + 1, draft.pages.size()));
        preview.setContentDescription(number.getText());
        fillStrip();
        showPreview(p);
        boolean all = true;
        for (Draft.Page q : draft.pages) all &= draft.made(q);
        save.setEnabled(all);
        save.setAlpha(all ? 1 : 0.45f);
        waiting.setVisibility(draft.made(p) || failed.contains(p.id) ? View.GONE : View.VISIBLE);
        render();
    }

    private void showPreview(Draft.Page p) {
        // While a page is being made again, its last picture stays.
        File f = draft.page(p);
        if (p.rev == 0 || f.getName().equals(shown)) {
            if (p.rev == 0) {
                preview.setImageDrawable(null);
                shown = "";
            }
            return;
        }
        String name = shown = f.getName();
        if (name.equals(pictureName)) {
            preview.setImageBitmap(picture);
            return;
        }
        int most = Math.min(1600, Math.max(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels));
        Jobs.run(() -> {
            Bitmap b;
            try {
                b = Images.decode(f, most, Bitmap.Config.RGB_565);
            } catch (IOException | RuntimeException gone) {
                return;
            }
            Jobs.MAIN.post(() -> {
                if (!name.equals(shown)) return;
                picture = b;
                pictureName = name;
                preview.setImageBitmap(b);
            });
        });
    }

    private void fillStrip() {
        strip.removeAllViews();
        int w = Ui.dp(this, 56), h = Ui.dp(this, 72);
        int n = 0;
        for (Draft.Page p : draft.pages) {
            ImageView i = new ImageView(this);
            i.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Screen.pad(i, 4, 4);
            i.setBackground(p.id.equals(current) ? Ui.chosen(this, 8) : Ui.control(this, 8));
            i.setContentDescription(getString(R.string.page_n, ++n));
            i.setSelected(p.id.equals(current));
            i.setFocusable(true);
            i.setOnClickListener(v -> {
                current = p.id;
                refresh();
            });
            strip.addView(i, Screen.margins(this, w, h, 4, 0, 4, 0));
            if (p.rev == 0) continue;
            File f = draft.page(p);
            Bitmap known = thumbs.get(f.getName());
            if (known != null) {
                i.setImageBitmap(known);
                continue;
            }
            Jobs.run(() -> {
                try {
                    Bitmap b = Images.decode(f, h, Bitmap.Config.RGB_565);
                    Jobs.MAIN.post(() -> {
                        thumbs.put(f.getName(), b);
                        i.setImageBitmap(b);
                    });
                } catch (IOException | RuntimeException gone) { /* a newer one is coming */ }
            });
        }
        ImageView add = Ui.iconButton(this, R.drawable.b_add, getString(R.string.add_page), true,
                v -> startActivity(new Intent(this, CameraActivity.class)));
        add.setBackground(Ui.control(this, 8));
        strip.addView(add, Screen.margins(this, w, h, 4, 0, 4, 0));
    }

    /** Makes the pages that are not made, one after another, the one in sight first. */
    private void render() {
        if (rendering || !visible) return;
        Draft.Page next = page();
        if (next == null) return;
        if (draft.made(next) || failed.contains(next.id)) {
            next = null;
            for (Draft.Page q : draft.pages) {
                if (!draft.made(q) && !failed.contains(q.id)) {
                    next = q;
                    break;
                }
            }
        }
        if (next == null) return;
        rendering = true;
        Draft.Page p = next;
        Draft.Page copy = new Draft.Page();
        copy.id = p.id;
        copy.look = p.look;
        copy.turns = p.turns;
        copy.orientation = p.orientation;
        copy.corners = p.corners.clone();
        String recipe = copy.recipe();
        File photo = draft.photo(p), to = new File(draft.dir, p.id + ".next.jpg");
        Jobs.run(() -> {
            boolean ok = false;
            try {
                Images.render(getApplicationContext(), photo, copy, to);
                ok = true;
            } catch (IOException | RuntimeException | OutOfMemoryError bad) {
                android.util.Log.w("scanner", "page", bad);
            }
            boolean done = ok;
            Jobs.MAIN.post(() -> {
                rendering = false;
                // Kept only if the page is still there and still asked for the same way.
                boolean wanted = draft.byId(p.id) == p && recipe.equals(p.recipe());
                if (!wanted || !done || !draft.adopt(p, to)) {
                    to.delete();
                    if (wanted && draft.byId(p.id) == p) {
                        failed.add(p.id);
                        Screen.toast(this, R.string.page_failed);
                    }
                }
                if (!isDestroyed() && visible) refresh();
            });
        });
    }

    private void look(int look) {
        Draft.Page p = page();
        if (p == null) return;
        getSharedPreferences("scanner", MODE_PRIVATE).edit().putInt("look", look).apply();
        if (p.look != look) {
            p.look = look;
            failed.remove(p.id);
            draft.changed(p);
        }
        refresh();
    }

    private void rotate() {
        Draft.Page p = page();
        if (p == null) return;
        p.turns = (p.turns + 1) % 4;
        failed.remove(p.id);
        draft.changed(p);
        refresh();
    }

    private void adjust() {
        Draft.Page p = page();
        if (p != null) startActivity(new Intent(this, CropActivity.class).putExtra(CropActivity.PAGE, p.id));
    }

    private void move(int by) {
        int at = draft.indexOf(current);
        draft.move(at, at + by);
        refresh();
    }

    private void more() {
        Draft.Page p = page();
        if (p == null) return;
        int at = draft.indexOf(p.id);
        Sheet s = new Sheet(this, getString(R.string.page_n, at + 1))
                .row(R.drawable.ic_picture, getString(R.string.retake), null, () -> startActivity(
                        new Intent(this, CameraActivity.class).putExtra(CameraActivity.REPLACE, p.id)));
        if (at > 0) s.row(R.drawable.ic_left, getString(R.string.move_earlier), null, () -> move(-1));
        if (at < draft.pages.size() - 1) s.row(R.drawable.ic_right, getString(R.string.move_later), null, () -> move(1));
        s.row(R.drawable.b_share, getString(R.string.share_pdf), null, () -> share(true))
                .row(R.drawable.b_share, getString(R.string.share_pictures), null, () -> share(false))
                .danger(R.drawable.b_delete, getString(R.string.delete_page), () -> confirm(R.string.delete_page_ask,
                        R.string.delete, () -> {
                            int i = draft.indexOf(p.id);
                            draft.remove(p);
                            if (!draft.pages.isEmpty()) current = draft.pages.get(Math.max(0, Math.min(i, draft.pages.size() - 1))).id;
                            refresh();
                        }))
                .danger(R.drawable.b_delete, getString(R.string.discard_document), () -> confirm(R.string.discard_ask,
                        R.string.discard, () -> {
                            draft.clear();
                            finish();
                        }))
                .show();
    }

    private void confirm(int question, int yes, Runnable then) {
        new Sheet(this, getString(yes)).text(getString(question))
                .primary(getString(yes), then)
                .secondary(getString(R.string.cancel), () -> {})
                .show();
    }

    private void busy(boolean on) {
        busy = on;
        working.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    /** True when every page has its picture; otherwise says that it is not ready. */
    private boolean ready() {
        for (Draft.Page p : draft.pages) {
            if (draft.made(p)) continue;
            Screen.toast(this, failed.contains(p.id) ? R.string.page_failed : R.string.working);
            return false;
        }
        return !draft.pages.isEmpty();
    }

    private String defaultName() {
        return getString(R.string.default_name, DateFormat.format("yyyy-MM-dd HH.mm", new Date()).toString());
    }

    private void save() {
        if (!ready() || busy) return;
        Docs.ask(this, R.string.save_pdf, defaultName(), this::write);
    }

    private void write(String name) {
        if (!ready()) return;
        busy(true);
        List<Draft.Page> pages = new ArrayList<>(draft.pages);
        Jobs.run(() -> {
            Uri saved = null;
            try {
                saved = Library.save(getApplicationContext(), draft, pages, name);
            } catch (IOException | RuntimeException failure) {
                android.util.Log.w("scanner", "save", failure);
            }
            Uri uri = saved;
            Jobs.MAIN.post(() -> {
                if (uri == null) {
                    if (isDestroyed()) return;
                    busy(false);
                    Screen.toast(this, R.string.save_failed);
                    return;
                }
                // Only now that the PDF is whole are the pages let go.
                draft.clear();
                Screen.toast(getApplicationContext(), R.string.saved_in);
                if (isDestroyed()) return;
                startActivity(new Intent(this, DocumentActivity.class).setData(uri)
                        .putExtra(DocumentActivity.ID, android.content.ContentUris.parseId(uri)));
                finish();
            });
        });
    }

    private void share(boolean pdf) {
        if (!ready() || busy) return;
        busy(true);
        List<Draft.Page> pages = new ArrayList<>(draft.pages);
        String name = Core.fileName(defaultName());
        Jobs.run(() -> {
            ArrayList<Uri> uris = new ArrayList<>();
            boolean ok = false;
            try {
                File folder = Shares.folder(this);
                if (pdf) {
                    File f = new File(folder, name + ".pdf");
                    try (OutputStream out = new FileOutputStream(f)) {
                        Library.write(draft, pages, out);
                    }
                    uris.add(Shares.uri(f));
                } else {
                    int n = 0;
                    for (Draft.Page p : pages) {
                        File f = new File(folder, name + " " + ++n + ".jpg");
                        try (java.io.InputStream in = new java.io.FileInputStream(draft.page(p));
                             OutputStream out = new FileOutputStream(f)) {
                            Docs.copy(in, out);
                        }
                        uris.add(Shares.uri(f));
                    }
                }
                ok = true;
            } catch (IOException | RuntimeException failure) {
                android.util.Log.w("scanner", "share", failure);
            }
            boolean done = ok;
            Jobs.MAIN.post(() -> {
                if (isDestroyed()) return;
                busy(false);
                if (done) Screen.start(this, Shares.send(uris, pdf ? "application/pdf" : "image/jpeg"));
                else Screen.toast(this, R.string.share_failed);
            });
        });
    }
}
