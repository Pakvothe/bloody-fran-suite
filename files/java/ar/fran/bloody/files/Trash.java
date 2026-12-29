package ar.fran.bloody.files;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The app's trash, one per volume so that throwing something away is a rename. `.BloodyTrash/ID/name` is the item and
 * `.BloodyTrash/ID.from` the path it had, relative to the volume.
 */
final class Trash {
    static final String DIR = ".BloodyTrash";
    private static final String FROM = ".from";

    private Trash() {}

    static final class Item {
        File file, volume;
        /** Where it goes back to, relative to the volume. */
        String from;
        long thrown;
    }

    static void put(File f, File volume) throws IOException {
        File trash = new File(volume, DIR);
        String root = volume.getCanonicalPath() + "/";
        String path = f.getParentFile().getCanonicalPath() + "/" + f.getName();
        if (!path.startsWith(root) || Ops.inside(trash, f) || path.startsWith(root + DIR + "/"))
            throw new IOException("this can't go to the trash");
        if (!trash.isDirectory() && !trash.mkdir()) throw new IOException("can't write on this volume");
        // Keeps the gallery from showing what was thrown away.
        try { new File(trash, ".nomedia").createNewFile(); } catch (IOException ignored) { /* only cosmetic */ }
        long id = System.currentTimeMillis();
        File slot = new File(trash, Long.toString(id));
        while (!slot.mkdir()) {
            if (!slot.exists()) throw new IOException("can't write on this volume");
            slot = new File(trash, Long.toString(++id));
        }
        File note = new File(trash, slot.getName() + FROM), next = new File(note.getPath() + ".new");
        boolean moved = false;
        try {
            Files.write(next.toPath(), path.substring(root.length()).getBytes(StandardCharsets.UTF_8));
            moved = next.renameTo(note) && f.renameTo(new File(slot, f.getName()));
            if (!moved) throw new IOException("can't move it to the trash");
        } finally {
            if (!moved) {
                next.delete();
                note.delete();
                slot.delete();
            }
        }
    }

    static List<Item> list(List<File> volumes) {
        List<Item> out = new ArrayList<>();
        for (File volume : volumes) {
            File[] slots = new File(volume, DIR).listFiles();
            if (slots == null) continue;
            for (File slot : slots) {
                File[] inside = slot.isDirectory() ? slot.listFiles() : null;
                if (inside == null || inside.length == 0) continue;
                Item i = new Item();
                i.volume = volume;
                i.file = inside[0];
                try {
                    i.thrown = Long.parseLong(slot.getName());
                    i.from = new String(Files.readAllBytes(new File(slot.getPath() + FROM).toPath()), StandardCharsets.UTF_8);
                } catch (IOException | NumberFormatException e) {
                    i.from = i.file.getName();
                }
                out.add(i);
            }
        }
        out.sort((a, b) -> Long.compare(b.thrown, a.thrown));
        return out;
    }

    /** Puts it back; if the name is taken now, under a new one. */
    static File restore(Item i, Ops ops) throws IOException {
        File target = new File(i.volume, i.from);
        // The note is a file anyone can edit: it must not send things outside the volume.
        if (!target.getCanonicalPath().startsWith(i.volume.getCanonicalPath() + "/")) target = new File(i.volume, i.file.getName());
        File parent = target.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("can't create its folder");
        if (Ops.taken(target)) target = ops.free(parent, target.getName(), i.file.isDirectory());
        File slot = i.file.getParentFile();
        if (!i.file.renameTo(target)) throw new IOException("can't restore");
        forget(slot);
        ops.note(target);
        ops.done++;
        return target;
    }

    static void forget(File slot) {
        if (slot.delete()) new File(slot.getPath() + FROM).delete();
    }
}
