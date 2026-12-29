package ar.fran.bloody.gallery;

import android.content.ContentUris;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import java.util.Arrays;

import ar.fran.bloody.BloodyActivity;

/** A photo or video opened from another app. If it is one of the phone's, its album can be swiped through. */
public final class ViewActivity extends BloodyActivity implements Viewer.Host {
    private Actions actions;
    private Info info;
    private Viewer viewer;
    private Media single;
    private Library library = Library.empty();
    private int[] items;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent intent = getIntent();
        Uri uri = intent.getData();
        if (uri == null) {
            finish();
            return;
        }
        String type = intent.getType() != null ? intent.getType() : getContentResolver().getType(uri);
        single = new Media(uri, type != null && type.startsWith("video/"), Media.inMediaStore(uri));
        single.gif = "image/gif".equals(type);
        actions = new Actions(this);
        info = new Info(this);
        viewer = new Viewer(this, this, actions, info);
        FrameLayout root = new FrameLayout(this);
        root.addView(viewer);
        setScreen(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                viewer.insets(i.left, i.top, i.right, i.bottom);
            } else {
                viewer.insets(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            }
            return in;
        });
        catchBack(true);
        // Once laid out, the picture knows what size to decode.
        viewer.post(() -> viewer.open(0));
        if (single.owned) findAlbum(uri);
    }

    private void findAlbum(Uri uri) {
        new Thread(() -> {
            long id;
            try {
                id = ContentUris.parseId(uri);
            } catch (NumberFormatException e) {
                return;
            }
            Library all = Library.load(getContentResolver(), false);
            int at = all.indexOf(id);
            if (at < 0) return;
            int[] same = new int[all.size];
            int n = 0, here = 0;
            for (int i = 0; i < all.size; i++) {
                if (all.album[i] != all.album[at]) continue;
                if (i == at) here = n;
                same[n++] = i;
            }
            int[] list = Arrays.copyOf(same, n);
            int position = here;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                library = all;
                items = list;
                viewer.post(() -> viewer.refresh(position));
            });
        }).start();
    }

    @Override public int count() {
        return items == null ? 1 : items.length;
    }

    @Override public Media get(int position) {
        return items == null ? single : Media.of(library, items[position]);
    }

    @Override public Library library() {
        return library;
    }

    @Override public void closeViewer() {
        finish();
    }

    @Override public void changed() {
        // The list is a snapshot: after a change, read it again around the same place.
        Media m = viewer.photoMedia();
        int at = viewer.position();
        new Thread(() -> {
            Library all = Library.load(getContentResolver(), false);
            runOnUiThread(() -> {
                if (isDestroyed() || items == null || m == null) {
                    if (!isDestroyed()) finish();
                    return;
                }
                long album = library.albums.isEmpty() ? 0 : library.album[items[0]];
                int[] same = new int[all.size];
                int n = 0;
                for (int i = 0; i < all.size; i++) if (all.album[i] == album) same[n++] = i;
                library = all;
                items = Arrays.copyOf(same, n);
                viewer.refresh(at);
            });
        }).start();
    }

    @Override protected void onBack() {
        if (!viewer.handleBack()) finish();
    }

    @Override protected void onStart() {
        super.onStart();
        if (viewer != null) viewer.start();
    }

    @Override protected void onStop() {
        super.onStop();
        if (viewer != null) viewer.stop();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (viewer != null) viewer.destroy();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        actions.result(request, result);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (!actions.permission(request, results)) info.permission(request, results);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        getWindow().getDecorView().requestApplyInsets();
    }
}
