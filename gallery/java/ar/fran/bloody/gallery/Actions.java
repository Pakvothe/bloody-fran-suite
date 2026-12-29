package ar.fran.bloody.gallery;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import ar.fran.bloody.Ui;

/** What can be done to photos and videos. Asks Android for whatever permission each step needs. */
final class Actions {
    static final int REQUEST_SYSTEM = 40, REQUEST_WRITE = 41;
    private static final int BATCH = 500;

    private final Activity activity;
    private final ContentResolver resolver;
    private Runnable afterSystem, afterWrite;

    Actions(Activity a) {
        activity = a;
        resolver = a.getContentResolver();
    }

    boolean result(int request, int result) {
        if (request != REQUEST_SYSTEM) return false;
        Runnable next = afterSystem;
        afterSystem = null;
        if (next != null && result == Activity.RESULT_OK) next.run();
        return true;
    }

    boolean permission(int request, int[] results) {
        if (request != REQUEST_WRITE) return false;
        Runnable next = afterWrite;
        afterWrite = null;
        if (next != null && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) next.run();
        return true;
    }

    private void toast(int text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    // ---- share and wallpaper ----

    void share(List<Media> items) {
        if (items.isEmpty()) return;
        if (items.size() > BATCH) {
            toast(R.string.too_many);
            return;
        }
        ArrayList<Uri> uris = new ArrayList<>();
        boolean images = false, videos = false;
        ClipData clip = null;
        for (Media m : items) {
            uris.add(m.uri);
            if (m.video) videos = true;
            else images = true;
            if (clip == null) clip = ClipData.newRawUri("", m.uri);
            else clip.addItem(new ClipData.Item(m.uri));
        }
        Intent send = new Intent(items.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        send.setType(images && videos ? "*/*" : videos ? "video/*" : "image/*");
        if (items.size() == 1) send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        send.setClipData(clip);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)));
    }

    void wallpaper(Media m) {
        try {
            activity.startActivity(activity.getSystemService(WallpaperManager.class).getCropAndSetWallpaperIntent(m.uri));
            return;
        } catch (IllegalArgumentException | ActivityNotFoundException e) {
            // No system cropper for this one: let any app that sets pictures take it.
        }
        Intent use = new Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(m.uri, "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        use.putExtra("mimeType", "image/*");
        activity.startActivity(Intent.createChooser(use, activity.getString(R.string.wallpaper)));
    }

    // ---- delete, restore, favourite ----

    /** To the trash where there is one; on Android 10 it is for good, so it asks first. */
    void delete(List<Media> items, Runnable done) {
        if (Build.VERSION.SDK_INT >= 30) {
            system(items, part -> MediaStore.createTrashRequest(resolver, part, true), done);
        } else {
            confirmForever(items.size(), () -> write(() -> background(() -> {
                for (Media m : items) resolver.delete(m.uri, null, null);
            }, done)));
        }
    }

    private void confirmForever(int count, Runnable yes) {
        new AlertDialog.Builder(activity)
                .setMessage(activity.getResources().getQuantityString(R.plurals.delete_forever, count, count))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, w) -> yes.run())
                .show();
    }

    /** From the trash view (Android 11 or newer). */
    void restore(List<Media> items, Runnable done) {
        if (Build.VERSION.SDK_INT >= 30) system(items, part -> MediaStore.createTrashRequest(resolver, part, false), done);
    }

    void deleteForever(List<Media> items, Runnable done) {
        if (Build.VERSION.SDK_INT >= 30) system(items, part -> MediaStore.createDeleteRequest(resolver, part), done);
    }

    void favourite(List<Media> items, boolean on, Runnable done) {
        if (Build.VERSION.SDK_INT >= 30) system(items, part -> MediaStore.createFavoriteRequest(resolver, part, on), done);
    }

    private interface Request {
        PendingIntent make(List<Uri> uris);
    }

    /** Android's own confirmation, a few hundred items at a time. */
    private void system(List<Media> items, Request request, Runnable done) {
        if (items.isEmpty()) {
            if (done != null) done.run();
            return;
        }
        List<Uri> part = new ArrayList<>();
        for (int i = 0; i < Math.min(BATCH, items.size()); i++) part.add(items.get(i).uri);
        List<Media> rest = new ArrayList<>(items.subList(part.size(), items.size()));
        afterSystem = () -> system(rest, request, done);
        try {
            IntentSender sender = request.make(part).getIntentSender();
            activity.startIntentSenderForResult(sender, REQUEST_SYSTEM, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException | IllegalArgumentException | SecurityException e) {
            toast(R.string.failed);
        }
    }

    /** Permission to change files: the storage one on Android 10, a system dialog per set of files after that. */
    private void write(Runnable then) {
        if (Build.VERSION.SDK_INT >= 30
                || activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            then.run();
        } else {
            afterWrite = then;
            activity.requestPermissions(new String[] {Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_WRITE);
        }
    }

    private void writable(List<Media> items, Runnable then) {
        if (Build.VERSION.SDK_INT >= 30) system(items.subList(0, Math.min(BATCH, items.size())),
                part -> MediaStore.createWriteRequest(resolver, part), then);
        else write(then);
    }

    // ---- rename, move, copy ----

    String name(Uri uri) {
        try (Cursor c = resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {
            // A provider that does not say.
        }
        String last = uri.getLastPathSegment();
        return last == null ? "file" : last;
    }

    private void ask(int title, String value, java.util.function.Consumer<String> answer) {
        EditText field = new EditText(activity);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setSingleLine();
        field.setText(value);
        field.selectAll();
        FrameLayout pad = new FrameLayout(activity);
        pad.setPadding(Ui.dp(activity, 20), Ui.dp(activity, 8), Ui.dp(activity, 20), 0);
        pad.addView(field);
        AlertDialog d = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(pad)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (x, w) -> {
                    // Nothing that would turn a name into a path.
                    String s = field.getText().toString().replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "").trim();
                    if (!s.isEmpty() && !s.equals(".") && !s.equals("..")) answer.accept(s);
                })
                .create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        field.requestFocus();
    }

    void rename(Media m, Runnable done) {
        String old = name(m.uri);
        int dot = old.lastIndexOf('.');
        String stem = dot > 0 ? old.substring(0, dot) : old, extension = dot > 0 ? old.substring(dot) : "";
        ask(R.string.rename, stem, next -> {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, next + extension);
            List<Media> one = List.of(m);
            writable(one, () -> background(() -> {
                if (resolver.update(m.uri, v, null, null) != 1) throw new IllegalStateException();
            }, done));
        });
    }

    /** Asks for an album, then moves or copies there. Photos may only live under DCIM or Pictures. */
    void transfer(List<Media> items, Library library, boolean move, Runnable done) {
        if (items.isEmpty()) return;
        if (move && items.size() > BATCH) {
            toast(R.string.too_many);
            return;
        }
        boolean onlyVideos = true;
        for (Media m : items) onlyVideos &= m.video;
        List<String> names = new ArrayList<>(), paths = new ArrayList<>();
        names.add(activity.getString(R.string.new_album));
        for (Library.Album a : library.albumList(1)) {
            boolean fits = a.path.startsWith("DCIM/") || a.path.startsWith("Pictures/")
                    || onlyVideos && a.path.startsWith("Movies/");
            if (fits && !paths.contains(a.path)) {
                paths.add(a.path);
                names.add(a.name);
            }
        }
        new AlertDialog.Builder(activity)
                .setTitle(move ? R.string.move_to : R.string.copy_to)
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    if (which == 0) ask(R.string.new_album, "", n -> send(items, "Pictures/" + n + "/", move, done));
                    else send(items, paths.get(which - 1), move, done);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void send(List<Media> items, String path, boolean move, Runnable done) {
        if (move) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, path);
            writable(items, () -> background(() -> {
                int failed = 0;
                for (Media m : items) {
                    try {
                        resolver.update(m.uri, v, null, null);
                    } catch (Exception e) {
                        failed++;
                    }
                }
                if (failed > 0) throw new IllegalStateException();
            }, done));
        } else {
            write(() -> background(() -> {
                for (Media m : items) copy(m, path);
            }, done));
        }
    }

    /** A new file, hidden until every byte is in it. */
    private void copy(Media m, String path) throws Exception {
        String name = name(m.uri);
        Uri source = original(m.uri);
        Uri to = create(name, resolver.getType(m.uri), path, m.video, m.time);
        try {
            try (InputStream in = resolver.openInputStream(source); OutputStream out = resolver.openOutputStream(to)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            }
            publish(to);
        } catch (Exception e) {
            resolver.delete(to, null, null);
            throw e;
        }
    }

    /** With the place where it was taken, when the user let the app see it; Android blanks it otherwise. */
    Uri original(Uri uri) {
        boolean may = activity.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED;
        return may && MediaStore.AUTHORITY.equals(uri.getAuthority()) ? MediaStore.setRequireOriginal(uri) : uri;
    }

    Uri create(String name, String mime, String path, boolean video, long taken) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        if (mime != null) v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, path);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        if (taken > 0) v.put("datetaken", taken);
        Uri to = resolver.insert((video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)), v);
        if (to == null) throw new IllegalStateException();
        return to;
    }

    void publish(Uri uri) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        resolver.update(uri, v, null, null);
    }

    interface Work {
        void run() throws Exception;
    }

    void background(Work work, Runnable done) {
        ProgressBar spinner = new ProgressBar(activity);
        spinner.setPadding(0, Ui.dp(activity, 16), 0, Ui.dp(activity, 16));
        AlertDialog wait = new AlertDialog.Builder(activity).setMessage(R.string.working).setView(spinner)
                .setCancelable(false).create();
        wait.show();
        new Thread(() -> {
            boolean ok = true;
            try {
                work.run();
            } catch (Exception | OutOfMemoryError e) {
                ok = false;
            }
            boolean fine = ok;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed()) return;
                wait.dismiss();
                if (!fine) toast(R.string.failed);
                if (done != null) done.run();
            });
        }).start();
    }

    /** Writing needs the storage permission on Android 10 before anything new is saved. */
    void saving(Runnable then) {
        write(then);
    }
}
