package ar.fran.bloody.reader;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One window of a chapter, as the core lays it out. Positions count from the start of the chapter. */
final class Chapter {
    /** Only says why there is no text. */
    boolean failed;
    static final int PARA = 0, HEADING = 1, PRE = 2, RULE = 4, PICTURE = 5;
    static final int RTL = 1, NOHYPHEN = 2, CONTINUED = 4, BREAK_BEFORE = 8;
    static final int BOLD = 1, ITALIC = 2, UNDERLINE = 4, STRIKE = 8, SUP = 16, SUB = 32, MONO = 64, SMALL_CAPS = 128;

    static final class Block {
        int from, to, kind, level, align, indent, left, right, before, after, size, flags, style;
    }

    static final class Run { int from, to, flags, size, link; }

    static final class Picture {
        int at;
        String path, alt;
    }

    static final class Link {
        boolean external;
        String target;
    }

    int units, from, to, anchor = -1;
    boolean rtl;
    String language = "", text = "";
    final List<Block> blocks = new ArrayList<>();
    final List<Run> runs = new ArrayList<>();
    final Map<Integer, Picture> pictures = new HashMap<>();
    final Map<Integer, Link> links = new HashMap<>();

    private static int number(String[] f, int i) { return Integer.parseInt(f[i]); }

    static Chapter parse(byte[] answer) {
        String all = new String(answer, StandardCharsets.UTF_8);
        Chapter c = new Chapter();
        int at = 0;
        while (at < all.length()) {
            int end = all.indexOf('\n', at);
            String line = all.substring(at, end);
            at = end + 1;
            if (line.equals("T")) break;
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "H":
                    c.units = number(f, 1);
                    c.from = number(f, 2);
                    c.to = number(f, 3);
                    c.anchor = number(f, 4) - 1;
                    c.rtl = f[5].equals("1");
                    c.language = f[6];
                    break;
                case "B":
                    Block b = new Block();
                    b.from = number(f, 1);
                    b.to = number(f, 2);
                    b.kind = number(f, 3);
                    b.level = number(f, 4);
                    b.align = number(f, 5);
                    b.indent = number(f, 6);
                    b.left = number(f, 7);
                    b.right = number(f, 8);
                    b.before = number(f, 9);
                    b.after = number(f, 10);
                    b.size = number(f, 11);
                    b.flags = number(f, 12);
                    b.style = number(f, 13);
                    c.blocks.add(b);
                    break;
                case "S":
                    Run r = new Run();
                    r.from = number(f, 1);
                    r.to = number(f, 2);
                    r.flags = number(f, 3);
                    r.size = number(f, 4);
                    r.link = number(f, 5);
                    c.runs.add(r);
                    break;
                case "L":
                    Link l = new Link();
                    l.external = f[2].equals("1");
                    l.target = f[3];
                    c.links.put(number(f, 1), l);
                    break;
                case "I":
                    Picture p = new Picture();
                    p.at = number(f, 1);
                    p.path = f[2];
                    p.alt = f[3];
                    c.pictures.put(p.at, p);
                    break;
                default:
                    break;
            }
        }
        c.text = all.substring(at);
        return c;
    }

    /** The text from a position of the chapter, as far as this window goes. */
    String snippet(int position, int length) {
        int a = Math.max(0, Math.min(position - from, text.length()));
        int b = Math.min(text.length(), a + length);
        if (b > a && Character.isHighSurrogate(text.charAt(b - 1))) b--;
        int line = text.indexOf('\n', a);
        return text.substring(a, line >= a && line < b ? line : b);
    }
}
