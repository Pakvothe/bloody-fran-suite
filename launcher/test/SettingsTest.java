import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;

import ar.fran.bloody.launcher.data.Config;
import ar.fran.bloody.launcher.data.ConfigCodec;
import ar.fran.bloody.launcher.data.Files;

/** The settings file: round trip, older and newer files, damage. */
public final class SettingsTest {
    public static void main(String[] args) throws Exception {
        Config c = new Config();
        c.background = Config.BG_BLOODY;
        c.icons = false;
        c.followPhase = false;
        c.nowPlaying = false;
        c.manualOrder = true;
        c.hourFormat = Config.HOUR_24;
        c.ambient = 3;
        c.rotation = 2;
        c.favorites.add("a.b/a.b.Main");
        c.favorites.add("c.d/c.d.Main#10");
        c.favoritesState = Config.FAV_OWN;
        c.hidden.add("e.f/e.f.Main");
        c.renames.put("a.b/a.b.Main", "Ñandú 中");
        c.welcomed = true;
        byte[] bytes = ConfigCodec.encode(c);
        same(c, ConfigCodec.decode(bytes));
        same(c, c.copy());

        // An older file that lacks most records: the rest are the defaults.
        Config old = ConfigCodec.decode(new byte[] {'B', 'F', 'C', 'F', 1, 9, 0, 5, 0, 3, 'a', '/', 'b', 0});
        check(old.favorites.equals(Arrays.asList("a/b")) && old.icons && old.background == 0);

        // A record from a newer version is skipped, and what follows it is still read.
        Config newer = ConfigCodec.decode(new byte[] {'B', 'F', 'C', 'F', 1, 99, 0, 2, 7, 7, 1, 0, 1, 3, 0});
        check(newer.background == 3);

        // Cut, foreign and random files are refused, never thrown.
        for (int n = 0; n < bytes.length; n++) check(ConfigCodec.decode(Arrays.copyOf(bytes, n)) == null);
        check(ConfigCodec.decode("hello".getBytes()) == null && ConfigCodec.decode(null) == null);
        check(ConfigCodec.decode(new byte[ConfigCodec.MAX_BYTES + 1]) == null);
        Random r = new Random(1);
        for (int i = 0; i < 20000; i++) {
            byte[] noise = bytes.clone();
            for (int k = 0; k < 4; k++) noise[r.nextInt(noise.length)] = (byte) r.nextInt();
            ConfigCodec.decode(noise);
        }

        // On disk: saved whole, and a damaged file is set aside rather than overwritten.
        File dir = java.nio.file.Files.createTempDirectory("settings").toFile();
        File f = new File(dir, "config.bin");
        same(new Config(), Files.loadConfig(f));
        check(Files.saveConfig(f, c));
        same(c, Files.loadConfig(f));
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(1);
        }
        same(new Config(), Files.loadConfig(f));
        check(!f.exists() && new File(dir, "config.bin.bad").length() == 1);
        for (File x : dir.listFiles()) x.delete();
        dir.delete();
        System.out.println("settings: ok");
    }

    private static void same(Config a, Config b) {
        check(b != null && a.background == b.background && a.icons == b.icons && a.followPhase == b.followPhase
                && a.nowPlaying == b.nowPlaying && a.manualOrder == b.manualOrder && a.hourFormat == b.hourFormat
                && a.ambient == b.ambient && a.rotation == b.rotation && a.favorites.equals(b.favorites)
                && a.favoritesState == b.favoritesState && a.hidden.equals(b.hidden) && a.renames.equals(b.renames)
                && a.welcomed == b.welcomed);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
}
