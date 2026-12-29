package ar.fran.bloody.files;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Everything that changes files. Plain Java, no screen. Two promises: a half-written file never has its final name, and
 * nothing is removed from where it was until its copy is complete.
 */
class Ops {
    static final int SKIP = 0, KEEP_BOTH = 1, REPLACE = 2;
    private static final int MAX_ENTRIES = 100_000, MAX_DEPTH = 64, MAX_CHANGED = 500;

    /** What the screen, or a test, answers while the work runs. */
    interface Host {
        boolean cancelled();
        void progress(long bytes, String name);
        /** {@code dest} is taken. REPLACE is only meaningful when {@code canReplace}. */
        int ask(File dest, boolean canReplace);
        String freeName(String name, boolean dir, String[] taken) throws IOException;
        /** The unfinished file or folder, or null: deleted on the next start if the process dies here. */
        void temp(File f);
    }

    static final class Cancelled extends IOException {}

    private final Host host;
    private final byte[] buffer = new byte[256 * 1024];
    int done, failed, skipped;
    String error;
    final List<String> changed = new ArrayList<>();

    Ops(Host host) { this.host = host; }

    boolean cancelled() { return host.cancelled(); }

    private void check() throws Cancelled {
        if (host.cancelled()) throw new Cancelled();
    }

    void fail(File f, IOException e) {
        failed++;
        if (error == null) error = f.getName() + ": " + e.getMessage();
    }

    void note(File f) {
        if (changed.size() < MAX_CHANGED) changed.add(f.getPath());
    }

    static boolean isLink(File f) { return Files.isSymbolicLink(f.toPath()); }

