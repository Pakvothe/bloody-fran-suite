package ar.fran.bloody.files;

import android.content.Context;
import java.io.IOException;
import java.text.DecimalFormatSymbols;
import java.text.DateFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Sizes and dates as text. Blood does the arithmetic; month names come from the phone's language. */
final class Format {
    private Format() {}

    private static long local(long seconds) {
        return seconds + TimeZone.getDefault().getOffset(seconds * 1000) / 1000;
    }

    private static Core.Request request() {
        char separator = DecimalFormatSymbols.getInstance().getDecimalSeparator();
        return new Core.Request((separator == ',' ? "," : ".") + local(System.currentTimeMillis() / 1000));
    }

    /** Fills {@code sub} of every file row: `1.5 MB · 3 Mar 2025`. Called off the main thread, once per listing. */
    static void describe(Context c, List<Row> rows) throws IOException {
        Core.Request r = request();
        for (Row row : rows)
            if (!row.header) r.add((row.dir && row.size == 0 ? "" : Long.toString(row.size)) + ":" + local(row.time));
        String[] months = DateFormatSymbols.getInstance(Locale.getDefault()).getShortMonths();
        boolean h24 = android.text.format.DateFormat.is24HourFormat(c);
        String[] answers = r.run(Core.DESCRIBE).split("/");
        int i = 0;
        for (Row row : rows) {
            if (row.header) continue;
            String[] a = answers[i++].split(";", 2);
            String[] p = a[1].split(",");
            int hour = Integer.parseInt(p[4]), minute = Integer.parseInt(p[5]);
            String date;
            if (p[0].equals("t")) {
                date = h24 ? String.format(Locale.getDefault(), "%02d:%02d", hour, minute)
                        : String.format(Locale.getDefault(), "%d:%02d %s", (hour + 11) % 12 + 1, minute, hour < 12 ? "a.m." : "p.m.");
            } else {
                date = p[3] + " " + months[Integer.parseInt(p[2]) - 1] + (p[0].equals("o") ? " " + p[1] : "");
            }
            row.sub = a[0].isEmpty() ? date : a[0] + " · " + date;
        }
    }

    static String size(long size) {
        try {
            String a = request().add(size + ":0").run(Core.DESCRIBE);
            return a.substring(0, a.indexOf(';'));
        } catch (IOException e) {
            return size + " B";
        }
    }
}
