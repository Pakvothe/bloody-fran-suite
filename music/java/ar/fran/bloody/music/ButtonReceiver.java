package ar.fran.bloody.music;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.view.KeyEvent;

/** The play button of headphones or of a car when the player is no longer alive: it goes on where it was. */
public final class ButtonReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        if (!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
        KeyEvent e = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (e == null || e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0) return;
        int k = e.getKeyCode();
        if (k != KeyEvent.KEYCODE_MEDIA_PLAY && k != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && k != KeyEvent.KEYCODE_HEADSETHOOK) return;
        try {
            c.startForegroundService(new Intent(c, PlaybackService.class).setAction(PlaybackService.PLAY));
        } catch (RuntimeException refused) {
            Log.w("music", "cannot start from a button", refused);
        }
    }
}
