package ar.fran.bloody.launcher;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;

import java.util.Collections;
import java.util.List;

import ar.fran.bloody.Lang;
import ar.fran.bloody.Look;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import ar.fran.bloody.launcher.data.AppEntry;
import ar.fran.bloody.launcher.data.Apps;
import ar.fran.bloody.launcher.data.Config;
import ar.fran.bloody.launcher.data.Usage;
import ar.fran.bloody.launcher.util.Launch;

/**
 * Everything that comes up from the bottom: an app's menu, the settings, the welcome and the questions. They are the
 * suite's {@link Sheet}s; only one is open at a time and it exists only while it is open.
 */
final class Menus {
    private static final int NONE = 0, WELCOME = 1, SETTINGS = 2, OTHER = 3;

    private final HomeActivity activity;
    private final Stage stage;
    private Dialog open;
    private int kind = NONE;
    /** The settings and the welcome are refilled in place when something changes. */
    private LinearLayout body;

    Menus(HomeActivity activity, Stage stage) {
        this.activity = activity;
        this.stage = stage;
    }

    boolean isOpen() {
        return open != null && open.isShowing();
    }

    /** By the owner (Back, Home, cross): a welcome closed like this does not come back. */
    void close() {
        if (isOpen()) open.dismiss();
    }

    /** Home pressed: menus go away, the welcome is still to be answered. */
    void home() {
        if (kind != WELCOME) drop();
    }

    /** By the launcher itself, when it leaves the screen or has to rebuild: nothing was decided. */
    void drop() {
        Dialog d = open;
        boolean welcome = kind == WELCOME;
        open = null;
        kind = NONE;
        body = null;
        if (d != null && d.isShowing()) {
            if (welcome) d.setOnDismissListener(null);
            d.dismiss();
        }
    }

    /** Grants are given on system screens: what the open sheet says may be old. */
    void refresh() {
        if (!isOpen() || body == null) return;
        body.removeAllViews();
        if (kind == WELCOME) fillWelcome(body);
        else fillSettings(body);
    }

    private void show(Sheet s, int what) {
        stage.sheetOpening();
        kind = what;
        s.onClose(() -> closed(what));
        open = s.show();
    }

