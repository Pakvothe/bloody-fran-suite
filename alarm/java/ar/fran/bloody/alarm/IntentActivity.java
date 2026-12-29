package ar.fran.bloody.alarm;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Calendar;

/** "Set an alarm for 7" from the assistant or another app. It has no screen of its own. */
public final class IntentActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) {
            try {
                handle(getIntent());
            } catch (RuntimeException badExtras) {
                android.util.Log.w("alarm", "cannot read the request", badExtras);
            }
        }
        finish();
    }

    private void show(int tab, boolean create) {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_TAB, tab).putExtra(MainActivity.EXTRA_NEW, create));
    }

    private static String label(Intent i) {
        String s = i.getStringExtra(AlarmClock.EXTRA_MESSAGE);
        if (s == null) return "";
        return Store.clean(s.length() > 80 ? s.substring(0, 80) : s);
    }

    private void handle(Intent i) {
        String action = i.getAction();
        boolean quiet = i.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false);
        if (AlarmClock.ACTION_SET_ALARM.equals(action)) {
            int hour = i.getIntExtra(AlarmClock.EXTRA_HOUR, -1), minutes = i.getIntExtra(AlarmClock.EXTRA_MINUTES, 0);
            if (hour < 0 || hour > 23 || minutes < 0 || minutes > 59) show(MainActivity.ALARMS, true);
            else setAlarm(i, hour * 60 + minutes, quiet);
        } else if (AlarmClock.ACTION_SET_TIMER.equals(action)) {
            int seconds = i.getIntExtra(AlarmClock.EXTRA_LENGTH, 0);
            Store s = Store.get(this);
            if (seconds > 0 && seconds <= 86400 && s.timers.size() < Store.MAX_TIMERS) {
                Store.Timer t = new Store.Timer();
                t.id = s.newTimerId();
                t.total = t.left = Math.max(TimerScreen.SHORTEST, seconds) * 1000L;
                t.label = label(i);
                s.timers.add(0, t);
                Clockwork.start(this, t);
                Toast.makeText(this, getString(R.string.timer_of, Core.countdown(t.total)), Toast.LENGTH_SHORT).show();
                if (!quiet) show(MainActivity.TIMERS, false);
                MainActivity.refreshIfOpen();
            } else {
                show(MainActivity.TIMERS, false);
            }
        } else if (AlarmClock.ACTION_SHOW_TIMERS.equals(action)) {
            show(MainActivity.TIMERS, false);
        } else {
            show(MainActivity.ALARMS, false);
        }
    }

    private void setAlarm(Intent i, int minute, boolean quiet) {
        int mask = 0;
        ArrayList<Integer> days = i.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS);
        if (days != null) {
            for (Integer d : days) {
                // Calendar counts from Sunday, our bit 0 is Monday.
                if (d != null && d >= Calendar.SUNDAY && d <= Calendar.SATURDAY) mask |= 1 << (d + 5) % 7;
            }
        }
        String label = label(i);
        Store s = Store.get(this);
        Store.Alarm alarm = null;
        // Asking twice for the same alarm switches it on instead of piling up copies.
        for (Store.Alarm a : s.alarms) if (a.minute == minute && a.mask == mask && a.label.equals(label)) alarm = a;
        if (alarm == null) {
            if (s.alarms.size() >= Store.MAX_ALARMS) {
                show(MainActivity.ALARMS, false);
                return;
            }
            alarm = new Store.Alarm();
            alarm.id = s.newAlarmId();
            alarm.minute = minute;
            alarm.mask = mask;
            alarm.label = label;
            alarm.vibrate = i.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, true);
            String tone = i.getStringExtra(AlarmClock.EXTRA_RINGTONE);
            if (tone != null) {
                alarm.ringtone = tone.equals(AlarmClock.VALUE_RINGTONE_SILENT) ? Store.SILENT : Store.clean(tone);
            }
            s.alarms.add(alarm);
        }
        alarm.enabled = true;
        Clockwork.set(this, alarm);
        Toast.makeText(this, AlarmsScreen.time(this, minute) + " · " + AlarmsScreen.until(this, alarm.at),
                Toast.LENGTH_LONG).show();
        if (!quiet) show(MainActivity.ALARMS, false);
        MainActivity.refreshIfOpen();
    }
}
