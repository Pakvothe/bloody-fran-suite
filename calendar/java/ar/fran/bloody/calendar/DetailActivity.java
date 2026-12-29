package ar.fran.bloody.calendar;

import android.Manifest;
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
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** One occurrence of an event, as a sheet over whatever opened it, with what can be done with it. */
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
    private Sheet sheet, question;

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
        if (id < 0) finish();
        else if (!Store.canRead(this)) requestPermissions(new String[] {Manifest.permission.READ_CALENDAR}, 1);
    }

    @Override protected void onStart() {
        super.onStart();
        load();
    }

    @Override protected void onDestroy() {
        hide();
        if (question != null) question.dismiss();
        super.onDestroy();
    }

    /** Takes the sheet away without that meaning the person closed it. */
    private void hide() {
        if (sheet == null) return;
        sheet.onClose(() -> {}).dismiss();
        sheet = null;
    }

    private void load() {
        if (id < 0 || !Store.canRead(this)) return;
        Context app = getApplicationContext();
        long event = id;
        // Nothing but the sheet is visible here, so a failure has to close the screen too.
        Io.load(this, () -> {
            try {
                return read(app, event);
            } catch (RuntimeException e) {
                Log.w("calendar", e);
                return null;
            }
        }, d -> {
            if (d == null) {
                Toast.makeText(this, R.string.gone, Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            data = d;
            // A single event may have been edited since it was listed.
            if (begin < 0 || !d.event.repeats()) {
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
        hide();
        Store.Details e = data.event;
        Sheet s = sheet = new Sheet(this, e.title.isEmpty() ? getString(R.string.no_title) : e.title);
        when(s, e);
        if (data.link != null && !data.link.isEmpty()) {
            s.view(Ui.primary(this, getString(R.string.join), v -> open(Uri.parse(data.link))));
        }
        LinearLayout facts = Form.card(this);
        if (!e.location.isEmpty()) {
            Form.into(facts, Ui.row(this, R.drawable.ic_place, e.location, null, v -> open(e.location.startsWith("https://")
                    ? Uri.parse(e.location) : Uri.parse("geo:0,0?q=" + Uri.encode(e.location)))));
        }
        for (int[] r : data.reminders) {
            Form.into(facts, Ui.row(this, R.drawable.ic_bell, Reminders.describe(this, r[0], e.allDay), null, null));
        }
        if (data.calendar != null) Form.into(facts, Form.calendarRow(this, e.color, data.calendar.name, null, null));
        if (facts.getChildCount() > 0) s.view(facts);
        if (!e.description.isEmpty()) description(s, e.description);
        guests(s);
        if (writable()) {
            LinearLayout actions = Form.card(this);
            Form.into(actions, Ui.row(this, R.drawable.b_edit, getString(R.string.edit), null, v -> write(this::edit)));
            LinearLayout delete = Form.into(actions, Ui.row(this, R.drawable.b_delete, getString(R.string.delete), null,
                    v -> write(this::askDelete)));
            ((android.widget.ImageView) delete.getChildAt(0)).setImageDrawable(Ui.icon(this, R.drawable.b_delete, R.color.danger, 24));
            ((TextView) ((LinearLayout) delete.getChildAt(1)).getChildAt(0)).setTextColor(getColor(R.color.danger));
            s.view(actions);
        }
        s.onClose(this::finish).show();
    }

    /** The hours lead; an event of one day says its date above them. */
    private void when(Sheet s, Store.Details e) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        Event at = new Event(0, 0, begin, end, e.allDay, "", "", 0, 0, java.time.ZoneId.systemDefault());
        if (!e.allDay && at.startDay == at.endDay) {
            box.addView(Ui.detail(this, Fmt.date(at.startDay)));
            TextView hours = Ui.figure(this, Fmt.time(this, at.startMinute)
                    + (at.end == begin ? "" : " – " + Fmt.time(this, at.endMinute)), 28);
            hours.setMaxLines(2);
            box.addView(hours);
        } else {
            TextView t = Ui.body(this, Fmt.when(this, begin, end, e.allDay));
            t.setTypeface(Ui.strong(this));
            box.addView(t);
        }
        if (!e.allDay && e.zone != null && !Writer.zoneOf(e.zone).getRules().equals(java.time.ZoneId.systemDefault().getRules())) {
            box.addView(Ui.detail(this, getString(R.string.in_zone, e.zone.replace('_', ' '))));
        }
        if (e.repeats()) box.addView(Ui.detail(this, Repeat.describe(this, e.rrule, begin, e.allDay)));
        s.view(box);
    }

    private void description(Sheet s, String text) {
        // Servers send HTML in this field.
        CharSequence body = text.matches("(?s).*<(a|br|p|b|i|ul|ol|li|div|span)[ />].*")
                ? android.text.Html.fromHtml(text, android.text.Html.FROM_HTML_MODE_COMPACT) : text;
        TextView t = Form.padded(Ui.text(this, body, 15, R.color.text_dim));
        t.setLinkTextColor(getColor(R.color.accent));
        if (body instanceof String) Linkify.addLinks(t, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES | Linkify.PHONE_NUMBERS);
        t.setTextIsSelectable(true);
        t.setMovementMethod(LinkMovementMethod.getInstance());
        LinearLayout card = Form.card(this);
        card.addView(t);
        s.view(card);
    }

    private void guests(Sheet s) {
        if (data.guests.isEmpty()) return;
        Store.Guest self = null;
        for (Store.Guest g : data.guests) {
            if (data.calendar != null && g.email.equalsIgnoreCase(data.calendar.owner)) self = g;
        }
        if (self != null && self.relationship != Attendees.RELATIONSHIP_ORGANIZER && writable()) {
            s.view(Ui.label(this, getString(R.string.going)));
            int[] answers = {Attendees.ATTENDEE_STATUS_ACCEPTED, Attendees.ATTENDEE_STATUS_TENTATIVE,
                    Attendees.ATTENDEE_STATUS_DECLINED};
            Store.Guest me = self;
            int chosen = -1;
            for (int i = 0; i < answers.length; i++) if (me.status == answers[i]) chosen = i;
            s.view(Ui.segments(this, new CharSequence[] {getString(R.string.yes), getString(R.string.maybe),
                    getString(R.string.no)}, chosen, i -> write(() -> answer(me, answers[i]))));
        }
        s.view(Ui.label(this, getString(R.string.guests)));
        LinearLayout card = Form.card(this);
        for (Store.Guest g : data.guests) {
            String name = g.name.isEmpty() ? g.email : g.name;
            int answer = g.status == Attendees.ATTENDEE_STATUS_ACCEPTED ? R.string.accepted
                    : g.status == Attendees.ATTENDEE_STATUS_DECLINED ? R.string.declined
                    : g.status == Attendees.ATTENDEE_STATUS_TENTATIVE ? R.string.tentative : R.string.no_answer;
            String state = getString(answer);
            if (g.relationship == Attendees.RELATIONSHIP_ORGANIZER) state += " · " + getString(R.string.organizer);
            Form.into(card, Ui.row(this, 0, name, state, null));
        }
        s.view(card);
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
            Toast.makeText(this, code == 1 ? R.string.need_access : R.string.need_write, Toast.LENGTH_LONG).show();
            if (code == 1) finish();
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
            question = new Sheet(this, getString(R.string.delete_ask))
                    .danger(R.drawable.b_delete, getString(R.string.delete), () -> delete(Writer.ALL));
            question.show();
            return;
        }
        List<Integer> scopes = new ArrayList<>();
        List<Integer> names = new ArrayList<>();
        if (data.single) {
            scopes.add(Writer.ONE);
            names.add(R.string.only_this);
        }
        if (e.rrule != null && begin > e.dtstart) {
            scopes.add(Writer.FOLLOWING);
            names.add(R.string.this_and_following);
        }
        scopes.add(Writer.ALL);
        names.add(R.string.all_events);
        question = new Sheet(this, getString(R.string.delete_ask_repeat));
        for (int i = 0; i < scopes.size(); i++) {
            int scope = scopes.get(i);
            question.danger(R.drawable.b_delete, getString(names.get(i)), () -> delete(scope));
        }
        question.show();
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
        question = new Sheet(this, getString(R.string.going))
                .row(0, getString(R.string.only_this), null, () -> send(me, status, true))
                .row(0, getString(R.string.all_events), null, () -> send(me, status, false));
        question.show();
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
