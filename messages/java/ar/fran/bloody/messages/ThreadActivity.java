package ar.fran.bloody.messages;

import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionInfo;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One conversation and the box to answer it. The people answered are exactly the ones named on top. */
public final class ThreadActivity extends Screen {
    static final String THREAD = "thread", TO = "to", TEXT = "text", ATTACHMENTS = "attachments", JUMP = "jump";
    private static final int PICK = 1, PAGE = 50, MOST_ATTACHMENTS = 10;

    private long thread = -1;
    private List<Store.Person> people = new ArrayList<>();
    private String key = "", title = "";
    private final ArrayList<Uri> attachments = new ArrayList<>();
    private List<Store.Msg> messages = new ArrayList<>();
    private int limit = PAGE, sub = -1, generation;
    private long upper = Long.MAX_VALUE, jump;
    private boolean apart, ready, resumed, focused, moreAbove, toEnd = true, chosenSim;
    private String prefill;

    private LinearLayout bar, composer, strip, stripHolder;
    private FrameLayout barHolder, listHolder;
    private ListView list;
    private EditText field;
    private TextView counter, sim, latest;
    private View mode, stripScroll;

    private int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent in = getIntent();
        thread = in.getLongExtra(THREAD, -1);
        String[] to = in.getStringArrayExtra(TO);
        jump = in.getLongExtra(JUMP, 0);
        // What another app asked for is used once, not again when the screen is brought back.
        boolean again = saved != null || (in.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        if (!again) {
            prefill = in.getStringExtra(TEXT);
            ArrayList<Uri> shared = in.getParcelableArrayListExtra(ATTACHMENTS);
            if (shared != null) attachments.addAll(shared);
        } else if (saved != null) {
            thread = saved.getLong(THREAD, thread);
            limit = saved.getInt("limit", PAGE);
            upper = saved.getLong("upper", Long.MAX_VALUE);
            apart = saved.getBoolean("apart");
            sub = saved.getInt("sub", -1);
            chosenSim = saved.getBoolean("chosen");
            prefill = saved.getString(TEXT);
            ArrayList<Uri> kept = saved.getParcelableArrayList(ATTACHMENTS);
            if (kept != null) attachments.addAll(kept);
            jump = 0;
        }
        setScreen(Views.column(this, build()));
        if (jump > 0) toEnd = false;
        long id = thread;
        List<String> addresses = to == null ? null : java.util.Arrays.asList(to);
        Io.load(this, () -> {
            List<String> who = id >= 0 ? Store.recipients(this, id) : addresses == null ? new ArrayList<>() : addresses;
            List<Store.Person> found = Store.people(this, who);
            long t = id;
            if (t < 0 && !found.isEmpty() && Store.can(this, android.Manifest.permission.READ_SMS)) {
                t = Store.threadFor(this, Store.addresses(found));
            }
            if (jump > 0) upper = Store.windowTop(this, t, jump);
            return new Object[]{found, t, Store.names(this, Store.addresses(found)), Sims.choose(this, Store.key(found), t)};
        }, r -> {
            @SuppressWarnings("unchecked") List<Store.Person> found = (List<Store.Person>) r[0];
            if (found.isEmpty()) {
                // Deleted while a notification still pointed to it.
                finish();
                return;
            }
            people = found;
            thread = (Long) r[1];
            title = (String) r[2];
            key = Store.key(people);
            if (!chosenSim) sub = (Integer) r[3];
            ready = true;
            restoreDraft(saved != null);
            header();
            footer();
            visible();
            reload();
            askOwnNumber();
        });
    }

