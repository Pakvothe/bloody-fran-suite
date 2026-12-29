package ar.fran.bloody.files;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;

/**
 * The one long operation that may be running. It belongs to the process, not to a screen: the screen looks at it while
 * it is visible. No service: the screen stays on while it works.
 */
final class Job implements Ops.Host {
    interface Body {
        void run(Ops ops) throws IOException;
    }

    /** A name conflict waiting for the user. */
    static final class Question {
        final File dest;
        final boolean canReplace;
        private final CountDownLatch answered = new CountDownLatch(1);
        private int choice;
        Question(File dest, boolean canReplace) { this.dest = dest; this.canReplace = canReplace; }
    }

    static Job current;

    final int title;
    final Ops ops = new Ops(this);
    volatile long bytes, total;
    volatile String name = "";
    volatile boolean finished, cancel;
    volatile Question question;
    private int forAll = -1;
    private boolean forAllReplaces;
    private final SharedPreferences prefs;

    private Job(Context c, int title) {
        this.title = title;
        prefs = c.getSharedPreferences("files", Context.MODE_PRIVATE);
    }

    static void start(Context context, int title, Iterable<File> measure, Body body) {
        Context c = context.getApplicationContext();
        Job job = current = new Job(c, title);
        new Thread(() -> {
            try {
                if (measure != null) for (File f : measure) job.total += job.size(f, 0);
                body.run(job.ops);
            } catch (Ops.Cancelled e) {
                // What is done stays done.
            } catch (IOException | RuntimeException e) {
                job.ops.failed++;
                if (job.ops.error == null) job.ops.error = e.getMessage();
            }
            if (!job.ops.changed.isEmpty())
                MediaScannerConnection.scanFile(c, job.ops.changed.toArray(new String[0]), null, null);
            job.finished = true;
        }, "job").start();
    }

    private long size(File f, int depth) {
        if (cancel || depth > 64 || Ops.isLink(f)) return 0;
        if (!f.isDirectory()) return f.length();
        long sum = 0;
        File[] children = f.listFiles();
        if (children != null) for (File child : children) sum += size(child, depth + 1);
        return sum;
    }

    /** Deletes what a killed process left half done. */
    static void cleanUp(Context c) {
        SharedPreferences prefs = c.getSharedPreferences("files", Context.MODE_PRIVATE);
        String left = prefs.getString("temp", null);
        if (left == null || current != null && !current.finished) return;
        new Thread(() -> {
            File f = new File(left);
            if (f.getName().startsWith(".bf") && f.getName().endsWith(".part")) Ops.wipe(f);
            prefs.edit().remove("temp").apply();
        }).start();
    }

    void cancel() {
        cancel = true;
        answer(Ops.SKIP, false);
    }

    void answer(int choice, boolean all) {
        Question q = question;
        if (q == null) return;
        if (all) {
            forAll = choice;
            forAllReplaces = q.canReplace;
        }
        q.choice = choice;
        question = null;
        q.answered.countDown();
    }

    @Override public boolean cancelled() { return cancel; }

    @Override public void progress(long more, String current) {
        bytes += more;
        name = current;
    }

    @Override public int ask(File dest, boolean canReplace) {
        // "Replace all" given over files must not silently apply where replacing is impossible.
        if (forAll >= 0 && (forAll != Ops.REPLACE || canReplace && forAllReplaces)) return forAll;
        Question q = new Question(dest, canReplace);
        question = q;
        if (cancel) return Ops.SKIP;
        try {
            q.answered.await();
        } catch (InterruptedException e) {
            return Ops.SKIP;
        }
        return q.choice;
    }

    @Override public String freeName(String name, boolean dir, String[] taken) throws IOException {
        return Core.freeName(name, dir, taken);
    }

    @Override public void temp(File f) {
        if (f == null) prefs.edit().remove("temp").apply();
        else prefs.edit().putString("temp", f.getPath()).commit();
    }
}
