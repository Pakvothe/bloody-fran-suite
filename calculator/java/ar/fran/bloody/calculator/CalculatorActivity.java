package ar.fran.bloody.calculator;

import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.NativeCore;
import ar.fran.bloody.Ui;
import java.text.DecimalFormatSymbols;

public final class CalculatorActivity extends BloodyActivity {
    private static final int MAX_LENGTH = 400;
    private static final java.util.List<String> NAMES = java.util.Arrays.asList("sin", "cos", "tan", "asin", "acos", "atan",
            "sinh", "cosh", "tanh", "ln", "log", "abs", "exp", "sqrt", "e");

    private SharedPreferences prefs;
    private History history;
    private char decimal, grouping;
    private EditText input;
    private TextView preview, angle;
    private View scientific;
    private LinearLayout pad;
    private FrameLayout lower;
    private View historyPanel;
    private boolean degrees, inverse, hyperbolic, landscape, compact;
    private TextView[] trig;
    private TextView inverseKey, hyperbolicKey, lnKey, logKey, rootKey;
    // The answer on screen and all its digits, to keep calculating without the rounding.
    private String shown = "", precise = "";
    private String memory;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("calculator", MODE_PRIVATE);
        history = new History(this);
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance();
        decimal = symbols.getDecimalSeparator() == ',' ? ',' : '.';
        grouping = decimal == ',' ? '.' : ',';
        degrees = prefs.getBoolean("degrees", true);
        shown = prefs.getString("shown", "");
        precise = prefs.getString("precise", "");
        memory = prefs.getString("memory", "0");
        landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        // A phone on its side; a tablet has room for full-size keys.
        compact = landscape && getResources().getConfiguration().screenHeightDp < 500;
        setScreen(build());
        input.setText(prefs.getString("input", "").replace('.', decimal));
        input.setSelection(input.length());
        input.requestFocus();
    }

    @Override protected void onPause() {
        super.onPause();
        prefs.edit().putString("input", canonical()).putString("shown", shown).putString("precise", precise)
                .putString("memory", memory).putBoolean("degrees", degrees).apply();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && historyPanel == null) history.release();
    }

    // Screen

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        input = new EditText(this) {
            // A blinking cursor redraws the screen twice a second, forever: show it only inside the text, where it helps.
            @Override protected void onSelectionChanged(int a, int b) {
                super.onSelectionChanged(a, b);
                boolean inside = b < length();
                if (isCursorVisible() != inside) setCursorVisible(inside);
            }
        };
        input.setCursorVisible(false);
        input.setHint("0");
        input.setHintTextColor(getColor(R.color.text_dim));
        input.setBackground(null);
        input.setTextColor(getColor(R.color.text));
        input.setGravity(Gravity.END | Gravity.BOTTOM);
        input.setShowSoftInputOnFocus(false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setTypeface(Ui.mono(this));
        input.setLetterSpacing(-0.04f);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_LENGTH),
                CalculatorActivity::onlyMath});
        input.setPadding(dp(20), dp(8), dp(20), 0);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { changed(); }
        });
        root.addView(input, new LinearLayout.LayoutParams(-1, 0, compact ? 2 : 3));

        preview = Ui.text(this, "", 26, R.color.text_dim);
        preview.setTypeface(Ui.mono(this));
        preview.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        preview.setPadding(dp(20), 0, dp(20), 0);
        preview.setSingleLine();
        preview.setEllipsize(TextUtils.TruncateAt.START);
        preview.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        preview.setOnLongClickListener(v -> {
            if (preview.length() > 0) Ui.copy(this, preview.getText());
            return true;
        });
        root.addView(preview, new LinearLayout.LayoutParams(-1, dp(compact ? 32 : 48)));

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(8), 0, dp(8), 0);
        bar.addView(Ui.iconButton(this, R.drawable.b_history, getString(R.string.history), false, v -> showHistory(historyPanel == null)),
                new LinearLayout.LayoutParams(dp(48), -1));
        if (!landscape) bar.addView(tool("ƒ(x)", R.string.scientific, v -> toggleScientific()));
        angle = tool("", R.string.scientific, v -> {
            degrees = !degrees;
            showAngle();
            changed();
        });
        bar.addView(angle);
        showAngle();
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        bar.addView(Ui.iconButton(this, R.drawable.b_settings, getString(R.string.settings), false, v -> Ui.about(this)),
                new LinearLayout.LayoutParams(dp(48), -1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(compact ? 40 : 52)));

        lower = new FrameLayout(this);
        pad = new LinearLayout(this);
        pad.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        pad.setPadding(dp(8), 0, dp(8), dp(8));
        // 24 keys less to create when they are not shown.
        if (landscape || prefs.getBoolean("scientific", false)) addScientific();
        View basic = buildBasic();
        pad.addView(basic, landscape ? new LinearLayout.LayoutParams(0, -1, 5) : new LinearLayout.LayoutParams(-1, 0, 5));
        lower.addView(pad);
        root.addView(lower, new LinearLayout.LayoutParams(-1, 0, landscape ? 7 : 8));
        return root;
    }

    private TextView tool(String label, int description, View.OnClickListener click) {
        TextView t = Ui.button(this, label, 18, R.color.text_dim, 0, getString(description), click);
        t.setPadding(dp(10), 0, dp(10), 0);
        t.setLayoutParams(new LinearLayout.LayoutParams(-2, -1));
        return t;
    }

    private TextView key(ViewGroup to, String label, float sp, int textColor, int background, View.OnClickListener click) {
        TextView t = Ui.button(this, label, compact ? Math.min(sp, 18) : sp, textColor, background, null, v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            click.onClick(v);
        });
        t.setMinHeight(0);
        t.setMinWidth(0);
        t.setPadding(dp(2), 0, dp(2), 0);
        Ui.fit(t, (int) (compact ? Math.min(sp, 18) : sp));
        // Numbers in the font of numbers; words and signs in the one of words.
        if (label.length() == 1 && (Character.isDigit(label.charAt(0)) || "÷×−+=%".indexOf(label.charAt(0)) >= 0)) t.setTypeface(Ui.mono(this));
        to.addView(t);
        return t;
    }

    private View buildBasic() {
        KeyGrid g = new KeyGrid(this, 4, dp(8));
        key(g, "C", 24, R.color.accent, R.color.surface, v -> input.setText("")).setContentDescription(getString(R.string.clear));
        TextView back = key(g, "⌫", 26, R.color.accent, R.color.surface, v -> backspace());
        back.setContentDescription(getString(R.string.backspace));
        back.setOnLongClickListener(v -> {
            input.setText("");
            return true;
        });
        key(g, "%", 24, R.color.accent, R.color.surface, v -> insert("%"));
        operator(g, "÷");
        for (String row : new String[]{"789×", "456−", "123+"}) {
            for (int i = 0; i < 3; i++) digit(g, row.charAt(i));
            operator(g, row.substring(3));
        }
        key(g, "( )", 24, R.color.text, R.color.surface_high, v -> parenthesis());
        digit(g, '0');
        key(g, String.valueOf(decimal), 28, R.color.text, R.color.surface_high, v -> point());
        key(g, "=", 30, R.color.on_accent, R.color.action, v -> equals()).setContentDescription(getString(R.string.equals));
        return g;
    }

    private void digit(ViewGroup g, char d) {
        String s = String.valueOf(d);
        key(g, s, 28, R.color.text, R.color.surface_high, v -> insert(s));
    }

    private void operator(ViewGroup g, String s) {
        key(g, s, 28, R.color.accent, R.color.surface, v -> insertOperator(s));
    }

    private TextView small(ViewGroup g, String label, View.OnClickListener click) {
        return key(g, label, 17, R.color.text_dim, R.color.surface, click);
    }

    private View buildScientific() {
        KeyGrid g = new KeyGrid(this, 6, dp(6));
        inverseKey = small(g, "INV", v -> {
            inverse = !inverse;
            if (inverse) hyperbolic = false;
            relabel();
        });
        hyperbolicKey = small(g, "HYP", v -> {
            hyperbolic = !hyperbolic;
            if (hyperbolic) inverse = false;
            relabel();
        });
        trig = new TextView[3];
        String[] names = {"sin", "cos", "tan"};
        for (int i = 0; i < 3; i++) {
            String n = names[i];
            trig[i] = small(g, n, v -> insert((inverse ? "a" : "") + n + (hyperbolic ? "h" : "") + "("));
        }
        small(g, "x!", v -> insert("!"));
        lnKey = small(g, "ln", v -> insert(inverse ? "e^(" : "ln("));
        logKey = small(g, "log", v -> insert(inverse ? "10^(" : "log("));
        rootKey = small(g, "√", v -> insert(inverse ? "∛(" : "√("));
        small(g, "x²", v -> insert("^2"));
        small(g, "xʸ", v -> insert("^"));
        small(g, "1/x", v -> insert("^(−1)"));
        small(g, "π", v -> insert("π"));
        small(g, "e", v -> insert("e"));
        small(g, "EXP", v -> insert("E"));
        small(g, "|x|", v -> insert("abs("));
        small(g, "(", v -> insert("("));
        small(g, ")", v -> insert(")"));
        small(g, "MC", v -> memory = "0");
        small(g, "MR", v -> insert(memory.replace('-', '−').replace('.', decimal)));
        small(g, "M+", v -> remember("+"));
        small(g, "M−", v -> remember("-"));
        small(g, "±", v -> changeSign());
        small(g, "10ˣ", v -> insert("10^("));
        return g;
    }

    private void relabel() {
        String[] names = {"sin", "cos", "tan"};
        for (int i = 0; i < 3; i++) trig[i].setText(inverse ? names[i] + "⁻¹" : hyperbolic ? names[i] + "h" : names[i]);
        lnKey.setText(inverse ? "eˣ" : "ln");
        logKey.setText(inverse ? "10ˣ" : "log");
        rootKey.setText(inverse ? "∛" : "√");
        inverseKey.setTextColor(getColor(inverse ? R.color.accent : R.color.text_dim));
        hyperbolicKey.setTextColor(getColor(hyperbolic ? R.color.accent : R.color.text_dim));
    }

    private void showAngle() {
        angle.setText(degrees ? "DEG" : "RAD");
        angle.setContentDescription(angle.getText());
    }

    private void addScientific() {
        scientific = buildScientific();
        pad.addView(scientific, 0, landscape ? new LinearLayout.LayoutParams(0, -1, 6) : new LinearLayout.LayoutParams(-1, 0, 2.4f));
    }

    private void toggleScientific() {
        boolean on = scientific == null || scientific.getVisibility() != View.VISIBLE;
        if (scientific == null) addScientific();
        if (historyPanel != null) showHistory(false);
        scientific.setVisibility(on ? View.VISIBLE : View.GONE);
        prefs.edit().putBoolean("scientific", on).apply();
    }

    // Typing

    /** Keyboards and the clipboard can bring any text: keep what the calculator understands. */
    private static CharSequence onlyMath(CharSequence s, int from, int to, android.text.Spanned d, int a, int b) {
        StringBuilder out = new StringBuilder();
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            if (c == '*') c = '×';
            else if (c == '/') c = '÷';
            else if (c == '-') c = '−';
            if (c >= '0' && c <= '9' || "+−×÷^!%().,πe√∛E".indexOf(c) >= 0) out.append(c);
            else if (c >= 'a' && c <= 'z') {
                int end = i;
                while (end < to && s.charAt(end) >= 'a' && s.charAt(end) <= 'z') end++;
                String name = s.subSequence(i, end).toString();
                if (NAMES.contains(name)) out.append(name);
                i = end - 1;
            }
        }
        return out.toString().contentEquals(s.subSequence(from, to)) ? null : out;
    }

    private void insert(String s) {
        int a = Math.max(0, Math.min(input.getSelectionStart(), input.getSelectionEnd()));
        int b = Math.max(a, Math.max(input.getSelectionStart(), input.getSelectionEnd()));
        input.getText().replace(a, b, s);
    }

    private char before() {
        int a = input.getSelectionStart();
        return a > 0 ? input.getText().charAt(a - 1) : 0;
    }

    /** Pressing an operator twice changes it instead of piling up. */
    private void insertOperator(String s) {
        char last = before();
        int a = input.getSelectionStart();
        if (last == 0 && !s.equals("−")) return;
        boolean minusAfter = s.equals("−") && (last == '×' || last == '÷');
        if (!minusAfter && "+−×÷".indexOf(last) >= 0) {
            int from = a - 1;
            if (from > 0 && "×÷".indexOf(input.getText().charAt(from - 1)) >= 0) from--;
            if (from == 0 && !s.equals("−")) return;
            input.getText().replace(from, a, s);
        } else {
            insert(s);
        }
    }

    private void parenthesis() {
        CharSequence s = input.getText().subSequence(0, Math.max(0, input.getSelectionStart()));
        int open = 0;
        for (int i = 0; i < s.length(); i++) open += s.charAt(i) == '(' ? 1 : s.charAt(i) == ')' ? -1 : 0;
        char last = before();
        boolean value = Character.isDigit(last) || last == decimal || last != 0 && ")%!πe".indexOf(last) >= 0;
        insert(open > 0 && value ? ")" : "(");
    }

    private int numberStart() {
        int i = input.getSelectionStart();
        while (i > 0 && (Character.isDigit(input.getText().charAt(i - 1)) || input.getText().charAt(i - 1) == decimal)) i--;
        return i;
    }

    private void point() {
        int from = numberStart(), to = input.getSelectionStart();
        if (TextUtils.indexOf(input.getText(), decimal, from, to) >= 0) return;
        insert(from == to ? "0" + decimal : String.valueOf(decimal));
    }

    /** Puts or removes the minus of the number at the cursor. */
    private void changeSign() {
        int from = numberStart();
        Editable s = input.getText();
        if (from >= 2 && s.charAt(from - 1) == '−' && s.charAt(from - 2) == '(') s.delete(from - 2, from);
        else if (from == 1 && s.charAt(0) == '−') s.delete(0, 1);
        else s.insert(from, from == 0 ? "−" : "(−");
    }

    private void backspace() {
        int a = input.getSelectionStart(), b = input.getSelectionEnd();
        if (a != b) {
            input.getText().delete(Math.min(a, b), Math.max(a, b));
            return;
        }
        if (a <= 0) return;
        int from = a - 1;
        // `sin(` goes in one press.
        if (input.getText().charAt(from) == '(') {
            while (from > 0 && isNameLetter(input.getText().charAt(from - 1))) from--;
        }
        input.getText().delete(from, a);
    }

    private static boolean isNameLetter(char c) { return c >= 'a' && c <= 'z' || c == '√' || c == '∛'; }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || e.getUnicodeChar() == '=') {
            equals();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    // Calculating

    /** What the core reads: point as decimal mark, no thousands marks. */
    private String canonical() {
        return input.getText().toString().replace(String.valueOf(grouping), "").replace(decimal, '.').replace("\n", "");
    }

    /** Returns {shown, precise}, or null with the code in error. */
    private String[] evaluate(String text, int[] error) {
        String s = text.replace('−', '-');
        if (!shown.isEmpty() && s.startsWith(shown)) {
            char next = s.length() > shown.length() ? s.charAt(shown.length()) : ' ';
            if (!Character.isDigit(next) && next != '.' && next != 'E') s = precise + s.substring(shown.length());
        }
        String r = NativeCore.text(degrees ? 1 : 0, s, 256, error);
        return r == null ? null : r.split("\n");
    }

    private void changed() {
        if (preview == null) return;
        int n = input.length();
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 28 : n < 12 ? 52 : n < 20 ? 40 : n < 40 ? 30 : 24);
        preview.setTextColor(getColor(R.color.text_dim));
        String text = canonical();
        String[] r = text.isEmpty() ? null : evaluate(text, new int[1]);
        preview.setText(r == null || r[0].equals(text.replace('−', '-')) ? "" : pretty(r[0]));
        preview.setContentDescription(preview.length() == 0 ? null : getString(R.string.result) + " " + preview.getText());
    }

    private void equals() {
        String text = canonical();
        if (text.isEmpty()) return;
        int[] error = new int[1];
        String[] r = evaluate(text, error);
        if (r == null) {
            preview.setTextColor(getColor(R.color.accent));
            preview.setText(error[0] == -1 ? R.string.err_syntax : error[0] == -2 ? R.string.err_zero
                    : error[0] == -3 ? R.string.err_domain : error[0] == -4 ? R.string.err_big : R.string.err_core);
            preview.setContentDescription(null);
            return;
        }
        if (r[0].equals(text.replace('−', '-'))) return;
        history.add(input.getText().toString(), pretty(r[0]));
        shown = r[0];
        precise = r[1];
        input.setText(r[0].replace('-', '−').replace('.', decimal));
        input.setSelection(input.length());
    }

    private void remember(String sign) {
        String[] now = evaluate(canonical(), new int[1]);
        if (now == null) return;
        String r = NativeCore.text(0, memory + sign + "(" + now[1] + ")", 256, null);
        if (r != null) memory = r.split("\n")[1];
    }

    /** Adds thousands marks and the local decimal mark. */
    private String pretty(String s) {
        int from = s.startsWith("-") ? 1 : 0, dot = s.indexOf('.'), exp = s.indexOf('E');
        int end = dot >= 0 ? dot : exp >= 0 ? exp : s.length();
        StringBuilder out = new StringBuilder(from == 1 ? "−" : "");
        for (int i = from; i < end; i++) {
            if (i > from && (end - i) % 3 == 0) out.append(grouping);
            out.append(s.charAt(i));
        }
        return out.append(s.substring(end).replace('.', decimal).replace('-', '−')).toString();
    }

    // History

    private void showHistory(boolean on) {
        catchBack(on);
        if (!on) {
            lower.removeView(historyPanel);
            historyPanel = null;
            pad.setVisibility(View.VISIBLE);
            return;
        }
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        if (history.rows().isEmpty()) {
            panel.addView(Ui.empty(this, R.drawable.b_history, getString(R.string.history_empty), null), new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            ListView list = new ListView(this);
            list.setDivider(null);
            list.setAdapter(new Rows());
            list.setOnItemClickListener((p, v, i, id) -> {
                insert(history.rows().get(i)[1].replace(String.valueOf(grouping), ""));
                showHistory(false);
            });
            list.setOnItemLongClickListener((p, v, i, id) -> {
                input.setText(history.rows().get(i)[0]);
                input.setSelection(input.length());
                showHistory(false);
                return true;
            });
            panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            panel.addView(Ui.button(this, getString(R.string.history_clear), 15, R.color.accent, 0, null, v -> {
                history.clear();
                showHistory(false);
            }), new LinearLayout.LayoutParams(-1, dp(52)));
        }
        historyPanel = panel;
        pad.setVisibility(View.GONE);
        lower.addView(panel);
    }

    @Override protected void onBack() { showHistory(false); }

    private int dp(float v) { return Ui.dp(this, v); }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return history.rows().size(); }
        @Override public Object getItem(int i) { return history.rows().get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = new LinearLayout(CalculatorActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(20), dp(10), dp(20), dp(10));
                for (int k = 0; k < 2; k++) {
                    TextView t = Ui.text(CalculatorActivity.this, "", k == 0 ? 16 : 24, k == 0 ? R.color.text_dim : R.color.text);
                    t.setTypeface(Ui.mono(CalculatorActivity.this));
                    t.setGravity(Gravity.END);
                    row.addView(t, new LinearLayout.LayoutParams(-1, -2));
                }
            }
            String[] r = history.rows().get(i);
            ((TextView) row.getChildAt(0)).setText(r[0]);
            ((TextView) row.getChildAt(1)).setText(r[1]);
            return row;
        }
    }
}
