package ar.fran.bloody.mail;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Only while some account wants mail at once: one thread per such account, asleep in IDLE. The phone sleeps too; it is
 * held awake only while something is being done, and one inexact alarm every 24 minutes renews the waits.
 */
public final class Push extends Service {
    private static final String RENEW = "renew";
    private static final long RENEW_MS = 24 * 60_000;
    private static volatile Push running;

    private final Map<Long, Watcher> watchers = new java.util.concurrent.ConcurrentHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback network;
    private volatile Network current;
    private volatile boolean online = true;

    /** False when the system does not allow it to start now. */
    static boolean start(Context c) {
        try {
            c.startForegroundService(new Intent(c, Push.class));
            return true;
        } catch (RuntimeException e) {
            // From the background, Android 12 and later allow it only in some moments.
            return running != null;
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, Push.class));
    }

    static boolean isRunning() { return running != null; }

    /** The alarm: every wait is ended and started again, which also finds connections that died quietly. */
    static void renew() {
        Push p = running;
        if (p == null) return;
        p.alarm();
        for (Watcher w : p.watchers.values()) w.renew();
    }

    private static final long LOOK_MS = 3000;

    /**
     * Looks at the inbox through the connection that is waiting, sparing a new one. False when there is none or it does
     * not answer soon: then it is dead, and is cut. Not for the main thread, nor with the account's lock held.
     */
    static boolean look(long account) {
        Push p = running;
        Watcher w = p == null ? null : p.watchers.get(account);
        return w != null && w.look();
    }

    static void forget(long account) {
        Push p = running;
        if (p == null) return;
        p.main.post(() -> {
            Watcher w = p.watchers.remove(account);
            if (w != null) w.end();
        });
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        // Known from the start: being told of it must not cut the connections that are being made.
        current = cm.getActiveNetwork();
        online = current != null;
        network = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                boolean changed = !n.equals(current);
                current = n;
                online = true;
                if (changed) main.post(() -> {
                    for (Watcher w : watchers.values()) w.reconnect();
                });
            }

            @Override public void onLost(Network n) {
                if (!n.equals(current)) return;
                current = null;
                online = false;
                main.post(() -> {
                    for (Watcher w : watchers.values()) w.reconnect();
                });
            }
        };
        cm.registerDefaultNetworkCallback(network);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, Notify.push(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(1, Notify.push(this));
            }
        } catch (RuntimeException e) {
            Log.w("mail", "foreground", e);
            Poll.periodic(this, 15);
            stopSelf();
            return START_NOT_STICKY;
        }
        running = this;
        Map<Long, Account> wanted = new HashMap<>();
        for (Account a : Store.accounts(this)) {
            if (a.notice == Account.INSTANT && !Store.badPassword(this, a.id)
                    && Store.number(Store.db(this), "SELECT noidle FROM account WHERE id=?", a.id) == 0) {
                wanted.put(a.id, a);
            }
        }
        for (Iterator<Map.Entry<Long, Watcher>> i = watchers.entrySet().iterator(); i.hasNext();) {
            Map.Entry<Long, Watcher> e = i.next();
            if (wanted.containsKey(e.getKey()) && e.getValue().isAlive()) continue;
            e.getValue().end();
            i.remove();
        }
        for (long id : wanted.keySet()) {
            if (watchers.containsKey(id)) continue;
            Watcher w = new Watcher(id);
            watchers.put(id, w);
            w.start();
        }
        if (watchers.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        alarm();
        return START_STICKY;
    }

    private PendingIntent renewal() {
        Intent i = new Intent(this, Wake.class).setData(Uri.parse("bloodymail://" + RENEW));
        return PendingIntent.getBroadcast(this, 0, i, PendingIntent.FLAG_IMMUTABLE);
    }

    private void alarm() {
        getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + RENEW_MS, renewal());
    }

    @Override public void onDestroy() {
        running = null;
        for (Watcher w : watchers.values()) w.end();
        watchers.clear();
        getSystemService(AlarmManager.class).cancel(renewal());
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
        super.onDestroy();
    }

    private final class Watcher extends Thread {
        private final long account;
        private final PowerManager.WakeLock awake;
        private volatile Imap imap;
        private volatile boolean ended, parked;
        private int tries;
        private long parkedAt;
        private boolean kicked;
        private volatile int round;

        Watcher(long account) {
            super("push");
            this.account = account;
            awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mail:push");
            awake.setReferenceCounted(false);
        }

        private void work() { awake.acquire(60_000); }

        private void rest() {
            if (awake.isHeld()) awake.release();
        }

        void end() {
            ended = true;
            drop();
        }

        /** The network changed: the old connection is of no use. */
        void reconnect() {
            work();
            tries = 0;
            drop();
        }

        private void drop() {
            Imap i = imap;
            if (i != null) i.cut();
            synchronized (this) {
                kicked = true;
                notifyAll();
            }
        }

        void renew() {
            work();
            Imap i = imap;
            if (i == null || !parked) {
                synchronized (this) {
                    kicked = true;
                    notifyAll();
                }
                return;
            }
            int waiting = round;
            // Writing to the network is not allowed on the main thread.
            new Thread(() -> {
                try {
                    i.done();
                } catch (IOException e) {
                    i.cut();
                }
            }, "renew").start();
            // No answer in half a minute: the connection is dead.
            main.postDelayed(() -> {
                if (imap == i && round == waiting && parked) i.cut();
            }, 30_000);
        }

        boolean look() {
            Imap i = imap;
            int before = round;
            if (i == null || !parked) return false;
            work();
            try {
                i.done();
            } catch (IOException e) {
                i.cut();
                return false;
            }
            synchronized (this) {
                long end = SystemClock.elapsedRealtime() + LOOK_MS;
                try {
                    // It waits again only after having looked.
                    for (long left; round == before && imap == i && (left = end - SystemClock.elapsedRealtime()) > 0;) {
                        wait(left);
                    }
                } catch (InterruptedException e) {
                    return false;
                }
            }
            if (round != before) return true;
            // Still waiting and silent: dead. Otherwise it is busy bringing mail.
            if (imap == i && parked) i.cut();
            return false;
        }

        private synchronized void pause(long ms) {
            rest();
            try {
                if (!kicked && !ended) wait(ms);
            } catch (InterruptedException e) {
                ended = true;
            }
            kicked = false;
        }

        @Override public void run() {
            Context c = Push.this;
            Link link = Link.of(account);
            Runner.recover(c);
            while (!ended) {
                if (!online) {
                    pause(0);
                    continue;
                }
                Imap open = null;
                parkedAt = 0;
                try {
                    work();
                    Account a = Store.account(c, account);
                    if (a == null) return;
                    imap = open = Link.connect(c, a);
                    if (ended) break;
                    if (!open.has("IDLE")) {
                        Store.db(c).update("account", Store.values("noidle", 1), "id=?", Store.strings(account));
                        Poll.periodic(c, 15);
                        return;
                    }
                    Store.error(c, account, null);
                    Notify.fine(c, account);
                    while (!ended) {
                        work();
                        try {
                            Runner.flush(c, account);
                        } catch (IOException e) {
                            Poll.flush(c, 30_000);
                        }
                        link.lock.lock();
                        try {
                            a = Store.account(c, account);
                            if (a == null) return;
                            Sync.inbox(c, a, open);
                        } finally {
                            link.lock.unlock();
                        }
                        if (open.news) continue;
                        open.timeout(29 * 60_000);
                        synchronized (this) {
                            round++;
                            notifyAll();
                        }
                        open.idle(new Imap.Idle() {
                            @Override public void parked() {
                                parked = true;
                                parkedAt = SystemClock.elapsedRealtime();
                                rest();
                            }

                            @Override public boolean line(String line) {
                                if (!line.matches("(?i)\\* \\d+ (EXISTS|EXPUNGE|FETCH).*")) return false;
                                work();
                                return true;
                            }
                        });
                        parked = false;
                        tries = 0;
                        work();
                        open.timeout(Net.READ_MS);
                    }
                } catch (Imap.BadLogin e) {
                    Account a = Store.account(c, account);
                    if (a != null) Mail.badPassword(c, a);
                    // Trying again with a wrong password only gets the account locked.
                    break;
                } catch (IOException | RuntimeException e) {
                    Log.w("mail", "push " + e.getClass().getSimpleName());
                    // A connection that lasted was good: only those that die at once make the waits longer.
                    if (parkedAt != 0 && SystemClock.elapsedRealtime() - parkedAt > 5 * 60_000) tries = 0;
                    if (!ended) pause(SendFlow.delay(++tries) / 6);
                } finally {
                    parked = false;
                    imap = null;
                    if (open != null) open.close();
                }
            }
            rest();
        }
    }
}
