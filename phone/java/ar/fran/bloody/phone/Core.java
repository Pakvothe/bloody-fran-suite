package ar.fran.bloody.phone;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/**
 * The operations of the Blood core; see the top of core/phone.blood. Every caller has to work with a null answer: a core
 * that does not load leaves search, grouping and pasting poorer, and nothing else. The call screen never comes here.
 */
final class Core {
    static final int CLEAN = 0, SAME = 1, SEARCH = 2, GROUP = 3;

    private Core() {}

    static String call(int op, String input) {
        try {
            byte[] in = input.getBytes(StandardCharsets.UTF_8);
            // Room for the answer the first time: a second try runs the whole operation again.
            for (int capacity = Math.max(4096, Math.min(1 << 20, in.length)); capacity <= 1 << 22; capacity *= 8) {
                byte[] out = new byte[capacity];
                int n = NativeCore.call(op, in, out);
                if (n >= 0) return new String(out, 0, n, StandardCharsets.UTF_8);
                if (n != -5) return null;
            }
        } catch (Throwable broken) {
            // A missing or damaged library throws errors, not exceptions.
            android.util.Log.e("phone", "core", broken);
        }
        return null;
    }

    /** True if both ring the same phone. Without the core, only if written alike. */
    static boolean same(String country, String a, String b) {
        String r = call(SAME, country + "\n" + line(a) + "\n" + line(b));
        return r == null ? line(a).equals(line(b)) : r.equals("1");
    }

    /** A value that goes in one field of one line. */
    static String line(String s) {
        if (s == null) return "";
        return s.indexOf('\n') < 0 && s.indexOf('\t') < 0 ? s : s.replace('\n', ' ').replace('\t', ' ');
    }
}
