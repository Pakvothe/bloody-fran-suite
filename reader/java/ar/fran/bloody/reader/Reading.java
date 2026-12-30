package ar.fran.bloody.reader;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.ListView;
import android.widget.EditText;
import android.widget.BaseAdapter;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.EditorInfo;
import android.view.ViewGroup;
import android.text.InputType;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What both readers share: a page on the whole screen, bars that come with a tap in the middle, gestures, volume keys,
 * brightness, and a screen that stays on while somebody is reading.
 */
public abstract class Reading extends BloodyActivity {
    /** How long the screen stays on without a touch. */
    private static final long AWAKE = 10 * 60 * 1000;

    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final Page colors = new Page();
    Prefs prefs;
    Store store;
    Store.Book book;

    /** Padding that keeps the page clear of a camera hole, the same with the bars or without. */
    int insetLeft, insetTop, insetRight, insetBottom;

    private FrameLayout root, layer;
    /** This screen in the colors of the page, for what is drawn over it. */
    private Context skin;
    View content;
    private LinearLayout top, bottom, overlay;
    private TextView title, percent, detail, back;
    private ImageView markButton;
    private SeekBar seek;
    private LinearLayout brightnessChip;
    private TextView brightnessValue;
    private LinearLayout message;
    private boolean bars;
    private final Runnable sleep = () -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

    // What each reader does its own way.

