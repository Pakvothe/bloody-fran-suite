package ar.fran.bloody.files;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Internal storage, SD cards and USB drives that can be read right now. */
final class Storage {
    static final class Volume {
        final File root;
        final String name;
        Volume(File root, String name) { this.root = root; this.name = name; }
    }

    private Storage() {}

    static List<Volume> volumes(Context c) {
        List<Volume> out = new ArrayList<>();
        for (StorageVolume v : c.getSystemService(StorageManager.class).getStorageVolumes()) {
            File root;
            if (v.isPrimary()) root = Environment.getExternalStorageDirectory();
            else if (Build.VERSION.SDK_INT >= 30) root = v.getDirectory();
            else root = v.getUuid() == null ? null : new File("/storage/" + v.getUuid());
            if (root != null && root.canRead()) out.add(new Volume(root, v.getDescription(c)));
        }
        return out;
    }

    static List<File> roots(Context c) {
        List<File> out = new ArrayList<>();
        for (Volume v : volumes(c)) out.add(v.root);
        return out;
    }

    /** The volume that holds {@code f}, or null. */
    static Volume of(List<Volume> volumes, File f) {
        for (Volume v : volumes) {
            String root = v.root.getPath();
            if (f.getPath().equals(root) || f.getPath().startsWith(root + "/")) return v;
        }
        return null;
    }

    /** True when {@code f}, with every link and `..` resolved, is inside a volume. */
    static boolean shareable(Context c, File f) {
        try {
            String path = f.getCanonicalPath();
            for (File root : roots(c)) if (path.startsWith(root.getCanonicalPath() + "/")) return true;
        } catch (IOException ignored) { /* not shareable */ }
        return false;
    }
}
