package ar.fran.bloody.notes;

import android.content.Context;
import android.graphics.Paint;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.Ui;

/** The checklist editor: open items, a key to add one, and the ticked ones below. */
final class Checklist extends LinearLayout {
    /** Rows are real views, so longer lists are edited as text. */
    static final int MAX_ITEMS = 500;

    interface Listener {
        /** A tick, a move, an addition or a removal is about to happen: record what was typed until now. */
        void before();

        /** Something changed; {@code step} when it is one to undo on its own. */
        void changed(boolean step);
    }

    private final Listener listener;
    private final EditText heading;
    private final LinearLayout open, done;
    private final TextView add;
    private boolean loading;

    Checklist(Context c, Listener listener) {
        super(c);
        this.listener = listener;
        setOrientation(VERTICAL);
        setSaveFromParentEnabled(false);
        heading = field(c, R.string.title_hint, false);
        heading.setTextSize(20);
        heading.setTypeface(heading.getTypeface(), android.graphics.Typeface.BOLD);
        heading.setPadding(dp(16), dp(8), dp(16), dp(8));
        heading.addTextChangedListener(new Watcher() {
            @Override public void afterTextChanged(Editable s) {
                if (!loading) listener.changed(false);
            }
        });
        addView(heading, -1, -2);
        open = new LinearLayout(c);
        open.setOrientation(VERTICAL);
        addView(open, -1, -2);
        add = Ui.button(c, c.getString(R.string.add_item), 16, R.color.text_dim, 0, null, v -> {
            if (count() >= MAX_ITEMS) {
                Toast.makeText(c, R.string.too_many_items, Toast.LENGTH_SHORT).show();
                return;
            }
            listener.before();
            focus(insert(open.getChildCount(), ""), 0);
            listener.changed(true);
        });
        add.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        add.setPadding(dp(56), 0, dp(16), 0);
        addView(add, -1, -2);
        done = new LinearLayout(c);
        done.setOrientation(VERTICAL);
        addView(done, -1, -2);
    }

