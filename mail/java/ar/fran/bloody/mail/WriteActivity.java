package ar.fran.bloody.mail;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.net.MailTo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Writing a message. Other apps may open it (mailto:, share): what they bring only fills the form, and nothing leaves
 * until the person presses Send.
 */
public final class WriteActivity extends Screen {
    private static final int PICK = 1, MOST_FILES = 30, MOST_TEXT = 100_000;
    private static final String TICKET = "ticket";

    /** What this app's own screens ask for. It does not travel in the Intent, where another app could write it. */
    private static final class Request {
        long account, thread, message, draft;
        int how;
    }

    private static Request pending;
    private static long ticket, started;

    private static void start(Activity a, Request r) {
        // A second tap while the first is still opening.
        long now = SystemClock.elapsedRealtime();
        if (now - started < 700) return;
        started = now;
        pending = r;
        a.startActivity(new Intent(a, WriteActivity.class).putExtra(TICKET, ++ticket));
    }

    static void write(Activity a, long account) {
        Request r = new Request();
        r.account = account;
        start(a, r);
    }

    static void draft(Activity a, long draft) {
        Request r = new Request();
        r.draft = draft;
        start(a, r);
    }

    static void reply(Activity a, long account, long thread, long message, int how) {
        Request r = new Request();
        r.account = account;
        r.thread = thread;
        r.message = message;
        r.how = how;
        start(a, r);
    }

