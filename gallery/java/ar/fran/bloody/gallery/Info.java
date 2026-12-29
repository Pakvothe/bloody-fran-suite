package ar.fran.bloody.gallery;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** The details of one photo or video. The place is only read when asked for. */
final class Info {
    static final int REQUEST_PLACE = 50;
    private final Activity activity;
    private Media waiting;

    Info(Activity a) {
        activity = a;
    }

    private static String column(Cursor c, String name) {
        int i = c.getColumnIndex(name);
        return i < 0 || c.isNull(i) ? null : c.getString(i);
    }

    private static long number(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** What the sheet shows: rows of label and value, and the two numbers that lead. */
    private static final class Facts {
        final List<String[]> rows = new ArrayList<>();
        String size, resolution;
    }

    /** The query and the camera data are read off the main thread. */
    void show(Media m) {
        new Thread(() -> {
            Facts facts = describe(m);
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) sheet(m, facts);
            });
        }).start();
    }

    private Facts describe(Media m) {
        ContentResolver r = activity.getContentResolver();
        Facts t = new Facts();
        String name = null, folder = null;
        long size = 0, width = 0, height = 0, taken = m.time, duration = 0;
        try (Cursor c = r.query(m.uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                name = column(c, "_display_name");
                folder = column(c, "relative_path");
                size = number(column(c, "_size"));
                width = number(column(c, "width"));
                height = number(column(c, "height"));
                duration = number(column(c, "duration"));
                if (taken == 0) taken = number(column(c, "datetaken"));
                if (taken == 0) taken = number(column(c, "date_modified")) * 1000;
            }
        } catch (Exception ignored) {
            // Show what there is.
        }
        line(t, R.string.name, name);
        if (taken > 0) line(t, R.string.date, DateUtils.formatDateTime(activity, taken, DateUtils.FORMAT_SHOW_DATE
                | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_SHOW_WEEKDAY));
        if (size > 0) t.size = Formatter.formatShortFileSize(activity, size);
        if (width > 0 && height > 0) t.resolution = width + "×" + height;
        if (duration > 0) line(t, R.string.duration, PhotoGrid.time((int) duration));
        if (!m.video) camera(t, m.uri);
        if (folder != null) line(t, R.string.path, folder + (name == null ? "" : name));
        return t;
    }

    private void sheet(Media m, Facts facts) {
        Sheet s = new Sheet(activity, activity.getString(R.string.details));
        if (facts.size != null || facts.resolution != null) {
            LinearLayout figures = new LinearLayout(activity);
            figure(figures, facts.resolution, R.string.resolution);
            figure(figures, facts.size, R.string.size);
            s.view(figures);
        }
        LinearLayout card = Ui.card(activity);
        for (String[] f : facts.rows) card.addView(Ui.row(activity, 0, f[1], f[0], null));
        s.view(card);
        if (m.owned) s.secondary(activity.getString(R.string.show_place), () -> place(m));
        s.show();
    }

    private void figure(LinearLayout into, String value, int label) {
        if (value == null) return;
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, 0, Ui.dp(activity, 12), 0);
        TextView v = Ui.figure(activity, value, 24);
        Ui.fit(v, 24);
        l.addView(v, new LinearLayout.LayoutParams(-1, -2));
        l.addView(Ui.label(activity, activity.getString(label)));
        into.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void line(Facts t, int label, String value) {
        if (value != null) t.rows.add(new String[] {activity.getString(label), value});
    }

    private void camera(Facts t, Uri uri) {
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            ExifInterface e = new ExifInterface(in);
            String make = e.getAttribute(ExifInterface.TAG_MAKE), model = e.getAttribute(ExifInterface.TAG_MODEL);
            if (model != null) line(t, R.string.camera, make == null || model.startsWith(make) ? model : make + " " + model);
            // The store counts pixels as stored; a turned photo is seen the other way round.
            int turned = e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            if (turned >= 5 && turned <= 8 && t.resolution != null) {
                int x = t.resolution.indexOf('×');
                t.resolution = t.resolution.substring(x + 1) + "×" + t.resolution.substring(0, x);
            }
            StringBuilder s = new StringBuilder();
            double f = e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0);
            double exposure = e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0);
            double focal = e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0);
            String iso = e.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS);
            if (f > 0) s.append(String.format(Locale.getDefault(), "f/%.1f  ", f));
            if (exposure > 0) s.append(exposure < 1 ? "1/" + Math.round(1 / exposure) + " s  "
                    : String.format(Locale.getDefault(), "%.1f s  ", exposure));
            if (focal > 0) s.append(String.format(Locale.getDefault(), "%.1f mm  ", focal));
            if (iso != null) s.append("ISO ").append(iso);
            if (s.length() > 0) line(t, R.string.shot, s.toString().trim());
        } catch (Exception ignored) {
            // No camera data.
        }
    }

    private void place(Media m) {
        if (activity.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            waiting = m;
            activity.requestPermissions(new String[] {Manifest.permission.ACCESS_MEDIA_LOCATION}, REQUEST_PLACE);
            return;
        }
        float[] at = coordinates(m);
        if (at == null) {
            Toast.makeText(activity, R.string.no_place, Toast.LENGTH_SHORT).show();
            return;
        }
        String where = String.format(Locale.ROOT, "%.6f, %.6f", at[0], at[1]);
        TextView figure = Ui.figure(activity, where, 24);
        figure.setTextIsSelectable(true);
        Ui.fit(figure, 24);
        new Sheet(activity, activity.getString(R.string.place))
                .view(figure)
                .primary(activity.getString(R.string.open_map), () -> {
                    String q = where.replace(" ", "");
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + q + "?q=" + q)));
                    } catch (ActivityNotFoundException e) {
                        Ui.copy(activity, where);
                    }
                })
                .show();
    }

    private float[] coordinates(Media m) {
        ContentResolver r = activity.getContentResolver();
        try {
            Uri original = MediaStore.setRequireOriginal(m.uri);
            if (m.video) {
                try (android.os.ParcelFileDescriptor f = r.openFileDescriptor(original, "r")) {
                    MediaMetadataRetriever v = new MediaMetadataRetriever();
                    try {
                        v.setDataSource(f.getFileDescriptor());
                        String s = v.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION);
                        if (s == null) return null;
                        // ISO 6709: +34.6037-058.3816/
                        Matcher p = Pattern.compile("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").matcher(s);
                        return p.find() ? new float[] {Float.parseFloat(p.group(1)), Float.parseFloat(p.group(2))} : null;
                    } finally {
                        v.release();
                    }
                }
            }
            try (InputStream in = r.openInputStream(original)) {
                float[] at = new float[2];
                return new ExifInterface(in).getLatLong(at) ? at : null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    boolean permission(int request, int[] results) {
        if (request != REQUEST_PLACE) return false;
        Media m = waiting;
        waiting = null;
        if (m != null && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) place(m);
        return true;
    }
}