    private void closed(int what) {
        // Another sheet may already have taken its place.
        if (kind != what || (open != null && open.isShowing())) return;
        if (what == WELCOME && !stage.config.welcomed) {
            stage.config.welcomed = true;
            stage.save();
        }
        open = null;
        kind = NONE;
        body = null;
        stage.sheetClosed();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private String s(int id) {
        return activity.getString(id);
    }

    // --- An app ---

    void app(AppEntry e) {
        drop();
        Config config = stage.config;
        Sheet sheet = new Sheet(activity, stage.name(e));
        LinearLayout shortcuts = column();
        sheet.item(shortcuts);
        boolean fav = config.favorites.contains(e.key);
        sheet.row(fav ? ar.fran.bloody.R.drawable.b_close : ar.fran.bloody.R.drawable.b_add,
                s(fav ? R.string.remove_home : R.string.add_home), null, () -> stage.toggleFavorite(e));
        // The menu opens again after a move, so that a favorite can go several places.
        if (fav && stage.neighbour(e.key, 1) >= 0)
            sheet.row(R.drawable.l_up, s(R.string.move_up), null, () -> { stage.move(e, 1); app(e); });
        if (fav && stage.neighbour(e.key, -1) >= 0)
            sheet.row(R.drawable.l_down, s(R.string.move_down), null, () -> { stage.move(e, -1); app(e); });
        sheet.row(ar.fran.bloody.R.drawable.b_edit, s(R.string.rename), null, () -> rename(e));
        sheet.row(R.drawable.l_hide, s(config.hidden.contains(e.key) ? R.string.unhide : R.string.hide), null,
                () -> stage.toggleHidden(e));
        sheet.row(ar.fran.bloody.R.drawable.b_info, s(R.string.app_info), null, () -> stage.appInfo(e));
        if (!e.system) sheet.danger(ar.fran.bloody.R.drawable.b_delete, s(R.string.uninstall), () ->
                Launch.start(activity, new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.packageName()))
                        .putExtra(Intent.EXTRA_USER, e.user).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        show(sheet, OTHER);
        Dialog mine = open;
        stage.shortcuts(e, found -> {
            if (open == mine && isOpen()) addShortcuts(shortcuts, found);
        });
    }

    private void addShortcuts(LinearLayout into, List<Apps.Shortcut> found) {
        if (found.isEmpty()) return;
        LinearLayout card = card(into);
        int size = Ui.dp(activity, 28);
        for (Apps.Shortcut sc : found) {
            LinearLayout row = Ui.row(activity, 0, sc.label, null, v -> {
                close();
                stage.startShortcut(sc);
            });
            if (sc.icon != null) {
                ImageView i = new ImageView(activity);
                i.setImageDrawable(new BitmapDrawable(activity.getResources(), sc.icon));
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(size, size);
                l.setMarginStart(-Ui.dp(activity, 2));
                l.setMarginEnd(Ui.dp(activity, 14));
                row.addView(i, 0, l);
            }
            card.addView(row);
        }
    }

    private void rename(AppEntry e) {
        EditText name = Ui.field(new EditText(activity));
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(60)});
        name.setText(stage.name(e));
        name.setHint(e.label);
        name.selectAll();
        name.requestFocus();
        show(new Sheet(activity, s(R.string.rename)).view(name)
                .primary(s(R.string.save), () -> stage.rename(e, name.getText().toString().trim()))
                .keyboard(), OTHER);
    }

    // --- Settings ---

    void settings() {
        drop();
        body = column();
        fillSettings(body);
        show(new Sheet(activity, activity.getString(ar.fran.bloody.R.string.settings)).item(body), SETTINGS);
    }

    private void fillSettings(LinearLayout body) {
        Config c = stage.config;
        LinearLayout l = card(body);
        label(l, ar.fran.bloody.R.string.b_theme);
        inset(l, Look.options(activity));
        recess((LinearLayout) l.getChildAt(l.getChildCount() - 1));
        label(l, ar.fran.bloody.R.string.b_language);
        inset(l, Lang.options(activity));
        recess((LinearLayout) l.getChildAt(l.getChildCount() - 1));
        label(l, R.string.set_bg);
        segments(l, c.background, i -> stage.setBackground(i), R.string.bg_bloody, R.string.bg_orbs, R.string.bg_wall,
                R.string.bg_plain);
        if (c.background == Config.BG_WALLPAPER) opens(l, 0, R.string.wallpaper_pick, null, () -> Launch.start(activity,
                Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        gap(l);

        l = card(body);
        label(l, R.string.set_home_screen);
        toggle(l, R.string.set_icons, null, c.icons, () -> stage.setIcons(!c.icons));
        boolean listening = stage.listening();
        toggle(l, R.string.set_playing, c.nowPlaying && !listening ? s(R.string.grant) : null, c.nowPlaying && listening,
                () -> {
                    if (stage.config.nowPlaying && !stage.listening())
                        Launch.settings(activity, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                    else stage.setNowPlaying(!c.nowPlaying);
                });
        label(l, R.string.set_order);
        boolean usage = Usage.granted(activity);
        segments(l, c.manualOrder ? 1 : 0, i -> {
            if (i == 0 && !Usage.granted(activity)) Launch.settings(activity, Settings.ACTION_USAGE_ACCESS_SETTINGS);
            stage.setManualOrder(i == 1);
        }, R.string.order_usage, R.string.order_manual);
        if (!usage) opens(l, R.drawable.l_usage, R.string.welcome_usage, s(R.string.grant),
                () -> Launch.settings(activity, Settings.ACTION_USAGE_ACCESS_SETTINGS));
        gap(l);

        l = card(body);
        label(l, R.string.set_clock);
        toggle(l, R.string.set_phase, null, c.followPhase, () -> stage.setFollowPhase(!c.followPhase));
        label(l, R.string.set_hour);
        segments(l, c.hourFormat, i -> stage.setHourFormat(i), R.string.hour_system, R.string.hour_24, R.string.hour_12);
        label(l, R.string.set_ambient);
        CharSequence[] rest = new CharSequence[Config.AMBIENT_SECONDS.length];
        for (int i = 0; i < rest.length; i++) rest[i] = Config.AMBIENT_SECONDS[i] == 0 ? s(R.string.off)
                : activity.getString(R.string.seconds, Config.AMBIENT_SECONDS[i]);
        LinearLayout resting = Ui.segments(activity, rest, c.ambient, i -> {
            stage.setAmbient(i);
            refresh();
        });
        inset(l, resting);
        recess(resting);
        if (!activity.isPhone()) {
            label(l, R.string.set_rotation);
            segments(l, c.rotation, i -> stage.setRotation(i), R.string.rot_auto, R.string.rot_portrait,
                    R.string.rot_landscape);
        }
        gap(l);

        l = card(body);
        if (!c.hidden.isEmpty()) opens(l, R.drawable.l_hide, R.string.set_hidden, String.valueOf(c.hidden.size()), this::hidden);
        opens(l, R.drawable.l_home, R.string.set_home, activity.isDefaultHome() ? s(R.string.yes) : null, activity::requestHome);
        opens(l, R.drawable.l_export, R.string.set_export, null, () -> stage.export());
        opens(l, R.drawable.l_import, R.string.set_import, null, () -> stage.pickImport());
        opens(l, ar.fran.bloody.R.drawable.b_settings, R.string.set_system, null, () -> Launch.systemSettings(activity));
        opens(l, ar.fran.bloody.R.drawable.b_info, ar.fran.bloody.R.string.about, null, () -> {
            close();
            Ui.about(activity);
        });
    }

    /** Settings that go together, on their own layer. */
    private LinearLayout card(LinearLayout into) {
        LinearLayout card = Ui.card(activity);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(Ui.dp(activity, 12), 0, Ui.dp(activity, 12), Ui.dp(activity, 12));
        into.addView(card, l);
        return card;
    }

    /** Room under a card that ends in a control rather than a row. */
    private void gap(LinearLayout card) {
        card.setPadding(0, 0, 0, Ui.dp(activity, 8));
    }

    private void label(LinearLayout into, int text) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(Ui.dp(activity, 16), Ui.dp(activity, 16), Ui.dp(activity, 16), Ui.dp(activity, 8));
        into.addView(Ui.label(activity, s(text)), l);
    }

    private void inset(LinearLayout into, View v) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(Ui.dp(activity, 12), 0, Ui.dp(activity, 12), Ui.dp(activity, 4));
        into.addView(v, l);
    }

    /** On a card the options not chosen sink to the sheet's color; their own is the card's and would not show. */
    private void recess(LinearLayout segments) {
        for (int i = 0; i < segments.getChildCount(); i++) {
            View v = segments.getChildAt(i);
            if (v.isSelected()) continue;
            GradientDrawable d = Ui.shape(activity, activity.getColor(ar.fran.bloody.R.color.surface), 14);
            d.setStroke(Math.max(1, Ui.dp(activity, 1)), activity.getColor(ar.fran.bloody.R.color.stroke));
            v.setBackground(d);
        }
    }

    private void segments(LinearLayout into, int chosen, Ui.Pick pick, int... names) {
        CharSequence[] n = new CharSequence[names.length];
        for (int i = 0; i < n.length; i++) n[i] = s(names[i]);
        LinearLayout segments = Ui.segments(activity, n, chosen, i -> {
            pick.pick(i);
            refresh();
        });
        inset(into, segments);
        recess(segments);
    }

    /** A row that leads somewhere, with what it is and an arrow. */
    private LinearLayout opens(LinearLayout into, int icon, int line, String second, Runnable run) {
        LinearLayout row = Ui.row(activity, icon, s(line), second, v -> run.run());
        row.addView(end(ar.fran.bloody.R.drawable.b_next, ar.fran.bloody.R.color.dim));
        into.addView(row);
        return row;
    }

    private ImageView end(int icon, int color) {
        ImageView i = new ImageView(activity);
        i.setImageDrawable(Ui.icon(activity, icon, color, 24));
        return i;
    }

    private void toggle(LinearLayout into, int line, String second, boolean on, Runnable flip) {
        Switch sw = new Switch(activity);
        sw.setChecked(on);
        sw.setClickable(false);
        sw.setFocusable(false);
        LinearLayout row = Ui.row(activity, 0, s(line), second, v -> {
            flip.run();
            refresh();
        });
        // TalkBack reads the row as the switch it looks like.
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(v, i);
                i.setClassName("android.widget.Switch");
                i.setCheckable(true);
                i.setChecked(on);
            }
        });
        row.addView(sw);
        into.addView(row);
    }

    private void hidden() {
        drop();
        LinearLayout list = column();
        Sheet sheet = new Sheet(activity, s(R.string.set_hidden)).item(list);
        for (String key : stage.config.hidden) {
            AppEntry e = stage.app(key);
            if (e == null) continue;
            View[] row = new View[1];
            row[0] = Ui.row(activity, 0, stage.name(e), s(R.string.unhide), v -> {
                stage.toggleHidden(e);
                list.removeView(row[0]);
                if (list.getChildCount() == 0) close();
            });
            list.addView(row[0]);
        }
        show(sheet, OTHER);
    }

    // --- Welcome and questions ---

    void welcome() {
        drop();
        body = column();
        fillWelcome(body);
        Sheet sheet = new Sheet(activity, s(R.string.welcome));
        // Left out where it would push the button off a small screen.
        if (activity.getResources().getConfiguration().screenHeightDp >= 640) sheet.view(new WelcomeArt(activity));
        show(sheet.text(s(R.string.welcome_sub)).item(body).primary(s(R.string.welcome_done), () -> { }), WELCOME);
    }

    private void fillWelcome(LinearLayout l) {
        boolean usage = Usage.granted(activity), playing = stage.listening();
        offer(l, R.drawable.l_home, R.string.set_home, R.string.why_home, activity.isDefaultHome(), activity::requestHome);
        offer(l, R.drawable.l_usage, R.string.welcome_usage, R.string.why_usage, usage, () ->
                Launch.settings(activity, Settings.ACTION_USAGE_ACCESS_SETTINGS));
        offer(l, R.drawable.l_bell, R.string.set_playing, R.string.why_playing, playing, () ->
                Launch.settings(activity, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    }

    /** One grant of the welcome: what it gives, and whether it is already given. */
    private void offer(LinearLayout into, int icon, int line, int why, boolean done, Runnable run) {
        LinearLayout card = card(into);
        LinearLayout row = Ui.row(activity, icon, s(line), s(why), done ? null : v -> run.run());
        ImageView mark = end(done ? ar.fran.bloody.R.drawable.b_check : ar.fran.bloody.R.drawable.b_next,
                done ? ar.fran.bloody.R.color.ok : ar.fran.bloody.R.color.accent);
        if (done) mark.setContentDescription(s(R.string.yes));
        row.addView(mark);
        card.addView(row);
    }

    void confirmImport(Config found) {
        drop();
        show(new Sheet(activity, s(R.string.set_import)).text(s(R.string.import_confirm))
                .primary(s(R.string.replace), () -> stage.apply(found)), OTHER);
    }

    void pick(Intent i, int request) {
        try {
            activity.startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.no_files_app, Toast.LENGTH_LONG).show();
        }
    }
}
