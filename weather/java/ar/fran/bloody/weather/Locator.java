package ar.fran.bloody.weather;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One position, once: the last one the phone knows if it is recent, else a single fix from the system's
 * LocationManager. Nothing keeps listening after the answer or after {@link #stop}.
 */
final class Locator {
    private static final long RECENT = 30 * 60 * 1000L, PATIENCE = 20_000;

    private final LocationManager manager;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private LocationListener listener;
    private CancellationSignal cancel;
    private Consumer<Location> done;
    private final Runnable timeout = () -> answer(newest(Long.MAX_VALUE));

    Locator(Context c) {
        context = c;
        manager = c.getSystemService(LocationManager.class);
    }

    /** False when location is switched off, or no provider can be asked with a coarse permission. */
    boolean available() {
        return !providers().isEmpty();
    }

    boolean off() {
        return manager != null && Build.VERSION.SDK_INT >= 28 && !manager.isLocationEnabled();
    }

    private List<String> providers() {
        List<String> out = new ArrayList<>();
        if (manager == null) return out;
        if (Build.VERSION.SDK_INT >= 28 && !manager.isLocationEnabled()) return out;
        List<String> all = manager.getProviders(true);
        if (Build.VERSION.SDK_INT >= 31 && all.contains(LocationManager.FUSED_PROVIDER)) out.add(LocationManager.FUSED_PROVIDER);
        if (all.contains(LocationManager.NETWORK_PROVIDER)) out.add(LocationManager.NETWORK_PROVIDER);
        // From Android 12 a coarse permission may ask the GPS too, and gets a rounded answer.
        if (Build.VERSION.SDK_INT >= 31 && all.contains(LocationManager.GPS_PROVIDER)) out.add(LocationManager.GPS_PROVIDER);
        return out;
    }

    private Location newest(long within) {
        Location best = null;
        try {
            for (String p : manager.getProviders(true)) {
                Location l;
                try {
                    l = manager.getLastKnownLocation(p);
                } catch (SecurityException | IllegalArgumentException fineOnly) {
                    continue;
                }
                if (l != null && age(l) <= within && (best == null || age(l) < age(best))) best = l;
            }
        } catch (RuntimeException ignored) { /* a broken provider is no position */ }
        return best;
    }

    private static long age(Location l) {
        return (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000;
    }

    /** {@code done} gets null when no position could be had. Needs the coarse location permission. */
    void find(Consumer<Location> done) {
        stop();
        this.done = done;
        Location known = newest(RECENT);
        List<String> providers = providers();
        if (known != null || providers.isEmpty()) {
            answer(known != null ? known : newest(Long.MAX_VALUE));
            return;
        }
        main.postDelayed(timeout, PATIENCE);
        try {
            String provider = providers.get(0);
            if (Build.VERSION.SDK_INT >= 30) {
                cancel = new CancellationSignal();
                manager.getCurrentLocation(provider, cancel, context.getMainExecutor(),
                        l -> answer(l != null ? l : newest(Long.MAX_VALUE)));
            } else {
                listener = new LocationListener() {
                    @Override public void onLocationChanged(Location l) { answer(l); }
                    @Override public void onStatusChanged(String p, int status, Bundle extras) {}
                    @Override public void onProviderEnabled(String p) {}
                    @Override public void onProviderDisabled(String p) {}
                };
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
            }
        } catch (RuntimeException e) {
            answer(newest(Long.MAX_VALUE));
        }
    }

    private void answer(Location l) {
        Consumer<Location> d = done;
        stop();
        if (d != null) d.accept(l);
    }

    void stop() {
        main.removeCallbacks(timeout);
        done = null;
        if (cancel != null) cancel.cancel();
        cancel = null;
        if (listener != null) manager.removeUpdates(listener);
        listener = null;
    }
}
