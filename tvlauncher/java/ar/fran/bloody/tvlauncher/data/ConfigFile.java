package ar.fran.bloody.tvlauncher.data;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** config.bin: read by plain Java, as the settings are needed before the first frame and must survive anything. */
public final class ConfigFile {
    private static final int MAGIC = 0x464C4346, VERSION = 2;

    private ConfigFile() {}

    /** Never null: what cannot be read is the defaults. Older versions are brought up to date here. */
    public static Config read(File file) {
        if (!file.exists()) return new Config();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 4096))) {
            return read(in);
        } catch (IOException | RuntimeException e) {
            return new Config();
        }
    }

    static Config read(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) return new Config();
        int version = in.readInt();
        if (version < 1 || version > VERSION) return new Config();
        Config c = new Config();
        c.theme = clamp(in.readByte(), 2);
        c.seconds = clamp(in.readByte(), 2);
        c.animatedBackground = in.readBoolean();
        c.ambient = clamp(in.readByte(), Config.AMBIENT_SECONDS.length - 1);
        c.hourFormat = clamp(in.readByte(), 2);
        c.oledProtection = in.readBoolean();
        c.showNowPlaying = in.readBoolean();
        c.favoritesInitialized = in.readBoolean();
        int n = in.readUnsignedShort();
        for (int i = 0; i < n; i++) c.favorites.add(in.readUTF());
        c.lastApp = in.readUTF();
        if (version >= 2) c.language = clamp(in.readByte(), Config.LANG_TAGS.length - 1);
        return c;
    }

    static boolean write(File file, Config c) {
        return Files.replace(file, stream -> write(new DataOutputStream(new java.io.BufferedOutputStream(stream, 4096)), c));
    }

    static void write(DataOutputStream out, Config c) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeByte(c.theme);
        out.writeByte(c.seconds);
        out.writeBoolean(c.animatedBackground);
        out.writeByte(c.ambient);
        out.writeByte(c.hourFormat);
        out.writeBoolean(c.oledProtection);
        out.writeBoolean(c.showNowPlaying);
        out.writeBoolean(c.favoritesInitialized);
        out.writeShort(c.favorites.size());
        for (String f : c.favorites) out.writeUTF(f);
        out.writeUTF(c.lastApp);
        out.writeByte(c.language);
        out.flush();
    }

    private static int clamp(int v, int most) {
        return Math.max(0, Math.min(most, v));
    }
}
