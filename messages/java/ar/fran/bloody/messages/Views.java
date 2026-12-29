package ar.fran.bloody.messages;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Outline;
import android.net.Uri;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.util.Calendar;

/** Pieces shared by the screens: faces, dates and the cache of small pictures. */
final class Views {
    private Views() {}

    private static LruCache<String, Bitmap> pictures;

    static LruCache<String, Bitmap> pictures(Context c) {
        if (pictures == null) {
            boolean low = c.getSystemService(android.app.ActivityManager.class).isLowRamDevice();
            pictures = new LruCache<String, Bitmap>((low ? 2 : 4) << 20) {
                @Override protected int sizeOf(String key, Bitmap b) { return b.getAllocationByteCount(); }
            };
        }
        return pictures;
    }

    static void trim() {
        if (pictures != null) pictures.evictAll();
    }

    /** Shows the picture at {@code uri}, decoded at {@code side} off the main thread; recycled views keep the latest. */
    static void picture(android.app.Activity a, ImageView v, Uri uri, int side) {
        String key = uri.toString();
        v.setTag(key);
        Bitmap b = pictures(a).get(key);
        v.setImageBitmap(b);
        if (b != null) return;
        Io.load(a, () -> {
            if (!key.equals(v.getTag())) return null;
            Bitmap made = pictures(a).get(key);
            if (made != null) return made;
            try {
                made = Photos.decode(a, uri, side);
            } catch (java.io.IOException | RuntimeException e) {
                return null;
            }
            pictures(a).put(key, made);
            return made;
        }, made -> {
            if (made != null && key.equals(v.getTag())) v.setImageBitmap(made);
        });
    }

    private static final ViewOutlineProvider CIRCLE = new ViewOutlineProvider() {
        @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
    };

    /** A round face: the contact's picture, else the first letter of the name, else a person or a group. */
    static final class Avatar extends FrameLayout {
        private final TextView letter;
        private final ImageView icon, photo;

        Avatar(Context c) {
            super(c);
            GradientDrawable disc = Ui.shape(c, c.getColor(ar.fran.bloody.R.color.tint), 999);
            setBackground(disc);
            setOutlineProvider(CIRCLE);
            setClipToOutline(true);
            letter = Ui.text(c, "", 20, ar.fran.bloody.R.color.accent);
            letter.setTypeface(Ui.strong(c));
            letter.setGravity(Gravity.CENTER);
            // The letter is a drawing: it keeps its size with large text.
            letter.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
            addView(letter, -1, -1);
            icon = new ImageView(c);
            icon.setScaleType(ImageView.ScaleType.CENTER);
            addView(icon, -1, -1);
            photo = new ImageView(c);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(photo, -1, -1);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

        void show(android.app.Activity a, String name, Store.Contact contact, boolean group) {
            int first = name == null || name.isEmpty() ? 0 : name.codePointAt(0);
            boolean named = !group && Character.isLetter(first);
            letter.setText(named ? new String(Character.toChars(Character.toUpperCase(first))) : "");
            icon.setImageDrawable(named ? null : Ui.icon(a, group ? R.drawable.ic_group : R.drawable.ic_person,
                    ar.fran.bloody.R.color.accent, 24));
            photo.setTag(null);
            photo.setImageBitmap(null);
            if (!group && contact != null && contact.photo != null) picture(a, photo, Uri.parse(contact.photo), Ui.dp(a, 48));
        }
    }

    static String time(Context c, long at) {
        return DateFormat.getTimeFormat(c).format(at);
    }

    private static int daysAgo(long at) {
        Calendar day = Calendar.getInstance();
        day.set(Calendar.HOUR_OF_DAY, 12);
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(at);
        then.set(Calendar.HOUR_OF_DAY, 12);
        return (int) Math.round((day.getTimeInMillis() - then.getTimeInMillis()) / 86_400_000.0);
    }

    /** For the list: the time today, the weekday this week, else the date. */
    static String when(Context c, long at) {
        int days = daysAgo(at);
        if (days == 0) return time(c, at);
        if (days > 0 && days < 7) {
            return DateUtils.formatDateTime(c, at, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY);
        }
        return DateUtils.formatDateTime(c, at, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
    }

    static String day(Context c, long at) {
        int days = daysAgo(at);
        if (days == 0) return c.getString(R.string.today);
        if (days == 1) return c.getString(R.string.yesterday);
        return DateUtils.formatDateTime(c, at, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY);
    }

    /** Keeps lines readable on wide screens: the content never passes 640dp. */
    static FrameLayout column(Context c, View content) {
        FrameLayout narrow = new FrameLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                int max = Ui.dp(getContext(), 640);
                if (MeasureSpec.getSize(w) > max) w = MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY);
                super.onMeasure(w, h);
            }
        };
        narrow.addView(content, -1, -1);
        // The outer one takes the padding of the system bars.
        FrameLayout outer = new FrameLayout(c);
        outer.addView(narrow, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        return outer;
    }
}