    private int count() { return open.getChildCount() + done.getChildCount(); }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    /** How many items the text has as a list; 0 when the core cannot say. */
    static int count(String body) {
        String s = Core.run(Core.PARSE_LIST, body);
        if (s == null) return 0;
        int n = -1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** False if the text could not be read as a list or is too long for one; the caller shows it as text. */
    boolean load(String body) {
        String s = Core.run(Core.PARSE_LIST, body);
        if (s == null) return false;
        String[] lines = s.split("\n", -1);
        // The first line is the title and the last one is empty.
        if (lines.length - 2 > MAX_ITEMS) return false;
        loading = true;
        open.removeAllViews();
        done.removeAllViews();
        heading.setText(lines[0]);
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].length() < 2) continue;
            boolean ticked = lines[i].charAt(0) == '1';
            Item item = new Item(getContext(), lines[i].substring(2), ticked);
            (ticked ? done : open).addView(item);
        }
        loading = false;
        return true;
    }

    /** The list as the text that is saved; null if it cannot be built. */
    String body() {
        StringBuilder s = new StringBuilder(heading.getText().toString().replace('\n', ' ')).append('\n');
        for (LinearLayout box : new LinearLayout[]{open, done}) {
            for (int i = 0; i < box.getChildCount(); i++) {
                Item item = (Item) box.getChildAt(i);
                s.append(box == done ? '1' : '0').append('\t').append(item.text.getText()).append('\n');
            }
        }
        return Core.run(Core.RENDER_LIST, s.toString());
    }

    void focusStart() {
        if (open.getChildCount() == 0) insert(0, "");
        focus((Item) open.getChildAt(0), 0);
    }

    private Item insert(int at, String s) {
        Item item = new Item(getContext(), s, false);
        open.addView(item, at);
        return item;
    }

    private void focus(Item item, int cursor) {
        item.text.requestFocus();
        item.text.setSelection(Math.min(cursor, item.text.length()));
        item.post(() -> getContext().getSystemService(InputMethodManager.class).showSoftInput(item.text, 0));
    }

    private EditText field(Context c, int hint, boolean multiLine) {
        EditText e = new EditText(c);
        e.setBackground(null);
        e.setSaveEnabled(false);
        e.setTextColor(c.getColor(R.color.text));
        e.setHintTextColor(c.getColor(R.color.text_dim));
        if (hint != 0) e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiLine ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        e.setMinHeight(dp(48));
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return e;
    }

    private abstract static class Watcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
        @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
    }

    private final class Item extends LinearLayout {
        final EditText text;
        final CheckBox box;

        Item(Context c, String s, boolean ticked) {
            super(c);
            setGravity(Gravity.TOP);
            ImageView handle = new ImageView(c);
            handle.setImageResource(R.drawable.ic_drag);
            handle.setImageTintList(android.content.res.ColorStateList.valueOf(c.getColor(R.color.text_dim)));
            handle.setScaleType(ImageView.ScaleType.CENTER);
            handle.setContentDescription(c.getString(R.string.move));
            drag(handle);
            addView(handle, dp(40), dp(48));
            box = new CheckBox(c);
            box.setChecked(ticked);
            box.setContentDescription(c.getString(R.string.done));
            box.setSaveEnabled(false);
            box.setGravity(Gravity.CENTER);
            addView(box, dp(40), dp(48));
            text = field(c, 0, true);
            text.setPadding(dp(4), dp(12), 0, dp(12));
            text.setText(s);
            Views.linkify(text);
            Views.tappableLinks(text);
            text.setOnFocusChangeListener((v, has) -> {
                if (!has) Views.linkify(text);
            });
            addView(text, new LayoutParams(0, -2, 1));
            ImageButton remove = Views.icon(c, R.drawable.ic_close, R.string.delete_item, v -> remove(this));
            remove.setImageTintList(android.content.res.ColorStateList.valueOf(c.getColor(R.color.text_dim)));
            addView(remove);
            look(ticked);
            box.setOnCheckedChangeListener((b, on) -> tick(this, on));
            text.addTextChangedListener(new Watcher() {
                @Override public void afterTextChanged(Editable s) {
                    if (loading) return;
                    if (s.toString().indexOf('\n') >= 0) split(Item.this);
                    else listener.changed(false);
                }
            });
            text.setOnKeyListener((v, key, event) -> {
                if (key == KeyEvent.KEYCODE_DEL && event.getAction() == KeyEvent.ACTION_DOWN && text.length() == 0) {
                    remove(this);
                    return true;
                }
                return false;
            });
        }

        void look(boolean ticked) {
            text.setPaintFlags(ticked ? text.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG
                    : text.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
            text.setTextColor(getContext().getColor(ticked ? R.color.text_dim : R.color.text));
        }
    }

    private void tick(Item item, boolean on) {
        // What is saved follows which group the row is in, not the box, so this still records the old state.
        listener.before();
        ((LinearLayout) item.getParent()).removeView(item);
        if (on) done.addView(item);
        else open.addView(item);
        item.look(on);
        listener.changed(true);
    }

    private void remove(Item item) {
        listener.before();
        LinearLayout box = (LinearLayout) item.getParent();
        int at = box.indexOfChild(item);
        boolean focused = item.text.hasFocus();
        box.removeView(item);
        if (focused && box.getChildCount() > 0) {
            Item next = (Item) box.getChildAt(Math.max(0, at - 1));
            focus(next, next.text.length());
        }
        listener.changed(true);
    }

    /** Enter, or a paste with several lines: one item per line. */
    private void split(Item item) {
        String[] parts = item.text.getText().toString().split("\n", -1);
        LinearLayout box = (LinearLayout) item.getParent();
        int at = box.indexOfChild(item), room = MAX_ITEMS - count();
        loading = true;
        if (parts.length - 1 > room) {
            item.text.setText(String.join(" ", parts));
            loading = false;
            Toast.makeText(getContext(), R.string.too_many_items, Toast.LENGTH_SHORT).show();
            listener.changed(false);
            return;
        }
        item.text.setText(parts[0]);
        loading = false;
        Item last = item;
        for (int i = 1; i < parts.length; i++) {
            last = new Item(getContext(), parts[i], box == done);
            box.addView(last, at + i);
        }
        focus(last, parts.length == 2 ? 0 : last.text.length());
        listener.changed(true);
    }

    /** Dragging moves the neighbors around the held row, which stays attached and keeps receiving the finger. */
    private void drag(ImageView handle) {
        handle.setOnTouchListener((v, event) -> {
            Item item = (Item) v.getParent();
            LinearLayout box = (LinearLayout) item.getParent();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    listener.before();
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    item.setBackgroundColor(getContext().getColor(R.color.surface_high));
                    return true;
                case MotionEvent.ACTION_MOVE:
                    scrollNear(event.getRawY());
                    if (box.isLayoutRequested()) return true;
                    int[] place = new int[2];
                    box.getLocationOnScreen(place);
                    float y = event.getRawY() - place[1];
                    int at = box.indexOfChild(item);
                    View above = box.getChildAt(at - 1), below = box.getChildAt(at + 1);
                    if (above != null && y < above.getTop() + above.getHeight() / 2f) {
                        box.removeViewAt(at - 1);
                        box.addView(above, at);
                    } else if (below != null && y > below.getTop() + below.getHeight() / 2f) {
                        box.removeViewAt(at + 1);
                        box.addView(below, at);
                    }
                    return true;
                default:
                    item.setBackground(null);
                    listener.changed(true);
                    return true;
            }
        });
        // Without a finger on the screen, as with TalkBack, the handle moves the row one place.
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        handle.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(v, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.move_up, getContext().getString(R.string.move_up)));
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.move_down, getContext().getString(R.string.move_down)));
            }

            @Override public boolean performAccessibilityAction(View v, int action, android.os.Bundle args) {
                if (action != R.id.move_up && action != R.id.move_down) return super.performAccessibilityAction(v, action, args);
                Item item = (Item) v.getParent();
                LinearLayout box = (LinearLayout) item.getParent();
                int to = box.indexOfChild(item) + (action == R.id.move_up ? -1 : 1);
                if (to < 0 || to >= box.getChildCount()) return false;
                listener.before();
                box.removeView(item);
                box.addView(item, to);
                listener.changed(true);
                return true;
            }
        });
    }

    private void scrollNear(float rawY) {
        View p = (View) getParent();
        while (p != null && !(p instanceof ScrollView)) p = p.getParent() instanceof View ? (View) p.getParent() : null;
        if (p == null) return;
        int[] place = new int[2];
        p.getLocationOnScreen(place);
        if (rawY < place[1] + dp(48)) p.scrollBy(0, -dp(12));
        else if (rawY > place[1] + p.getHeight() - dp(48)) p.scrollBy(0, dp(12));
    }
}
