package ar.fran.bloody.mail;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;
import java.io.IOException;

/**
 * Two jobs: the periodic one for accounts that ask to be looked at every 15 or 30 minutes, and one that sends what
 * waits on the phone as soon as there is network, also after the app is gone.
 */
public final class Poll extends JobService {
    private static final int PERIODIC = 1, FLUSH = 2;
    private static volatile boolean flushing;

    static void periodic(Context c, int minutes) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (minutes == 0) {
            s.cancel(PERIODIC);
            return;
        }
        JobInfo there = s.getPendingJob(PERIODIC);
        // Scheduling again would start the period over.
        if (there != null && there.getIntervalMillis() == minutes * 60_000L) return;
        s.schedule(new JobInfo.Builder(PERIODIC, new ComponentName(c, Poll.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(minutes * 60_000L).setPersisted(true)
                .build());
    }

    static void flush(Context c, long delay) {
        // Scheduling over a running job stops it; the running one looks again when it ends.
        if (flushing) return;
        c.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(FLUSH, new ComponentName(c, Poll.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(Math.max(0, delay))
                        .setPersisted(true).build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        boolean flush = params.getJobId() == FLUSH;
        if (flush) flushing = true;
        new Thread(() -> {
            long next = 0;
            try {
                Runner.recover(this);
                if (flush) next = drain();
                else look();
            } catch (RuntimeException e) {
                Log.w("mail", e);
            } finally {
                jobFinished(params, false);
                if (flush) {
                    flushing = false;
                    // Again: something may have been queued while this one ran.
                    long now = Runner.next(this, 0);
                    if (now > 0) {
                        flush(this, Math.max(next > 0 ? 30_000 : 0, now - System.currentTimeMillis()));
                    }
                }
            }
        }, "job").start();
        return true;
    }

    /** Sends what is due, waiting here for what is due within seconds. Gives 1 when something failed. */
    private long drain() {
        long failed = 0;
        // Attachments of a message being sent may still be copying.
        for (int i = 0; i < 120 && Store.number(Store.db(this), "SELECT COUNT(*) FROM outbox WHERE state=?",
                SendFlow.STAGING) > 0; i++) {
            android.os.SystemClock.sleep(500);
        }
        for (int round = 0; round < 3; round++) {
            long next = Runner.next(this, 0);
            long wait = next - System.currentTimeMillis();
            if (next == 0 || wait > 20_000) break;
            if (wait > 0) android.os.SystemClock.sleep(wait + 100);
            for (Account a : Store.accounts(this)) {
                try {
                    Runner.flush(this, a.id);
                } catch (IOException e) {
                    failed = 1;
                }
            }
        }
        return failed;
    }

    private void look() {
        boolean instant = false;
        for (Account a : Store.accounts(this)) {
            boolean noIdle = a.notice == Account.INSTANT
                    && Store.number(Store.db(this), "SELECT noidle FROM account WHERE id=?", a.id) != 0;
            instant |= a.notice == Account.INSTANT && !noIdle;
            if (a.notice == Account.OPEN || Store.badPassword(this, a.id)) continue;
            // With the service up, its accounts are looked after.
            if (a.notice == Account.INSTANT && !noIdle && Push.isRunning()) continue;
            long last = Store.number(Store.db(this), "SELECT synced FROM account WHERE id=?", a.id);
            if (a.notice == Account.MIN30 && System.currentTimeMillis() - last < 25 * 60_000) continue;
            try {
                Runner.flush(this, a.id);
            } catch (IOException e) {
                Log.w("mail", "flush " + e.getClass().getSimpleName());
            }
            try {
                Link.of(a.id).use(this, imap -> {
                    Sync.inbox(this, a, imap);
                    return null;
                });
            } catch (IOException e) {
                Log.w("mail", "poll " + e.getClass().getSimpleName());
            }
        }
        if (instant && !Push.isRunning()) Push.start(this);
    }

    @Override public boolean onStopJob(JobParameters params) {
        // The work goes on in this process; its sockets give up by themselves.
        return true;
    }
}
