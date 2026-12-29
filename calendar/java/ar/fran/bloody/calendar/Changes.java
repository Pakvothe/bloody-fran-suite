package ar.fran.bloody.calendar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The calendar, the clock or the time zone changed. Enabled only while there is a widget. */
public final class Changes extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        Widget.refreshSoon(c);
    }
}
