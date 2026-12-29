package ar.fran.bloody.gallery;

import android.app.Activity;
import android.os.Build;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.List;

import ar.fran.bloody.Ui;

/** One picture or video at a time, over black, with its actions. */
final class Viewer extends FrameLayout implements PhotoView.Listener {
    interface Host {
        int count();
        Media get(int position);
        Library library();
        /** Whether the screen behind is fully hidden, so it need not be composited. */
        default void covering(boolean on) {}
        /** The viewer asks to go away. */
        void closeViewer();
        /** Something was changed; read the phone again. */
        void changed();
    }

    private static final int SLIDE_MS = 4000;

    private final Activity activity;
    private final Host host;
    private final Actions actions;
    private final Info info;
    private final PhotoView photo;
    private final LinearLayout top, bottom;
    private final TextView title;
    private final ImageButton star, share, edit, delete, restore;
    private VideoPane video;
    /** Where a video was when the app was left. */
    private android.net.Uri resume;
    private int resumeAt;
    private Editor editor;
    private boolean bars = true, sliding;
    private final android.graphics.Rect safe = new android.graphics.Rect();

    private final Runnable slide = new Runnable() {
        @Override public void run() {
            if (!sliding) return;
            int next = photo.position() + 1;
            // Videos are not part of a slideshow.
            if (next >= host.count()) stopSlides();
            else {
                if (host.get(next).video) photo.show(next);
                else photo.advance();
                postDelayed(this, SLIDE_MS);
            }
        }
    };

    Viewer(Activity a, Host host, Actions actions, Info info) {
        super(a);
        activity = a;
        this.host = host;
        this.actions = actions;
        this.info = info;
        setClickable(true);
        photo = new PhotoView(a, this);
        addView(photo);

        top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0x99000000);
        top.addView(Icons.button(a, R.drawable.ic_back, R.string.back, v -> back()));
        title = Ui.text(a, "", 15, R.color.on_accent);
        title.setPadding(Ui.dp(a, 8), 0, Ui.dp(a, 8), 0);
        title.setMaxLines(2);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        star = Icons.button(a, R.drawable.ic_heart, R.string.favourite, v -> favourite());
        top.addView(star);
        top.addView(Icons.button(a, R.drawable.ic_info, R.string.details, v -> {
            Media m = photo.media();
            if (m != null) info.show(m);
        }));
        top.addView(Icons.button(a, R.drawable.ic_more, R.string.more, this::menu));
        addView(top, new LayoutParams(-1, -2, Gravity.TOP));