    static boolean taken(File f) { return Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS); }

    private static boolean same(File a, File b) {
        try {
            return taken(a) && taken(b) && Files.isSameFile(a.toPath(), b.toPath());
        } catch (IOException e) {
            return false;
        }
    }

    /** True when {@code f} is {@code dir} or lives under it, also through another spelling of the same folder. */
    static boolean inside(File f, File dir) throws IOException {
        File at = f.getCanonicalFile();
        String top = dir.getCanonicalPath();
        if (at.getPath().equals(top) || at.getPath().startsWith(top + "/")) return true;
        for (; at != null; at = at.getParentFile()) if (same(at, dir)) return true;
        return false;
    }

    File free(File dir, String name, boolean isDir) throws IOException {
        String[] there = dir.list();
        if (there == null) throw new IOException("can't read " + dir.getName());
        return new File(dir, host.freeName(name, isDir, there));
    }

    private static File temp(File dir) {
        return new File(dir, ".bf" + Long.toHexString(System.nanoTime()) + ".part");
    }

    private static void rename(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
    }

    // Copy and move

    void transfer(List<File> sources, File destination, boolean move) throws Cancelled {
        for (File source : sources) {
            try {
                if (!isLink(source) && source.isDirectory() && inside(destination, source))
                    throw new IOException("a folder can't go inside itself");
                one(source, destination, move, 0);
            } catch (Cancelled e) {
                throw e;
            } catch (IOException e) {
                fail(source, e);
            }
        }
    }

    private void one(File source, File destination, boolean move, int depth) throws IOException {
        check();
        if (depth > MAX_DEPTH) throw new IOException("too many folders inside folders");
        if (!taken(source)) throw new IOException("it is no longer there");
        boolean link = isLink(source), dir = !link && source.isDirectory(), replace = false;
        File target = new File(destination, source.getName());
        if (taken(target)) {
            if (same(source, target)) {
                if (move) { skipped++; return; }
                target = free(destination, source.getName(), dir);
            } else {
                boolean canReplace = !link && !isLink(target) && dir == target.isDirectory();
                int choice = host.ask(target, canReplace);
                check();
                if (choice == KEEP_BOTH) target = free(destination, source.getName(), dir);
                else if (choice == REPLACE && canReplace) replace = true;
                else { skipped++; return; }
            }
        }
        // Inside one volume a move is a rename: instant, and it cannot lose anything.
        if (move && !(replace && dir)) {
            try {
                rename(source, target);
                done++;
                note(source);
                note(target);
                return;
            } catch (IOException e) {
                // Another volume: copy, then delete.
            }
        }
        if (link) { skipped++; return; }
        if (dir) {
            if (!replace && !target.mkdir()) throw new IOException("can't create the folder here");
            File[] children = source.listFiles();
            if (children == null) throw new IOException("can't read the folder");
            for (File child : children) {
                try {
                    one(child, target, move, depth + 1);
                } catch (Cancelled e) {
                    throw e;
                } catch (IOException e) {
                    fail(child, e);
                }
            }
            target.setLastModified(source.lastModified());
            // Fails, on purpose, while anything was skipped or failed.
            if (move && source.delete()) note(source);
        } else {
            copyFile(source, target, replace);
            if (move) {
                if (!source.delete()) throw new IOException("copied, but the original can't be deleted");
                note(source);
            }
        }
        done++;
    }

    private void copyFile(File source, File target, boolean replace) throws IOException {
        File part = temp(target.getParentFile());
        host.temp(part);
        try {
            long written;
            try (InputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(part)) {
                written = pump(in, out, source.getName(), Long.MAX_VALUE);
                out.getFD().sync();
            }
            if (written != source.length() || part.length() != written) throw new IOException("the copy is incomplete");
            part.setLastModified(source.lastModified());
            if (!replace && taken(target)) target = free(target.getParentFile(), target.getName(), false);
            rename(part, target);
            note(target);
        } finally {
            part.delete();
            host.temp(null);
        }
    }

    private long pump(InputStream in, OutputStream out, String name, long limit) throws IOException {
        long total = 0;
        for (int n; (n = in.read(buffer)) > 0; ) {
            check();
            total += n;
            if (total > limit) throw new IOException("too big to extract");
            out.write(buffer, 0, n);
            host.progress(n, name);
        }
        return total;
    }

    // Delete

    /** Removes a file or a whole folder. A link is removed, never followed. */
    void delete(File f) throws Cancelled {
        try {
            erase(f, 0);
            done++;
            note(f);
        } catch (Cancelled e) {
            throw e;
        } catch (IOException e) {
            fail(f, e);
        }
    }

    private void erase(File f, int depth) throws IOException {
        check();
        if (depth > MAX_DEPTH) throw new IOException("too many folders inside folders");
        if (!isLink(f) && f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File child : children) erase(child, depth + 1);
        }
        host.progress(0, f.getName());
        if (!f.delete() && taken(f)) throw new IOException("can't delete");
    }

    // ZIP

    /** Extracts into a new folder next to the archive; nothing appears there unless all of it came out. */
    File extract(File zip, File destination) throws IOException {
        String name = zip.getName();
        if (name.length() > 4 && name.regionMatches(true, name.length() - 4, ".zip", 0, 4))
            name = name.substring(0, name.length() - 4);
        if (name.equals(".") || name.equals("..")) name = "zip";
        File part = temp(destination);
        if (!part.mkdir()) throw new IOException("can't create a folder here");
        host.temp(part);
        boolean finished = false;
        try (ZipFile z = new ZipFile(zip)) {
            // A small archive must not fill the phone.
            long limit = Math.min(destination.getUsableSpace() - (32L << 20), Math.max(1L << 30, zip.length() * 200));
            String top = part.getCanonicalPath() + "/";
            int entries = 0;
            for (Enumeration<? extends ZipEntry> all = z.entries(); all.hasMoreElements(); ) {
                check();
                ZipEntry e = all.nextElement();
                if (++entries > MAX_ENTRIES) throw new IOException("too many files inside");
                File out = new File(part, e.getName());
                if (e.getName().startsWith("/") || !(out.getCanonicalPath() + "/").startsWith(top))
                    throw new IOException("the archive tries to write outside its folder");
                if (e.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) throw new IOException("can't create a folder");
                    continue;
                }
                File parent = out.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("can't create a folder");
                try (InputStream in = z.getInputStream(e); OutputStream o = new FileOutputStream(out)) {
                    limit -= pump(in, o, out.getName(), Math.max(0, limit));
                }
                if (e.getTime() > 0) out.setLastModified(e.getTime());
            }
            File target = new File(destination, name);
            if (taken(target)) target = free(destination, name, true);
            rename(part, target);
            finished = true;
            note(target);
            done++;
            return target;
        } catch (IllegalArgumentException e) {
            throw new IOException("the archive is damaged");
        } finally {
            if (!finished) wipe(part);
            host.temp(null);
        }
    }

    /** Cleans up an unfinished folder or file, even after Cancel. */
    static void wipe(File f) {
        if (!isLink(f) && f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File child : children) wipe(child);
        }
        f.delete();
    }

    File compress(List<File> sources, File destination, String name) throws IOException {
        File part = temp(destination);
        host.temp(part);
        try {
            try (FileOutputStream file = new FileOutputStream(part); ZipOutputStream out = new ZipOutputStream(file)) {
                for (File source : sources) add(out, source, source.getName(), part, 0);
                out.finish();
                file.getFD().sync();
            }
            File target = new File(destination, name);
            if (taken(target)) target = free(destination, name, false);
            rename(part, target);
            note(target);
            done++;
            return target;
        } finally {
            part.delete();
            host.temp(null);
        }
    }

    private void add(ZipOutputStream out, File f, String path, File part, int depth) throws IOException {
        check();
        if (isLink(f) || f.equals(part)) { skipped++; return; }
        if (depth > MAX_DEPTH) throw new IOException("too many folders inside folders");
        boolean dir = f.isDirectory();
        ZipEntry e = new ZipEntry(dir ? path + "/" : path);
        e.setTime(f.lastModified());
        out.putNextEntry(e);
        if (!dir) try (InputStream in = new FileInputStream(f)) {
            pump(in, out, f.getName(), Long.MAX_VALUE);
        }
        out.closeEntry();
        if (dir) {
            File[] children = f.listFiles();
            if (children == null) throw new IOException("can't read " + f.getName());
            for (File child : children) add(out, child, path + "/" + child.getName(), part, depth + 1);
        }
    }
}
