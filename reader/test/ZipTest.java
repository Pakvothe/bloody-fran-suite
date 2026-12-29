import ar.fran.bloody.reader.Zip;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Archives made to hurt: each must give a clear refusal, never a hang or an endless read. */
public final class ZipTest {
    public static void main(String[] args) throws Exception {
        Zip good = open(zip("a/b.txt", "hello".getBytes()));
        check(new String(good.read(good.find("a/b.txt"), 100)).equals("hello"), "reads an entry");
        check(good.find("A/B.TXT") != null, "finds whatever the case");
        for (String bad : new String[] {"../escape", "/abs", "a/../../b", "a\\b"}) check(!Zip.safe(bad), "unsafe " + bad);
        check(Zip.safe("OEBPS/text/c1.xhtml"), "safe name");

        Zip bomb = open(zip("bomb", new byte[8 << 20]));
        refused(() -> bomb.read(bomb.find("bomb"), 1 << 24), "a ratio over 200 to 1");
        refused(() -> good.read(good.find("a/b.txt"), 3), "over the limit");

        byte[] whole = zip("a", "0123456789".repeat(100).getBytes());
        for (int n = 0; n < whole.length; n += 7) {
            byte[] cut = java.util.Arrays.copyOf(whole, n);
            refused(() -> open(cut), "cut at " + n);
        }
        // Every byte changed in turn: it opens or it is refused, nothing else.
        for (int i = 0; i < whole.length; i++) {
            byte[] bent = whole.clone();
            bent[i] ^= (byte) 0xff;
            try {
                Zip z = open(bent);
                Zip.Entry e = z.find("a");
                if (e != null) z.read(e, 4096);
            } catch (IOException expected) {
                // Refused.
            }
        }
    }

    private static byte[] zip(String name, byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry(name));
            z.write(data);
        }
        return out.toByteArray();
    }

    private static Zip open(byte[] bytes) throws IOException {
        Path file = Files.createTempFile("zip", "test");
        file.toFile().deleteOnExit();
        Files.write(file, bytes);
        return new Zip(new RandomAccessFile(file.toFile(), "r").getChannel());
    }

    private interface Act { void run() throws IOException; }

    private static void refused(Act act, String what) {
        try {
            act.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("accepted: " + what);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
