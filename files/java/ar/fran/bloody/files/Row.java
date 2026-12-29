package ar.fran.bloody.files;

import java.io.File;

/** One line of any list: a file, a section title, or a shortcut of the home screen. */
final class Row {
    File file;
    boolean dir, header;
    long size, time;
    String name, sub = "";
    /** Home shortcuts only. */
    Runnable action;
    int icon;

    static Row header(String title) {
        Row r = new Row();
        r.header = true;
        r.name = title;
        return r;
    }

    static Row of(File f, Stat s) {
        Row r = new Row();
        r.file = f;
        r.name = f.getName();
        r.dir = s.dir;
        r.size = s.size;
        r.time = s.time;
        return r;
    }
}
