package ar.fran.bloody.phone;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** ACTION_CALL: places the call and goes away. Anything doubtful is only written on the keypad. */
public final class CallNow extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Uri u = getIntent().getData();
        String number = u != null && "tel".equals(u.getScheme()) ? u.getSchemeSpecificPart() : null;
        // Once: a rotation or a return from recents must not call again.
        if (saved == null && number != null && (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            if (Dial.isEmergency(this, number) || Dial.isDefault(this) && !Rules.isCode(number)
                    && Dial.has(this, android.Manifest.permission.CALL_PHONE)) {
                Dial.call(this, number);
            } else {
                startActivity(new Intent(Intent.ACTION_DIAL, u, this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        }
        finish();
    }
}