    /** Forwards or back one page. */
    abstract void turn(int direction);
    /** True when pages run from right to left. */
    boolean rtl() { return false; }
    /** A tap on something of the page, such as a link. */
    boolean tapAt(float x, float y) { return false; }
    abstract void jumpTo(float fraction);
    abstract float progress();
    /** The second line of the panel: where one is. */
    abstract String where();
    abstract boolean marked();
    abstract void toggleMark();
    abstract void openContents();
    abstract void openSettings();
    /** The page colors changed. */
    abstract void repaint();
    abstract View createContent(Context c);
    /** A gesture the page wants for itself, such as a pinch. */
    boolean touchFirst(View v, MotionEvent e) { return false; }
    /** False while the page is zoomed: swipes then move it. */
    boolean turnsBySwipe() { return true; }
    /** Takes back one jump; false when there is none. */
    boolean goBack() { return false; }
    boolean canGoBack() { return false; }
    abstract void opened();
    /** In the strip: moves what is in sight. */
    abstract void scroll(float dx, float dy);
    /** True at the very start of the book, or at the end when {@code direction} is positive. */
    abstract boolean edge(float direction);
    /** The strip stopped: time to save the place. */
    abstract void settled();
    /** The way of reading changed. */
    abstract void flowChanged();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        store = Store.of(this);
        Window w = getWindow();
        WindowManager.LayoutParams a = w.getAttributes();
        a.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        a.screenBrightness = prefs.brightness() < 0 ? -1 : prefs.brightness();
        w.setAttributes(a);
        applyColors();
        build();
        immerse();
        String id = getIntent().getStringExtra("id");
        store.run(() -> {
            Store.Book b = id == null ? null : store.book(id);
            main.post(() -> {
                if (isDestroyed()) return;
                if (b == null || !b.shown) {
                    fail(R.string.error_gone);
                    return;
                }
                book = b;
                title.setText(b.title);
                opened();
            });
        });
    }

    private boolean dark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Page and bars go together: a dark page never lights up white bars, whatever the app wears. */
    final void applyColors() {
        colors.set(prefs.page(), dark());
        Configuration same = new Configuration(getResources().getConfiguration());
        same.uiMode = same.uiMode & ~Configuration.UI_MODE_NIGHT_MASK
                | (luminance(colors.paper) < 0.5f ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        skin = new android.view.ContextThemeWrapper(createConfigurationContext(same), R.style.Bloody);
    }

    private void build() {
        root = new FrameLayout(this);
        content = createContent(this);
        layer = new FrameLayout(this);
        layer.addView(content);
        root.addView(layer);
        content.setOnTouchListener(new Gestures());

        controls();

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(getColor(R.color.bg));
        overlay.setClickable(true);
        overlay.setVisibility(View.GONE);
        root.addView(overlay);

        root.setOnApplyWindowInsetsListener((v, in) -> {
            insets(in);
            return in;
        });
        setContentView(root);
    }

    /** The bars and the brightness chip, between the page and the lists. */
    private void controls() {
        top = new LinearLayout(skin);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackgroundColor(skin.getColor(R.color.surface));
        markButton = Ui.iconButton(skin, R.drawable.ic_mark, getString(R.string.bookmark_add), false, v -> {
            toggleMark();
            refresh();
        });
        LinearLayout bar = Ui.bar(skin, "", v -> finish(), markButton,
                Ui.iconButton(skin, R.drawable.ic_type, getString(R.string.reading_settings), false, v -> openSettings()));
        title = (TextView) bar.getChildAt(1);
        title.setTextSize(18);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(bar);
        root.addView(top, 1, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        bottom = new LinearLayout(skin);
        bottom.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable sheet = Ui.shape(skin, skin.getColor(R.color.surface), 24);
        float r = Ui.dp(skin, 24);
        sheet.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
        bottom.setBackground(sheet);
        bottom.setClickable(true);
        LinearLayout numbers = new LinearLayout(skin);
        numbers.setGravity(Gravity.CENTER_VERTICAL);
        numbers.setPadding(dp(20), dp(12), dp(16), 0);
        percent = Ui.figure(skin, "", 30);
        numbers.addView(percent);
        detail = Ui.detail(skin, "");
        detail.setMaxLines(2);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        detail.setPadding(dp(16), 0, 0, 0);
        numbers.addView(detail, new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(numbers);
        seek = new SeekBar(skin);
        seek.setMax(1000);
        seek.setContentDescription(getString(R.string.go_to));
        seek.setPadding(dp(20), dp(14), dp(20), dp(14));
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(skin.getColor(R.color.accent)));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(skin.getColor(R.color.accent)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) percent.setText(percentText(p / 1000f));
            }

            @Override public void onStartTrackingTouch(SeekBar s) {}

            @Override public void onStopTrackingTouch(SeekBar s) { jumpTo(s.getProgress() / 1000f); }
        });
        bottom.addView(seek, new LinearLayout.LayoutParams(-1, dp(48)));
        back = Ui.secondary(skin, getString(R.string.back_to_place), v -> {
            goBack();
            refresh();
        });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(dp(16), 0, dp(16), dp(8));
        bottom.addView(back, l);
        LinearLayout actions = new LinearLayout(skin);
        actions.setPadding(dp(16), 0, dp(16), dp(16));
        // Large letters on a narrow screen: one button above the other, so that no word is broken.
        Configuration shape = getResources().getConfiguration();
        boolean stacked = shape.fontScale > 1.3f && shape.screenWidthDp < 520;
        if (stacked) actions.setOrientation(LinearLayout.VERTICAL);
        int wide = stacked ? -1 : 0;
        float share = stacked ? 0 : 1;
        actions.addView(action(R.drawable.ic_contents, R.string.contents, this::openContents), new LinearLayout.LayoutParams(wide, -2, share));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(wide, -2, share);
        if (stacked) second.topMargin = dp(8);
        else second.setMarginStart(dp(12));
        actions.addView(action(R.drawable.b_search, R.string.search, this::openSearch), second);
        bottom.addView(actions);
        FrameLayout.LayoutParams under = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(bottom, 2, under);

        brightnessChip = new LinearLayout(skin);
        brightnessChip.setGravity(Gravity.CENTER);
        brightnessChip.setBackground(Ui.cardShape(this));
        brightnessChip.setPadding(dp(16), dp(10), dp(20), dp(10));
        ImageView sun = new ImageView(skin);
        sun.setImageDrawable(Ui.icon(skin, R.drawable.ic_sun, R.color.text, 24));
        brightnessChip.addView(sun);
        brightnessValue = Ui.figure(skin, "", 22);
        brightnessValue.setPadding(dp(12), 0, 0, 0);
        brightnessChip.addView(brightnessValue);
        FrameLayout.LayoutParams chip = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        chip.topMargin = dp(96);
        brightnessChip.setVisibility(View.GONE);
        root.addView(brightnessChip, 3, chip);
        top.setVisibility(bars ? View.VISIBLE : View.GONE);
        bottom.setVisibility(bars ? View.VISIBLE : View.GONE);
    }

    /** Another page color was chosen. */
    private void recolor() {
        applyColors();
        root.removeView(top);
        root.removeView(bottom);
        root.removeView(brightnessChip);
        controls();
        if (book != null) title.setText(book.title);
        root.requestApplyInsets();
        immerse();
        refresh();
        repaint();
    }

    private void insets(WindowInsets in) {
        int l, t, r, b;
        if (Build.VERSION.SDK_INT >= 30) {
            Insets i = in.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            l = i.left; t = i.top; r = i.right; b = i.bottom;
        } else {
            // Android 10 gives no stable insets to some full screen windows: the ones there now are then the measure.
            l = Math.max(in.getStableInsetLeft(), in.getSystemWindowInsetLeft());
            t = Math.max(in.getStableInsetTop(), in.getSystemWindowInsetTop());
            r = Math.max(in.getStableInsetRight(), in.getSystemWindowInsetRight());
            b = Math.max(in.getStableInsetBottom(), in.getSystemWindowInsetBottom());
        }
        DisplayCutout c = in.getDisplayCutout();
        int cl = c == null ? 0 : c.getSafeInsetLeft(), ct = c == null ? 0 : c.getSafeInsetTop(),
                cr = c == null ? 0 : c.getSafeInsetRight(), cb = c == null ? 0 : c.getSafeInsetBottom();
        // In a split screen the bars cannot be hidden.
        if (isInMultiWindowMode()) { cl = l; ct = t; cr = r; cb = b; }
        top.setPadding(l, t, r, 0);
        bottom.setPadding(l, 0, r, b);
        overlay.setPadding(l, t, r, Math.max(b, Build.VERSION.SDK_INT >= 30 ? in.getInsets(WindowInsets.Type.ime()).bottom
                : in.getSystemWindowInsetBottom()));
        if (cl != insetLeft || ct != insetTop || cr != insetRight || cb != insetBottom) {
            insetLeft = cl; insetTop = ct; insetRight = cr; insetBottom = cb;
            content.setPadding(cl, ct, cr, cb);
            content.requestLayout();
        }
    }

    private TextView action(int icon, int name, Runnable run) {
        TextView t = Ui.secondary(skin, getString(name), v -> run.run());
        t.setCompoundDrawablesRelative(Ui.icon(skin, icon, R.color.text, 22), null, null, null);
        t.setCompoundDrawablePadding(dp(8));
        t.setGravity(Gravity.CENTER);
        // The drawable stays beside the words, not at the edge of the button.
        t.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> {
            // Measured from the words, not from the layout: a layout already squeezed would keep itself squeezed.
            float words = t.getPaint().measureText(t.getText().toString());
            int side = Math.max(dp(8), (int) ((t.getWidth() - words - dp(34)) / 2));
            if (t.getPaddingLeft() != side) t.post(() -> t.setPadding(side, dp(10), side, dp(10)));
        });
        return t;
    }

    final int dp(float v) { return Ui.dp(this, v); }

    static String percentText(float f) { return Math.round(Math.max(0, Math.min(1, f)) * 100) + "%"; }

    // Bars

    private void immerse() {
        Window w = getWindow();
        boolean light = !bars && luminance(colors.paper) > 0.5f || bars && skin.getResources().getBoolean(R.bool.light_bars);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c == null) return;
            int icons = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            c.setSystemBarsAppearance(light ? icons : 0, icons);
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (bars) c.show(WindowInsets.Type.systemBars());
            else c.hide(WindowInsets.Type.systemBars());
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!bars) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }

    private static float luminance(int c) {
        return (0.3f * ((c >> 16) & 255) + 0.6f * ((c >> 8) & 255) + 0.1f * (c & 255)) / 255;
    }

    final void showBars(boolean on) {
        bars = on;
        immerse();
        top.setVisibility(on ? View.VISIBLE : View.GONE);
        bottom.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) refresh();
    }

    /** Brings the panel and the bookmark button up to date; nothing to do while they are hidden. */
    final void refresh() {
        catchBack(overlay.getVisibility() == View.VISIBLE || canGoBack());
        if (!bars || book == null) return;
        boolean marked = marked();
        markButton.setImageDrawable(Ui.icon(skin, marked ? R.drawable.ic_marked : R.drawable.ic_mark, marked ? R.color.accent : R.color.text, 24));
        markButton.setContentDescription(getString(marked ? R.string.bookmark_remove : R.string.bookmark_add));
        float f = progress();
        percent.setText(percentText(f));
        detail.setText(where());
        seek.setProgress(Math.round(f * 1000));
        back.setVisibility(canGoBack() ? View.VISIBLE : View.GONE);
        View searchButton = ((LinearLayout) bottom.getChildAt(bottom.getChildCount() - 1)).getChildAt(1);
        searchButton.setVisibility(searchUnits() == 0 ? View.GONE : View.VISIBLE);
        // A short screen keeps some of the page in sight.
        boolean low = getResources().getConfiguration().screenHeightDp < 480;
        percent.setVisibility(low ? View.GONE : View.VISIBLE);
        bottom.getLayoutParams().width = getResources().getConfiguration().screenWidthDp > 640 ? dp(640) : -1;
        bottom.requestLayout();
    }

    // Lists over the page

    /** A screen of its own over the page, for contents and search. */
    final LinearLayout openOverlay(String name) {
        showBars(false);
        overlay.removeAllViews();
        overlay.addView(Ui.bar(this, name, v -> closeOverlay()));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(640), -1);
        l.width = getResources().getConfiguration().screenWidthDp > 640 ? dp(640) : -1;
        l.gravity = Gravity.CENTER_HORIZONTAL;
        overlay.addView(body, l);
        overlay.setVisibility(View.VISIBLE);
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        // Over the page the bars are the app's.
        bars = true;
        immerse();
        bars = false;
        catchBack(true);
        return body;
    }

    final boolean overlayOpen() { return overlay.getVisibility() == View.VISIBLE; }

    final boolean barsShown() { return bars; }

    /** Runs when the list over the page goes away. */
    Runnable onOverlayClosed;

    final void closeOverlay() {
        if (!overlayOpen()) return;
        View focus = getCurrentFocus();
        if (focus != null) getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        overlay.setVisibility(View.GONE);
        overlay.removeAllViews();
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (onOverlayClosed != null) onOverlayClosed.run();
        onOverlayClosed = null;
        immerse();
        catchBack(canGoBack());
    }

    @Override protected void onBack() {
        if (overlayOpen()) closeOverlay();
        else {
            goBack();
            refresh();
        }
    }

    // Rows of the lists

    final ListView list() {
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(dp(8), 0, dp(8), dp(16));
        return list;
    }

    /** A line and maybe a second one; the current one in the accent color. */
    static final class RowView extends LinearLayout {
        private final TextView line, second;

        RowView(Context c) {
            super(c);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(Ui.dp(c, 56));
            line = Ui.body(c, "");
            line.setMaxLines(3);
            line.setEllipsize(TextUtils.TruncateAt.END);
            addView(line);
            second = Ui.detail(c, "");
            addView(second);
        }

        /** For running text rather than a name. */
        void plain() { line.setTypeface(Ui.regular(getContext())); }

        void set(CharSequence text, CharSequence under, int depth, boolean current) {
            line.setText(text);
            line.setTextColor(getContext().getColor(current ? R.color.accent : depth > 0 ? R.color.text_dim : R.color.text));
            line.setTypeface(current || depth == 0 && under == null ? Ui.strong(getContext()) : Ui.regular(getContext()));
            second.setText(under);
            second.setVisibility(under == null ? GONE : VISIBLE);
            setPadding(Ui.dp(getContext(), 12 + 16 * Math.min(depth, 4)), Ui.dp(getContext(), 10), Ui.dp(getContext(), 12), Ui.dp(getContext(), 10));
        }
    }

    interface Bind { void bind(int i, RowView row); }

    final class Rows extends BaseAdapter {
        int count;
        private final Bind bind;

        Rows(int count, Bind bind) {
            this.count = count;
            this.bind = bind;
        }

        @Override public int getCount() { return count; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            RowView row = old instanceof RowView ? (RowView) old : new RowView(Reading.this);
            bind.bind(i, row);
            return row;
        }
    }

    // Search

    static final class Hit {
        /** The document or page it is in, and where. */
        int unit, position, length;
        CharSequence text;
        float place;
        java.util.List<android.graphics.RectF> boxes;
    }

    /** How many documents or pages there are to look through; 0 when this file cannot be searched. */
    int searchUnits() { return 0; }
    /** On the worker. */
    java.util.List<Hit> searchIn(int unit, String query) throws Exception { return new java.util.ArrayList<>(); }
    void openHit(Hit hit) {}

    private static final int MAX_HITS = 200;
    private volatile int searching;
    private String lastQuery = "";
    private final java.util.ArrayList<Hit> hits = new java.util.ArrayList<>();

    final void openSearch() {
        if (book == null || searchUnits() == 0) return;
        LinearLayout body = openOverlay(getString(R.string.search));
        EditText field = Ui.field(new EditText(this));
        field.setHint(R.string.search_in_book);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setText(lastQuery);
        field.setSelectAllOnFocus(true);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.setMargins(dp(16), 0, dp(16), dp(8));
        body.addView(field, l);
        TextView status = Ui.detail(this, "");
        status.setPadding(dp(20), 0, dp(20), dp(4));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        ListView list = list();
        Rows rows = new Rows(hits.size(), (i, row) -> {
            Hit h = hits.get(i);
            row.set(h.text, percentText(h.place), 0, false);
            row.plain();
        });
        list.setAdapter(rows);
        list.setOnItemClickListener((a, v, i, id) -> {
            Hit h = hits.get(i);
            closeOverlay();
            openHit(h);
        });
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        InputMethodManager keys = getSystemService(InputMethodManager.class);
        field.setOnEditorActionListener((v, action, event) -> {
            String query = field.getText().toString().trim();
            if (query.isEmpty()) return true;
            keys.hideSoftInputFromWindow(field.getWindowToken(), 0);
            int mine = ++searching;
            lastQuery = query;
            hits.clear();
            rows.count = 0;
            rows.notifyDataSetChanged();
            status.setText(R.string.searching);
            searchFrom(mine, 0, query, status, rows);
            return true;
        });
        // Leaving stops the search.
        onOverlayClosed = () -> searching++;
        if (hits.isEmpty()) {
            field.requestFocus();
            field.postDelayed(() -> keys.showSoftInput(field, 0), 100);
        } else {
            status.setText(getResources().getQuantityString(R.plurals.matches, hits.size(), hits.size()));
        }
    }

    /** One document at a time, so it can be stopped and pages can still be drawn in between. */
    private void searchFrom(int mine, int unit, String query, TextView status, Rows rows) {
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            if (mine != searching) return;
            java.util.List<Hit> found;
            try {
                found = searchIn(unit, query);
            } catch (Throwable broken) {
                // A part that cannot be read has no matches.
                found = new java.util.ArrayList<>();
            }
            java.util.List<Hit> result = found;
            int units = searchUnits();
            main.post(() -> {
                if (mine != searching || isDestroyed()) return;
                for (Hit h : result) if (hits.size() < MAX_HITS) hits.add(h);
                rows.count = hits.size();
                if (!result.isEmpty()) rows.notifyDataSetChanged();
                String count = getResources().getQuantityString(R.plurals.matches, hits.size(), hits.size());
                if (unit + 1 < units && hits.size() < MAX_HITS) {
                    status.setText(getString(R.string.searching) + " " + count);
                    searchFrom(mine, unit + 1, query, status, rows);
                } else {
                    status.setText(hits.isEmpty() ? getString(R.string.no_matches) : count);
                }
            });
        });
    }

    // The strip: read downwards, for comics drawn that way and for whoever prefers it

    private OverScroller scroller;
    private int scrolledTo;
    private boolean moved;

    final boolean flow() { return book != null && book.flow; }

    /** Height of the strip in sight. */
    final int sight() { return Math.max(1, content.getHeight() - content.getPaddingTop()); }

    private OverScroller scroller() { return scroller != null ? scroller : (scroller = new OverScroller(this)); }

    /** Almost a screen, so that the last lines are still there to go on from. */
    final void glide(int direction) {
        halt();
        moved = true;
        scroller().startScroll(0, 0, 0, Math.round(direction * sight() * 0.85f), 250);
        content.postInvalidateOnAnimation();
    }

    /** Stops the strip where it is; true if it was moving. */
    private boolean halt() {
        scrolledTo = 0;
        if (scroller == null || scroller.isFinished()) return false;
        scroller.forceFinished(true);
        return true;
    }

    /** For each frame while the strip moves by itself. */
    final void frame() {
        if (scroller == null || scroller.isFinished()) return;
        boolean more = scroller.computeScrollOffset();
        int by = scroller.getCurrY() - scrolledTo;
        scrolledTo = scroller.getCurrY();
        if (by != 0) scroll(0, by);
        if (!more || scroller.isFinished() || by != 0 && edge(by)) {
            halt();
            main.post(this::rest);
        } else {
            content.postInvalidateOnAnimation();
        }
    }

    private void rest() {
        if (!moved || isDestroyed() || scroller != null && !scroller.isFinished()) return;
        moved = false;
        settled();
    }

    final void flowSetting(Sheet s) {
        s.view(label(R.string.reading_way));
        s.view(Ui.segments(this, new CharSequence[] {getString(R.string.sideways), getString(R.string.downwards)}, book.flow ? 1 : 0, i -> {
            boolean flow = i == 1;
            if (flow == book.flow) return;
            halt();
            rest();
            book.flow = flow;
            Store.Book b = book;
            store.run(() -> store.setFlow(b, flow));
            flowChanged();
        }));
    }

    // A message instead of the page

    final void fail(int sentence) {
        hideMessage();
        message = Ui.empty(this, R.drawable.ic_book, getString(sentence), Ui.primary(this, getString(R.string.to_library), v -> finish()));
        message.setBackgroundColor(getColor(R.color.bg));
        message.setClickable(true);
        root.addView(message);
        prefs.reading(null);
    }

    /** While a book is being opened, its name. */
    final void wait(String name) {
        hideMessage();
        message = new LinearLayout(this);
        message.setGravity(Gravity.CENTER);
        TextView t = Ui.title(this, name);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(32), 0, dp(32), 0);
        t.setTextColor(colors.faint);
        message.addView(t);
        message.setBackgroundColor(colors.paper);
        root.addView(message);
    }

    final void hideMessage() {
        if (message != null) root.removeView(message);
        message = null;
    }

    // Settings shared by both readers

    final TextView label(int s) {
        TextView t = Ui.label(this, getString(s));
        t.setPadding(0, dp(4), 0, 0);
        return t;
    }

    final void commonSettings(Sheet s) {
        s.view(label(R.string.page_color));
        CharSequence[] colorNames = {getString(R.string.auto), getString(R.string.b_light), getString(R.string.sepia), getString(R.string.b_dark)};
        s.view(Ui.segments(this, colorNames, prefs.page(), i -> {
            prefs.set("page", i);
            recolor();
        }));
        CharSequence[] onOff = {getString(R.string.on), getString(R.string.off)};
        s.view(label(R.string.volume_keys));
        s.view(Ui.segments(this, onOff, prefs.volumeKeys() ? 0 : 1, i -> prefs.set("volume", i == 0)));
        s.view(label(R.string.edge_brightness));
        s.view(Ui.segments(this, onOff, prefs.edgeBrightness() ? 0 : 1, i -> prefs.set("edge", i == 0)));
        if (prefs.brightness() >= 0) {
            s.view(Ui.secondary(this, getString(R.string.phone_brightness), v -> {
                prefs.brightness(-1);
                setBrightness(-1);
                v.setVisibility(View.GONE);
            }));
        }
    }

    private void setBrightness(float v) {
        WindowManager.LayoutParams a = getWindow().getAttributes();
        a.screenBrightness = v;
        getWindow().setAttributes(a);
    }

    // Staying on

    final void awake() {
        main.removeCallbacks(sleep);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        main.postDelayed(sleep, AWAKE);
    }

    @Override protected void onResume() {
        super.onResume();
        awake();
        String id = getIntent().getStringExtra("id");
        prefs.reading(id);
    }

    @Override protected void onPause() {
        super.onPause();
        main.removeCallbacks(sleep);
        halt();
        rest();
        // Leaving by Back means the library was wanted; anything else comes back here.
        if (isFinishing()) prefs.reading(null);
        store.flush();
    }

    @Override protected void onDestroy() {
        searching++;
        super.onDestroy();
        worker.shutdown();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && !overlayOpen()) immerse();
    }

    // Keys

    private boolean volume(int key) {
        return (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN) && prefs.volumeKeys() && book != null
                && message == null && !overlayOpen() && !getSystemService(AudioManager.class).isMusicActive();
    }

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        awake();
        if (volume(key)) {
            turn(key == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1);
            return true;
        }
        int forward = rtl() ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        int backward = rtl() ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        if (book != null && !overlayOpen() && !bars && (key == forward || key == KeyEvent.KEYCODE_PAGE_DOWN || key == KeyEvent.KEYCODE_SPACE)) {
            turn(1);
            return true;
        }
        if (book != null && !overlayOpen() && !bars && (key == backward || key == KeyEvent.KEYCODE_PAGE_UP)) {
            turn(-1);
            return true;
        }
        return super.onKeyDown(key, e);
    }

    @Override public boolean onKeyUp(int key, KeyEvent e) { return volume(key) || super.onKeyUp(key, e); }

    // Gestures

    private final class Gestures implements View.OnTouchListener {
        private static final int NONE = 0, SWIPE = 1, LIGHT = 2, IGNORE = 3, SCROLL = 4;
        private VelocityTracker speed;
        private float lastX, lastY;
        private float x, y, level;
        private int what;

        private void strip(MotionEvent e) {
            if (speed == null) speed = VelocityTracker.obtain();
            speed.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = lastX = e.getX();
                    y = lastY = e.getY();
                    // A touch on a moving strip only stops it.
                    what = halt() ? IGNORE : NONE;
                    if (what == IGNORE) {
                        what = SCROLL;
                        moved = true;
                    }
                    return;
                case MotionEvent.ACTION_MOVE:
                    if (what == NONE) {
                        int slop = ViewConfiguration.get(Reading.this).getScaledTouchSlop();
                        if (Math.abs(e.getX() - x) <= slop && Math.abs(e.getY() - y) <= slop) return;
                        what = SCROLL;
                        moved = true;
                        if (bars) showBars(false);
                        // It starts from where the slide was understood, so that it neither jumps nor lags behind the finger.
                        lastX = x + Math.max(-slop, Math.min(slop, e.getX() - x));
                        lastY = y + Math.max(-slop, Math.min(slop, e.getY() - y));
                    }
                    if (what == SCROLL) scroll(lastX - e.getX(), lastY - e.getY());
                    lastX = e.getX();
                    lastY = e.getY();
                    return;
                case MotionEvent.ACTION_UP:
                    if (what == SCROLL) {
                        ViewConfiguration c = ViewConfiguration.get(Reading.this);
                        speed.computeCurrentVelocity(1000, c.getScaledMaximumFlingVelocity());
                        float v = -speed.getYVelocity();
                        if (Math.abs(v) > c.getScaledMinimumFlingVelocity()) {
                            scrolledTo = 0;
                            scroller().fling(0, 0, 0, Math.round(v), 0, 0, Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);
                            content.postInvalidateOnAnimation();
                        } else {
                            rest();
                        }
                    } else if (what == NONE && e.getEventTime() - e.getDownTime() < 600) {
                        tap(e.getX(), e.getY(), content.getWidth());
                    }
                    done();
                    return;
                case MotionEvent.ACTION_CANCEL:
                    rest();
                    done();
                    return;
                default:
            }
        }

        private void done() {
            if (speed != null) speed.recycle();
            speed = null;
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            awake();
            if (book == null) return true;
            if (touchFirst(v, e)) {
                what = IGNORE;
                if (flow() && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    moved = true;
                    rest();
                }
                return true;
            }
            if (flow()) {
                strip(e);
                return true;
            }
            float dx = e.getX() - x, dy = e.getY() - y;
            int slop = ViewConfiguration.get(Reading.this).getScaledTouchSlop();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getX();
                    y = e.getY();
                    what = NONE;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    what = IGNORE;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (what == NONE && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        // Only a vertical slide that starts by the left edge is about light.
                        what = Math.abs(dx) > Math.abs(dy) ? SWIPE : x < dp(56) && prefs.edgeBrightness() ? LIGHT : IGNORE;
                        if (what == LIGHT) {
                            level = prefs.brightness() >= 0 ? prefs.brightness() : systemBrightness();
                            y = e.getY();
                            brightnessChip.setVisibility(View.VISIBLE);
                        }
                    } else if (what == LIGHT) {
                        float now = Math.max(0.01f, Math.min(1, level - dy / (v.getHeight() * 0.7f)));
                        setBrightness(now);
                        brightnessValue.setText(percentText(now));
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (what == LIGHT) {
                        prefs.brightness(getWindow().getAttributes().screenBrightness);
                        brightnessChip.setVisibility(View.GONE);
                    } else if (what == SWIPE && turnsBySwipe()) {
                        if (Math.abs(dx) > dp(40)) {
                            if (bars) showBars(false);
                            turn((dx < 0) != rtl() ? 1 : -1);
                        }
                    } else if (what == NONE && e.getEventTime() - e.getDownTime() < 600) {
                        tap(e.getX(), e.getY(), v.getWidth());
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    brightnessChip.setVisibility(View.GONE);
                    return true;
                default:
                    return true;
            }
        }
    }

    private float systemBrightness() {
        int v = android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS, 128);
        return Math.max(0.01f, Math.min(1, v / 255f));
    }

    /** A third on each side turns the page; the middle brings the bars. */
    void tap(float x, float y, int width) {
        if (bars) {
            showBars(false);
            return;
        }
        if (tapAt(x, y)) return;
        // Fingers rest anywhere on a strip: only the volume keys jump.
        if (flow()) showBars(true);
        else if (x < width / 3f) turn(rtl() ? 1 : -1);
        else if (x > width * 2 / 3f) turn(rtl() ? -1 : 1);
        else showBars(true);
    }

    final void toast(int s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    /** What TalkBack hears for a page, and the two ways to turn it. */
    final void describe(AccessibilityNodeInfo info, String text) {
        info.setText(text);
        info.setScrollable(true);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.show_controls)));
    }

    final boolean act(int action) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) turn(1);
        else if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) turn(-1);
        else if (action == AccessibilityNodeInfo.ACTION_CLICK) showBars(!bars);
        else return false;
        return true;
    }
}