    private Out out = new Out();
    private List<Account> accounts = new ArrayList<>();
    /** The form holds the message; it can be sent once the accounts are known too. */
    private boolean filled, ready, finished, detailed;
    private Request asked;
    /** A digest of the form as it was last saved. */
    private String snapshot = "", bodyFile;
    private int kind = -1;
    private long wanted;
    private final List<String> names = new ArrayList<>();
    private EditText to, cc, bcc, subject, body;
    private LinearLayout form, files, more, from;
    private int dropped;
    private TextView fromText, warning, problem, title;
    private ImageView send;
    private ProgressBar wait;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setColumn(build());
        if (saved != null) {
            restore(saved);
        } else {
            Request r = pending != null && getIntent().getLongExtra(TICKET, 0) == ticket ? pending : null;
            pending = null;
            if (r != null) begin(r);
            else external(getIntent());
        }
    }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        send = Views.action(this, R.drawable.ic_send, getString(R.string.send), v -> send(false));
        send.setFilterTouchesWhenObscured(true);
        LinearLayout bar = Ui.bar(this, getString(R.string.new_message), v -> onBack(),
                Ui.iconButton(this, R.drawable.ic_attach, getString(R.string.attach), false, v -> pick()),
                Ui.iconButton(this, ar.fran.bloody.R.drawable.b_more, getString(ar.fran.bloody.R.string.b_more), false,
                        v -> menu()), send);
        title = (TextView) bar.getChildAt(1);
        root.addView(bar);
        catchBack(true);

        ScrollView scroll = new ScrollView(this);
        scroll.setId(R.id.scroll_write);
        scroll.setFillViewport(true);
        form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(12), 0, dp(12), dp(12));
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        warning = Ui.body(this, "");
        warning.setBackground(Ui.cardShape(this));
        warning.setPadding(dp(16), dp(12), dp(16), dp(12));
        warning.setTextColor(color(ar.fran.bloody.R.color.danger));
        warning.setCompoundDrawablesRelative(Ui.icon(this, R.drawable.ic_alert, ar.fran.bloody.R.color.danger, 20), null,
                null, null);
        warning.setCompoundDrawablePadding(dp(10));
        warning.setVisibility(View.GONE);
        add(warning);

        from = new LinearLayout(this);
        from.setGravity(Gravity.CENTER_VERTICAL);
        from.setMinimumHeight(dp(48));
        from.setPadding(dp(16), dp(8), dp(16), dp(8));
        from.setBackground(Ui.control(this, 14));
        from.setClickable(true);
        from.setFocusable(true);
        fromText = Ui.body(this, "");
        fromText.setTextSize(15);
        from.addView(fromText, new LinearLayout.LayoutParams(0, -2, 1));
        from.addView(Views.icon(this, ar.fran.bloody.R.drawable.b_next, ar.fran.bloody.R.color.dim, 20));
        from.setOnClickListener(v -> accountSheet());
        from.setVisibility(View.GONE);
        add(from);

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        to = address(R.string.to);
        line.addView(to, new LinearLayout.LayoutParams(0, -2, 1));
        TextView also = Ui.button(this, getString(R.string.cc_bcc), 14, ar.fran.bloody.R.color.accent, 0,
                getString(R.string.show_cc_bcc), v -> detail());
        also.setTypeface(Ui.strong(this));
        also.setPadding(dp(10), 0, dp(10), 0);
        line.addView(also);
        add(line);
        problem = Ui.detail(this, "");
        problem.setTextColor(color(ar.fran.bloody.R.color.danger));
        problem.setPadding(dp(16), 0, dp(16), 0);
        problem.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        problem.setVisibility(View.GONE);
        add(problem);
        more = new LinearLayout(this);
        more.setOrientation(LinearLayout.VERTICAL);
        cc = address(R.string.cc);
        bcc = address(R.string.bcc);
        more.addView(cc);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(8);
        more.addView(bcc, l);
        more.setVisibility(View.GONE);
        add(more);

        subject = Ui.field(new EditText(this));
        subject.setHint(R.string.subject);
        subject.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        subject.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        subject.setSaveEnabled(false);
        add(subject);

        files = new LinearLayout(this);
        files.setOrientation(LinearLayout.VERTICAL);
        files.setVisibility(View.GONE);
        add(files);

        body = Ui.field(new EditText(this));
        body.setHint(R.string.write_here);
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        body.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        body.setGravity(Gravity.TOP | Gravity.START);
        body.setMinLines(8);
        body.setPadding(dp(16), dp(14), dp(16), dp(14));
        body.setSaveEnabled(false);
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(-1, -2, 1);
        fill.topMargin = dp(8);
        form.addView(body, fill);

        wait = new ProgressBar(this);
        wait.setVisibility(View.GONE);
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(dp(32), dp(32));
        w.gravity = Gravity.CENTER_HORIZONTAL;
        w.topMargin = dp(16);
        form.addView(wait, 0, w);
        enable(false);
        return root;
    }

    private void add(View v) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = dp(8);
        form.addView(v, l);
    }

    private EditText address(int hint) {
        EditText e = Ui.field(new EditText(this));
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setSaveEnabled(false);
        return e;
    }

    private void detail() {
        detailed = true;
        more.setVisibility(View.VISIBLE);
        cc.requestFocus();
    }

    // Filling

    private void loading(boolean on) {
        wait.setVisibility(on ? View.VISIBLE : View.GONE);
        send.setEnabled(!on);
        send.setAlpha(on ? 0.4f : 1);
    }

    private void enable(boolean on) {
        for (EditText e : new EditText[]{to, cc, bcc, subject, body}) e.setEnabled(on);
    }

    private void begin(Request r) {
        asked = r;
        loading(true);
        wanted = r.account;
        if (r.draft != 0) {
            slow(() -> {
                Out o = Mail.openDraft(this, r.draft);
                int state = -1;
                for (Pending p : Mail.outbox(this)) if (p.id == r.draft) state = p.state;
                return new Object[]{o, state, Mail.draftError(this, r.draft)};
            }, found -> {
                if (found[0] == null) {
                    finish();
                    return;
                }
                kind = (Integer) found[1];
                fill((Out) found[0]);
                if (found[2] != null && kind != SendFlow.HELD) warn((String) found[2]);
            });
        } else if (r.message != 0) {
            load(() -> {
                for (Message m : Mail.thread(this, r.account, r.thread)) if (m.id == r.message) return m;
                return null;
            }, m -> {
                if (m == null) {
                    toast(getString(R.string.gone));
                    finish();
                    return;
                }
                title.setText(r.how == Mail.FORWARD ? R.string.forward : R.string.reply);
                Mail.compose(this, m, r.how, (made, error) -> {
                    if (isDestroyed()) return;
                    if (made == null) {
                        toast(error);
                        finish();
                        return;
                    }
                    fill(made);
                    if (r.how != Mail.FORWARD) {
                        body.requestFocus();
                        body.setSelection(0);
                    }
                });
            });
        } else {
            fill(new Out());
            to.requestFocus();
        }
    }

    /** What another app asks for: only words and files lent to it, never anything that acts. */
    private void external(Intent i) {
        Out o = new Out();
        String action = i.getAction();
        try {
            Uri data = i.getData();
            if (data != null && "mailto".equalsIgnoreCase(data.getScheme())) {
                MailTo m = MailTo.parse(data.toString());
                o.to = line(m.getTo());
                o.cc = line(m.getCc());
                o.bcc = line(m.getHeaders().get("bcc"));
                o.subject = line(m.getSubject());
                o.body = text(m.getBody());
            }
            if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)
                    || Intent.ACTION_SENDTO.equals(action) || Intent.ACTION_VIEW.equals(action)) {
                o.to = join(o.to, i.getStringArrayExtra(Intent.EXTRA_EMAIL));
                o.cc = join(o.cc, i.getStringArrayExtra(Intent.EXTRA_CC));
                o.bcc = join(o.bcc, i.getStringArrayExtra(Intent.EXTRA_BCC));
                if (o.subject.isEmpty()) o.subject = text(i.getCharSequenceExtra(Intent.EXTRA_SUBJECT));
                if (o.body.isEmpty()) o.body = text(i.getCharSequenceExtra(Intent.EXTRA_TEXT));
            }
            if (Intent.ACTION_SEND.equals(action)) {
                lend(o, i.getParcelableExtra(Intent.EXTRA_STREAM));
            } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                ArrayList<Uri> all = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (all != null) for (Uri u : all) lend(o, u);
            }
        } catch (RuntimeException e) {
            // Extras of the wrong kind, from who knows where.
            Log.w("mail", e.getClass().getSimpleName());
        }
        fill(o);
        tellDropped();
        if (o.to.isEmpty()) to.requestFocus();
    }

    /** Recipients and subject are one line: an address in a link cannot bring more. */
    private static String line(String s) {
        return text(s).replaceAll("[\\r\\n]+", " ");
    }

    private void tellDropped() {
        // On the form and not in a passing note: the keyboard would hide that one.
        if (dropped > 0) warn(getResources().getQuantityString(R.plurals.files_dropped, dropped, dropped));
        dropped = 0;
    }

    private static String text(CharSequence s) {
        if (s == null) return "";
        return s.length() > MOST_TEXT ? s.subSequence(0, MOST_TEXT).toString() : s.toString();
    }

    private static String join(String have, String[] also) {
        if (also == null) return have;
        StringBuilder s = new StringBuilder(have);
        for (String one : also) {
            if (one == null || s.length() > 4000) continue;
            if (s.length() > 0) s.append(", ");
            s.append(one);
        }
        return s.toString();
    }

    /**
     * A file another app lends. A path could name this app's own database, and so could this app's own provider,
     * which would attach a message of the person's to a form someone else filled.
     */
    private void lend(Out o, Object stream) {
        if (stream == null) return;
        dropped++;
        if (!(stream instanceof Uri) || o.files.size() >= MOST_FILES) return;
        Uri u = (Uri) stream;
        if (!"content".equals(u.getScheme()) || u.getAuthority() == null) return;
        String authority = u.getAuthority().substring(u.getAuthority().lastIndexOf('@') + 1);
        if (authority.equalsIgnoreCase(getPackageName() + ".files")) return;
        o.files.add(u);
        dropped--;
    }

    private void fill(Out o) {
        out = o;
        if (out.account == 0) out.account = wanted;
        to.setText(out.to == null ? "" : out.to);
        cc.setText(out.cc == null ? "" : out.cc);
        bcc.setText(out.bcc == null ? "" : out.bcc);
        subject.setText(out.subject == null ? "" : out.subject);
        body.setText(out.body == null ? "" : out.body);
        if (cc.length() > 0 || bcc.length() > 0) {
            detailed = true;
            more.setVisibility(View.VISIBLE);
        }
        filled = true;
        enable(true);
        snapshot = state();
        for (Uri u : out.files) Mail.hold(this, u);
        loadAccounts();
        loadNames();
        if (kind == SendFlow.HELD) warn(getString(R.string.maybe_sent_why));
    }

    private void warn(String why) {
        warning.setText(why);
        warning.setVisibility(View.VISIBLE);
    }

    private void loadAccounts() {
        load(() -> Mail.accounts(this), all -> {
            accounts = all;
            if (all.isEmpty()) {
                finished = true;
                new Sheet(this, getString(R.string.welcome)).primary(getString(R.string.add_account), () -> {
                    startActivity(new Intent(this, AccountActivity.class));
                }).onClose(this::finish).show();
                return;
            }
            if (chosen() == null) {
                long last = getSharedPreferences("settings", 0).getLong("from", 0);
                out.account = all.get(0).id;
                for (Account a : all) if (a.id == last) out.account = a.id;
                if (wanted != 0) out.account = wanted;
            }
            ready = true;
            from();
            loading(false);
        });
    }

    private Account chosen() {
        for (Account a : accounts) if (a.id == out.account) return a;
        return null;
    }

    private void from() {
        Account a = chosen();
        if (a == null) return;
        fromText.setText(a.address);
        fromText.setCompoundDrawablesRelative(Views.dot(this, a.color, 12), null, null, null);
        fromText.setCompoundDrawablePadding(dp(10));
        from.setContentDescription(getString(R.string.from_account, a.address));
        from.setVisibility(accounts.size() > 1 ? View.VISIBLE : View.GONE);
    }

    private void accountSheet() {
        Sheet s = new Sheet(this, getString(R.string.from));
        for (Account a : accounts) {
            s.option(a.address, a.id == out.account, () -> {
                out.account = a.id;
                from();
            });
        }
        s.show();
    }

    // Attachments

    private void loadNames() {
        List<Uri> all = new ArrayList<>(out.files);
        slow(() -> {
            List<String> found = new ArrayList<>();
            for (Uri u : all) {
                String name = u.getLastPathSegment(), size = "";
                try (Cursor q = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME,
                        OpenableColumns.SIZE}, null, null, null)) {
                    if (q != null && q.moveToFirst()) {
                        if (q.getString(0) != null) name = q.getString(0);
                        if (!q.isNull(1)) size = Views.size(this, q.getLong(1));
                    }
                } catch (RuntimeException e) {
                    Log.w("mail", e.getClass().getSimpleName());
                }
                found.add(Names.safe(name) + "\n" + size);
            }
            return found;
        }, found -> {
            if (!all.equals(out.files)) return;
            names.clear();
            names.addAll(found);
            showFiles();
        });
    }

    private void showFiles() {
        files.removeAllViews();
        files.setVisibility(names.isEmpty() ? View.GONE : View.VISIBLE);
        for (int i = 0; i < names.size(); i++) {
            String[] n = names.get(i).split("\n", 2);
            LinearLayout r = Ui.row(this, R.drawable.ic_file, n[0], n.length > 1 ? n[1] : null, null);
            r.setBackground(Ui.cardShape(this));
            r.setPadding(dp(16), dp(4), dp(4), dp(4));
            int at = i;
            r.addView(Ui.iconButton(this, ar.fran.bloody.R.drawable.b_close, getString(R.string.remove_file, n[0]),
                    false, v -> {
                        Mail.release(Collections.singletonList(out.files.remove(at)));
                        names.remove(at);
                        showFiles();
                    }), dp(48), dp(48));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) l.topMargin = dp(8);
            files.addView(r, l);
        }
    }

    private void pick() {
        if (!ready) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            toast(getString(R.string.no_app));
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null) return;
        ClipData many = data.getClipData();
        if (many != null) {
            for (int i = 0; i < many.getItemCount(); i++) picked(many.getItemAt(i).getUri());
        } else {
            picked(data.getData());
        }
        tellDropped();
        loadNames();
    }

    private void picked(Uri u) {
        if (u == null || out.files.contains(u)) return;
        if (!"content".equals(u.getScheme())) {
            dropped++;
            return;
        }
        out.files.add(u);
        Mail.hold(this, u);
    }

    // Saving and sending

    /** A digest of what would be saved. The account is left out: a change of it alone is not worth a draft. */
    private String state() {
        String all = to.getText() + "\u0000" + cc.getText() + "\u0000" + bcc.getText() + "\u0000" + subject.getText()
                + "\u0000" + body.getText() + "\u0000" + out.files;
        try {
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(all.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void take() {
        out.to = to.getText().toString().trim();
        out.cc = cc.getText().toString().trim();
        out.bcc = bcc.getText().toString().trim();
        out.subject = subject.getText().toString().trim();
        out.body = body.getText().toString();
    }

    private boolean empty() {
        return to.length() == 0 && cc.length() == 0 && bcc.length() == 0 && subject.length() == 0
                && body.getText().toString().trim().isEmpty() && out.files.isEmpty();
    }

    private boolean dirty() {
        return !state().equals(snapshot);
    }

    /** Keeps what is written on the phone; says whether there was something to keep. */
    private boolean keep() {
        if (!ready || finished || !dirty()) return false;
        take();
        if (empty()) {
            if (out.id != 0) Mail.discard(this, out.id);
            out.id = 0;
            return false;
        }
        if (Mail.draft(this, out) <= 0) {
            toast(getString(R.string.error_save));
            return false;
        }
        snapshot = state();
        return true;
    }

    @Override protected void onBack() {
        if (keep()) toast(getString(R.string.draft_saved));
        // It could not be saved: closing would lose it.
        else if (ready && dirty() && !empty()) return;
        finished = true;
        finish();
    }

    @Override protected void onStop() {
        // Leaving by any other way; turning the phone is not leaving.
        if (!isChangingConfigurations()) keep();
        super.onStop();
    }

    private void send(boolean sure) {
        if (!ready) return;
        take();
        String wrong = Mail.problem(this, out);
        problem.setText(wrong);
        problem.setVisibility(wrong == null ? View.GONE : View.VISIBLE);
        if (wrong != null) {
            to.requestFocus();
            return;
        }
        if (!sure && out.subject.isEmpty()) {
            guard(new Sheet(this, getString(R.string.no_subject_ask))
                    .primary(getString(R.string.send_anyway), () -> send(true)));
            return;
        }
        long id = Mail.send(this, out);
        if (id < 0) {
            toast(getString(R.string.error_save));
            return;
        }
        finished = true;
        getSharedPreferences("settings", 0).edit().putLong("from", out.account).apply();
        offer(getString(R.string.sending_now), Mail.UNDO_SEND_MS, s -> {
            if (Mail.unsend(s, id)) draft(s, id);
            else s.toast(s.getString(R.string.already_gone));
        });
        finish();
    }

    private void menu() {
        Sheet s = new Sheet(this, getString(ar.fran.bloody.R.string.b_more));
        if (!detailed) s.row(ar.fran.bloody.R.drawable.b_add, getString(R.string.show_cc_bcc), null, this::detail);
        s.row(R.drawable.ic_drafts, getString(R.string.save_draft), null, this::onBack);
        s.danger(ar.fran.bloody.R.drawable.b_delete, getString(R.string.discard), () -> {
            if (empty() && out.id == 0) {
                finished = true;
                finish();
                return;
            }
            guard(new Sheet(this, getString(R.string.discard_ask)).primary(getString(R.string.discard), () -> {
                if (out.id != 0) Mail.discard(this, out.id);
                finished = true;
                finish();
            }));
        });
        s.show();
    }

    // Turning the phone, or coming back after the system took the screen

    /** More than this does not fit in what the system keeps for a screen: it goes to a file of this app. */
    private static final int MOST_KEPT = 100_000;

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putBoolean("filled", filled);
        if (!filled) {
            if (asked != null) {
                b.putLongArray("asked", new long[]{asked.account, asked.thread, asked.message, asked.draft, asked.how});
            }
            return;
        }
        take();
        b.putLong("id", out.id);
        b.putLong("account", out.account);
        b.putLong("replyTo", out.replyTo);
        b.putBoolean("forward", out.forward);
        b.putString("to", out.to);
        b.putString("cc", out.cc);
        b.putString("bcc", out.bcc);
        b.putString("subject", out.subject);
        if (out.body.length() <= MOST_KEPT) b.putString("body", out.body);
        else b.putString("bodyFile", put(out.body));
        b.putParcelableArrayList("files", new ArrayList<>(out.files));
        b.putString("snapshot", snapshot);
        b.putInt("kind", kind);
        b.putCharSequence("title", title.getText());
        b.putCharSequence("warning", warning.getVisibility() == View.VISIBLE ? warning.getText() : null);
    }

    private File kept(String name) {
        return new File(new File(getFilesDir(), "write"), name);
    }

    private String put(String text) {
        if (bodyFile == null) bodyFile = System.currentTimeMillis() + "-" + System.identityHashCode(this);
        File to = kept(bodyFile);
        to.getParentFile().mkdirs();
        // What a screen that never came back left behind.
        File[] old = to.getParentFile().listFiles();
        if (old != null) {
            for (File f : old) if (System.currentTimeMillis() - f.lastModified() > 30L * 86_400_000) f.delete();
        }
        try (FileOutputStream file = new FileOutputStream(to)) {
            file.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("mail", e.getClass().getSimpleName());
        }
        return bodyFile;
    }

    private void restore(Bundle b) {
        if (!b.getBoolean("filled")) {
            // It was still being prepared: prepared again.
            long[] a = b.getLongArray("asked");
            if (a == null) {
                finish();
                return;
            }
            Request r = new Request();
            r.account = a[0];
            r.thread = a[1];
            r.message = a[2];
            r.draft = a[3];
            r.how = (int) a[4];
            begin(r);
            return;
        }
        Out o = new Out();
        o.id = b.getLong("id");
        o.account = b.getLong("account");
        o.replyTo = b.getLong("replyTo");
        o.forward = b.getBoolean("forward");
        o.to = b.getString("to");
        o.cc = b.getString("cc");
        o.bcc = b.getString("bcc");
        o.subject = b.getString("subject");
        o.body = b.getString("body");
        bodyFile = b.getString("bodyFile");
        if (bodyFile != null) {
            try {
                o.body = new String(Files.readAllBytes(kept(bodyFile).toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                // Without its text nothing is saved over the draft.
                toast(getString(R.string.gone));
                finish();
                return;
            }
        }
        ArrayList<Uri> uris = Build.VERSION.SDK_INT >= 33 ? b.getParcelableArrayList("files", Uri.class)
                : b.getParcelableArrayList("files");
        if (uris != null) o.files.addAll(uris);
        kind = b.getInt("kind", -1);
        title.setText(b.getCharSequence("title"));
        String before = b.getString("snapshot", "");
        CharSequence why = b.getCharSequence("warning");
        loading(true);
        fill(o);
        snapshot = before;
        if (why != null) warn(why.toString());
    }

    @Override protected void onDestroy() {
        if (isFinishing()) {
            Mail.release(out.files);
            if (bodyFile != null) kept(bodyFile).delete();
        }
        super.onDestroy();
    }
}
