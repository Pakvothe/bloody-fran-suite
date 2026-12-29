package ar.fran.bloody.phone;

import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.telecom.Call;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Chronometer;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/**
 * The call screen, ringing or talking. It keeps no call of its own: every change reads the service again, so it cannot
 * get stuck on a call that is gone. It never loads the Blood core.
 */
public final class CallActivity extends BloodyActivity {
    static final String ANSWER = "answer";

    private LinearLayout info, actions;
    private boolean keypad, wide;
    private String typed = "", shownInfo = "", shownActions = "";
    private TextView typedView;
    private Sheet sheet;
    private String sheetKind;
    private String askedPause = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Over the lock screen, without asking to unlock.
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        if (saved != null) {
            keypad = saved.getBoolean("keypad");
            typed = saved.getString("typed", "");
            askedPause = saved.getString("pause", "");
        }
        wide = getResources().getConfiguration().screenWidthDp > getResources().getConfiguration().screenHeightDp;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        info = column();
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        ScrollView top = new ScrollView(this);
        top.setFillViewport(true);
        top.addView(info);
        actions = column();
        actions.setPadding(dp(16), dp(8), dp(16), dp(16));
        if (wide) {
            ScrollView side = new ScrollView(this);
            side.setFillViewport(true);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            side.addView(actions);
            root.addView(top, new LinearLayout.LayoutParams(0, -1, 1));
            root.addView(side, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(480));
            root.addView(top, new LinearLayout.LayoutParams(width, 0, 1));
            root.addView(actions, new LinearLayout.LayoutParams(width, -2));
        }
        setScreen(root);
        take(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        take(i);
    }

    /** "Answer" in the notification opens this screen and answers. */
    private void take(Intent i) {
        int id = i.getIntExtra(ANSWER, 0);
        if (id == 0) return;
        // Once only: a rotation must not answer again.
        i.removeExtra(ANSWER);
        PhoneService s = PhoneService.running;
        if (s != null) s.answer(id);
    }

    @Override protected void onStart() {
        super.onStart();
        PhoneService s = PhoneService.running;
        if (s == null) {
            finishAndRemoveTask();
            return;
        }
        s.watch(this::render);
    }

    @Override protected void onStop() {
        super.onStop();
        PhoneService s = PhoneService.running;
        if (s != null) {
            s.watch(null);
            s.toneUp();
        }
    }

