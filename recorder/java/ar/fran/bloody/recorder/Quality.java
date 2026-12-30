package ar.fran.bloody.recorder;

import android.content.Context;

/** Voice: mono, 64 kbps. High: stereo, 128 kbps; Android lowers either to what the encoder of the phone takes. */
final class Quality {
    static final int VOICE = 0, HIGH = 1;

    private Quality() {}

    static int get(Context c) {
        return c.getSharedPreferences("recorder", 0).getInt("quality", VOICE);
    }

    static void set(Context c, int q) {
        c.getSharedPreferences("recorder", 0).edit().putInt("quality", q).apply();
    }

    static int bitRate(int q) { return q == HIGH ? 128_000 : 64_000; }

    static int sampleRate(int q) { return q == HIGH ? 48_000 : 44_100; }
}
