package ar.fran.bloody.phone;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.provider.BlockedNumberContract;
import android.provider.BlockedNumberContract.BlockedNumbers;
import android.telephony.PhoneNumberUtils;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;
import java.util.ArrayList;
import java.util.List;

/** The system's list of blocked numbers. The system itself turns their calls away, so nothing of ours runs. */
final class Blocked {
    private Blocked() {}

    /** Only the phone app may use the list, and not every user of the device. */
    static boolean available(Context c) {
        try {
            return Dial.isDefault(c) && BlockedNumberContract.canCurrentUserBlockNumbers(c);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean is(Context c, String number) {
        try {
            return BlockedNumberContract.isBlocked(c, number);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Blocks what was picked, plus its international form when the system can tell it. */
    static boolean add(Context c, String number) {
        try {
            ContentValues v = new ContentValues();
            v.put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number);
            String e164 = PhoneNumberUtils.formatNumberToE164(number, Numbers.country(c));
            if (e164 != null) v.put(BlockedNumbers.COLUMN_E164_NUMBER, e164);
            return c.getContentResolver().insert(BlockedNumbers.CONTENT_URI, v) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean remove(Context c, String number) {
        try {
            return BlockedNumberContract.unblock(c, number) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static List<String> all(Context c) {
        List<String> list = new ArrayList<>();
        try (Cursor r = c.getContentResolver().query(BlockedNumbers.CONTENT_URI,
                new String[] {BlockedNumbers.COLUMN_ORIGINAL_NUMBER}, null, null, null)) {
            while (r != null && r.moveToNext()) if (r.getString(0) != null) list.add(r.getString(0));
        } catch (RuntimeException ignored) { /* shown as empty */ }
        return list;
    }

    private static void failed(Context c) {
        Toast.makeText(c, R.string.block_failed, Toast.LENGTH_LONG).show();
    }

    static void askBlock(MainActivity a, String number) {
        a.show(new Sheet(a, a.getString(R.string.block)).text(Numbers.format(number, Numbers.country(a)) + "\n\n"
                + a.getString(R.string.block_ask)).primary(a.getString(R.string.block_add), () -> {
            if (!add(a, number)) failed(a);
        }));
    }

    static void askUnblock(MainActivity a, String number, Runnable after) {
        a.show(new Sheet(a, a.getString(R.string.unblock)).text(Numbers.format(number, Numbers.country(a)) + "\n\n"
                + a.getString(R.string.unblock_ask)).primary(a.getString(R.string.unblock), () -> {
            if (!remove(a, number)) failed(a);
            after.run();
        }));
    }

    static void list(MainActivity a) {
        Sheet s = new Sheet(a, a.getString(R.string.blocked_numbers));
        List<String> numbers = all(a);
        if (numbers.isEmpty()) s.text(a.getString(R.string.blocked_none));
        String country = numbers.isEmpty() ? "" : Numbers.country(a);
        for (String n : numbers) {
            LinearLayout r = Ui.row(a, R.drawable.ic_block, Numbers.format(n, country), null, null);
            r.addView(Ui.iconButton(a, R.drawable.b_close, a.getString(R.string.unblock), true,
                    v -> askUnblock(a, n, () -> list(a))));
            s.item(r);
        }
        EditText field = Ui.field(new EditText(a));
        field.setInputType(InputType.TYPE_CLASS_PHONE);
        field.setHint(R.string.number_hint);
        field.setSingleLine();
        s.view(field).primary(a.getString(R.string.block_add), () -> {
            String n = field.getText().toString().trim();
            if (n.isEmpty()) return;
            if (!add(a, n)) failed(a);
            list(a);
        });
        a.show(s);
    }
}
