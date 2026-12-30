package ar.fran.bloody.weather;

import ar.fran.bloody.NativeCore;
import java.nio.charset.StandardCharsets;

/** The operations of the Blood core (documented in core/weather.blood). The door can be replaced on a PC. */
final class Core {
    interface Door {
        int call(int op, byte[] in, byte[] out);
    }

    static volatile Door door = (op, in, out) -> NativeCore.call(op, in, out);

    static final int FORECAST = 0, VIEW = 1, SEARCH = 2, PLACES = 3, UNITS = 4;
    private static final int TOO_SMALL = -5, MOST = 1 << 20;

    private Core() {}

    /** Null when the core cannot load or refuses the input. */
    static String run(int op, byte[] in) {
        try {
            for (int size = 24 * 1024; ; size *= 4) {
                byte[] out = new byte[size];
                int n = door.call(op, in, out);
                if (n >= 0) return new String(out, 0, n, StandardCharsets.UTF_8);
                if (n != TOO_SMALL || size >= MOST) return null;
            }
        } catch (RuntimeException | UnsatisfiedLinkError | ExceptionInInitializerError | NoClassDefFoundError e) {
            return null;
        }
    }

    static String run(int op, String in) {
        return run(op, in.getBytes(StandardCharsets.UTF_8));
    }
}
