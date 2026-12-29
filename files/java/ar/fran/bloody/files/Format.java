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

    private static Core.Request request(Context c) {
        String header = (DecimalFormatSymbols.getInstance().getDecimalSeparator() == ',' ? "," : ".")
                + (c == null || android.text.format.DateFormat.is24HourFormat(c) ? "1" : "0")
                + local(System.currentTimeMillis() / 1000);
        Core.Request r = new Core.Request(header);
        String[] months = DateFormatSymbols.getInstance(Locale.getDefault()).getShortMonths();
        for (int i = 0; i < 12; i++) r.add(months[i].replace('/', ' '));
        return r;
    }

    /** Fills {@code sub} of every file row: `1.5 MB · 3 Mar 2025`. Called off the main thread, once per listing. */
    static void describe(Context c, List<Row> rows) throws IOException {
        Core.Request r = request(c);
        int files = 0;
        for (Row row : rows) {
            if (row.header) continue;
            r.add((row.dir && row.size == 0 ? "" : Long.toString(row.size)) + ":" + local(row.time));
            files++;
        }
        if (files == 0) return;
        String[] lines = r.run(Core.DESCRIBE).split("/");
        int i = 0;
        for (Row row : rows) if (!row.header) row.sub = lines[i++];
    }

    static String size(long size) {
        try {
            String line = request(null).add(size + ":0").run(Core.DESCRIBE);
            return line.substring(0, line.indexOf(" · "));
        } catch (IOException e) {
            return size + " B";
        }
    }
}
