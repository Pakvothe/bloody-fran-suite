package ar.fran.bloody.weather;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The places and one saved forecast per place, as small files. Each is written aside and renamed, so a process killed
 * halfway leaves the old one.
 */
final class Store {
    /** A saved forecast: when it was fetched, and the core's record. */
    static final class Saved {
        final long fetched;
        final String record;

        Saved(long fetched, String record) {
            this.fetched = fetched;
            this.record = record;
        }
    }

    private static final int MOST = 1 << 20;
    private final File dir;

    Store(File dir) { this.dir = dir; }

    synchronized List<Place> places() {
        String text = read("places");
        return Place.parse(text == null ? null : Core.run(Core.PLACES, text));
    }

    synchronized boolean savePlaces(List<Place> places) {
        return write("places", Place.lines(places));
    }

    /** Null when there is none for these coordinates: "My location" moves. */
    synchronized Saved forecast(Place p) {
        String text = read("f_" + p.key());
        if (text == null) return null;
        int end = text.indexOf('\n');
        if (end < 0) return null;
        String[] head = text.substring(0, end).split(" ");
        if (head.length != 3 || !head[1].equals(p.lat) || !head[2].equals(p.lon)) return null;
        try {
            return new Saved(Long.parseLong(head[0]), text.substring(end + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    synchronized void saveForecast(Place p, long fetched, String record) {
        write("f_" + p.key(), fetched + " " + p.lat + " " + p.lon + "\n" + record);
    }

    synchronized void forget(Place p) {
        new File(dir, "f_" + p.key()).delete();
    }

    private String read(String name) {
        File f = new File(dir, name);
        if (!f.isFile() || f.length() > MOST) return null;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) f.length() + 1);
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private boolean write(String name, String text) {
        // The screen and the widget have a store each, over the same files.
        synchronized (Store.class) {
            return replace(name, text);
        }
    }

    private boolean replace(String name, String text) {
        File aside = new File(dir, name + ".new");
        try (FileOutputStream out = new FileOutputStream(aside)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (IOException e) {
            aside.delete();
            return false;
        }
        return aside.renameTo(new File(dir, name));
    }
}
