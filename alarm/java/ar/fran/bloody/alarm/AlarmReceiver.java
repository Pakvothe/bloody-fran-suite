package ar.fran.bloody.alarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/** Alarms going off, buttons of notifications, and the system events after which alarms must be put back. */
public final class AlarmReceiver extends BroadcastReceiver {
    static final String DISMISS_SNOOZE = "ar.fran.bloody.alarm.DISMISS_SNOOZE",
            TIMER_PAUSE = "ar.fran.bloody.alarm.TIMER_PAUSE", TIMER_ADD = "ar.fran.bloody.alarm.TIMER_ADD",
            WATCH_STOP = "ar.fran.bloody.alarm.WATCH_STOP";

    /** Keeps the processor on from the alarm until the service holds its own lock. */
    private static PowerManager.WakeLock bridge;

    static void releaseBridge() {
        if (bridge != null && bridge.isHeld()) bridge.release();
    }

    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        int id = intent.getIntExtra(Clockwork.EXTRA_ID, 0);
        switch (action) {
            case Clockwork.RING_ALARM: {
                hold(c);
                Store.Alarm a = Clockwork.fire(c, id, intent.getLongExtra(Clockwork.EXTRA_DUE, 0));
                if (a == null) releaseBridge();
                else RingService.ring(c, new Ring(a));
                break;
            }
            case Clockwork.RING_TIMER: {
                hold(c);
                Store.Timer t = Clockwork.fireTimer(c, id);
                if (t == null) releaseBridge();
                else RingService.ring(c, new Ring(c, t));
                break;
            }
            case DISMISS_SNOOZE:
                Clockwork.cancelSnooze(c, id);
                break;
            case TIMER_PAUSE:
            case TIMER_ADD: {
                Store.Timer t = Store.get(c).timer(id);
                if (t == null) Notes.cancelTimer(c, id);
                else if (action.equals(TIMER_PAUSE)) Clockwork.pause(c, t);
                else Clockwork.addMinute(c, t);
                break;
            }
            case WATCH_STOP:
                if (Store.get(c).watch.running) Clockwork.toggleWatch(c);
                else Notes.stopwatch(c);
                break;
            // Boot, update, time or zone changes, and the exact alarm permission.
            default:
                Clockwork.rescheduleAll(c);
                break;
        }
        MainActivity.refreshIfOpen();
    }

    private static void hold(Context c) {
        if (bridge == null) {
            bridge = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bloody:alarm");
            bridge.setReferenceCounted(false);
        }
        bridge.acquire(60_000);
    }
}
