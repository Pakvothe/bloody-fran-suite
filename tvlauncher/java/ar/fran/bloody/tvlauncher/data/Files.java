package ar.fran.bloody.tvlauncher.data;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** Files are never left half written: a new one takes the place of the old one only when it is complete. */
final class Files {
    private Files() {}

    interface Writer {
        void write(OutputStream out) throws IOException;
    }

    static boolean replace(File file, Writer w) {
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
}