    @Override protected void onDestroy() {
        if (sheet != null) sheet.dismiss();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("keypad", keypad);
        out.putString("typed", typed);
        out.putString("pause", askedPause);
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private boolean compact() { return getResources().getConfiguration().screenHeightDp < 640; }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Called on every change; redraws only the half that reads differently. */
    private void render() {
        PhoneService s = PhoneService.running;
        if (s == null) {
            finishAndRemoveTask();
            return;
        }
        CallModel m = s.model();
        PhoneService.Info main = m.main == null ? null : s.info(m.main.id);
        if (main == null) {
            // Never while there is any call left.
            if (s.all().isEmpty()) finishAndRemoveTask();
            return;
        }
        PhoneService.Info other = m.other == null ? null : s.info(m.other.id);
        boolean select = m.main.state == CallModel.SELECT_ACCOUNT;
        if (m.ringing || select) keypad = false;

        String name = s.name(main);
        long since = m.main.state == CallModel.ACTIVE || m.main.state == CallModel.HOLDING
                ? main.call.getDetails().getConnectTimeMillis() : 0;
        String top = m.main.id + "|" + m.main.state + "|" + name + "|" + main.sim + "|" + since + "|"
                + (main.who == null ? "" : main.who.photo) + "|" + (other == null ? "" : other.id + s.name(other) + m.other.state);
        if (!top.equals(shownInfo)) {
            shownInfo = top;
            showInfo(s, m, main, other, name, since);
        }
        String bottom = m.main.id + "|" + m.main.state + "|" + m.ringing + m.canAnswerAndHold() + m.canEndAndAnswer()
                + m.canHold + m.held + m.canMerge + m.canSwap + m.canAddCall + m.manage + "|" + s.muted() + s.route()
                + s.routes().size() + keypad;
        if (!bottom.equals(shownActions)) {
            shownActions = bottom;
            actions.removeAllViews();
            typedView = null;
            if (m.ringing) ringing(s, m, main, other);
            else if (select) accounts(s, main);
            else if (keypad) tones(s, main);
            else controls(s, m, main, other);
            // The open list of routes follows what is plugged in or paired.
            if (sheet != null && "audio".equals(sheetKind)) audio(s);
        }
        if (main.postDial != null && !askedPause.equals(main.id + main.postDial)) postDial(main);
    }

    private void showInfo(PhoneService s, CallModel m, PhoneService.Info main, PhoneService.Info other, String name, long since) {
        info.removeAllViews();
        if (other != null) info.addView(banner(s, m, other), margins(16, 16, 16, 0));

        LinearLayout middle = column();
        middle.setGravity(Gravity.CENTER);
        middle.setPadding(dp(24), dp(16), dp(24), dp(16));

        int state = m.main.state;
        String status = getString(m.ringing ? R.string.incoming : state == CallModel.HOLDING ? R.string.on_hold
                : state == CallModel.ACTIVE ? R.string.on_call : state == CallModel.DISCONNECTING ? R.string.ending
                : state == CallModel.SELECT_ACCOUNT ? R.string.choose_sim : R.string.calling);
        if (!main.sim.isEmpty()) status += " · " + main.sim;
        TextView label = Ui.label(this, status);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(getColor(m.ringing ? R.color.accent : R.color.dim));
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        middle.addView(label);

        // Small screens keep the name, the timer and the buttons, and give up the picture first.
        int height = getResources().getConfiguration().screenHeightDp;
        if (compact()) middle.setPadding(dp(24), dp(4), dp(24), dp(4));
        if (height >= 600) {
            int size = dp(height >= 700 ? 144 : 104);
            Avatar face = new Avatar(this);
            face.set(main.who == null ? null : main.who.name, main.who == null ? null : main.who.photo, size);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(size, size);
            p.topMargin = dp(24);
            middle.addView(face, p);
        }

        TextView who = Ui.title(this, name);
        who.setTextSize(30);
        who.setGravity(Gravity.CENTER);
        who.setMaxLines(3);
        who.setEllipsize(TextUtils.TruncateAt.END);
        middle.addView(who, margins(0, 16, 0, 0));

        if (!main.number.isEmpty()) {
            String number = Numbers.format(main.number, Numbers.country(this));
            if (main.who != null && !main.who.label.isEmpty()) number = main.who.label + " · " + number;
            if (!number.equals(name)) {
                TextView t = Ui.detail(this, number);
                t.setTextSize(16);
                t.setGravity(Gravity.CENTER);
                middle.addView(t, margins(0, 4, 0, 0));
            }
        }
        if (since > 0) {
            // Counts by itself, only while it is on screen.
            Chronometer time = new Chronometer(this);
            time.setBase(SystemClock.elapsedRealtime() - Math.max(0, System.currentTimeMillis() - since));
            time.setTypeface(Ui.mono(this));
            time.setTextSize(32);
            time.setTextColor(getColor(R.color.text));
            time.setLetterSpacing(-0.04f);
            time.setGravity(Gravity.CENTER);
            time.start();
            middle.addView(time, margins(0, compact() ? 4 : 16, 0, 0));
        }
        info.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    /** The other call, touched to talk to it. */
    private View banner(PhoneService s, CallModel m, PhoneService.Info other) {
        boolean held = m.other.state == CallModel.HOLDING;
        String second = getString(held ? R.string.on_hold : m.other.state == CallModel.ACTIVE ? R.string.on_call
                : m.other.state == CallModel.RINGING ? R.string.incoming : R.string.calling);
        LinearLayout r = Ui.row(this, held ? R.drawable.ic_pause : R.drawable.ic_call, s.name(other), second,
                m.canSwap && !m.ringing ? v -> s.swap(m.main.id, m.other.id) : null);
        r.setBackground(Ui.tile(this));
        return r;
    }

    private LinearLayout.LayoutParams margins(int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return p;
    }

    /** A full width button with its icon beside the word. */
    private TextView big(int icon, int text, int background, int color, View.OnClickListener click) {
        TextView t = Ui.primary(this, "", click);
        CharSequence word = getText(text);
        android.text.SpannableString line = new android.text.SpannableString("  " + word);
        android.graphics.drawable.Drawable d = Ui.icon(this, icon, color, 24);
        line.setSpan(new android.text.style.ImageSpan(d) {
            @Override public void draw(android.graphics.Canvas c, CharSequence s, int a, int b, float x, int top, int y, int bottom,
                                       android.graphics.Paint p) {
                c.save();
                c.translate(x, y + (p.ascent() + p.descent()) / 2 - d.getBounds().height() / 2f);
                d.draw(c);
                c.restore();
            }
        }, 0, 1, 0);
        t.setText(line);
        t.setContentDescription(word);
        t.setTextColor(getColor(color));
        t.setBackground(Ui.round(this, getColor(background), 999));
        t.setMinHeight(dp(64));
        return t;
    }

    private void ringing(PhoneService s, CallModel m, PhoneService.Info main, PhoneService.Info other) {
        int id = main.id;
        TextView decline = big(R.drawable.ic_end, R.string.decline, R.color.action, R.color.on_accent, v -> s.end(id));
        if (m.canEndAndAnswer()) {
            int current = other.id;
            if (m.canAnswerAndHold()) {
                actions.addView(big(R.drawable.ic_call, R.string.answer_hold, R.color.answer, R.color.on_answer, v -> s.answer(id)),
                        margins(0, 0, 0, 8));
            }
            actions.addView(big(R.drawable.ic_call, R.string.answer_end, R.color.surface_high, R.color.text,
                    v -> s.endAndAnswer(current, id)), margins(0, 0, 0, 8));
            actions.addView(decline);
            return;
        }
        TextView answer = big(R.drawable.ic_call, R.string.answer, R.color.answer, R.color.on_answer, v -> s.answer(id));
        LinearLayout both = new LinearLayout(this);
        boolean stacked = getResources().getConfiguration().fontScale > 1.3f;
        if (stacked) {
            both.setOrientation(LinearLayout.VERTICAL);
            both.addView(answer, -1, -2);
            both.addView(decline, margins(0, 12, 0, 0));
        } else {
            // Apart from each other, so that one is not taken for the other.
            both.addView(decline, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMarginStart(dp(24));
            both.addView(answer, p);
        }
        actions.addView(both, margins(0, 0, 0, 16));
    }

    private void accounts(PhoneService s, PhoneService.Info main) {
        List<PhoneAccountHandle> sims = main.call.getDetails().getIntentExtras() == null ? null
                : main.call.getDetails().getIntentExtras().getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS);
        if (sims == null || sims.isEmpty()) sims = Dial.sims(this);
        LinearLayout card = Ui.card(this);
        for (PhoneAccountHandle h : sims) {
            card.addView(Ui.row(this, R.drawable.ic_call, Dial.simName(this, h), null,
                    v -> main.call.phoneAccountSelected(h, false)));
        }
        actions.addView(card, margins(0, 0, 0, 16));
        actions.addView(big(R.drawable.ic_end, R.string.end_call, R.color.action, R.color.on_accent, v -> s.end(main.id)));
    }

    /** A square-ish control: an icon over its word, outlined in red when it is on. */
    private TextView tile(int icon, CharSequence word, boolean on, View.OnClickListener click) {
        TextView t = Ui.text(this, word, 13, on ? R.color.accent : R.color.text);
        t.setTypeface(Ui.strong(this));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(wide || compact() ? 64 : 76));
        t.setPadding(dp(4), dp(10), dp(4), dp(8));
        t.setCompoundDrawablesRelative(null, Ui.icon(this, icon, on ? R.color.accent : R.color.text, 24), null, null);
        t.setCompoundDrawablePadding(dp(compact() ? 4 : 8));
        t.setBackground(on ? Ui.chosen(this, 14) : Ui.control(this, 14));
        t.setSelected(on);
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(click);
        return t;
    }

    private void controls(PhoneService s, CallModel m, PhoneService.Info main, PhoneService.Info other) {
        List<View> tiles = new ArrayList<>();
        tiles.add(tile(R.drawable.ic_mic_off, getText(R.string.mute), s.muted(), v -> s.mute()));
        tiles.add(tile(R.drawable.ic_keypad, getText(R.string.keypad), false, v -> {
            keypad = true;
            shownActions = "";
            render();
        }));
        int route = s.route();
        boolean bluetooth = false;
        for (PhoneService.Route r : s.routes()) bluetooth |= r.type == PhoneService.Route.BLUETOOTH;
        if (bluetooth) {
            int icon = route == PhoneService.Route.BLUETOOTH ? R.drawable.ic_bluetooth : route == PhoneService.Route.SPEAKER
                    ? R.drawable.ic_speaker : route == PhoneService.Route.WIRED ? R.drawable.ic_headset : R.drawable.ic_ear;
            tiles.add(tile(icon, s.routeName(route), route != PhoneService.Route.EARPIECE, v -> audio(s)));
        } else {
            tiles.add(tile(R.drawable.ic_speaker, getText(R.string.speaker), route == PhoneService.Route.SPEAKER, v -> s.toggleSpeaker()));
        }
        int id = main.id;
        if (m.canAddCall) {
            tiles.add(tile(R.drawable.ic_add_call, getText(R.string.add_call), false,
                    v -> startActivity(new Intent(Intent.ACTION_DIAL, null, this, MainActivity.class))));
        }
        if (m.canMerge) tiles.add(tile(R.drawable.ic_merge, getText(R.string.merge), false, v -> s.merge(id)));
        if (m.canSwap) {
            int second = other == null ? 0 : other.id;
            tiles.add(tile(R.drawable.ic_swap, getText(R.string.swap), false, v -> s.swap(id, second)));
        }
        if (m.canHold) {
            tiles.add(tile(m.held ? R.drawable.ic_play : R.drawable.ic_pause, getText(m.held ? R.string.resume : R.string.hold),
                    m.held, v -> s.hold(id)));
        }
        if (m.manage) tiles.add(tile(R.drawable.ic_people, getText(R.string.members), false, v -> members(s, id)));

        int columns = getResources().getConfiguration().fontScale > 1.3f ? 2 : 3;
        for (int i = 0; i < tiles.size(); i += columns) {
            LinearLayout line = new LinearLayout(this);
            line.setBaselineAligned(false);
            for (int k = 0; k < columns; k++) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
                if (k > 0) p.setMarginStart(dp(8));
                line.addView(i + k < tiles.size() ? tiles.get(i + k) : new android.widget.Space(this), p);
            }
            actions.addView(line, margins(0, 0, 0, 8));
        }
        actions.addView(big(R.drawable.ic_end, R.string.end_call, R.color.action, R.color.on_accent, v -> s.end(id)),
                margins(0, 8, 0, 0));
    }

