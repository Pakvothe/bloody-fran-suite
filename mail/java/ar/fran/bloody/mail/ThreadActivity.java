package ar.fran.bloody.mail;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import android.webkit.MimeTypeMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One conversation: its newest or unread messages open, the rest one line each. */
public final class ThreadActivity extends Screen implements HtmlView.Links {
    static final String BOX = "box", SUBJECT = "subject";
    private static final int SAVE = 1;

    /** How far to the right one's own messages stand, in dp. */
    private static final int OWN = 32;

    private static final class Card {
        FrameLayout face;
        Message m;
        String key, told = "";
        boolean open;
        LinearLayout view, inside, head;
        TextView who, address, line, date;
        ImageView star;
        HtmlView web;
    }

    private long account, thread;
    private String box;
    private Account owner;
    private boolean several, first = true, marked, gone;
    private final Map<String, Card> cards = new LinkedHashMap<>();
    private Set<String> wasOpen;
    private List<Message> messages = new ArrayList<>();
    private boolean unfolded;
    private View fold;
    private final Set<String> images = new LinkedHashSet<>();
    private Card webOwner;
    private LinearLayout column, actions;
    private ScrollView scroll;
    private TextView subject;
    private LinearLayout accountLine;
    private long saving;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        account = getIntent().getLongExtra(Notify.ACCOUNT, 0);
        thread = getIntent().getLongExtra(Notify.THREAD, 0);
        box = getIntent().getStringExtra(BOX);
        if (saved != null) {
            ArrayList<String> open = saved.getStringArrayList("open");
            if (open != null) wasOpen = new LinkedHashSet<>(open);
            ArrayList<String> shown = saved.getStringArrayList("images");
            if (shown != null) images.addAll(shown);
            marked = saved.getBoolean("marked");
            unfolded = saved.getBoolean("unfolded");
            saving = saved.getLong("saving");
        }
        setColumn(build());
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        ArrayList<String> open = new ArrayList<>();
        for (Card c : cards.values()) if (c.open) open.add(c.key);
        out.putBoolean("unfolded", unfolded);
        out.putStringArrayList("open", first && wasOpen != null ? new ArrayList<>(wasOpen) : open);
        out.putStringArrayList("images", new ArrayList<>(images));
        out.putBoolean("marked", marked);
        out.putLong("saving", saving);
    }

    @Override protected void onStart() {
        super.onStart();
        reload();
    }

    @Override void changed() { reload(); }

    @Override protected void onDestroy() {
        drop();
        super.onDestroy();
    }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        boolean put = box == null || !(box.equals("archive") || box.equals("trash") || box.equals("spam")
                || box.equals("sent") || box.equals("drafts"));
        View archive = put ? Ui.iconButton(this, R.drawable.ic_archive, getString(R.string.archive), false,
                v -> leave(Mail.ARCHIVE))
                : Ui.iconButton(this, R.drawable.ic_inbox, getString(R.string.to_inbox), false, v -> leave(Mail.INBOX));
        View trash = "trash".equals(box) ? new View(this) : Ui.iconButton(this, ar.fran.bloody.R.drawable.b_delete,
                getString(ar.fran.bloody.R.string.delete), false, v -> leave(Mail.TRASH));
        root.addView(Ui.bar(this, "", v -> finish(), archive, trash, Ui.iconButton(this,
                ar.fran.bloody.R.drawable.b_more, getString(ar.fran.bloody.R.string.b_more), false, v -> more())));
        scroll = new ScrollView(this);
        scroll.setId(R.id.scroll_thread);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(12), 0, dp(12), dp(16));
        subject = Ui.title(this, "");
        String known = getIntent().getStringExtra(SUBJECT);
        if (known != null) subject.setText(known);
        subject.setTextIsSelectable(true);
        subject.setPadding(dp(4), 0, dp(4), dp(8));
        column.addView(subject);
        accountLine = new LinearLayout(this);
        accountLine.setGravity(Gravity.CENTER_VERTICAL);
        accountLine.setPadding(dp(4), 0, dp(4), dp(12));
        accountLine.setVisibility(View.GONE);
        column.addView(accountLine);
        scroll.addView(column);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        actions = new LinearLayout(this);
        actions.setPadding(dp(12), dp(8), dp(12), dp(12));
        actions.setBackgroundColor(color(ar.fran.bloody.R.color.surface));
        actions.setVisibility(View.GONE);
        TextView reply = Ui.primary(this, getString(R.string.reply), v -> answer(Mail.REPLY));
        reply.setMinHeight(dp(52));
        Views.picture(reply, R.drawable.ic_reply, ar.fran.bloody.R.color.on_accent);
        actions.addView(reply, new LinearLayout.LayoutParams(0, -2, 1));
        side(R.drawable.ic_reply_all, R.string.reply_all, Mail.REPLY_ALL);
        side(R.drawable.ic_forward, R.string.forward, Mail.FORWARD);
        root.addView(actions);
        return root;
    }

    /** How long a page may grow with its pictures inside it. */
    private static final int PAGE = 8 << 20;

    private void side(int icon, int name, int how) {
        ImageView v = Ui.iconButton(this, icon, getString(name), true, x -> answer(how));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(56), -1);
        l.setMarginStart(dp(8));
        actions.addView(v, l);
    }

    @Override int snackMargin() { return dp(88); }

    // Reading

    private static final class Data {
        List<Message> messages;
        List<Account> accounts;
    }

    private void reload() {
        load(() -> {
            Data d = new Data();
            d.accounts = Mail.accounts(this);
            d.messages = Mail.thread(this, account, thread);
            return d;
        }, this::render);
    }

    /** One key for each message of a pass, also when two of them claim the same Message-ID. */
    private static List<String> keys(List<Message> messages) {
        List<String> keys = new ArrayList<>(messages.size());
        Set<String> used = new HashSet<>();
        for (Message m : messages) {
            String own = m.messageId == null || m.messageId.isEmpty() ? "r" + m.id : m.messageId, key = own;
            for (int n = 2; !used.add(key); n++) key = own + "#" + n;
            keys.add(key);
        }
        return keys;
    }

    /** In a long conversation the middle is one line until asked for. */
    private boolean folded(Message m, String key, int i, int all) {
        if (unfolded || all <= 8 || i == 0 || i >= all - 3 || cards.containsKey(key)) return false;
        if (wasOpen != null && wasOpen.contains(key)) return false;
        return !m.unread || i < all - 15;
    }

    private void render(Data d) {
        owner = null;
        for (Account a : d.accounts) if (a.id == account) owner = a;
        several = d.accounts.size() > 1;
        if (d.messages.isEmpty()) {
            if (first && !gone) {
                gone = true;
                column.addView(Ui.empty(this, R.drawable.ic_mail_open, getString(R.string.gone), null));
            }
            return;
        }
        Message newest = d.messages.get(d.messages.size() - 1);
        subject.setText(newest.subject == null || newest.subject.isEmpty() ? getString(R.string.no_subject)
                : newest.subject);
        if (several && owner != null && accountLine.getChildCount() == 0) {
            ImageView dot = new ImageView(this);
            dot.setImageDrawable(Views.dot(this, owner.color, 10));
            accountLine.addView(dot, dp(10), dp(10));
            TextView t = Ui.detail(this, owner.address);
            t.setPadding(dp(8), 0, 0, 0);
            accountLine.addView(t);
            accountLine.setVisibility(View.VISIBLE);
        }
        messages = d.messages;
        List<String> keys = keys(d.messages);
        Set<String> present = new HashSet<>(keys);
        for (java.util.Iterator<Map.Entry<String, Card>> i = cards.entrySet().iterator(); i.hasNext();) {
            Map.Entry<String, Card> e = i.next();
            if (present.contains(e.getKey())) continue;
            if (e.getValue() == webOwner) drop();
            column.removeView(e.getValue().view);
            i.remove();
        }
        List<Card> open = new ArrayList<>();
        Card firstNew = null;
        if (fold != null) column.removeView(fold);
        int place = 2, hidden = 0, after = 0;
        for (int i = 0; i < d.messages.size(); i++) {
            Message m = d.messages.get(i);
            String key = keys.get(i);
            if (folded(m, key, i, d.messages.size())) {
                hidden++;
                continue;
            }
            Card c = cards.get(key);
            if (c == null) {
                c = card(m, key);
                cards.put(key, c);
                column.addView(c.view, place);
                boolean want = first ? wasOpen != null ? wasOpen.contains(key) : m.unread || i == d.messages.size() - 1
                        : m.unread;
                if (want) open.add(c);
                if (first && m.unread && firstNew == null) firstNew = c;
            }
            c.m = m;
            if (!told(c).equals(c.told)) head(c);
            place++;
            if (i == 0) after = place;
        }
        if (hidden > 0) {
            fold = Ui.secondary(this, getResources().getQuantityString(R.plurals.earlier, hidden, hidden), v -> {
                unfolded = true;
                reload();
            });
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, -2);
            gap.bottomMargin = dp(8);
            column.addView(fold, after, gap);
        }
        // Only one message at a time is drawn as a page: the newest of those that would be, and never over one
        // being read. What the person left open comes back; by itself no more than a few open.
        boolean page = !first && webOwner != null;
        int shown = 0;
        for (int i = open.size() - 1; i >= 0; i--) {
            Card c = open.get(i);
            if (shown >= (first && wasOpen != null ? open.size() : 5)) break;
            if (c.m.html) {
                if (page) continue;
                page = true;
            }
            show(c);
            shown++;
        }
        boolean draft = newest.draft;
        actions.setVisibility(draft && d.messages.size() == 1 ? View.GONE : View.VISIBLE);
        if (first) {
            first = false;
            Card to = firstNew;
            if (to != null && cards.size() > 1) scroll.post(() -> scroll.scrollTo(0, to.view.getTop() - dp(8)));
        }
        if (!marked) {
            marked = true;
            boolean unread = false;
            for (Message m : d.messages) unread |= m.unread;
            if (unread) act(Mail.READ, null);
        }
    }

    private Card card(Message m, String key) {
        Card c = new Card();
        c.m = m;
        c.key = key;
        c.view = Ui.card(this);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, -2);
        gap.bottomMargin = dp(8);
        c.view.setLayoutParams(gap);
        c.head = new LinearLayout(this);
        c.head.setGravity(Gravity.CENTER_VERTICAL);
        c.head.setMinimumHeight(dp(64));
        c.head.setPadding(dp(12), dp(10), dp(8), dp(10));
        c.head.setBackground(Ui.round(this, 0, 14));
        c.head.setClickable(true);
        c.head.setFocusable(true);
        c.face = new FrameLayout(this);
        c.head.addView(c.face, dp(40), dp(40));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        c.who = Ui.body(this, "");
        c.who.setTextSize(16);
        c.who.setTypeface(Ui.strong(this));
        c.who.setSingleLine();
        c.who.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(c.who, new LinearLayout.LayoutParams(0, -2, 1));
        c.date = Ui.text(this, "", 12, ar.fran.bloody.R.color.dim);
        c.address = Ui.detail(this, "");
        c.line = Ui.detail(this, "");
        c.line.setSingleLine();
        c.line.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(top);
        texts.addView(c.address);
        texts.addView(c.line);
        if (largeText()) {
            texts.addView(c.date);
        } else {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
            l.setMarginStart(dp(8));
            top.addView(c.date, l);
        }
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
        l.setMarginStart(dp(12));
        c.head.addView(texts, l);
        c.star = Ui.iconButton(this, R.drawable.ic_star, "", false, v -> {
            boolean on = !c.m.starred;
            c.m.starred = on;
            head(c);
            act(on ? Mail.STAR : Mail.UNSTAR, null);
        });
        c.head.addView(c.star, dp(48), dp(48));
        c.head.setOnClickListener(v -> {
            if (c.open) hide(c);
            else show(c);
        });
        c.view.addView(c.head);
        c.inside = new LinearLayout(this);
        c.inside.setOrientation(LinearLayout.VERTICAL);
        c.inside.setVisibility(View.GONE);
        c.view.addView(c.inside);
        return c;
    }

    /** What the header of a card is made of: drawn again only when this changes. */
    private String told(Card c) {
        Message m = c.m;
        return m.from + "\n" + m.fromName + "\n" + m.to + "\n" + m.cc + "\n" + m.snippet + "\n" + m.date + " " + m.starred
                + m.draft + m.mine + c.open + " " + (owner == null ? "" : owner.address);
    }

    /** One's own messages stand to the right on another color, with the picture of what was sent. */
    private void dress(Card c) {
        boolean mine = c.m.mine || c.m.draft;
        android.graphics.drawable.GradientDrawable back = Ui.cardShape(this);
        if (mine) back.setColor(color(ar.fran.bloody.R.color.tint));
        c.view.setBackground(back);
        LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) c.view.getLayoutParams();
        l.setMarginStart(mine ? dp(OWN) : 0);
        c.view.setLayoutParams(l);
        c.face.removeAllViews();
        View face;
        if (mine) {
            face = Views.icon(this, c.m.draft ? R.drawable.ic_drafts : R.drawable.ic_send, ar.fran.bloody.R.color.accent, 20);
            face.setBackground(Ui.shape(this, color(ar.fran.bloody.R.color.card), 999));
        } else {
            face = Views.face(this, c.m.fromName.isEmpty() ? c.m.from : c.m.fromName, 40);
        }
        c.face.addView(face, dp(40), dp(40));
    }

    /** The line that says who and when, for a closed or an open message. */
    private void head(Card c) {
        c.told = told(c);
        Message m = c.m;
        dress(c);
        c.who.setText(m.draft ? getString(R.string.draft) : m.mine ? getString(R.string.sent_by_me)
                : m.fromName.isEmpty() ? m.from : m.fromName);
        c.date.setText(Views.when(this, m.date));
        c.line.setText(c.open ? getString(R.string.to_line, names(m.to + (m.cc.isEmpty() ? "" : ", " + m.cc))) : m.snippet);
        c.line.setTextColor(color(ar.fran.bloody.R.color.text_dim));
        // A name is whatever its sender typed: the address it really comes from stands under it.
        c.address.setText(m.from);
        c.address.setVisibility(c.open && !m.draft && !m.fromName.isEmpty() ? View.VISIBLE : View.GONE);
        c.star.setImageDrawable(Ui.icon(this, m.starred ? R.drawable.ic_star_full : R.drawable.ic_star,
                m.starred ? ar.fran.bloody.R.color.accent : ar.fran.bloody.R.color.dim, 20));
        c.star.setContentDescription(getString(m.starred ? R.string.unstar : R.string.star));
        c.head.setContentDescription(c.who.getText() + ". "
                + (c.address.getVisibility() == View.VISIBLE ? m.from + ". " : "") + c.line.getText() + ". " + c.date.getText() + ". "
                + getString(c.open ? R.string.expanded : R.string.collapsed));
    }

    /** "me, Sofía, pedro@…": who it was written to, short. */
    private String names(String list) {
        if (list.trim().isEmpty()) return getString(R.string.no_recipient);
        List<String> all = new ArrayList<>();
        boolean quoted = false;
        int from = 0;
        String s = list + ",";
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"') quoted = !quoted;
            if (ch != ',' || quoted) continue;
            String one = s.substring(from, i).trim();
            from = i + 1;
            if (one.isEmpty()) continue;
            int open = one.lastIndexOf('<');
            String address = open >= 0 ? one.substring(open + 1).replace(">", "") : one;
            String name = open > 0 ? one.substring(0, open).replace("\"", "").trim() : "";
            if (owner != null && address.equalsIgnoreCase(owner.address)) all.add(getString(R.string.me));
            else all.add(name.isEmpty() ? address : name);
        }
        return String.join(", ", all);
    }

    private void details(Card c) {
        Message m = c.m;
        Sheet s = new Sheet(this, getString(R.string.details));
        detail(s, R.string.from, m.fromName.isEmpty() ? m.from : m.fromName + " <" + m.from + ">");
        detail(s, R.string.to, m.to);
        if (!m.cc.isEmpty()) detail(s, R.string.cc, m.cc);
        if (!m.replyTo.isEmpty()) detail(s, R.string.reply_to, m.replyTo);
        detail(s, R.string.date, Views.full(this, m.date));
        s.show();
    }

    private void detail(Sheet s, int label, String value) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(Ui.label(this, getString(label)));
        TextView t = Ui.body(this, value);
        t.setTextIsSelectable(true);
        l.addView(t);
        s.view(l);
    }

    private void hide(Card c) {
        if (c == webOwner) drop();
        c.open = false;
        c.inside.removeAllViews();
        c.inside.setVisibility(View.GONE);
        head(c);
    }

    /** Takes the page away: there is never more than one. */
    private void drop() {
        Card c = webOwner;
        webOwner = null;
        if (c == null || c.web == null) return;
        HtmlView web = c.web;
        c.web = null;
        c.inside.removeView((View) web.getParent());
        ((FrameLayout) web.getParent()).removeAllViews();
        web.destroy();
    }

    private void show(Card c) {
        if (c.m.html && webOwner != null && webOwner != c) hide(webOwner);
        c.open = true;
        c.inside.removeAllViews();
        c.inside.setVisibility(View.VISIBLE);
        head(c);
        TextView to = Ui.button(this, getString(R.string.details), 13, ar.fran.bloody.R.color.accent, 0, null,
                v -> details(c));
        to.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        to.setPadding(dp(64), 0, dp(12), 0);
        // Drawn close under the header, still 48dp to touch.
        LinearLayout.LayoutParams close = new LinearLayout.LayoutParams(-2, -2);
        close.setMargins(0, -dp(8), 0, -dp(6));
        c.inside.addView(to, close);
        if (c.m.draft && c.m.id < 0) return;
        ProgressBar wait = new ProgressBar(this);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(32), dp(32));
        l.gravity = Gravity.CENTER_HORIZONTAL;
        l.setMargins(0, dp(12), 0, dp(16));
        c.inside.addView(wait, l);
        Message m = c.m;
        Mail.body(this, m, (body, error) -> {
            if (isDestroyed() || !c.open || wait.getParent() == null) return;
            c.inside.removeView(wait);
            if (body == null) {
                failed(c, error);
                return;
            }
            content(c, body);
        });
    }

    private void failed(Card c, String error) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(8), dp(16), dp(16));
        TextView t = Ui.detail(this, error);
        l.addView(t);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(12);
        l.addView(Ui.secondary(this, getString(R.string.try_again), v -> show(c)), p);
        c.inside.addView(l);
    }

    private void content(Card c, Body body) {
        List<Part> inline = new ArrayList<>(), files = new ArrayList<>();
        for (Part p : c.m.files) {
            if (body.html && p.cid != null && !p.cid.isEmpty() && body.text.contains("\"cid:" + p.cid + "\"")) {
                inline.add(p);
            } else {
                files.add(p);
            }
        }
        if (body.html) page(c, body, inline);
        else plain(c, body.text);
        if (!files.isEmpty()) attachments(c, files);
    }

    private void page(Card c, Body body, List<Part> inline) {
        if (webOwner != null && webOwner != c) hide(webOwner);
        drop();
        HtmlView web;
        try {
            web = new HtmlView(this, this);
        } catch (RuntimeException e) {
            // No WebView on this phone, or it is being updated: the words alone.
            Log.w("mail", e.getClass().getSimpleName());
            plain(c, android.text.Html.fromHtml(body.text, android.text.Html.FROM_HTML_MODE_COMPACT).toString());
            return;
        }
        c.web = web;
        webOwner = c;
        boolean shown = images.contains(c.key) || !"spam".equals(box) && getSharedPreferences("settings", 0).getBoolean("images", true);
        if (body.remote && !shown) {
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(16), dp(4), dp(8), dp(4));
            line.setOrientation(largeText() ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            TextView why = Ui.detail(this, getString(R.string.images_hidden));
            line.addView(why, new LinearLayout.LayoutParams(largeText() ? -1 : 0, -2, largeText() ? 0 : 1));
            TextView b = Ui.button(this, getString(R.string.show_images), 14, ar.fran.bloody.R.color.accent, 0, null,
                    null);
            b.setTypeface(Ui.strong(this));
            b.setPadding(dp(12), 0, dp(12), 0);
            b.setOnClickListener(v -> {
                images.add(c.key);
                c.inside.removeView(line);
                if (c.web != null) with(c, body, inline, true);
            });
            line.addView(b);
            c.inside.addView(line);
        }
        FrameLayout holder = new FrameLayout(this);
        holder.addView(web, -1, -2);
        c.inside.addView(holder, -1, -2);
        with(c, body, inline, shown);
    }

    /** Puts the pictures that came with the message inside it, then shows it. */
    private void with(Card c, Body body, List<Part> inline, boolean remote) {
        HtmlView web = c.web;
        Uri[] got = new Uri[inline.size()];
        int[] left = {inline.size()};
        boolean mine = c.m.mine;
        int screen = Math.min(getResources().getConfiguration().screenWidthDp - 26 - (mine ? OWN : 0), 614);
        int ink = color(ar.fran.bloody.R.color.text), back = color(mine ? ar.fran.bloody.R.color.tint : ar.fran.bloody.R.color.card),
                link = color(ar.fran.bloody.R.color.accent);
        Runnable draw = () -> load(() -> HtmlView.page(embed(body.text, inline, got), remote, screen, ink, back, link),
                page -> {
                    if (c.web == web) web.show(page);
                });
        if (inline.isEmpty()) {
            draw.run();
            return;
        }
        for (int i = 0; i < inline.size(); i++) {
            int k = i;
            Mail.file(this, inline.get(i), (uri, error) -> {
                got[k] = uri;
                if (--left[0] == 0 && !isDestroyed()) draw.run();
            });
        }
    }

    /**
     * The message's own pictures, written where it names them. One picture may be named thousands of times, so the
     * page stops growing at a limit and the names left over stay empty.
     */
    private String embed(String html, List<Part> inline, Uri[] got) {
        for (int i = 0; i < inline.size(); i++) {
            Part p = inline.get(i);
            String mark = "\"cid:" + p.cid + "\"";
            int at = html.indexOf(mark);
            int most = (PAGE - html.length()) / 4 * 3;
            if (at < 0 || most <= 0 || got[i] == null || !p.mime.matches("image/[A-Za-z0-9.+-]+")) continue;
            try (InputStream in = getContentResolver().openInputStream(got[i])) {
                // The bytes that are there count, not the size the message declares.
                java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
                byte[] some = new byte[8192];
                for (int n; all.size() <= most && (n = in.read(some)) > 0;) all.write(some, 0, n);
                if (all.size() > most) continue;
                String data = "\"data:" + p.mime + ";base64,"
                        + Base64.encodeToString(all.toByteArray(), Base64.NO_WRAP) + "\"";
                StringBuilder out = new StringBuilder(html.length());
                int from = 0;
                for (int size = html.length(); at >= 0; at = html.indexOf(mark, from)) {
                    size += data.length() - mark.length();
                    if (size > PAGE) break;
                    out.append(html, from, at).append(data);
                    from = at + mark.length();
                }
                html = out.append(html, from, html.length()).toString();
            } catch (IOException | RuntimeException e) {
                Log.w("mail", e.getClass().getSimpleName());
            }
        }
        return html;
    }

    private void plain(Card c, String text) {
        // What was quoted from earlier messages is already above: folded until asked for.
        int cut = quoteStart(text);
        PlainView t = new PlainView(this, cut > 0 ? text.substring(0, cut).trim() : text.trim(), this);
        t.setPadding(dp(16), dp(4), dp(16), dp(14));
        c.inside.addView(t);
        cutNotice(c, cut > 0 ? cut : text.length(), c.inside.indexOfChild(t) + 1);
        if (cut <= 0) return;
        TextView all = Ui.button(this, getString(R.string.show_quoted), 14, ar.fran.bloody.R.color.accent, 0, null, null);
        all.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        all.setPadding(dp(16), 0, dp(16), 0);
        all.setOnClickListener(v -> {
            int at = c.inside.indexOfChild(t);
            c.inside.removeView(t);
            c.inside.removeView(all);
            PlainView whole = new PlainView(this, text.trim(), this);
            whole.setPadding(dp(16), dp(4), dp(16), dp(14));
            c.inside.addView(whole, at);
            if (cut <= PlainView.MOST) cutNotice(c, text.length(), at + 1);
        });
        c.inside.addView(all, c.inside.indexOfChild(t) + 1);
    }

    /** Says that a text is too long to be shown whole. */
    private void cutNotice(Card c, int length, int place) {
        if (length <= PlainView.MOST) return;
        TextView t = Ui.detail(this, getString(R.string.text_cut));
        t.setPadding(dp(16), 0, dp(16), dp(12));
        c.inside.addView(t, place);
    }

    /** Where the quoted end of a plain message starts, with its "wrote:" line; -1 when there is none. */
    private static int quoteStart(String text) {
        String[] lines = text.split("\n", -1);
        int from = lines.length;
        while (from > 0 && (lines[from - 1].startsWith(">") || lines[from - 1].trim().isEmpty())) from--;
        boolean quoted = false;
        for (int i = from; i < lines.length; i++) quoted |= lines[i].startsWith(">");
        if (!quoted) return -1;
        if (from > 0 && lines[from - 1].trim().endsWith(":")) from--;
        int at = 0;
        for (int i = 0; i < from; i++) at += lines[i].length() + 1;
        return at;
    }

    // Attachments

    private void attachments(Card c, List<Part> files) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(12), dp(4), dp(12), dp(12));
        for (Part p : files) {
            boolean picture = p.mime.startsWith("image/");
            LinearLayout r = Ui.row(this, picture ? R.drawable.ic_image : R.drawable.ic_file, p.name,
                    Views.size(this, p.size), null);
            r.setBackground(Ui.control(this, 14));
            r.setClickable(true);
            r.setFocusable(true);
            r.setOnClickListener(v -> fetch(r, p));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            l.addView(r, lp);
        }
        c.inside.addView(l);
    }

    private void fetch(LinearLayout row, Part p) {
        TextView size = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(1);
        row.setEnabled(false);
        size.setText(R.string.downloading);
        Mail.file(this, p, (uri, error) -> {
            if (isDestroyed()) return;
            row.setEnabled(true);
            size.setText(Views.size(this, p.size));
            if (uri == null) {
                toast(error);
                return;
            }
            new Sheet(this, p.name)
                    .row(R.drawable.ic_open, getString(R.string.open), null, () -> view(uri, p))
                    .row(R.drawable.ic_download, getString(R.string.save), null, () -> save(p))
                    .row(ar.fran.bloody.R.drawable.b_share, getString(ar.fran.bloody.R.string.share), null,
                            () -> share(uri, p)).show();
        });
    }

    /**
     * The type to hand a file to other apps with: the one its name says when it disagrees with the sender's, so that
     * what opens it is what the person expects from the name.
     */
    private static String type(Part p) {
        int dot = p.name.lastIndexOf('.');
        String named = dot < 0 ? null : MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(p.name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return named != null ? named : p.mime;
    }

    private void view(Uri uri, Part p) {
        open(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type(p))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    private void share(Uri uri, Part p) {
        Intent i = new Intent(Intent.ACTION_SEND).setType(type(p)).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("", uri));
        open(Intent.createChooser(i, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                new ComponentName[]{new ComponentName(this, WriteActivity.class)}));
    }

    private void save(Part p) {
        saving = p.id;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type(p)).putExtra(Intent.EXTRA_TITLE, p.name);
        try {
            startActivityForResult(i, SAVE);
        } catch (android.content.ActivityNotFoundException e) {
            toast(getString(R.string.no_app));
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != SAVE || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri to = data.getData(), from = Parts.part(this, saving);
        slow(() -> {
            try (InputStream in = getContentResolver().openInputStream(from);
                    OutputStream out = getContentResolver().openOutputStream(to)) {
                byte[] some = new byte[65536];
                for (int n; (n = in.read(some)) > 0;) out.write(some, 0, n);
                return true;
            } catch (IOException | RuntimeException e) {
                Log.w("mail", e.getClass().getSimpleName());
                return false;
            }
        }, ok -> toast(getString(ok ? R.string.saved : R.string.not_saved)));
    }

    // Links

    @Override public void open(String url) { openLink(url); }

    @Override public void show(String url) { showLink(url); }

    @Override public void broken() {
        Card c = webOwner;
        if (c != null) hide(c);
    }

    // Actions

    private Conv conversation() {
        Conv v = new Conv();
        v.account = account;
        v.id = thread;
        v.box = box;
        return v;
    }

    private long act(int action, String label) {
        List<Conv> one = new ArrayList<>();
        one.add(conversation());
        return Mail.act(this, one, action, label);
    }

    /** Puts the conversation away and goes back to the list, where it can be undone. */
    private void leave(int action) {
        long token = act(action, null);
        int what = action == Mail.ARCHIVE ? R.plurals.archived : action == Mail.TRASH ? R.plurals.trashed
                : action == Mail.SPAM ? R.plurals.spammed : R.plurals.to_inbox;
        offer(getResources().getQuantityString(what, 1, 1), Mail.UNDO_ACT_MS, s -> Mail.undo(s, token));
        finish();
    }

    private Message last() {
        Message found = null;
        for (Message m : messages) if (!m.draft || found == null) found = m;
        return found;
    }

    private void answer(int how) {
        Message m = last();
        if (m != null) WriteActivity.reply(this, account, thread, m.id, how);
    }

    private void more() {
        Sheet s = new Sheet(this, getString(ar.fran.bloody.R.string.b_more));
        boolean starred = false;
        for (Message m : messages) starred |= m.starred;
        boolean unstar = starred;
        s.row(R.drawable.ic_mail, getString(R.string.mark_unread), null, () -> {
            act(Mail.UNREAD, null);
            finish();
        });
        s.row(unstar ? R.drawable.ic_star : R.drawable.ic_star_full, getString(unstar ? R.string.unstar : R.string.star),
                null, () -> act(unstar ? Mail.UNSTAR : Mail.STAR, null));
        s.row(R.drawable.ic_label, getString(R.string.add_label), null, () -> labels(Mail.LABEL));
        s.row(R.drawable.ic_label, getString(R.string.remove_label), null, () -> labels(Mail.UNLABEL));
        if ("spam".equals(box)) s.row(R.drawable.ic_inbox, getString(R.string.not_spam), null, () -> leave(Mail.INBOX));
        else s.row(R.drawable.ic_spam, getString(R.string.report_spam), null, () -> leave(Mail.SPAM));
        s.show();
    }

    private void labels(int action) {
        load(() -> Mail.labels(this, account), labels -> {
            Sheet s = new Sheet(this, getString(action == Mail.LABEL ? R.string.add_label : R.string.remove_label));
            int shown = 0;
            for (Label l : labels) {
                if (l.system) continue;
                shown++;
                s.row(R.drawable.ic_label, l.name, null, () -> {
                    long token = act(action, l.id);
                    offer(getResources().getQuantityString(R.plurals.changed, 1, 1), Mail.UNDO_ACT_MS,
                            x -> Mail.undo(x, token));
                    showUndo();
                });
            }
            if (shown == 0) s.text(getString(R.string.no_labels));
            s.show();
        });
    }
}
