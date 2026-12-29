package ar.fran.bloody.calculator;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The last calculations, newest first. One `expression TAB result` per line, read only when needed. */
final class History {
    private static final int KEEP = 300;
    private final File file;
    private List<String[]> rows;

    History(Context c) { file = new File(c.getFilesDir(), "history"); }

    List<String[]> rows() {
        if (rows != null) return rows;
        rows = new ArrayList<>();
        try {
            if (file.exists()) for (String line : Files.readAllLines(file.toPath())) {
                String[] p = line.split("\t");
                if (p.length == 2) rows.add(p);
            }
        } catch (IOException | RuntimeException ignored) { /* a damaged history starts over */ }
        Collections.reverse(rows);
        return rows;
    }

    void add(String expression, String result) {
        List<String[]> all = rows();
        if (!all.isEmpty() && all.get(0)[0].equals(expression)) return;
        all.add(0, new String[]{expression, result});
        while (all.size() > KEEP) all.remove(all.size() - 1);
        save();
    }

    /** Forgets the loaded copy; the file stays. */
    void release() { rows = null; }

    void clear() {
        rows().clear();
        save();
    }

    private void save() {
        StringBuilder s = new StringBuilder();
        for (int i = rows.size() - 1; i >= 0; i--) s.append(rows.get(i)[0]).append('\t').append(rows.get(i)[1]).append('\n');
        File next = new File(file.getPath() + ".new");
        try {
            Files.write(next.toPath(), s.toString().getBytes("UTF-8"));
            if (!next.renameTo(file)) next.delete();
        } catch (IOException ignored) { /* the calculation still shows on screen */ }
    }
}
