package ar.fran.bloody.launcher.data;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Whole small files, replaced atomically so that a cut write never loses the old one. */
public final class Files {
    private Files() {}

    public interface Writer {
        void write(OutputStream out) throws IOException;
    }

    public static boolean replace(File file, Writer w) {
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            w.write(out);
            out.getFD().sync();
        } catch (IOException | RuntimeException e) {
            tmp.delete();
            return false;
        }
        return tmp.renameTo(file);
    }

    /** At most {@code max} bytes; a longer stream is refused. */
    public static byte[] read(InputStream in, int max) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream(4096);
        byte[] part = new byte[4096];
        for (int n; (n = in.read(part)) > 0; ) {
            all.write(part, 0, n);
            if (all.size() > max) throw new IOException("too long");
        }
        return all.toByteArray();
    }

    /**
     * The saved settings, or the defaults. A file that cannot be read is set aside, not lost: the next save would
     * otherwise write the defaults over it.
     */
    public static Config loadConfig(File file) {
        if (!file.exists()) return new Config();
        try (InputStream in = new FileInputStream(file)) {
            Config c = ConfigCodec.decode(read(in, ConfigCodec.MAX_BYTES));
            if (c != null) return c;
        } catch (IOException | RuntimeException ignored) {
            // Set aside below.
        }
        file.renameTo(new File(file.getPath() + ".bad"));
        return new Config();
    }

    public static boolean saveConfig(File file, Config c) {
        byte[] bytes = ConfigCodec.encode(c);
        return replace(file, out -> out.write(bytes));
    }
}
