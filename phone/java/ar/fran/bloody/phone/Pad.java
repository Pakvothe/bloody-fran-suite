package ar.fran.bloody.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import ar.fran.bloody.Ui;

/** The twelve keys, for dialing and for the tones of a call. A key acts as it is touched, not as it is let go. */
final class Pad extends LinearLayout {
    interface Keys {
        void down(char key);
        void up();
        /** A key that stayed down; only 0 and 1 mean something else then. */
        default void held(char key) {}
    }

    private static final String KEYS = "123456789*0#";
    private static final String[] LETTERS = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", ""};

    Pad(Context c, int keyHeightPx, Keys keys) {
        super(c);
        setOrientation(VERTICAL);
        for (int row = 0; row < 4; row++) {
            LinearLayout line = new LinearLayout(c);
            for (int column = 0; column < 3; column++) {
                int i = row * 3 + column;
                Key k = new Key(c, KEYS.charAt(i), LETTERS[i], keys);
                LayoutParams p = new LayoutParams(0, keyHeightPx, 1);
                if (column > 0) p.setMarginStart(Ui.dp(c, 8));
                line.addView(k, p);
            }
            LayoutParams p = new LayoutParams(-1, -2);
            if (row > 0) p.topMargin = Ui.dp(c, 8);
            addView(line, p);
        }
    }

    private static final class Key extends View {
        private final char key;
        private final String letters;
        private final Keys keys;
        private final Paint digit = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable held;

        Key(Context c, char key, String letters, Keys keys) {
            super(c);
            this.key = key;
            this.letters = letters;
            this.keys = keys;
            held = () -> {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                keys.held(key);
            };
            digit.setTextAlign(Paint.Align.CENTER);
            digit.setTypeface(Ui.mono(c));
            digit.setColor(c.getColor(R.color.text));
            small.setTextAlign(Paint.Align.CENTER);
            small.setTypeface(Ui.strong(c));
            small.setColor(c.getColor(R.color.dim));
            small.setLetterSpacing(.12f);
            setBackground(Ui.control(c, 14));
            setClickable(true);
            setFocusable(true);
            setContentDescription(letters.isEmpty() ? String.valueOf(key) : key + " " + letters);
        }

        @Override protected void onDraw(Canvas canvas) {
            float h = getHeight(), x = getWidth() / 2f;
            // The keys are a fixed grid: their text grows with the key, not with the font setting.
            digit.setTextSize(h * .42f);
            small.setTextSize(h * .17f);
            float y = h / 2 - (digit.ascent() + digit.descent()) / 2 - h * .1f;
            if (key == '*' || key == '#') y += h * .1f;
            canvas.drawText(String.valueOf(key), x, y, digit);
            if (!letters.isEmpty()) canvas.drawText(letters, x, h * .86f, small);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    setPressed(true);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    keys.down(key);
                    if (key == '0' || key == '1') postDelayed(held, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(held);
                    setPressed(false);
                    keys.up();
                    return true;
                default:
                    return true;
            }
        }

        /** A keyboard or a switch: a whole press at once. */
        @Override public boolean performClick() {
            super.performClick();
            keys.down(key);
            keys.up();
            return true;
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) {
            super.onInitializeAccessibilityNodeInfo(i);
            i.setClassName("android.widget.Button");
            if (key == '0' || key == '1') i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
        }

        @Override public boolean performAccessibilityAction(int action, Bundle args) {
            if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK && (key == '0' || key == '1')) {
                keys.down(key);
                keys.held(key);
                keys.up();
                return true;
            }
            return super.performAccessibilityAction(action, args);
        }
    }
}
