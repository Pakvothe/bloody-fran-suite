package ar.fran.bloody.mail;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One account's turn: its own thread for work asked by screens, a lock so that only one thing at a time touches its
 * saved mail, and a connection that is kept for a minute and then closed.
 */
final class Link {
    interface Work<T> {
        T run(Imap imap) throws IOException;
    }

    private static final Map<Long, Link> ALL = new HashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long KEPT_MS = 60_000;

    final long account;
    /** Held around every change of this account's mail, whichever connection does it. */
    final ReentrantLock lock = new ReentrantLock();
    private final ThreadPoolExecutor thread = pool();
    private Imap imap;
    private String signedAs;
    private long used;
    private final Runnable close = () -> later(this::closeIfUnused);

    private Link(long account) { this.account = account; }

    static ThreadPoolExecutor pool() {
        ThreadPoolExecutor e = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    static synchronized Link of(long account) {
        Link l = ALL.get(account);
        if (l == null) ALL.put(account, l = new Link(account));
        return l;
    }

    void later(Runnable r) {
        thread.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                // The account may have been removed halfway.
                android.util.Log.w("mail", e.getClass().getSimpleName(), e);
            }
        });
    }

    static File spill(Context c) {
        File d = new File(c.getCacheDir(), "spill");
        d.mkdirs();
        return d;
    }

    static Imap connect(Context c, Account a) throws IOException {
        String password = Vault.get(c, a.id);
        if (password == null) throw new Imap.BadLogin("");
        return Imap.open(a.imapHost, a.imapPort, a.address, password, spill(c));
    }

    /** Runs with the lock and a connection; a connection that had gone stale is replaced once. */
    <T> T use(Context c, Work<T> work) throws IOException {
        lock.lock();
        try {
            Account a = Store.account(c, account);
            if (a == null) throw new IOException("Removed");
            String as = a.address + "@" + a.imapHost + ":" + a.imapPort;
            if (imap != null && !as.equals(signedAs)) drop();
            for (int attempt = 0; ; attempt++) {
                boolean kept = imap != null;
                try {
                    if (imap == null) {
                        imap = connect(c, a);
                        signedAs = as;
                        if (a.error != null || Store.badPassword(c, a.id)) {
                            Store.error(c, a.id, null);
                            Notify.fine(c, a.id);
                        }
                    }
                    return work.run(imap);
                } catch (Imap.BadLogin e) {
                    drop();
                    Mail.badPassword(c, a);
                    throw e;
                } catch (Imap.Refused e) {
                    throw e;
                } catch (IOException e) {
                    drop();
                    if (!kept || attempt > 0) throw e;
                } catch (RuntimeException e) {
                    drop();
                    throw e;
                }
            }
        } finally {
            used = android.os.SystemClock.uptimeMillis();
            MAIN.removeCallbacks(close);
            MAIN.postDelayed(close, KEPT_MS);
            lock.unlock();
        }
    }

    /** Keeps the connection the account was added with, instead of signing in again. */
    void adopt(Account a, Imap open) {
        lock.lock();
        try {
            drop();
            imap = open;
            signedAs = a.address + "@" + a.imapHost + ":" + a.imapPort;
            used = android.os.SystemClock.uptimeMillis();
            MAIN.removeCallbacks(close);
            MAIN.postDelayed(close, KEPT_MS);
        } finally {
            lock.unlock();
        }
    }

    private void drop() {
        if (imap != null) imap.close();
        imap = null;
    }

    private void closeIfUnused() {
        if (!lock.tryLock()) return;
        try {
            if (android.os.SystemClock.uptimeMillis() - used >= KEPT_MS) drop();
        } finally {
            lock.unlock();
        }
    }

    /** When the account is removed or its password changes. */
    void forget() {
        later(() -> {
            lock.lock();
            try {
                drop();
            } finally {
                lock.unlock();
            }
        });
    }
}