    private void restoreDraft(boolean recreated) {
        Drafts.Draft d = Drafts.get(this, key);
        String text = prefill;
        if (d != null) {
            if (attachments.isEmpty()) attachments.addAll(d.attachments);
            text = prefill == null || recreated ? d.text : d.text.isEmpty() ? prefill : d.text + "\n" + prefill;
        }
        prefill = null;
        if (text != null) {
            field.setText(text);
            field.setSelection(text.length());
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong(THREAD, thread);
        out.putInt("limit", limit);
        out.putLong("upper", upper);
        out.putBoolean("apart", apart);
        out.putInt("sub", sub);
        out.putBoolean("chosen", chosenSim);
        out.putString(TEXT, ready ? field.getText().toString() : prefill);
        out.putParcelableArrayList(ATTACHMENTS, attachments);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        visible();
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        visible();
        saveDraft();
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        // A sheet over the conversation does not stop it from being read.
        if (has) focused = true;
        visible();
    }

    @Override protected void onStop() {
        super.onStop();
        focused = false;
    }

    /** While the conversation is on screen, what arrives in it is read and not announced. */
    private void visible() {
        boolean on = ready && resumed && focused && thread >= 0 && upper == Long.MAX_VALUE;
        if (on) {
            Notify.showing = thread;
            long t = thread;
            Io.write(() -> {
                Store.markRead(getApplicationContext(), t);
                Notify.cancel(getApplicationContext(), t);
            });
        } else if (Notify.showing == thread) {
            Notify.showing = -1;
        }
    }

    private void saveDraft() {
        if (ready) Drafts.set(this, key, Store.addresses(people), field.getText().toString(), attachments);
    }

    // The screen

    private View build() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        barHolder = new FrameLayout(this);
        column.addView(barHolder, -1, -2);

        listHolder = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setStackFromBottom(true);
        list.setClipToPadding(false);
        list.setPadding(0, dp(8), 0, dp(8));
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            private boolean byHand;

            @Override public void onScrollStateChanged(AbsListView v, int state) {
                if (state != SCROLL_STATE_IDLE) byHand = true;
            }

            @Override public void onScroll(AbsListView v, int first, int shown, int total) {
                if (!byHand || total == 0) return;
                if (first == 0 && moreAbove) {
                    moreAbove = false;
                    limit += PAGE;
                    reload();
                } else if (upper != Long.MAX_VALUE && first + shown == total) {
                    newer();
                }
            }
        });
        listHolder.addView(list, -1, -1);
        latest = Ui.button(this, getString(R.string.latest), 14, ar.fran.bloody.R.color.text, 0, null, v -> {
            upper = Long.MAX_VALUE;
            limit = PAGE;
            toEnd = true;
            visible();
            reload();
        });
        latest.setBackground(Ui.control(this, 999));
        latest.setPadding(dp(20), 0, dp(20), 0);
        latest.setElevation(dp(4));
        latest.setVisibility(View.GONE);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        at.bottomMargin = dp(8);
        listHolder.addView(latest, at);
        column.addView(listHolder, new LinearLayout.LayoutParams(-1, 0, 1));

        composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.VERTICAL);
        composer.setBackgroundColor(getColor(ar.fran.bloody.R.color.surface));
        column.addView(composer, -1, -2);

        field = Ui.field(new EditText(this));
        field.setHint(R.string.message_hint);
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setMaxLines(5);
        field.setMinHeight(dp(48));
        field.setPadding(dp(16), dp(10), dp(16), dp(10));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { count(); }
        });
        return column;
    }

    private void header() {
        List<View> buttons = new ArrayList<>(2);
        if (people.size() == 1 && people.get(0).repliable && people.get(0).address.indexOf('@') < 0) {
            buttons.add(Ui.iconButton(this, R.drawable.ic_call, getString(R.string.call), false,
                    v -> open(new Intent(Intent.ACTION_DIAL, tel(people.get(0).address)))));
        }
        buttons.add(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_more, getString(ar.fran.bloody.R.string.b_more), false, v -> more()));
        bar = Ui.bar(this, title, v -> finish(), buttons.toArray(new View[0]));
        barHolder.removeAllViews();
        barHolder.addView(bar);
    }

    private boolean repliable() {
        for (Store.Person p : people) if (p.repliable) return true;
        return false;
    }

    private void footer() {
        composer.removeAllViews();
        stripScroll = null;
        mode = null;
        if (!Store.isDefault(this)) {
            TextView make = Ui.primary(this, getString(R.string.make_default), v -> askRole());
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
            l.setMargins(dp(16), dp(12), dp(16), dp(12));
            composer.addView(make, l);
            return;
        }
        if (!repliable()) {
            TextView note = Ui.detail(this, getString(R.string.no_reply));
            note.setGravity(Gravity.CENTER);
            note.setPadding(dp(24), dp(16), dp(24), dp(16));
            composer.addView(note, -1, -2);
            return;
        }
        if (people.size() > 1) {
            mode = Ui.segments(this, new CharSequence[]{getString(R.string.group_mms), getString(R.string.separate_sms)},
                    apart ? 1 : 0, i -> {
                        apart = i == 1;
                        count();
                    });
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
            l.setMargins(dp(12), dp(10), dp(12), 0);
            composer.addView(mode, l);
            mode.setVisibility(messages.isEmpty() ? View.VISIBLE : View.GONE);
        }
        stripHolder = new LinearLayout(this);
        stripHolder.setPadding(dp(12), dp(10), dp(12), 0);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(stripHolder);
        stripScroll = scroll;
        composer.addView(scroll, -1, -2);
        counter = Ui.text(this, "", 12, ar.fran.bloody.R.color.dim);
        counter.setGravity(Gravity.END);
        counter.setPadding(dp(20), dp(6), dp(20), 0);
        composer.addView(counter, -1, -2);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM);
        row.setPadding(dp(4), dp(8), dp(12), dp(10));
        row.addView(Ui.iconButton(this, R.drawable.ic_attach, getString(R.string.attach), false, v -> pick()));
        if (field.getParent() != null) ((ViewGroup) field.getParent()).removeView(field);
        row.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        if (Sims.active(this).size() > 1) {
            sim = Ui.button(this, "", 12, ar.fran.bloody.R.color.text_dim, 0, getString(R.string.choose_sim), v -> chooseSim(null));
            sim.setTypeface(Ui.strong(this));
            row.addView(sim, -2, dp(48));
            simLabel();
        }
        ImageView send = Ui.iconButton(this, R.drawable.ic_send, getString(R.string.send), false, v -> send());
        send.setImageDrawable(Ui.icon(this, R.drawable.ic_send, ar.fran.bloody.R.color.on_accent, 24));
        send.setBackground(Ui.round(this, getColor(ar.fran.bloody.R.color.action), 999));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(48), dp(48));
        l.setMarginStart(dp(8));
        row.addView(send, l);
        composer.addView(row, -1, -2);
        strip();
        count();
    }

    @Override void roleChanged() {
        if (!ready) return;
        footer();
        visible();
        reload();
    }

    private void simLabel() {
        if (sim != null) sim.setText(sub < 0 ? "SIM ?" : Sims.label(this, sub));
    }

    private void chooseSim(Runnable then) {
        Sheet s = new Sheet(this, getString(R.string.choose_sim));
        for (SubscriptionInfo info : Sims.active(this)) {
            int id = info.getSubscriptionId();
            s.option("SIM " + (info.getSimSlotIndex() + 1) + " · " + info.getDisplayName(), id == sub, () -> {
                sub = id;
                chosenSim = true;
                Sims.remember(this, key, id);
                simLabel();
                if (then != null) then.run();
            });
        }
        s.show();
    }

    // How many messages the text takes

    private void count() {
        if (counter == null) return;
        String text = field.getText().toString();
        boolean mms = !attachments.isEmpty() || people.size() > 1 && !apart;
        String say = "";
        if (mms) {
            say = text.isEmpty() && attachments.isEmpty() ? "" : "MMS";
        } else if (!text.isEmpty()) {
            int[] n = SmsMessage.calculateLength(text, false);
            if (n[0] > 1) say = getResources().getQuantityString(R.plurals.parts, n[0], n[0], n[2]);
            else if (n[2] <= 30) say = getString(R.string.left, n[2]);
        }
        counter.setText(say);
        counter.setVisibility(say.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // Attachments

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) return;
        ClipData many = data.getClipData();
        List<Uri> picked = new ArrayList<>();
        if (many != null) for (int i = 0; i < many.getItemCount(); i++) picked.add(many.getItemAt(i).getUri());
        else if (data.getData() != null) picked.add(data.getData());
        for (Uri u : picked) {
            if (attachments.size() >= MOST_ATTACHMENTS) break;
            try {
                // So that a draft keeps it.
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // Some apps only lend it for now.
            }
            attachments.add(u);
        }
        strip();
        count();
    }

    private void strip() {
        if (stripScroll == null) return;
        stripHolder.removeAllViews();
        stripScroll.setVisibility(attachments.isEmpty() ? View.GONE : View.VISIBLE);
        for (Uri u : attachments) {
            FrameLayout box = new FrameLayout(this);
            ImageView picture = new ImageView(this);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setBackground(Ui.shape(this, getColor(ar.fran.bloody.R.color.surface_high), 14));
            picture.setClipToOutline(true);
            String type = getContentResolver().getType(u);
            box.addView(picture, dp(72), dp(72));
            if (type == null || type.startsWith("image/")) {
                Views.picture(this, picture, u, dp(72));
            } else {
                picture.setScaleType(ImageView.ScaleType.CENTER);
                picture.setImageDrawable(Ui.icon(this, R.drawable.ic_file, ar.fran.bloody.R.color.text_dim, 24));
            }
            ImageView remove = Ui.iconButton(this, ar.fran.bloody.R.drawable.b_close, getString(R.string.remove_attachment), true,
                    v -> {
                        attachments.remove(u);
                        strip();
                        count();
                    });
            remove.setImageDrawable(Ui.icon(this, ar.fran.bloody.R.drawable.b_close, ar.fran.bloody.R.color.text, 16));
            FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
            box.addView(remove, l);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(108), dp(72));
            p.setMarginEnd(dp(8));
            stripHolder.addView(box, p);
        }
    }

    // Sending: the box is emptied in the same frame, so a second tap finds nothing to send.

    private void send() {
        String text = field.getText().toString();
        if (!ready || text.trim().isEmpty() && attachments.isEmpty()) return;
        if (sub < 0 && Sims.active(this).size() > 1) {
            chooseSim(this::send);
            return;
        }
        List<Uri> going = new ArrayList<>(attachments);
        List<Store.Person> to = people;
        boolean each = apart;
        int with = sub;
        String who = key;
        field.setText("");
        attachments.clear();
        strip();
        count();
        Drafts.set(this, who, Store.addresses(to), "", new ArrayList<>());
        toEnd = true;
        upper = Long.MAX_VALUE;
        android.content.Context app = getApplicationContext();
        Io.write(() -> {
            try {
                long made = Sender.send(app, to, text, going, with, each);
                Io.MAIN.post(() -> {
                    if (isDestroyed()) return;
                    if (made < 0) {
                        finish();
                        return;
                    }
                    thread = made;
                    if (mode != null) mode.setVisibility(View.GONE);
                    visible();
                    later();
                });
            } catch (RuntimeException e) {
                android.util.Log.w("messages", "send", e);
                // Nothing left: the text goes back where it was.
                Drafts.set(app, who, Store.addresses(to), text, going);
                Io.MAIN.post(() -> {
                    Toast.makeText(app, R.string.not_sent_kept, Toast.LENGTH_LONG).show();
                    if (isDestroyed() || field.length() > 0 || !attachments.isEmpty()) return;
                    field.setText(text);
                    attachments.addAll(going);
                    strip();
                });
            }
        });
    }

    // Messages

    @Override void reload() {
        if (!ready || thread < 0 || !Store.can(this, android.Manifest.permission.READ_SMS)) return;
        long t = thread, top = upper;
        int n = limit, mine = ++generation;
        boolean group = people.size() > 1;
        Io.load(this, () -> {
            List<Store.Msg> found = Store.messages(this, t, top, n, group);
            List<Shown> ready = new ArrayList<>(found.size());
            for (Store.Msg m : found) ready.add(prepare(m, group));
            return new Object[]{found, ready};
        }, r -> {
            if (mine != generation) return;
            @SuppressWarnings("unchecked") List<Store.Msg> found = (List<Store.Msg>) r[0];
            @SuppressWarnings("unchecked") List<Shown> prepared = (List<Shown>) r[1];
            show(found, prepared);
        });
    }

    private void newer() {
        if (messages.isEmpty()) return;
        long last = messages.get(messages.size() - 1).date;
        long t = thread;
        Io.load(this, () -> Store.windowTop(this, t, last), top -> {
            if (top == upper) return;
            upper = top;
            limit += 30;
            visible();
            reload();
        });
    }

    /** What a row shows, worked out off the main thread so that scrolling only places it. */
    private static final class Shown {
        CharSequence body, meta;
        String sender, day;
    }

    private List<Shown> shown = new ArrayList<>();

    private Shown prepare(Store.Msg m, boolean group) {
        Shown s = new Shown();
        String body = m.body;
        if (!m.subject.isEmpty()) body = body.isEmpty() ? m.subject : m.subject + "\n" + body;
        SpannableString text = new SpannableString(body);
        if (body.length() < 5000) Linkify.addLinks(text, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES | Linkify.PHONE_NUMBERS);
        for (URLSpan span : text.getSpans(0, text.length(), URLSpan.class)) {
            int from = text.getSpanStart(span), to = text.getSpanEnd(span);
            String url = span.getURL();
            text.removeSpan(span);
            // Opened only when tapped, and a number goes to the dialer without calling.
            text.setSpan(new ClickableSpan() {
                @Override public void onClick(View v) {
                    open(new Intent(url.startsWith("tel:") ? Intent.ACTION_DIAL : Intent.ACTION_VIEW, Uri.parse(url)));
                }
            }, from, to, 0);
        }
        s.body = text;
        s.sender = group && m.box == Store.INBOX && !m.address.isEmpty() ? Store.name(this, m.address) : null;
        s.day = m.header ? Views.day(this, m.date) : null;
        s.meta = meta(m);
        return s;
    }

    private String meta(Store.Msg m) {
        String time = Views.time(this, m.date);
        switch (m.box) {
            case Store.OUTBOX:
            case Store.QUEUED:
                return getString(R.string.sending);
            case Store.FAILED:
                return getString(m.error == Sender.UNCONFIRMED ? R.string.unconfirmed : R.string.not_sent_tap);
            case Store.SENT:
                boolean delivered = m.mms ? m.status == 129 : m.status == 0;
                return delivered ? time + " · " + getString(R.string.delivered)
                        : !m.mms && m.status == 64 ? time + " · " + getString(R.string.not_delivered) : time;
            default:
                return time;
        }
    }

    private void show(List<Store.Msg> found, List<Shown> prepared) {
        int count = messages.size(), first = list.getFirstVisiblePosition();
        View top = list.getChildAt(0);
        View bottom = list.getChildAt(list.getChildCount() - 1);
        boolean atEnd = count == 0 || list.getLastVisiblePosition() == count - 1 && bottom != null
                && bottom.getBottom() <= list.getHeight();
        String anchor = first < count ? messages.get(first).ref() : null;
        int offset = top == null ? 0 : top.getTop() - list.getPaddingTop();
        boolean firstTime = count == 0;
        messages = found;
        shown = prepared;
        moreAbove = found.size() >= limit;
        adapter.notifyDataSetChanged();
        latest.setVisibility(upper == Long.MAX_VALUE ? View.GONE : View.VISIBLE);
        if (mode != null) mode.setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
        if (found.isEmpty()) return;
        if (firstTime && jump > 0) {
            for (int i = 0; i < found.size(); i++) {
                if (found.get(i).date >= jump / 1000 * 1000) {
                    list.setSelectionFromTop(i, list.getHeight() / 4);
                    return;
                }
            }
        }
        // Only follows what arrives when the end was already in sight.
        if (toEnd || atEnd && upper == Long.MAX_VALUE) {
            list.setSelection(found.size() - 1);
            toEnd = false;
        } else if (anchor != null) {
            for (int i = 0; i < found.size(); i++) {
                if (found.get(i).ref().equals(anchor)) {
                    list.setSelectionFromTop(i, offset);
                    break;
                }
            }
        }
    }

    // Rows

    private static final class Holder {
        TextView day, sender, meta, code, extra;
        LinearLayout column, pictures;
        LinkText body;
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return messages.size(); }

        @Override public Object getItem(int i) { return messages.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) old = newRow();
            bind((Holder) old.getTag(), messages.get(i), shown.get(i), parent.getWidth());
            return old;
        }

        @Override public boolean isEnabled(int i) { return false; }
    };

    private View newRow() {
        Holder h = new Holder();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(3), dp(16), dp(3));
        row.setTag(h);
        h.day = Ui.label(this, "");
        h.day.setGravity(Gravity.CENTER);
        h.day.setPadding(0, dp(16), 0, dp(10));
        row.addView(h.day, -1, -2);
        h.sender = Ui.text(this, "", 12, ar.fran.bloody.R.color.accent);
        h.sender.setTypeface(Ui.strong(this));
        h.sender.setPadding(dp(14), dp(6), 0, dp(2));
        row.addView(h.sender, -2, -2);
        h.column = new LinearLayout(this);
        h.column.setOrientation(LinearLayout.VERTICAL);
        row.addView(h.column, -2, -2);
        h.pictures = new LinearLayout(this);
        h.pictures.setOrientation(LinearLayout.VERTICAL);
        h.column.addView(h.pictures, -2, -2);
        h.body = new LinkText(this);
        h.body.setTextSize(16);
        h.body.setTypeface(Ui.regular(this));
        h.body.setTextColor(getColor(ar.fran.bloody.R.color.text));
        h.body.setLinkTextColor(getColor(ar.fran.bloody.R.color.accent));
        h.body.setPadding(dp(14), dp(10), dp(14), dp(10));
        h.body.setLineSpacing(0, 1.1f);
        h.column.addView(h.body, -2, -2);
        h.extra = Ui.button(this, getString(R.string.download), 15, ar.fran.bloody.R.color.text, 0, null, null);
        h.extra.setPadding(dp(16), dp(8), dp(16), dp(8));
        h.column.addView(h.extra, -2, -2);
        h.code = Ui.button(this, "", 14, ar.fran.bloody.R.color.accent, 0, null, null);
        h.code.setTypeface(Ui.strong(this));
        h.code.setPadding(dp(14), 0, dp(14), 0);
        h.code.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_copy, ar.fran.bloody.R.color.accent, 18), null, null, null);
        h.code.setCompoundDrawablePadding(dp(8));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        l.topMargin = dp(6);
        h.column.addView(h.code, l);
        h.meta = Ui.text(this, "", 11, ar.fran.bloody.R.color.dim);
        h.meta.setPadding(dp(6), dp(3), dp(6), 0);
        row.addView(h.meta, -2, -2);
        return row;
    }

    private static void side(View v, boolean end) {
        LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) v.getLayoutParams();
        l.gravity = end ? Gravity.END : Gravity.START;
        v.setLayoutParams(l);
    }

    private GradientDrawable bubble(boolean mine, boolean failed) {
        GradientDrawable d = Ui.shape(this, getColor(mine ? ar.fran.bloody.R.color.tint : ar.fran.bloody.R.color.surface_high), 18);
        float big = dp(18), small = dp(6);
        d.setCornerRadii(mine ? new float[]{big, big, big, big, small, small, big, big}
                : new float[]{big, big, big, big, big, big, small, small});
        if (failed) d.setStroke(dp(1.5f), getColor(ar.fran.bloody.R.color.danger));
        else if (!mine) d.setStroke(dp(1), getColor(ar.fran.bloody.R.color.card_line));
        return d;
    }

    private void bind(Holder h, Store.Msg m, Shown s, int width) {
        boolean mine = m.box != Store.INBOX, failed = m.box == Store.FAILED;
        int widest = Math.min(dp(480), (width - dp(32)) * 84 / 100);
        h.day.setVisibility(s.day == null ? View.GONE : View.VISIBLE);
        h.day.setText(s.day);
        h.sender.setVisibility(s.sender == null ? View.GONE : View.VISIBLE);
        h.sender.setText(s.sender);
        side(h.column, mine);
        side(h.meta, mine);
        h.column.setGravity(mine ? Gravity.END : Gravity.START);
        View.OnClickListener tap = failed ? v -> failure(m) : null;
        View.OnLongClickListener hold = v -> {
            actions(m);
            return true;
        };

        h.pictures.removeAllViews();
        for (Store.Part p : m.parts) {
            Uri uri = FileDoor.part(this, p.id);
            View.OnClickListener show = failed ? tap : v -> open(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, p.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            View part;
            LinearLayout.LayoutParams l;
            if (p.type.startsWith("image/")) {
                ImageView picture = new ImageView(this);
                picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
                picture.setBackground(Ui.shape(this, getColor(ar.fran.bloody.R.color.surface_high), 18));
                picture.setClipToOutline(true);
                picture.setContentDescription(getString(R.string.picture));
                int side = Math.min(widest, dp(240));
                Views.picture(this, picture, uri, side);
                l = new LinearLayout.LayoutParams(side, side * 3 / 4);
                part = picture;
            } else {
                TextView file = Ui.button(this, p.name.isEmpty() ? getString(R.string.attachment) : p.name, 15,
                        ar.fran.bloody.R.color.text, 0, null, null);
                file.setBackground(Ui.control(this, 14));
                file.setPadding(dp(14), dp(8), dp(14), dp(8));
                file.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_file, ar.fran.bloody.R.color.text_dim, 20),
                        null, null, null);
                file.setCompoundDrawablePadding(dp(10));
                file.setMaxWidth(widest);
                l = new LinearLayout.LayoutParams(-2, -2);
                part = file;
            }
            l.bottomMargin = dp(4);
            l.gravity = mine ? Gravity.END : Gravity.START;
            part.setOnClickListener(show);
            part.setOnLongClickListener(hold);
            h.pictures.addView(part, l);
        }

        h.body.setVisibility(s.body.length() > 0 ? View.VISIBLE : View.GONE);
        h.body.setText(s.body);
        h.body.setMaxWidth(widest);
        h.body.setBackground(bubble(mine, failed));
        h.body.setOnClickListener(tap);
        h.body.setClickable(failed);
        h.body.setOnLongClickListener(hold);

        // A multimedia message still on the carrier's side.
        boolean waiting = m.mms && m.kind == Store.MMS_NOTICE;
        h.extra.setVisibility(waiting ? View.VISIBLE : View.GONE);
        if (waiting) {
            boolean busy = Mms.downloading(this, m), over = m.expiry > 0 && m.expiry < System.currentTimeMillis();
            String label = busy ? getString(R.string.downloading) : over ? getString(R.string.expired)
                    : getString(R.string.download_size, Formatter.formatShortFileSize(this, m.size));
            h.extra.setText(label);
            h.extra.setBackground(Ui.control(this, 14));
            h.extra.setMaxWidth(widest);
            h.extra.setOnClickListener(busy || !Store.isDefault(this) ? null : v -> {
                v.setOnClickListener(null);
                ((TextView) v).setText(R.string.downloading);
                Io.write(() -> Mms.download(getApplicationContext(), m.id, true));
            });
            h.extra.setOnLongClickListener(hold);
        }

        h.code.setVisibility(m.code != null ? View.VISIBLE : View.GONE);
        if (m.code != null) {
            h.code.setText(getString(R.string.copy_code, m.code));
            h.code.setBackground(Ui.chosen(this, 999));
            h.code.setOnClickListener(v -> Actions.copy(this, m.code));
        }

        h.meta.setText(s.meta);
        h.meta.setTextColor(getColor(failed ? ar.fran.bloody.R.color.danger : ar.fran.bloody.R.color.dim));
        h.meta.setTextSize(failed ? 13 : 11);
        h.meta.setCompoundDrawablesRelative(failed ? Ui.icon(this, R.drawable.ic_alert, ar.fran.bloody.R.color.danger, 16) : null,
                null, null, null);
        h.meta.setCompoundDrawablePadding(dp(6));
        h.meta.setOnClickListener(tap);
        h.meta.setClickable(failed);
    }

    // What can be done

    private String reason(Store.Msg m) {
        int e = m.error;
        if (e == Sender.UNCONFIRMED) return getString(R.string.why_unconfirmed);
        if (m.mms) {
            if (e >= 1000) {
                e -= 1000;
                if (e == SmsManager.MMS_ERROR_NO_DATA_NETWORK) return getString(R.string.why_no_data);
                if (e == SmsManager.MMS_ERROR_INVALID_APN || e == SmsManager.MMS_ERROR_CONFIGURATION_ERROR) {
                    return getString(R.string.why_apn);
                }
                if (e == SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS) return getString(R.string.why_no_connection);
                if (e == SmsManager.MMS_ERROR_HTTP_FAILURE) return getString(R.string.why_http);
            }
            return getString(R.string.why_refused);
        }
        switch (e) {
            case SmsManager.RESULT_ERROR_RADIO_OFF: return getString(R.string.why_radio_off);
            case SmsManager.RESULT_ERROR_NO_SERVICE: return getString(R.string.why_no_service);
            case SmsManager.RESULT_ERROR_LIMIT_EXCEEDED: return getString(R.string.why_limit);
            case SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE: return getString(R.string.why_fdn);
            case SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED:
            case SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED: return getString(R.string.why_short_code);
            default: return getString(R.string.why_generic);
        }
    }

    private void failure(Store.Msg m) {
        if (!Store.isDefault(this)) return;
        Sheet s = new Sheet(this, getString(m.error == Sender.UNCONFIRMED ? R.string.unconfirmed : R.string.not_sent))
                .text(reason(m))
                .primary(getString(R.string.retry), () -> retry(m, false));
        boolean photos = false;
        for (Store.Part p : m.parts) photos |= p.type.equals("image/jpeg");
        if (photos) s.secondary(getString(R.string.retry_smaller), () -> retry(m, true));
        s.danger(ar.fran.bloody.R.drawable.b_delete, getString(ar.fran.bloody.R.string.delete), () -> deleteOne(m)).show();
    }

    private void retry(Store.Msg m, boolean smaller) {
        int with = Sims.active(this).size() > 1 ? sub : -1;
        if (Sims.active(this).size() > 1 && with < 0) {
            chooseSim(() -> retry(m, smaller));
            return;
        }
        toEnd = true;
        Io.write(() -> Sender.retry(getApplicationContext(), m.mms, m.id, with, smaller));
    }

    private void deleteOne(Store.Msg m) {
        Store.Doomed d = new Store.Doomed();
        (m.mms ? d.mms : d.sms).add(m.id);
        confirmDelete(d, null);
    }

    private void actions(Store.Msg m) {
        Sheet s = new Sheet(this, getString(R.string.message));
        if (m.code != null) s.row(R.drawable.ic_copy, getString(R.string.copy_code, m.code), null, () -> Actions.copy(this, m.code));
        if (!m.body.isEmpty()) s.row(R.drawable.ic_copy, getString(R.string.copy_text), null, () -> Ui.copy(this, m.body));
        if (!m.body.isEmpty() || !m.parts.isEmpty()) {
            s.row(R.drawable.ic_forward, getString(R.string.forward), null, () -> forward(m));
        }
        for (Store.Part p : m.parts) {
            if (p.type.startsWith("image/")) {
                s.row(R.drawable.ic_download, getString(R.string.save_pictures), null, () -> save(m));
                break;
            }
        }
        s.row(ar.fran.bloody.R.drawable.b_info, getString(R.string.details), null, () -> details(m));
        if (Store.isDefault(this)) {
            s.danger(ar.fran.bloody.R.drawable.b_delete, getString(ar.fran.bloody.R.string.delete), () -> deleteOne(m));
        }
        s.show();
    }

    private void forward(Store.Msg m) {
        Intent i = new Intent(this, NewActivity.class).putExtra(TEXT, m.body);
        ArrayList<Uri> parts = new ArrayList<>();
        for (Store.Part p : m.parts) parts.add(FileDoor.part(this, p.id));
        i.putParcelableArrayListExtra(ATTACHMENTS, parts);
        startActivity(i);
    }

    private void save(Store.Msg m) {
        android.content.Context app = getApplicationContext();
        Io.write(() -> {
            int saved = 0;
            for (Store.Part p : m.parts) {
                if (!p.type.startsWith("image/")) continue;
                ContentValues v = new ContentValues();
                String end = p.type.substring(6).equals("jpeg") ? "jpg" : p.type.substring(6);
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, "message-" + p.id + "." + end);
                v.put(MediaStore.MediaColumns.MIME_TYPE, p.type);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Messages");
                Uri to = null;
                try {
                    to = app.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                    try (java.io.OutputStream out = app.getContentResolver().openOutputStream(to)) {
                        out.write(Mms.bytes(app, FileDoor.part(app, p.id), 20 << 20));
                    }
                    saved++;
                } catch (java.io.IOException | RuntimeException e) {
                    android.util.Log.w("messages", "save", e);
                    // No half picture left behind.
                    if (to != null) app.getContentResolver().delete(to, null, null);
                }
            }
            int n = saved;
            Io.MAIN.post(() -> Toast.makeText(app, n > 0 ? R.string.saved : R.string.not_saved_picture, Toast.LENGTH_SHORT).show());
        });
    }

    private void details(Store.Msg m) {
        StringBuilder s = new StringBuilder(m.mms ? "MMS" : "SMS");
        String who = m.box == Store.INBOX ? (m.address.isEmpty() ? people.get(0).address : m.address)
                : String.join(", ", Store.addresses(people));
        s.append('\n').append(getString(m.box == Store.INBOX ? R.string.from : R.string.to, who));
        java.text.DateFormat date = android.text.format.DateFormat.getMediumDateFormat(this);
        if (m.box == Store.INBOX) {
            s.append('\n').append(getString(R.string.received_at, date.format(m.date) + " " + Views.time(this, m.date)));
            if (m.sent > 0) s.append('\n').append(getString(R.string.sent_at, date.format(m.sent) + " " + Views.time(this, m.sent)));
        } else {
            s.append('\n').append(getString(R.string.sent_at, date.format(m.date) + " " + Views.time(this, m.date)));
        }
        if (Sims.active(this).size() > 1 && m.sub >= 0) s.append('\n').append(Sims.label(this, m.sub));
        if (m.box == Store.FAILED) s.append('\n').append(reason(m)).append(" (").append(m.error).append(')');
        new Sheet(this, getString(R.string.details)).text(s).show();
    }

    private void more() {
        Sheet s = new Sheet(this, title);
        boolean role = Store.isDefault(this);
        for (Store.Person p : people) {
            if (!p.repliable) continue;
            Store.Contact k = Store.contact(this, p.address);
            s.row(R.drawable.ic_person, k.name != null ? k.name : p.address,
                    k.name != null ? p.address : getString(R.string.add_contact), () -> openContact(p.address));
        }
        if (role && people.size() == 1) {
            String address = people.get(0).address;
            boolean blocked = Store.blocked(this, address);
            s.row(R.drawable.ic_block, getString(blocked ? R.string.unblock : R.string.block), null, () -> block(address, !blocked));
        }
        if (role && thread >= 0 && !messages.isEmpty()) {
            s.danger(ar.fran.bloody.R.drawable.b_delete, getString(R.string.delete_conversation),
                    () -> deleteConversation(thread, this::finish));
        }
        s.show();
    }

    /** A group needs to know which number is this phone's, to not answer itself. Asked once. */
    private void askOwnNumber() {
        if (people.size() < 2 || !Store.isDefault(this) || !Store.ownNumbers(this).isEmpty()
                || Settings.of(this).getBoolean("askedOwn", false)) return;
        Sheet s = new Sheet(this, getString(R.string.own_number)).text(getString(R.string.own_number_why));
        for (Store.Person p : people) {
            s.row(0, p.address, null, () -> {
                Settings.of(this).edit().putString("own", p.address).putBoolean("askedOwn", true).apply();
                recreate();
            });
        }
        s.row(0, getString(R.string.none_of_these), null,
                () -> Settings.of(this).edit().putBoolean("askedOwn", true).apply());
        s.show();
    }
}
