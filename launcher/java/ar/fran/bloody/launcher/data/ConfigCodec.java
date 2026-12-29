package ar.fran.bloody.launcher.data;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;

/**
 * The settings file, also used for export and import: "BFCF", a format byte, then records of tag, length and value.
 * A new setting is a new tag: a file written by an older version keeps the defaults for what it lacks, and unknown
 * tags are skipped, so updating never loses settings. Raise {@link #FORMAT} only if the records themselves change.
 *
 * Plain Java rather than Blood: it is read before the first frame and must work when the native core does not.
 */
public final class ConfigCodec {
    private static final int MAGIC = 0x42464346;
    static final int FORMAT = 1;
    /** A real file is a few KB; this bounds what an imported one can make us allocate. */
    public static final int MAX_BYTES = 256 * 1024;

    private static final int BACKGROUND = 1, ICONS = 2, FOLLOW_PHASE = 3, NOW_PLAYING = 4, MANUAL_ORDER = 5,
            HOUR = 6, AMBIENT = 7, ROTATION = 8, FAVORITE = 9, FAVORITES_STATE = 10, HIDDEN = 11, RENAME = 12,
            WELCOMED = 13, END = 0;

    private ConfigCodec() {}

    public static byte[] encode(Config c) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1024);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(FORMAT);
            number(out, BACKGROUND, c.background);
            number(out, ICONS, c.icons ? 1 : 0);
            number(out, FOLLOW_PHASE, c.followPhase ? 1 : 0);
            number(out, NOW_PLAYING, c.nowPlaying ? 1 : 0);
            number(out, MANUAL_ORDER, c.manualOrder ? 1 : 0);
            number(out, HOUR, c.hourFormat);
            number(out, AMBIENT, c.ambient);
            number(out, ROTATION, c.rotation);
            number(out, FAVORITES_STATE, c.favoritesState);
            number(out, WELCOMED, c.welcomed ? 1 : 0);
            for (String f : c.favorites) text(out, FAVORITE, f);
            for (String h : c.hidden) text(out, HIDDEN, h);
            for (Map.Entry<String, String> r : c.renames.entrySet()) text(out, RENAME, r.getKey(), r.getValue());
            // The end mark tells a whole file from a cut one.
            out.writeByte(END);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return bytes.toByteArray();
    }

    /** Null if this is not a whole settings file of a format we know. */
    public static Config decode(byte[] data) {
        if (data == null || data.length > MAX_BYTES) return null;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC || in.readUnsignedByte() != FORMAT) return null;
            Config c = new Config();
            for (;;) {
                int tag = in.readUnsignedByte();
                if (tag == END) return c;
                byte[] value = new byte[in.readUnsignedShort()];
                in.readFully(value);
                read(c, tag, new DataInputStream(new ByteArrayInputStream(value)), value);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void read(Config c, int tag, DataInputStream v, byte[] raw) throws IOException {
        int n = raw.length == 1 ? raw[0] & 255 : 0;
        switch (tag) {
            case BACKGROUND: c.background = n < Config.BACKGROUNDS ? n : Config.BG_BLOODY; break;
            case ICONS: c.icons = n != 0; break;
            case FOLLOW_PHASE: c.followPhase = n != 0; break;
            case NOW_PLAYING: c.nowPlaying = n != 0; break;
            case MANUAL_ORDER: c.manualOrder = n != 0; break;
            case HOUR: c.hourFormat = Math.min(n, 2); break;
            case AMBIENT: c.ambient = Math.min(n, Config.AMBIENT_SECONDS.length - 1); break;
            case ROTATION: c.rotation = Math.min(n, 2); break;
            case FAVORITES_STATE: c.favoritesState = Math.min(n, Config.FAV_OWN); break;
            case WELCOMED: c.welcomed = n != 0; break;
            case FAVORITE: {
                String f = v.readUTF();
                if (!c.favorites.contains(f)) c.favorites.add(f);
                break;
            }
            case HIDDEN: c.hidden.add(v.readUTF()); break;
            case RENAME: c.renames.put(v.readUTF(), v.readUTF()); break;
            default:
        }
    }

    private static void number(DataOutputStream out, int tag, int v) throws IOException {
        out.writeByte(tag);
        out.writeShort(1);
        out.writeByte(v);
    }

    private static void text(DataOutputStream out, int tag, String... parts) throws IOException {
        ByteArrayOutputStream value = new ByteArrayOutputStream();
        DataOutputStream v = new DataOutputStream(value);
        for (String p : parts) v.writeUTF(p);
        // A name too long for a record is left out rather than breaking the whole file.
        if (value.size() > 0xFFFF) return;
        out.writeByte(tag);
        out.writeShort(value.size());
        value.writeTo(out);
    }
}
