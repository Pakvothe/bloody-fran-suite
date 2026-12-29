package ar.fran.bloody.phone;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.provider.CallLog;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** Dialing, with the contacts that match as it goes: by the digits of their number or the keys of their name. */
final class KeypadPage extends MainActivity.Page {
    /** A found number, and what in its name and in itself matched. */
    private static final class Hit {
        Book.Person person;
        Book.Number number;
        CharSequence name, digits;
    }

    private static final int LONGEST = 100;

    private final MainActivity a;
    private LinearLayout root;
    private TextView shown;
    private ImageView add, paste, erase;
    private final StringBuilder number = new StringBuilder();
    private List<Hit> hits = new ArrayList<>();
    private Book book;
    private ToneGenerator tone;
    private boolean sound;
    private int generation;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return hits.size(); }
        @Override public Object getItem(int i) { return hits.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = Ui.row(a, 0, "", " ", null);
                Avatar face = new Avatar(a);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40));
                p.setMarginEnd(Ui.dp(a, 12));
                row.addView(face, 0, p);
            }
            Hit h = hits.get(i);
            ((Avatar) row.getChildAt(0)).set(h.person.name, h.person.thumbnail, Ui.dp(a, 40));
            LinearLayout texts = (LinearLayout) row.getChildAt(1);
            ((TextView) texts.getChildAt(0)).setText(h.name);
            ((TextView) texts.getChildAt(1)).setText(h.digits);
            return row;
        }
    };

    KeypadPage(MainActivity a) {
        this.a = a;
    }

    @Override View view() {
        if (root != null) return root;
        Configuration screen = a.getResources().getConfiguration();
        boolean wide = screen.screenWidthDp > screen.screenHeightDp;
        root = new LinearLayout(a);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        ListView list = new ListView(a);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setStackFromBottom(false);
        list.setOnItemClickListener((l, v, i, id) -> Dial.call(a, hits.get(i).number.number));
        list.setOnItemLongClickListener((l, v, i, id) -> {
            ContactsPage.numbers(a, hits.get(i).person);
            return true;
        });

        LinearLayout pad = new LinearLayout(a);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 12));

        shown = Ui.figure(a, "", 36);
        shown.setGravity(Gravity.CENTER);
        shown.setEllipsize(TextUtils.TruncateAt.START);
        shown.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        shown.setOnLongClickListener(v -> {
            menu();
            return true;
        });
        // As large as the screen gives room for, between the smallest comfortable touch and a thumb. Lying down, the
        // pad has the whole height to itself: the number and the call key go beside it.
        int key = Ui.dp(a, Math.max(40, Math.min(68, wide ? (screen.screenHeightDp - 136) / 4 : screen.screenHeightDp / 12)));
        Pad keys = new Pad(a, key, new Pad.Keys() {
            @Override public void down(char k) { type(k); }
            @Override public void up() {}
            @Override public void held(char k) { longPress(k); }
        });

        LinearLayout last = new LinearLayout(a);
        last.setGravity(Gravity.CENTER_VERTICAL);
        add = Ui.iconButton(a, R.drawable.ic_person_add, a.getString(R.string.add_contact), false, v -> a.newContact(number()));
        paste = Ui.iconButton(a, R.drawable.ic_paste, a.getString(R.string.key_paste), false, v -> fromClipboard());
        erase = Ui.iconButton(a, R.drawable.ic_erase, a.getString(R.string.key_delete), false, v -> erase());
        erase.setOnLongClickListener(v -> {
            number.setLength(0);
            changed();
            return true;
        });
        FrameLayout left = new FrameLayout(a);
        left.addView(add, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        left.addView(paste, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        FrameLayout right = new FrameLayout(a);
        right.addView(erase, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        ImageView call = Ui.iconButton(a, R.drawable.ic_call, a.getString(R.string.call), false, v -> call());
        call.setImageDrawable(Ui.icon(a, R.drawable.ic_call, R.color.on_accent, 28));
        call.setBackground(Ui.round(a, a.getColor(R.color.action), 999));
        call.setOnLongClickListener(v -> {
            if (number.length() == 0) return false;
            Dial.choose(a, number());
            return true;
        });
        last.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        last.addView(call, new LinearLayout.LayoutParams(Ui.dp(a, wide ? 96 : 120), Ui.dp(a, wide ? 56 : 64)));
        last.addView(right, new LinearLayout.LayoutParams(0, -2, 1));

        int width = a.getResources().getDisplayMetrics().widthPixels;
        // Fixed height for the number, so that the keys do not move as it shrinks to fit.
        if (wide) {
            LinearLayout side = new LinearLayout(a);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setPadding(Ui.dp(a, 16), 0, 0, Ui.dp(a, 8));
            side.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            side.addView(shown, -1, Ui.dp(a, 48));
            side.addView(last, -1, -2);
            root.addView(side, new LinearLayout.LayoutParams(0, -1, 1));
            pad.addView(keys);
            root.addView(pad, new LinearLayout.LayoutParams(Math.min(width / 2, Ui.dp(a, 400)), -2));
            ((LinearLayout.LayoutParams) pad.getLayoutParams()).gravity = Gravity.CENTER_VERTICAL;
        } else {
            pad.addView(shown, -1, Ui.dp(a, 56));
            pad.addView(keys);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = Ui.dp(a, 12);
            pad.addView(last, p);
            root.addView(list, new LinearLayout.LayoutParams(Math.min(width, Ui.dp(a, 640)), 0, 1));
            root.addView(pad, new LinearLayout.LayoutParams(Math.min(width, Ui.dp(a, 400)), -2));
        }
        changed();
        return root;
    }

    @Override void refresh() {
        AudioManager audio = a.getSystemService(AudioManager.class);
        sound = Settings.System.getInt(a.getContentResolver(), Settings.System.DTMF_TONE_WHEN_DIALING, 1) != 0
                && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL;
    }

    @Override void contacts(Book b) {
        book = b;
        if (root != null && b != null) search();
    }

    void release() {
        if (tone != null) tone.release();
        tone = null;
    }

    String number() { return number.toString(); }

    void restore(String saved) {
        view();
        number.setLength(0);
        number.append(saved);
        changed();
    }

    /** What comes from outside: cleaned up, and only written. */
    void paste(String raw) {
        view();
        if (raw == null) return;
        String clean = Core.call(Core.CLEAN, raw);
        // Without the core, the system's own cleaning.
        if (clean == null) clean = android.telephony.PhoneNumberUtils.stripSeparators(raw);
        if (clean == null || clean.isEmpty()) return;
        number.setLength(0);
        number.append(clean, 0, Math.min(clean.length(), LONGEST));
        changed();
    }

    private void fromClipboard() {
        ClipData c = a.getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence text = c == null || c.getItemCount() == 0 ? null : c.getItemAt(0).coerceToText(a);
        int before = number.length();
        String old = number();
        if (text != null) paste(text.toString());
        if (number.length() == before && old.equals(number())) Toast.makeText(a, R.string.nothing_to_paste, Toast.LENGTH_SHORT).show();
    }

    private void menu() {
        Sheet s = new Sheet(a, number.length() == 0 ? a.getString(R.string.tab_keypad) : number());
        s.row(R.drawable.ic_paste, a.getString(R.string.paste), null, this::fromClipboard);
        if (number.length() > 0) {
            s.row(R.drawable.ic_copy, a.getString(R.string.copy_number), null, () -> Ui.copy(a, number()));
            s.row(R.drawable.ic_message, a.getString(R.string.send_message), null, () -> Dial.message(a, number()));
        }
        a.show(s);
    }

    private void type(char k) {
        play(k);
        if (number.length() >= LONGEST) return;
        number.append(k);
        changed();
    }

    /** 0 held is +; 1 held on an empty number is the voicemail. */
    private void longPress(char k) {
        if (number.length() == 0 || number.charAt(number.length() - 1) != k) return;
        if (k == '0') {
            number.setCharAt(number.length() - 1, '+');
            changed();
        } else if (k == '1' && number.length() == 1) {
            number.setLength(0);
            changed();
            Dial.voicemail(a);
        }
    }

    private void erase() {
        if (number.length() > 0) number.setLength(number.length() - 1);
        changed();
    }

    private void call() {
        if (number.length() > 0) {
            Dial.call(a, number());
            number.setLength(0);
            changed();
            return;
        }
        // With nothing written, the key brings back the last number dialed.
        if (!Dial.has(a, Manifest.permission.READ_CALL_LOG)) return;
        Context app = a.getApplicationContext();
        Bg.run(() -> {
            String last = CallLog.Calls.getLastOutgoingCall(app);
            Bg.main.post(() -> {
                if (last != null && !last.isEmpty() && number.length() == 0) {
                    number.append(last);
                    changed();
                }
            });
        });
    }

    boolean key(KeyEvent e) {
        int code = e.getKeyCode();
        char c = (char) e.getUnicodeChar();
        boolean digit = c >= '0' && c <= '9' || c == '*' || c == '#' || c == '+';
        boolean enter = code == KeyEvent.KEYCODE_CALL || code == KeyEvent.KEYCODE_ENTER && number.length() > 0;
        if (!digit && !enter && code != KeyEvent.KEYCODE_DEL) return false;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (digit) type(c);
        else if (enter) call();
        else erase();
        return true;
    }

    private void play(char k) {
        if (!sound) return;
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_DTMF, 80);
            int type = k == '*' ? ToneGenerator.TONE_DTMF_S : k == '#' ? ToneGenerator.TONE_DTMF_P : ToneGenerator.TONE_DTMF_0 + k - '0';
            if (k != '+') tone.startTone(type, 120);
        } catch (RuntimeException ignored) {
            // No sound is better than no keypad.
            sound = false;
        }
    }

    private void changed() {
        String n = number.toString();
        shown.setText(n);
        boolean empty = n.isEmpty();
        add.setVisibility(empty ? View.GONE : View.VISIBLE);
        paste.setVisibility(empty ? View.VISIBLE : View.GONE);
        erase.setVisibility(empty ? View.INVISIBLE : View.VISIBLE);
        search();
    }

    private void search() {
        int asked = ++generation;
        String keys = number();
        Book b = book;
        if (b == null || keys.isEmpty() || keys.length() > 24) {
            if (!hits.isEmpty()) {
                hits = new ArrayList<>();
                adapter.notifyDataSetChanged();
            }
            return;
        }
        String country = Numbers.country(a);
        int accent = a.getColor(R.color.accent);
        Bg.run(() -> {
            // Older keys than the last one are not worth searching for.
            if (asked != generation) return;
            String found = Core.call(Core.SEARCH, country + "\n" + keys + b.lines);
            List<Hit> list = new ArrayList<>();
            if (found != null) {
                for (String line : found.split("\n")) {
                    String[] f = line.split(" ");
                    int row = Integer.parseInt(f[0]);
                    Hit h = new Hit();
                    h.person = b.linePerson.get(row);
                    h.number = b.lineNumber.get(row);
                    SpannableString name = new SpannableString(Core.line(h.person.name));
                    SpannableString digits = new SpannableString(Core.line(h.number.number));
                    SpannableString at = name;
                    for (int i = 1; i < f.length; i++) {
                        if (f[i].equals("|")) {
                            at = digits;
                            continue;
                        }
                        if (f[i].isEmpty() || i + 1 >= f.length) continue;
                        int from = Integer.parseInt(f[i]), to = Integer.parseInt(f[++i]);
                        if (from >= 0 && to <= at.length() && from < to) {
                            at.setSpan(new ForegroundColorSpan(accent), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                    }
                    h.name = name;
                    h.digits = digits;
                    list.add(h);
                }
            }
            Bg.main.post(() -> {
                if (asked != generation) return;
                hits = list;
                adapter.notifyDataSetChanged();
            });
        });
    }
}
