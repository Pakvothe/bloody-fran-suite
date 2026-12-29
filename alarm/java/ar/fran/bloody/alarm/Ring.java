package ar.fran.bloody.alarm;

import android.content.Context;
import android.content.Intent;

/** One thing that is ringing. It travels in the intent, so it rings even if the alarm is edited meanwhile. */
final class Ring {
    final boolean timer;
    final int id, snooze;
    final String label, tone;
    final boolean vibrate, gradual;

    Ring(Store.Alarm a) {
        timer = false;
        id = a.id;
        snooze = a.snooze;
        label = a.label;
        tone = a.ringtone;
        vibrate = a.vibrate;
        gradual = a.gradual;
    }

    Ring(Context c, Store.Timer t) {
        timer = true;
        id = t.id;
        snooze = 1;
        label = t.label.isEmpty() ? c.getString(R.string.timer_of, Core.countdown(t.total)) : t.label;
        tone = "";
        vibrate = true;
        gradual = false;
    }

    Ring(Intent i) {
        timer = i.getBooleanExtra("timer", false);
        id = i.getIntExtra("id", 0);
        snooze = i.getIntExtra("snooze", 10);
        String l = i.getStringExtra("label"), t = i.getStringExtra("tone");
        label = l == null ? "" : l;
        tone = t == null ? "" : t;
        vibrate = i.getBooleanExtra("vibrate", true);
        gradual = i.getBooleanExtra("gradual", false);
    }

    Intent put(Intent i) {
        return i.putExtra("timer", timer).putExtra("id", id).putExtra("snooze", snooze).putExtra("label", label)
                .putExtra("tone", tone).putExtra("vibrate", vibrate).putExtra("gradual", gradual);
    }
}
