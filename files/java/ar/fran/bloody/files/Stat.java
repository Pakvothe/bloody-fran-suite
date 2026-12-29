package ar.fran.bloody.files;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

/** One `lstat` per file, instead of one call for each thing we want to know. */
final class Stat {
    boolean dir, link;
    long size, time;

    static Stat of(String path) {
        Stat s = new Stat();
        try {
            StructStat st = Os.lstat(path);
            s.link = OsConstants.S_ISLNK(st.st_mode);
            if (s.link) st = Os.stat(path);
            s.dir = OsConstants.S_ISDIR(st.st_mode);
            s.size = s.dir ? 0 : st.st_size;
            s.time = Math.max(0, st.st_mtime);
        } catch (ErrnoException e) {
            // Gone or unreadable: shown as an empty file.
        }
        return s;
    }
}
