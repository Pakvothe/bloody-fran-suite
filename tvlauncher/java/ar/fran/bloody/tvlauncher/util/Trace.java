package ar.fran.bloody.tvlauncher.util;

/**
 * Perfetto markers. The names are fixed: bench.sh and the traces look them up verbatim.
 * A marker without a paired begin/end on the same thread breaks the trace: always in try/finally.
 */
public final class Trace {
    public static final String SNAPSHOT_READ = "snapshot.read";
    public static final String RECORD_SHELF = "record.shelf";
    public static final String RECORD_PANEL = "record.panel";
    public static final String SYNC_APPS = "sync.apps";
    public static final String FIRST_FRAME = "first.frame";

    private Trace() {}

    public static void begin(String section) {
        android.os.Trace.beginSection(section);
    }

    public static void end() {
        android.os.Trace.endSection();
    }
}