        bottom = new LinearLayout(a);
        bottom.setGravity(Gravity.CENTER);
        bottom.setBackgroundColor(0x99000000);
        share = Icons.button(a, R.drawable.ic_share, R.string.share, v -> act(m -> actions.share(List.of(m))));
        edit = Icons.button(a, R.drawable.ic_edit, R.string.edit, v -> edit());
        restore = Icons.button(a, R.drawable.ic_restore, R.string.restore,
                v -> act(m -> actions.restore(List.of(m), host::changed)));
        delete = Icons.button(a, R.drawable.ic_delete, R.string.delete, v -> act(m -> {
            if (m.trashed) actions.deleteForever(List.of(m), host::changed);
            else actions.delete(List.of(m), host::changed);
        }));
        for (View v : new View[] {share, edit, restore, delete}) bottom.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        addView(bottom, new LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    private interface OnMedia {
        void run(Media m);
    }

    private void act(OnMedia what) {
        Media m = photo.media();
        if (m == null) return;
        stopSlides();
        closeVideo();
        what.run(m);
    }

    /** Space the system bars and the cutout take; the picture itself goes under them. */
    void insets(int l, int t, int r, int b) {
        safe.set(l, t, r, b);
        top.setPadding(l, t, r, 0);
        bottom.setPadding(l, 0, r, b);
        if (video != null) video.bars(bars, l, r, b);
    }

    void open(int position) {
        setVisibility(VISIBLE);
        setBackgroundColor(0xFF000000);
        setBars(true);
        photo.show(position);
        moved(photo.position());
        host.covering(true);
    }

    boolean opened() {
        return getVisibility() == VISIBLE;
    }

    int position() {
        return photo.position();
    }

    Media photoMedia() {
        return photo.media();
    }

    /** The list behind changed: show the same item, or the one now in its place. */
    void refresh(int position) {
        if (host.count() == 0) {
            host.closeViewer();
            return;
        }
        if (video != null) return;
        photo.show(Math.max(0, Math.min(position, host.count() - 1)));
        moved(photo.position());
    }

    /** True when Back was used up here. */
    boolean handleBack() {
        if (editor != null) {
            closeEditor();
        } else if (video != null) {
            closeVideo();
        } else if (sliding) {
            stopSlides();
        } else {
            return false;
        }
        return true;
    }

    private void back() {
        if (!handleBack()) host.closeViewer();
    }

    void close() {
        host.covering(false);
        stopSlides();
        closeVideo();
        closeEditor();
        setBars(true);
        photo.clear();
        setVisibility(GONE);
    }

    /** Off screen nothing stays: no player, no neighbours, no sharp piece. */
    void stop() {
        stopSlides();
        if (video != null) {
            resume = photo.media() == null ? null : photo.media().uri;
            resumeAt = closeVideo();
        }
        photo.trim();
    }

    void start() {
        if (opened()) photo.restore();
    }

    void destroy() {
        closeVideo();
        photo.destroy();
    }

    // ---- PhotoView ----

    @Override public int count() {
        return host.count();
    }

    @Override public Media get(int position) {
        return host.get(position);
    }

    @Override public void moved(int position) {
        closeVideo();
        Media m = photo.media();
        if (m == null) return;
        title.setText(m.time > 0 ? DateUtils.formatDateTime(activity, m.time,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME) : "");
        boolean stars = Build.VERSION.SDK_INT >= 30 && m.owned && !m.trashed;
        star.setVisibility(stars ? VISIBLE : GONE);
        Icons.set(star, m.favourite ? R.drawable.ic_heart_on : R.drawable.ic_heart,
                m.favourite ? R.string.unfavourite : R.string.favourite);
        edit.setVisibility(!m.video && !m.trashed && !m.gif ? VISIBLE : GONE);
        share.setVisibility(m.trashed ? GONE : VISIBLE);
        restore.setVisibility(m.trashed ? VISIBLE : GONE);
        delete.setVisibility(m.owned ? VISIBLE : GONE);
    }

    @Override public void tapped() {
        if (sliding) stopSlides();
        else setBars(!bars);
    }

    @Override public void play() {
        Media m = photo.media();
        if (m == null || !m.video || video != null) return;
        stopSlides();
        video = new VideoPane(activity, m.uri, m.uri.equals(resume) ? resumeAt : 0, () -> setBars(!bars));
        resume = null;
        video.bars(bars, safe.left, safe.right, bars ? safe.bottom : 0);
        // Above the picture, below the top bar; the bottom bar would cover its controls.
        addView(video, 1);
        bottom.setVisibility(GONE);
    }

    private int closeVideo() {
        if (video == null) return 0;
        int at = video.release();
        removeView(video);
        video = null;
        bottom.setVisibility(bars ? VISIBLE : GONE);
        return at;
    }

    @Override public void dragged(float part) {
        host.covering(part == 0);
        int alpha = 255 - Math.min(255, (int) (part * 500));
        setBackgroundColor(alpha << 24);
        boolean show = bars && part == 0;
        top.setVisibility(show ? VISIBLE : GONE);
        bottom.setVisibility(show ? VISIBLE : GONE);
    }

    @Override public void dismiss() {
        host.closeViewer();
    }

    // ---- bars ----

    private void setBars(boolean on) {
        bars = on;
        top.setVisibility(on ? VISIBLE : GONE);
        bottom.setVisibility(on && video == null ? VISIBLE : GONE);
        if (video != null) video.bars(on, safe.left, safe.right, on ? safe.bottom : 0);
        Window w = activity.getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (on) c.show(WindowInsets.Type.systemBars());
            else c.hide(WindowInsets.Type.systemBars());
        } else {
            int hide = SYSTEM_UI_FLAG_FULLSCREEN | SYSTEM_UI_FLAG_HIDE_NAVIGATION | SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            View d = w.getDecorView();
            d.setSystemUiVisibility(on ? d.getSystemUiVisibility() & ~hide : d.getSystemUiVisibility() | hide);
        }
    }

    // ---- actions ----

    private void favourite() {
        Media m = photo.media();
        if (m != null) actions.favourite(List.of(m), !m.favourite, host::changed);
    }

    private void menu(View anchor) {
        Media m = photo.media();
        if (m == null) return;
        PopupMenu p = new PopupMenu(activity, anchor);
        Menu menu = p.getMenu();
        if (!m.trashed) {
            add(menu, R.string.slideshow, this::startSlides);
            if (m.owned) {
                add(menu, R.string.copy_to, () -> actions.transfer(List.of(m), host.library(), false, host::changed));
                add(menu, R.string.move_to, () -> actions.transfer(List.of(m), host.library(), true, host::changed));
                add(menu, R.string.rename, () -> actions.rename(m, host::changed));
            }
            if (!m.video) add(menu, R.string.wallpaper, () -> actions.wallpaper(m));
        }
        add(menu, R.string.about, () -> Ui.about(activity));
        p.show();
    }

    private void add(Menu menu, int text, Runnable run) {
        menu.add(text).setOnMenuItemClickListener(i -> {
            run.run();
            return true;
        });
    }

    void startSlides() {
        closeVideo();
        sliding = true;
        setKeepScreenOn(true);
        setBars(false);
        removeCallbacks(slide);
        postDelayed(slide, SLIDE_MS);
    }

    private void stopSlides() {
        if (!sliding) return;
        sliding = false;
        removeCallbacks(slide);
        setKeepScreenOn(false);
        setBars(true);
        moved(photo.position());
    }

    private void edit() {
        Media m = photo.media();
        if (m == null || editor != null) return;
        stopSlides();
        setBars(true);
        editor = new Editor(activity, actions, m, this::closeEditor);
        addView(editor);
    }

    private void closeEditor() {
        if (editor == null) return;
        removeView(editor);
        editor = null;
    }
}