    private void tones(PhoneService s, PhoneService.Info main) {
        int id = main.id;
        typedView = Ui.figure(this, typed, 28);
        typedView.setGravity(Gravity.CENTER);
        typedView.setEllipsize(TextUtils.TruncateAt.START);
        actions.addView(typedView, margins(0, 0, 0, 8));
        int key = dp(Math.max(48, Math.min(64, getResources().getConfiguration().screenHeightDp / 13)));
        actions.addView(new Pad(this, key, new Pad.Keys() {
            @Override public void down(char k) {
                s.toneDown(id, k);
                typed += k;
                if (typedView != null) typedView.setText(typed);
            }

            @Override public void up() { s.toneUp(); }
        }));
        LinearLayout last = new LinearLayout(this);
        TextView hide = Ui.secondary(this, getString(R.string.hide), v -> {
            keypad = false;
            shownActions = "";
            render();
        });
        last.addView(hide, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMarginStart(dp(12));
        last.addView(big(R.drawable.ic_end, R.string.end_call, R.color.action, R.color.on_accent, v -> s.end(id)), p);
        actions.addView(last, margins(0, 16, 0, 0));
    }

    private void open(Sheet next, String kind) {
        if (sheet != null) sheet.dismiss();
        sheet = next;
        sheetKind = kind;
        next.onClose(() -> {
            if (sheet == next) sheet = null;
        }).show();
    }

    private void audio(PhoneService s) {
        Sheet list = new Sheet(this, getString(R.string.audio));
        int now = s.route();
        for (PhoneService.Route r : s.routes()) list.option(r.name, r.type == now, () -> s.setRoute(r));
        open(list, "audio");
    }

    /** Who is in the conference, with what the network lets us do with each. */
    private void members(PhoneService s, int id) {
        PhoneService.Info conference = s.info(id);
        if (conference == null) return;
        Sheet list = new Sheet(this, getString(R.string.conference));
        for (Call child : conference.call.getChildren()) {
            PhoneService.Info i = s.info(child);
            if (i == null) continue;
            LinearLayout row = Ui.row(this, 0, s.name(i), null, null);
            Call.Details d = child.getDetails();
            if (d.can(Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE)) {
                row.addView(Ui.iconButton(this, R.drawable.ic_person, getString(R.string.separate), true, v -> {
                    child.splitFromConference();
                    sheet.dismiss();
                }));
            }
            if (d.can(Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE)) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(48), dp(48));
                p.setMarginStart(dp(8));
                row.addView(Ui.iconButton(this, R.drawable.ic_end, getString(R.string.remove), true, v -> {
                    child.disconnect();
                    sheet.dismiss();
                }), p);
            }
            list.item(row);
        }
        open(list, "members");
    }

    /** A number with a pause that waits: the rest goes only on a yes. */
    private void postDial(PhoneService.Info main) {
        String key = main.id + main.postDial;
        askedPause = key;
        Sheet ask = new Sheet(this, getString(R.string.post_dial)).text(main.postDial)
                .primary(getString(R.string.send), () -> {
                    main.postDial = null;
                    main.call.postDialContinue(true);
                })
                .secondary(getString(R.string.cancel), () -> {
                    main.postDial = null;
                    main.call.postDialContinue(false);
                });
        open(ask, "pause");
    }
}
