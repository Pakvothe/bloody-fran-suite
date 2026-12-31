package ar.fran.bloody.alarm;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything the app remembers, in one small file in device-protected storage, so alarms can be put back after a
 * reboot before the first unlock. Used only from the main thread.
 */
final class Store {
    static final class Alarm {
        int id;
        int minute = 420, mask;
        boolean enabled = true, vibrate = true, gradual = true;
        /** Stop and Snooze only answer to a long press, so that nobody does it asleep. */
        boolean hold = true;
        int snooze = 10;
        /** Epoch day whose ring is passed over, or 0. */
        long skip;
        /** When it rings next, and when a snooze ends; 0 when not set. */
        long at, snoozeAt;
        /** A sound URI, "" for the default alarm sound, {@link #SILENT} for none. */
        String ringtone = "", label = "";

        Alarm copy() {
            return parseAlarm(line(this).split("\t", -1));
        }

        /** The instant registered with the system. */
        long due() {
            return snoozeAt > 0 && (at == 0 || snoozeAt < at) ? snoozeAt : at;
        }
    }

    static final class Timer {
        int id;
        long total, left, endElapsed, endWall, boot;
        boolean running;
        String label = "";

        /** Time still to go. */
        long remaining(Context c) {
            if (!running) return left;
            long[] r = Core.numbers(Core.LEFT, endElapsed + " " + endWall + " " + boot + " "
                    + SystemClock.elapsedRealtime() + " " + System.currentTimeMillis() + " " + bootCount(c));
            return r == null ? 0 : r[0];
        }
    }

    static final class Watch {
        boolean running;
        long acc, startElapsed, startWall, boot;
        final ArrayList<Long> laps = new ArrayList<>();

        long elapsed(Context c) {
            if (!running) return acc;
            long[] r = Core.numbers(Core.RUN, acc + " " + startElapsed + " " + startWall + " " + boot + " "
                    + SystemClock.elapsedRealtime() + " " + System.currentTimeMillis() + " " + bootCount(c));
            return r == null ? acc : r[0];
        }
    }

    static final String SILENT = "silent";
    static final int MAX_ALARMS = 100, MAX_TIMERS = 30, MAX_CITIES = 50, MAX_LAPS = 999;

    final List<Alarm> alarms = new ArrayList<>();
    final List<Timer> timers = new ArrayList<>();
    final List<String> cities = new ArrayList<>();
    final Watch watch = new Watch();
    private final AtomicFile file;
    private String saved = "";

    private static Store instance;

    static Store get(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext().createDeviceProtectedStorageContext());
        return instance;
    }

    private static long boot = -1;

    /** Cannot change while the process lives. */
    static long bootCount(Context c) {
        if (boot < 0) boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        return boot;
    }

    private Store(Context c) {
        file = new AtomicFile(new File(c.getFilesDir(), "state.txt"));
        try {
            byte[] bytes = file.readFully();
            String checked = Core.run(Core.LOAD, new String(bytes, StandardCharsets.UTF_8));
            // A damaged file is kept aside, so nothing is lost when we write over it.
            if (checked == null || !checked.equals("0") && !checked.startsWith("0\n")) keepAside(bytes);
            if (checked != null) for (String line : checked.split("\n")) read(line.split("\t", -1));
        } catch (FileNotFoundException first) {
            // Nothing saved yet.
        } catch (IOException e) {
            Log.e("alarm", "cannot read the saved state", e);
        }
    }

    private void keepAside(byte[] bytes) {
        try (FileOutputStream out = new FileOutputStream(file.getBaseFile().getPath() + ".bad")) {
            out.write(bytes);
        } catch (IOException e) {
            Log.e("alarm", "cannot keep the damaged file", e);
        }
    }

    private static long n(String s) {
        return Long.parseLong(s);
    }

    private void read(String[] f) {
        switch (f[0]) {
            case "A":
                alarms.add(parseAlarm(f));
                break;
            case "T": {
                Timer t = new Timer();
                t.id = (int) n(f[1]);
                t.total = n(f[2]);
                t.left = n(f[3]);
                t.endElapsed = n(f[4]);
                t.endWall = n(f[5]);
                t.boot = n(f[6]);
                t.running = n(f[7]) == 1;
                t.label = f[8];
                timers.add(t);
                break;
            }
            case "S":
                watch.running = n(f[1]) == 1;
                watch.acc = n(f[2]);
                watch.startElapsed = n(f[3]);
                watch.startWall = n(f[4]);
                watch.boot = n(f[5]);
                for (String lap : f[6].split(" ")) if (!lap.isEmpty()) watch.laps.add(n(lap));
                break;
            case "C":
                cities.add(f[1]);
                break;
            default:
        }
    }

    static Alarm parseAlarm(String[] f) {
        Alarm a = new Alarm();
        a.id = (int) n(f[1]);
        a.minute = (int) n(f[2]);
        a.mask = (int) n(f[3]);
        a.enabled = n(f[4]) == 1;
        a.skip = n(f[5]);
        a.vibrate = n(f[6]) == 1;
        a.gradual = n(f[7]) == 1;
        a.snooze = (int) n(f[8]);
        a.at = n(f[9]);
        a.snoozeAt = n(f[10]);
        a.hold = n(f[11]) == 1;
        a.ringtone = f[12];
        a.label = f[13];
        return a;
    }

    static String line(Alarm a) {
        return "A\t" + a.id + '\t' + a.minute + '\t' + a.mask + '\t' + bit(a.enabled) + '\t' + a.skip + '\t' + bit(a.vibrate)
                + '\t' + bit(a.gradual) + '\t' + a.snooze + '\t' + a.at + '\t' + a.snoozeAt + '\t' + bit(a.hold)
                + '\t' + clean(a.ringtone)
                + '\t' + clean(a.label);
    }

    private static int bit(boolean b) {
        return b ? 1 : 0;
    }

    /** Tabs and line breaks separate fields in the file. */
    static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    void save() {
        StringBuilder s = new StringBuilder();
        for (Alarm a : alarms) s.append(line(a)).append('\n');
        for (Timer t : timers) {
            s.append("T\t").append(t.id).append('\t').append(t.total).append('\t').append(t.left).append('\t')
                    .append(t.endElapsed).append('\t').append(t.endWall).append('\t').append(t.boot).append('\t')
                    .append(bit(t.running)).append('\t').append(clean(t.label)).append('\n');
        }
        s.append("S\t").append(bit(watch.running)).append('\t').append(watch.acc).append('\t').append(watch.startElapsed)
                .append('\t').append(watch.startWall).append('\t').append(watch.boot).append('\t');
        for (int i = 0; i < watch.laps.size(); i++) s.append(i > 0 ? " " : "").append(watch.laps.get(i));
        s.append('\n');
        for (String c : cities) s.append("C\t").append(c).append('\n');
        String text = s.toString();
        if (text.equals(saved)) return;
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(text.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
            saved = text;
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
            Log.e("alarm", "cannot save", e);
        }
    }

    Alarm alarm(int id) {
        for (Alarm a : alarms) if (a.id == id) return a;
        return null;
    }

    Timer timer(int id) {
        for (Timer t : timers) if (t.id == id) return t;
        return null;
    }

    int newAlarmId() {
        int id = 0;
        for (Alarm a : alarms) id = Math.max(id, a.id);
        return id + 1;
    }

    int newTimerId() {
        int id = 0;
        for (Timer t : timers) id = Math.max(id, t.id);
        return id + 1;
    }
}
