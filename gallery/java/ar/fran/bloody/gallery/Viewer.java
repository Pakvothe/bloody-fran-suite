package ar.fran.bloody.gallery;

import android.app.Activity;
import android.os.Build;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import ar.fran.bloody.Sheet;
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

    private static final int SLIDE_MS = 4000, SCRIM = 0xB009090B;

    private final Activity activity;
    private final Host host;
    private final Actions actions;
    private final Info info;
    private final android.content.Context dark;
    private final PhotoView photo;
    private final LinearLayout top, bottom;
    private final TextView title, subtitle, star, share, edit, delete, restore;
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
        dark = Icons.dark(a);
        setClickable(true);
        photo = new PhotoView(a, this);
        addView(photo);

        top = new LinearLayout(dark);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(SCRIM);
        top.addView(Icons.button(dark, R.drawable.b_back, R.string.back, v -> back()));
        LinearLayout when = new LinearLayout(dark);
        when.setOrientation(LinearLayout.VERTICAL);
        when.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        title = Ui.text(dark, "", 17, R.color.text);
        title.setTypeface(Ui.strong(a));
        subtitle = Ui.detail(dark, "");
        when.addView(title);
        when.addView(subtitle);
        top.addView(when, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(Icons.button(dark, R.drawable.b_info, R.string.details, v -> {
            Media m = photo.media();
            if (m != null) info.show(m);
        }));
        top.addView(Icons.button(dark, R.drawable.b_more, R.string.more, v -> menu()));
        addView(top, new LayoutParams(-1, -2, Gravity.TOP));

        share = Icons.action(dark, R.drawable.b_share, R.string.share, R.color.text, v -> act(m -> actions.share(List.of(m))));
        edit = Icons.action(dark, R.drawable.b_edit, R.string.edit, R.color.text, v -> edit());
        star = Icons.action(dark, R.drawable.ic_heart, R.string.favourite_word, R.color.text, v -> favourite());
        restore = Icons.action(dark, R.drawable.ic_restore, R.string.restore, R.color.text,
                v -> act(m -> actions.restore(List.of(m), host::changed)));
        delete = Icons.action(dark, R.drawable.b_delete, R.string.delete, R.color.danger, v -> act(m -> {
            if (m.trashed) actions.deleteForever(List.of(m), host::changed);
            else actions.delete(List.of(m), host::changed);
        }));
        bottom = Icons.bar(dark, share, edit, star, restore, delete);
        bottom.setBackgroundColor(SCRIM);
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
        top.setPadding(l + Ui.dp(activity, 4), t, r + Ui.dp(activity, 4), 0);
        bottom.setPadding(l + Ui.dp(activity, 8), Ui.dp(activity, 4), r + Ui.dp(activity, 8), b + Ui.dp(activity, 4));
        if (video != null) video.bars(bars, l, r, b);
    }

    void open(int position) {
        setVisibility(VISIBLE);
        setBackgroundColor(0xFF000000);
        setBars(true);
        barIcons(true);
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
        barIcons(false);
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
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_ABBREV_MONTH) : "");
        subtitle.setText(m.time > 0 ? DateUtils.formatDateTime(activity, m.time, DateUtils.FORMAT_SHOW_TIME) : "");
        boolean stars = Build.VERSION.SDK_INT >= 30 && m.owned && !m.trashed;
        star.setVisibility(stars ? VISIBLE : GONE);
        Icons.face(star, m.favourite ? R.drawable.ic_heart_on : R.drawable.ic_heart, R.string.favourite_word,
                m.favourite ? R.color.accent : R.color.text);
        star.setSelected(m.favourite);
        star.setContentDescription(activity.getString(m.favourite ? R.string.unfavourite : R.string.favourite));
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

    /** Over black the bars' icons are light, also with the light theme. */
    private void barIcons(boolean viewing) {
        boolean darkIcons = !viewing && getResources().getBoolean(R.bool.light_bars);
        Window w = activity.getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            int both = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (c != null) c.setSystemBarsAppearance(darkIcons ? both : 0, both);
        } else {
            int both = SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            View d = w.getDecorView();
            d.setSystemUiVisibility(darkIcons ? d.getSystemUiVisibility() | both : d.getSystemUiVisibility() & ~both);
        }
    }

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

    private void menu() {
        Media m = photo.media();
        if (m == null || m.trashed) return;
        Sheet s = new Sheet(activity, activity.getString(R.string.b_more))
                .row(R.drawable.ic_play, activity.getString(R.string.slideshow), null, this::startSlides);
        if (m.owned) {
            s.row(R.drawable.ic_copy, activity.getString(R.string.copy_to), null,
                    () -> actions.transfer(List.of(m), host.library(), false, host::changed));
            s.row(R.drawable.ic_move, activity.getString(R.string.move_to), null,
                    () -> actions.transfer(List.of(m), host.library(), true, host::changed));
            s.row(R.drawable.ic_rename, activity.getString(R.string.rename), null, () -> actions.rename(m, host::changed));
        }
        if (!m.video) s.row(R.drawable.ic_wallpaper, activity.getString(R.string.wallpaper), null, () -> actions.wallpaper(m));
        s.show();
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
