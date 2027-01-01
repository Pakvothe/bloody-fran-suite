package ar.fran.bloody.tvlauncher.data;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

/**
 * apps.bin, what the system told us about the apps: a header, one record per app in A-Z order, and their
 * pictures: banners as they go to the screen (RGB 565), icons packed by the core. One file, so that the list and the pictures can never disagree. It is mapped, not read: a start touches
 * only the records and the pictures of the favorites. Anything unexpected drops it, and the next sync writes it again.
 */
public final class Cache {
    private static final int MAGIC = 0x42545641, FORMAT = 3, MAX_APPS = 4096, MAX_PICTURE = 1 << 20;

    public int density, width, height;
    /** The language the labels and the date were made for. */
    public String locale = "";
    /** The date already written out (it saves loading ICU before the first frame) and the day it belongs to. */
    public int dateDay = -1;
    public String dateText = "";
    /** There are hardware inputs (HDMI, AV...): decides whether their button shows. */
    public boolean hasInputs;
    /** In A-Z order. */
    public final List<AppEntry> apps = new ArrayList<>();
    private ByteBuffer pictures;

    /** Null if it was made for another screen or language, or is damaged. */
    public static Cache read(File file, int density, int width, int height, String locale) {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            long size = f.length();
            if (size < 12 || size > Integer.MAX_VALUE || f.readInt() != MAGIC || f.readInt() != FORMAT) return null;
            int header = f.readInt();
            if (header < 0 || header > size - 12) return null;
            byte[] head = new byte[header];
            f.readFully(head);
            Cache c = new Cache();
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(head));
            c.density = in.readInt();
            c.width = in.readInt();
            c.height = in.readInt();
            c.locale = in.readUTF();
            if (c.density != density || c.width != width || c.height != height || !c.locale.equals(locale)) return null;
            c.dateDay = in.readInt();
            c.dateText = in.readUTF();
            c.hasInputs = in.readBoolean();
            int n = in.readInt(), at = 0, room = (int) size - 12 - header;
            if (n < 0 || n > MAX_APPS) return null;
            for (int i = 0; i < n; i++) {
                AppEntry e = new AppEntry(in.readUTF(), in.readUTF(), in.readInt(), in.readLong(), in.readBoolean());
                e.letter = in.readUnsignedByte();
                e.bannerSize = in.readInt();
                e.iconSize = in.readInt();
                if (e.letter > 26 || e.bannerSize < 0 || e.iconSize < 0 || e.bannerSize > MAX_PICTURE || e.iconSize > MAX_PICTURE) return null;
                e.bannerAt = at;
                e.iconAt = at + e.bannerSize;
                at = e.iconAt + e.iconSize;
                if (at > room) return null;
                c.apps.add(e);
            }
            if (at != room) return null;
            c.pictures = f.getChannel().map(FileChannel.MapMode.READ_ONLY, 12 + header, room);
            return c;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The pixels of a banner where they are, in the file: a start copies them once, to the bitmap. */
    ByteBuffer bannerPixels(AppEntry e) {
        if (e.banner != null) return ByteBuffer.wrap(e.banner);
        ByteBuffer all = (e.source != null ? e.source : this).pictures;
        if (all == null || e.bannerSize == 0) return null;
        ByteBuffer view = all.duplicate();
        view.position(e.bannerAt).limit(e.bannerAt + e.bannerSize);
        return view.slice();
    }

    public byte[] banner(AppEntry e) {
        return e.banner != null ? e.banner : (e.source != null ? e.source : this).bytes(e.bannerAt, e.bannerSize);
    }

    public byte[] icon(AppEntry e) {
        return e.icon != null ? e.icon : (e.source != null ? e.source : this).bytes(e.iconAt, e.iconSize);
    }

    private byte[] bytes(int at, int size) {
        if (size == 0 || pictures == null) return null;
        byte[] b = new byte[size];
        ByteBuffer view = pictures.duplicate();
        view.position(at);
        view.get(b);
        return b;
    }

    boolean write(File file) {
        return Files.replace(file, stream -> {
            ByteArrayOutputStream head = new ByteArrayOutputStream(4096);
            DataOutputStream h = new DataOutputStream(head);
            h.writeInt(density);
            h.writeInt(width);
            h.writeInt(height);
            h.writeUTF(locale);
            h.writeInt(dateDay);
            h.writeUTF(dateText);
            h.writeBoolean(hasInputs);
            h.writeInt(apps.size());
            for (AppEntry e : apps) {
                h.writeUTF(e.component);
                h.writeUTF(e.label);
                h.writeInt(e.color);
                h.writeLong(e.stamp);
                h.writeBoolean(e.system);
                h.writeByte(e.letter);
                h.writeInt(e.bannerSize);
                h.writeInt(e.iconSize);
            }
            DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(stream, 16384));
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            out.writeInt(head.size());
            head.writeTo(out);
            for (AppEntry e : apps) {
                byte[] banner = banner(e), icon = icon(e);
                if (banner != null) out.write(banner);
                if (icon != null) out.write(icon);
            }
            out.flush();
        });
    }
}
