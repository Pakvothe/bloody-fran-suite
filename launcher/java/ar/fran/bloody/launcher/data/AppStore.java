package ar.fran.bloody.launcher.data;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * apps.bin, a cache of what the system told us: a header and one record per app, then the packed icons in the same
 * order. One file, so that the list and the icons can never disagree. A cold start reads only the header and the
 * icons of the favorites. Anything unexpected makes it empty, and the next sync writes it again.
 */
public final class AppStore {
    private static final int MAGIC = 0x42464150, FORMAT = 1, MAX_APPS = 4096;

    public static final class Record {
        public final String key, label;
        /** Changes when the app is updated: its icon has to be drawn again. */
        public final long stamp;
        public final boolean system;
        /** The packed icon; empty if there is none. Only set while a new file is being built. */
        public byte[] icon;
        public long offset;
        public int length;

        public Record(String key, String label, long stamp, boolean system) {
            this.key = key;
            this.label = label;
            this.stamp = stamp;
            this.system = system;
        }
    }

    public int density, iconPx;
    public String locale = "";
    public final List<Record> records = new ArrayList<>();

    public static AppStore read(File file) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 4096))) {
            if (in.readInt() != MAGIC || in.readInt() != FORMAT) return null;
            AppStore s = new AppStore();
            s.density = in.readInt();
            s.iconPx = in.readInt();
            s.locale = in.readUTF();
            int n = in.readInt();
            if (n < 0 || n > MAX_APPS || s.iconPx <= 0 || s.iconPx > 1024) return null;
            for (int i = 0; i < n; i++) {
                Record r = new Record(in.readUTF(), in.readUTF(), in.readLong(), in.readBoolean());
                r.length = in.readInt();
                if (r.length < 0 || r.length > s.iconPx * s.iconPx * 5) return null;
                s.records.add(r);
            }
            // The header ends where the icons start: count back from the end of the file.
            long end = file.length();
            for (int i = n - 1; i >= 0; i--) {
                end -= s.records.get(i).length;
                if (end < 0) return null;
                s.records.get(i).offset = end;
            }
            return s;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The packed icon of a record read from {@code file}, or null. */
    public static byte[] icon(RandomAccessFile file, Record r) {
        if (r.icon != null) return r.icon;
        if (r.length == 0) return null;
        try {
            byte[] b = new byte[r.length];
            file.seek(r.offset);
            file.readFully(b);
            return b;
        } catch (IOException e) {
            return null;
        }
    }

    public boolean write(File file) {
        return Files.replace(file, stream -> {
            DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(stream, 16384));
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            out.writeInt(density);
            out.writeInt(iconPx);
            out.writeUTF(locale);
            out.writeInt(records.size());
            for (Record r : records) {
                out.writeUTF(r.key);
                out.writeUTF(r.label);
                out.writeLong(r.stamp);
                out.writeBoolean(r.system);
                out.writeInt(r.icon == null ? 0 : r.icon.length);
            }
            for (Record r : records) if (r.icon != null) out.write(r.icon);
            out.flush();
        });
    }
}
