package ar.fran.bloody.launcher.data;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * The names of the apps prepared for the drawer: A-Z order, section letters and search. The core folds each name once
 * and search reuses that table, so a key press costs one call and no work per app here.
 */
public final class Index {
    /** Place in A-Z order to position in the list given. */
    public final int[] order;
    /** Section of each place: 0 is '#', 1 to 26 are A to Z. */
    public final byte[] letters;
    private final String[] names;
    /** Ready-made search request: only the query at the start changes between calls. Null without the core. */
    private final byte[] request;
    private final byte[] answer;

    private static final int HEAD = 1 + Core.QUERY_ROOM + 2;

    public Index(String[] names, long[] weights) {
        this.names = names;
        int n = Math.min(names.length, 4096);
        order = new int[n];
        letters = new byte[n];
        byte[][] utf = new byte[n][];
        for (int i = 0; i < n; i++) utf[i] = Core.utf8(names[i]);
        byte[] built = Core.index(utf);
        if (built == null) {
            Integer[] plain = new Integer[n];
            for (int i = 0; i < n; i++) plain[i] = i;
            Arrays.sort(plain, (a, b) -> names[a].compareToIgnoreCase(names[b]));
            for (int i = 0; i < n; i++) {
                order[i] = plain[i];
                String s = names[plain[i]];
                char c = s.isEmpty() ? '#' : Character.toUpperCase(s.charAt(0));
                letters[i] = (byte) (c >= 'A' && c <= 'Z' ? c - 'A' + 1 : 0);
            }
            request = answer = null;
            return;
        }
        ByteBuffer b = Core.little(built);
        b.position(2);
        for (int i = 0; i < n; i++) order[i] = b.getShort() & 0xFFFF;
        b.get(letters);
        request = new byte[HEAD + 4 * n + b.remaining()];
        ByteBuffer r = Core.little(request);
        r.putShort(1 + Core.QUERY_ROOM, (short) n);
        for (int i = 0; i < n; i++) r.putInt(HEAD + 4 * i, (int) Math.min(0xFFFFFFFFL, Math.max(0, weights[order[i]])));
        System.arraycopy(built, b.position(), request, HEAD + 4 * n, b.remaining());
        answer = new byte[2 + 2 * n];
    }

    /** Places (in A-Z order) that match, best first. */
    public int[] search(String query) {
        int n = order.length;
        if (request != null) {
            byte[] q = Core.utf8(query);
            int len = Math.min(q.length, Core.QUERY_ROOM);
            Arrays.fill(request, 1, 1 + Core.QUERY_ROOM, (byte) 0);
            request[0] = (byte) len;
            System.arraycopy(q, 0, request, 1, len);
            if (Core.search(request, answer) >= 2) {
                ByteBuffer a = Core.little(answer);
                int[] found = new int[a.getShort() & 0xFFFF];
                for (int i = 0; i < found.length; i++) found[i] = a.getShort() & 0xFFFF;
                return found;
            }
        }
        String q = query.trim().toLowerCase();
        int[] found = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) if (names[order[i]].toLowerCase().contains(q)) found[m++] = i;
        return Arrays.copyOf(found, m);
    }
}
