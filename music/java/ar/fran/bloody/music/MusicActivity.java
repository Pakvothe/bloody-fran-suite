package ar.fran.bloody.music;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.widget.Toast;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.R;
import ar.fran.bloody.Sheet;

import java.util.ArrayList;
import java.util.List;

/** What every screen does: deleting with the system's question, and making files for playlists. */
abstract class MusicActivity extends BloodyActivity {
    private static final int DELETE = 1, IMPORT = 2, EXPORT = 3, WRITE = 4;

    private List<Song> doomed;
    private String exporting;

    /** Something was done here that the screen must show. */
    void reload() {}

    Player player() {
        return Player.get(this);
    }

    void delete(List<Song> songs) {
        if (songs.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 30) {
            List<Uri> uris = new ArrayList<>();
            for (Song s : songs) uris.add(s.uri());
            PendingIntent ask = MediaStore.createDeleteRequest(getContentResolver(), uris);
            try {
                startIntentSenderForResult(ask.getIntentSender(), DELETE, null, 0, 0, 0);
            } catch (IntentSender.SendIntentException e) {
                Toast.makeText(this, R.string.cannot_delete, Toast.LENGTH_LONG).show();
            }
            return;
        }
        // Android 10 asks nothing itself: we do.
        new Sheet(this, songs.size() == 1 ? getString(R.string.delete_one, songs.get(0).title)
                : getResources().getQuantityString(R.plurals.delete_many, songs.size(), songs.size()))
                .text(getString(R.string.delete_warning))
                .danger(R.drawable.b_delete, getString(R.string.delete), () -> {
                    doomed = songs;
                    if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                        remove();
                    } else {
                        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, WRITE);
                    }
                }).show();
    }

    private void remove() {
        List<Song> songs = doomed;
        doomed = null;
        if (songs == null) return;
        Context c = getApplicationContext();
        Library.disk().execute(() -> {
            int failed = 0;
            for (Song s : songs) {
                try {
                    if (c.getContentResolver().delete(s.uri(), null, null) == 0) failed++;
                } catch (RuntimeException e) {
                    android.util.Log.w("music", "cannot delete " + s.path(), e);
                    failed++;
                }
            }
            int n = failed;
            getMainExecutor().execute(() -> {
                if (n > 0) Toast.makeText(c, R.string.cannot_delete, Toast.LENGTH_LONG).show();
                Library.changed();
                Library.with(c, null);
            });
        });
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != WRITE) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            remove();
        } else {
            doomed = null;
            Toast.makeText(this, R.string.cannot_delete, Toast.LENGTH_LONG).show();
        }
    }

    // Playlist files

    void importPlaylist() {
        open(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/x-mpegurl", "audio/mpegurl",
                        "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/octet-stream", "text/plain"}), IMPORT);
    }

    void exportPlaylist(Store.Playlist p) {
        exporting = p.key();
        open(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/x-mpegurl")
                .putExtra(Intent.EXTRA_TITLE, p.name.replaceAll("[/\\\\:*?\"<>|\\n]", " ").trim() + ".m3u"), EXPORT);
    }

    private void open(Intent i, int code) {
        try {
            startActivityForResult(i, code);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (result != Activity.RESULT_OK) return;
        if (code == DELETE) {
            Library.changed();
            Library.with(this, null);
        } else if (code == IMPORT && data != null && data.getData() != null) {
            Uri from = data.getData();
            Library.with(this, () -> Playlists.read(this, from));
        } else if (code == EXPORT && data != null && data.getData() != null && exporting != null) {
            Uri to = data.getData();
            String key = exporting;
            Library.with(this, () -> Playlists.write(this, key, to));
        }
    }

    @Override protected void onSaveInstanceState(android.os.Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("exporting", exporting);
    }

    @Override protected void onCreate(android.os.Bundle saved) {
        super.onCreate(saved);
        if (saved != null) exporting = saved.getString("exporting");
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) Covers.get(this).trim(level >= TRIM_MEMORY_BACKGROUND);
    }
}
