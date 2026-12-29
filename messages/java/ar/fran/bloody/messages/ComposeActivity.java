package ar.fran.bloody.messages;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import java.util.ArrayList;
import java.util.List;

/**
 * The door for other apps: `sms:` links and shares. It only reads what they ask and opens the right screen with the
 * text written in; nothing is ever sent from here.
 */
public final class ComposeActivity extends Activity {
    /** The numbers of "sms:555,556?body=x". */
    static List<String> recipients(String address) {
        List<String> all = new ArrayList<>();
        if (address == null) return all;
        int q = address.indexOf('?');
        for (String a : (q < 0 ? address : address.substring(0, q)).split("[,;]")) {
            if (!a.trim().isEmpty() && all.size() < 100) all.add(a.trim());
        }
        return all;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        try {
            if (saved == null) forward(getIntent());
        } catch (RuntimeException e) {
            // Whatever another app put in the intent must not break this one.
            android.util.Log.w("messages", "compose", e);
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
    }

    private void forward(Intent in) {
        List<String> to = new ArrayList<>();
        String text = null;
        ArrayList<Uri> attachments = new ArrayList<>();
        Uri data = in.getData();
        if (data != null) {
            String rest = data.getEncodedSchemeSpecificPart();
            int q = rest.indexOf('?');
            to = recipients(Uri.decode(q < 0 ? rest : rest.substring(0, q)));
            if (q >= 0) {
                for (String pair : rest.substring(q + 1).split("&")) {
                    if (pair.startsWith("body=")) text = Uri.decode(pair.substring(5));
                }
            }
        }
        if (text == null) text = in.getStringExtra("sms_body");
        if (text == null) {
            CharSequence extra = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (extra != null) text = extra.toString();
        }
        String address = in.getStringExtra("address");
        if (to.isEmpty() && address != null) to = recipients(address);
        if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Parcelable> all = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (all != null) for (Parcelable p : all) if (p instanceof Uri && attachments.size() < 10) attachments.add((Uri) p);
        } else if (in.getParcelableExtra(Intent.EXTRA_STREAM) instanceof Uri) {
            attachments.add(in.getParcelableExtra(Intent.EXTRA_STREAM));
        }
        // Our own files are not for others to make us send.
        attachments.removeIf(u -> !"content".equals(u.getScheme()) || u.getAuthority() == null
                || u.getAuthority().startsWith(getPackageName()) || u.getAuthority().matches("(\\d+@)?(sms|mms|mms-sms)"));
        Intent next = new Intent(this, to.isEmpty() ? NewActivity.class : ThreadActivity.class)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!to.isEmpty()) next.putExtra(ThreadActivity.TO, to.toArray(new String[0]));
        if (text != null) next.putExtra(ThreadActivity.TEXT, text);
        if (!attachments.isEmpty()) {
            next.putParcelableArrayListExtra(ThreadActivity.ATTACHMENTS, attachments);
            // The permission to read them travels with the clip data.
            android.content.ClipData clip = android.content.ClipData.newRawUri("", attachments.get(0));
            for (int i = 1; i < attachments.size(); i++) clip.addItem(new android.content.ClipData.Item(attachments.get(i)));
            next.setClipData(clip);
        }
        startActivity(next);
    }
}
