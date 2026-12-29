package ar.fran.bloody.files;

import ar.fran.bloody.NativeCore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The calls to the Blood core: records separated by `/`, which no file name can have. */
final class Core {
    static final int SORT = 0, MATCH = 1, FREE_NAME = 2, DESCRIBE = 3, DUPLICATES = 4, BIGGEST = 5;

    /** Builds one request. */
    static final class Request {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        Request(String header) { put(header); }

        private void put(String s) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            bytes.write(b, 0, b.length);
        }

        Request add(String record) {
            bytes.write('/');
            put(record);
            return this;
        }

        String run(int op) throws IOException {
            byte[] in = bytes.toByteArray();
            for (int cap = in.length * 4 + 4096; ; cap *= 4) {
                byte[] out = new byte[cap];
                int n = NativeCore.call(op, in, out);
                if (n >= 0) return new String(out, 0, n, StandardCharsets.UTF_8);
                if (n != -5 || cap > 1 << 26) throw new IOException("core error " + n);
            }
        }
    }

    private Core() {}

    /** `0,4,2` to numbers. */
    static int[] numbers(String list) {
        if (list.isEmpty()) return new int[0];
        String[] parts = list.split(",");
        int[] out = new int[parts.length];
        for (int i = 0; i < out.length; i++) out[i] = Integer.parseInt(parts[i]);
        return out;
    }

    static String freeName(String name, boolean dir, String[] taken) throws IOException {
        Request r = new Request((dir ? "d" : "f") + name);
        for (String t : taken) r.add(t);
        return r.run(FREE_NAME);
    }
}
