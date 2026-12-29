package ar.fran.bloody.calendar;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Attendees;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** One occurrence of an event, with what can be done with it. */
public final class DetailActivity extends BloodyActivity {
    private static final class Data {
        Store.Details event;
        Store.Calendar calendar;
        List<Store.Guest> guests;
        List<int[]> reminders;
        String link;
        boolean single;
    }

    private long id, begin, end;
    private Data data;
    private Runnable afterPermission;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Uri u = getIntent().getData();
        try {
            id = ContentUris.parseId(u);
        } catch (RuntimeException e) {
            id = -1;
        }
        begin = getIntent().getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1);
        end = getIntent().getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1);
        draw();
        if (id < 0) finish();
        else if (!Store.canRead(this)) requestPermissions(new String[] {Manifest.permission.READ_CALENDAR}, 1);
    }

    @Override protected void onStart() {
        super.onStart();
        load();
    }

    private void load() {
        if (id < 0 || !Store.canRead(this)) return;
        Context app = getApplicationContext();
        Io.load(this, () -> read(app, id), d -> {
            if (d == null) {
                Toast.makeText(this, R.string.gone, Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            data = d;
            if (begin < 0) {
                begin = d.event.dtstart;
                end = begin + d.event.length();
            } else if (!d.event.repeats()) {
                // It may have been edited since it was listed.
                begin = d.event.dtstart;
                end = begin + d.event.length();
            }
            draw();
        });
    }

    private static Data read(Context c, long id) {
        Data d = new Data();
        d.event = Store.details(c, id);
        if (d.event == null || d.event.status == CalendarContract.Events.STATUS_CANCELED) return null;
        d.calendar = Store.calendar(c, d.event.calendarId);
        d.guests = Store.guests(c, id);
        d.reminders = Store.reminders(c, id);
        d.link = Core.call(Core.VIDEO_LINK, d.event.location + "\n" + d.event.description + "\n" + Store.extended(c, id));
        d.single = Writer.canChangeOne(c, d.event);
        return d;
    }

    private boolean writable() {
        return data.calendar != null && data.calendar.writable();
    }

    private void draw() {
        Form f = new Form(this, "");
        if (data == null) {
            f.show(this::setScreen);
            return;
        }
        Store.Details e = data.event;
        if (writable()) {
            f.bar.addView(f.icon(R.drawable.ic_edit, R.string.edit, v -> write(this::edit)));
            f.bar.addView(f.icon(R.drawable.ic_delete, R.string.delete, v -> write(this::askDelete)));
        }
        TextView title = f.text(e.title.isEmpty() ? getString(R.string.no_title) : e.title, 24, R.color.text);
        title.setTextIsSelectable(true);
        String when = Fmt.when(this, begin, end, e.allDay);
        if (!e.allDay && e.zone != null && !Writer.zoneOf(e.zone).getRules().equals(java.time.ZoneId.systemDefault().getRules())) {
            when += "\n" + getString(R.string.in_zone, e.zone.replace('_', ' '));
        }
        f.text(when, 16, R.color.text);
        if (e.repeats()) f.text(Repeat.describe(this, e.rrule, begin, e.allDay), 14, R.color.text_dim);
        if (data.link != null && !data.link.isEmpty()) {
            TextView join = Form.action(this, R.string.join, true, v -> open(Uri.parse(data.link)));
            f.column.addView(join, new LinearLayout.LayoutParams(-1, -2));
        }
        if (!e.location.isEmpty()) {
            f.label(R.string.place);
            f.field(e.location, v -> open(e.location.startsWith("https://") ? Uri.parse(e.location)
                    : Uri.parse("geo:0,0?q=" + Uri.encode(e.location))));
        }
        if (!e.description.isEmpty()) {
            f.label(R.string.description);
            // Servers send HTML in this field.
            CharSequence body = e.description.matches("(?s).*<(a|br|p|b|i|ul|ol|li|div|span)[ />].*")
                    ? android.text.Html.fromHtml(e.description, android.text.Html.FROM_HTML_MODE_COMPACT) : e.description;
            TextView t = f.text(body, 15, R.color.text);
            t.setLinkTextColor(getColor(R.color.accent));
            if (body instanceof String) Linkify.addLinks(t, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES | Linkify.PHONE_NUMBERS);
            t.setTextIsSelectable(true);
            t.setMovementMethod(LinkMovementMethod.getInstance());
        }
        if (!data.reminders.isEmpty()) {
            f.label(R.string.reminders);
            for (int[] r : data.reminders) f.text(Reminders.describe(this, r[0], e.allDay), 15, R.color.text);
        }
        if (data.calendar != null) {
            f.label(R.string.calendar);
            TextView t = f.text("● " + data.calendar.name, 15, R.color.text);
            android.text.SpannableString s = new android.text.SpannableString(t.getText());
            s.setSpan(new android.text.style.ForegroundColorSpan(e.color), 0, 1, 0);
            t.setText(s);
        }
        guests(f);
        f.show(this::setScreen);
    }

    private void guests(Form f) {
        if (data.guests.isEmpty()) return;
        Store.Guest self = null;
        for (Store.Guest g : data.guests) {
            if (data.calendar != null && g.email.equalsIgnoreCase(data.calendar.owner)) self = g;
        }
        if (self != null && self.relationship != Attendees.RELATIONSHIP_ORGANIZER && writable()) {
            f.label(R.string.going);
            LinearLayout row = new LinearLayout(this);
            int[][] answers = {{R.string.yes, Attendees.ATTENDEE_STATUS_ACCEPTED},
                    {R.string.maybe, Attendees.ATTENDEE_STATUS_TENTATIVE}, {R.string.no, Attendees.ATTENDEE_STATUS_DECLINED}};
            Store.Guest me = self;
            for (int[] a : answers) {
                TextView t = Form.action(this, a[0], me.status == a[1], v -> write(() -> answer(me, a[1])));
                t.setSelected(me.status == a[1]);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
                p.setMarginEnd(Ui.dp(this, 6));
                row.addView(t, p);
            }
            f.column.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        f.label(R.string.guests);
        for (Store.Guest g : data.guests) {
            String name = g.name.isEmpty() ? g.email : g.name;
            if (g.relationship == Attendees.RELATIONSHIP_ORGANIZER) name += " · " + getString(R.string.organizer);
            int answer = g.status == Attendees.ATTENDEE_STATUS_ACCEPTED ? R.string.accepted
                    : g.status == Attendees.ATTENDEE_STATUS_DECLINED ? R.string.declined
                    : g.status == Attendees.ATTENDEE_STATUS_TENTATIVE ? R.string.tentative : R.string.no_answer;
            f.text(name + "\n" + getString(answer), 14, R.color.text);
        }
    }

    private void open(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (ActivityNotFoundException | SecurityException e) {
            Ui.copy(this, u.toString());
        }
    }

    /** Asks for writing when something is first changed. */
    private void write(Runnable then) {
        if (Store.canWrite(this)) {
            then.run();
        } else {
            afterPermission = then;
            requestPermissions(new String[] {Manifest.permission.WRITE_CALENDAR}, 2);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (results.length == 0) return;
        if (results[0] != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, R.string.need_write, Toast.LENGTH_LONG).show();
        } else if (code == 1) {
            load();
        } else if (afterPermission != null) {
            afterPermission.run();
        }
    }

    private void edit() {
        startActivity(new Intent(this, EditActivity.class).setAction(Intent.ACTION_EDIT)
                .setData(getIntent().getData())
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end));
        // The occurrence may get another row or time.
        finish();
    }

    private void askDelete() {
        Store.Details e = data.event;
        if (!e.repeats() || e.hasOriginal) {
            new AlertDialog.Builder(this).setMessage(R.string.delete_ask)
                    .setPositiveButton(R.string.delete, (d, w) -> delete(Writer.ALL))
                    .setNegativeButton(R.string.cancel, null).show();
            return;
        }
        List<Integer> scopes = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (data.single) {
            scopes.add(Writer.ONE);
            names.add(getString(R.string.only_this));
        }
        if (e.rrule != null && begin > e.dtstart) {
            scopes.add(Writer.FOLLOWING);
            names.add(getString(R.string.this_and_following));
        }
        scopes.add(Writer.ALL);
        names.add(getString(R.string.all_events));
        new AlertDialog.Builder(this).setTitle(R.string.delete_ask_repeat)
                .setItems(names.toArray(new String[0]), (d, w) -> delete(scopes.get(w)))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void delete(int scope) {
        Context app = getApplicationContext();
        Store.Details e = data.event;
        long at = begin;
        Io.load(this, () -> {
            Writer.delete(app, e, at, scope);
            return true;
        }, ok -> finish());
    }

    private void answer(Store.Guest me, int status) {
        Store.Details e = data.event;
        if (!e.repeats() || !data.single) {
            send(me, status, false);
            return;
        }
        String[] names = {getString(R.string.only_this), getString(R.string.all_events)};
        new AlertDialog.Builder(this).setItems(names, (d, w) -> send(me, status, w == 0))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void send(Store.Guest me, int status, boolean onlyThis) {
        Context app = getApplicationContext();
        Store.Details e = data.event;
        long at = begin;
        Io.load(this, () -> {
            Writer.answer(app, e, at, me.id, status, onlyThis);
            return true;
        }, ok -> {
            // The one occurrence now is an event of its own.
            if (onlyThis) finish();
            else load();
        });
    }
}
