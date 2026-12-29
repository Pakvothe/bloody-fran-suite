package ar.fran.bloody.phone;

import android.app.Notification;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.OutcomeReceiver;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.CallEndpoint;
import android.telecom.CallEndpointException;
import android.telecom.DisconnectCause;
import android.telecom.InCallService;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lives only while there is a call: Telecom binds it and lets it go. It holds what cannot be asked again (who each
 * number is), the notification and the screen-off near the ear; the rest is read from the calls every time.
 * Nothing here touches the Blood core.
 */
public final class PhoneService extends InCallService {
    static PhoneService running;
    /** The app's own screen, while in sight, to offer the way back to a call. */
    static Runnable listener;

    /** What is known of one call. */
    static final class Info {
        final Call call;
        final int id;
        Call.Callback callback;
        String number = "", sim = "";
        Numbers.Who who;
        /** What is left to dial after a pause that waits for a yes. */
        String postDial;

        Info(Call call, int id) {
            this.call = call;
            this.id = id;
        }
    }

    /** Where the sound can go. */
    static final class Route {
        static final int EARPIECE = 0, SPEAKER = 1, BLUETOOTH = 2, WIRED = 3;
        final int type;
        final String name;
        final Object endpoint;

        Route(int type, String name, Object endpoint) {
            this.type = type;
            this.name = name;
            this.endpoint = endpoint;
        }
    }

    private final Map<Call, Info> calls = new LinkedHashMap<>();
    private static int ids = (int) (SystemClock.elapsedRealtime() & 0xfffff) + 1;
    /** The call screen, while it is in sight. */
    private Runnable screen;
    private String posted = "";
    private PowerManager.WakeLock dark;

    private CallAudioState audio;
    private Object endpoint;
    private final List<Object> endpoints = new ArrayList<>();
    private boolean muted;
    /** The route just asked for, shown until the system confirms it. */
    private int pending = -1;

    private Call toneCall;
    private long toneAt;
    private final Runnable toneOff = () -> {
        if (toneCall != null) toneCall.stopDtmfTone();
        toneCall = null;
    };

    @Override public void onCreate() {
        super.onCreate();
        running = this;
    }

    @Override public void onDestroy() {
        clear();
        running = null;
        super.onDestroy();
    }

    @Override public boolean onUnbind(Intent i) {
        clear();
        return super.onUnbind(i);
    }

    private void clear() {
        for (Info i : calls.values()) i.call.unregisterCallback(i.callback);
        calls.clear();
        unpost();
        darken(false);
    }

    @Override public void onCallAdded(Call call) {
        super.onCallAdded(call);
        Info i = new Info(call, ids++);
        i.callback = new Call.Callback() {
            @Override public void onStateChanged(Call c, int state) {
                if (state == Call.STATE_DISCONNECTED) explain(c);
                update();
            }

            @Override public void onDetailsChanged(Call c, Call.Details d) {
                identify(i);
                update();
            }

            @Override public void onParentChanged(Call c, Call parent) { update(); }

            @Override public void onChildrenChanged(Call c, List<Call> children) { update(); }

            @Override public void onConferenceableCallsChanged(Call c, List<Call> others) { update(); }

            @Override public void onPostDialWait(Call c, String rest) {
                i.postDial = rest;
                posted = "";
                update();
                show();
            }
        };
        calls.put(call, i);
        call.registerCallback(i.callback);
        // The notification goes up at once with the number; the name follows.
        identify(i);
        update();
        if (state(call) != Call.STATE_RINGING && state(call) != Call.STATE_DISCONNECTED) show();
    }

    @Override public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        Info i = calls.remove(call);
        if (i != null) call.unregisterCallback(i.callback);
        if (toneCall == call) toneCall = null;
        update();
    }

    @SuppressWarnings("deprecation")
    static int state(Call c) {
        return Build.VERSION.SDK_INT >= 31 ? c.getDetails().getState() : c.getState();
    }

    /** Why a call could not be made or was cut, when the network says so. */
    private void explain(Call c) {
        DisconnectCause d = c.getDetails().getDisconnectCause();
        if (d == null) return;
        int code = d.getCode();
        if (code != DisconnectCause.ERROR && code != DisconnectCause.RESTRICTED && code != DisconnectCause.BUSY) return;
        CharSequence why = d.getDescription() != null ? d.getDescription() : d.getLabel();
        if (why != null && why.length() > 0) Toast.makeText(this, why, Toast.LENGTH_LONG).show();
    }

    /** Fills in number, SIM and contact; the contact is read off the main thread. */
    private void identify(Info i) {
        try {
            Call.Details d = i.call.getDetails();
            PhoneAccountHandle h = d.getAccountHandle();
            if (h != null && i.sim.isEmpty() && Dial.sims(this).size() > 1) i.sim = Dial.simName(this, h);
            Uri u = d.getHandle();
            String number = u == null || d.getHandlePresentation() != TelecomManager.PRESENTATION_ALLOWED ? ""
                    : u.getSchemeSpecificPart() == null ? "" : u.getSchemeSpecificPart();
            if (number.equals(i.number)) return;
            i.number = number;
            i.who = null;
            android.content.Context app = getApplicationContext();
            Bg.run(() -> {
                Numbers.Who who = Numbers.who(app, number);
                // Dropped if the call ended or changed meanwhile.
                Bg.main.post(() -> {
                    if (who == null || calls.get(i.call) != i || !number.equals(i.number)) return;
                    i.who = who;
                    update();
                });
            });
        } catch (RuntimeException e) {
            android.util.Log.e("phone", "identify", e);
        }
    }

    /** The name to show: the contact's, the network's, or the number. Never fails. */
    String name(Info i) {
        try {
            Call.Details d = i.call.getDetails();
            if (d.hasProperty(Call.Details.PROPERTY_CONFERENCE)) return getString(R.string.conference);
            if (i.who != null) return i.who.name;
            Uri u = d.getHandle();
            if (u != null && "voicemail".equals(u.getScheme())) return getString(R.string.voicemail);
            int shown = d.getHandlePresentation();
            if (shown == TelecomManager.PRESENTATION_RESTRICTED) return getString(R.string.private_number);
            if (shown == TelecomManager.PRESENTATION_PAYPHONE) return getString(R.string.payphone);
            String told = d.getCallerDisplayName();
            if (told != null && !told.isEmpty()) return told;
            if (i.number.isEmpty()) return getString(R.string.unknown);
            return Numbers.format(i.number, Numbers.country(this));
        } catch (RuntimeException e) {
            return i.number.isEmpty() ? getString(R.string.unknown) : i.number;
        }
    }

    // The model

    CallModel model() {
        List<CallModel.Entry> list = new ArrayList<>(calls.size());
        for (Info i : calls.values()) {
            Call.Details d = i.call.getDetails();
            list.add(new CallModel.Entry(i.id, state(i.call), d.getCallCapabilities(), i.call.getParent() != null,
                    d.hasProperty(Call.Details.PROPERTY_CONFERENCE), !i.call.getConferenceableCalls().isEmpty()));
        }
        return CallModel.of(list);
    }

    Info info(int id) {
        for (Info i : calls.values()) if (i.id == id) return i;
        return null;
    }

    Info info(Call c) { return calls.get(c); }

    List<Info> all() { return new ArrayList<>(calls.values()); }

    // What can be done

    void answer(int id) {
        Info i = info(id);
        if (i != null && state(i.call) == Call.STATE_RINGING) i.call.answer(VideoProfile.STATE_AUDIO_ONLY);
    }

    /** Ends the current call and takes the ringing one. */
    void endAndAnswer(int current, int ringing) {
        Info c = info(current);
        if (c != null) c.call.disconnect();
        answer(ringing);
    }

    void end(int id) {
        Info i = info(id);
        if (i == null) return;
        if (state(i.call) == Call.STATE_RINGING) i.call.reject(false, null);
        else i.call.disconnect();
    }

    void hold(int id) {
        Info i = info(id);
        if (i == null) return;
        if (state(i.call) == Call.STATE_HOLDING) i.call.unhold();
        else i.call.hold();
    }

    void swap(int main, int other) {
        Info a = info(main), b = info(other);
        if (a != null && a.call.getDetails().can(Call.Details.CAPABILITY_SWAP_CONFERENCE)) a.call.swapConference();
        else if (b != null) b.call.unhold();
    }

    void merge(int main) {
        Info a = info(main);
        if (a == null) return;
        List<Call> others = a.call.getConferenceableCalls();
        if (!others.isEmpty()) a.call.conference(others.get(0));
        else if (a.call.getDetails().can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) a.call.mergeConference();
    }

    void toneDown(int id, char digit) {
        Info i = info(id);
        if (i == null) return;
        // The one still sounding ends now, so that its delayed stop does not cut this one.
        Bg.main.removeCallbacks(toneOff);
        toneOff.run();
        toneCall = i.call;
        toneAt = SystemClock.uptimeMillis();
        i.call.playDtmfTone(digit);
    }

    void toneUp() {
        Bg.main.removeCallbacks(toneOff);
        Bg.main.postDelayed(toneOff, Math.max(0, toneAt + 150 - SystemClock.uptimeMillis()));
    }

    // Sound

    @SuppressWarnings("deprecation")
    @Override public void onCallAudioStateChanged(CallAudioState s) {
        if (Build.VERSION.SDK_INT >= 34) return;
        audio = s;
        muted = s.isMuted();
        pending = -1;
        update();
    }

    @Override public void onCallEndpointChanged(CallEndpoint e) {
        endpoint = e;
        pending = -1;
        update();
    }

    @Override public void onAvailableCallEndpointsChanged(List<CallEndpoint> list) {
        endpoints.clear();
        endpoints.addAll(list);
        posted = "";
        update();
    }

    @Override public void onMuteStateChanged(boolean m) {
        muted = m;
        update();
    }

    boolean muted() { return muted; }

    static boolean busy() { return running != null && !running.calls.isEmpty(); }

    void mute() { setMuted(!muted); }

    private static int type(int endpointType) {
        switch (endpointType) {
            case CallEndpoint.TYPE_SPEAKER: return Route.SPEAKER;
            case CallEndpoint.TYPE_BLUETOOTH: return Route.BLUETOOTH;
            case CallEndpoint.TYPE_WIRED_HEADSET: return Route.WIRED;
            default: return Route.EARPIECE;
        }
    }

    @SuppressWarnings("deprecation")
    int route() {
        if (pending >= 0) return pending;
        if (Build.VERSION.SDK_INT >= 34) return endpoint == null ? Route.EARPIECE : type(((CallEndpoint) endpoint).getEndpointType());
        CallAudioState s = audio != null ? audio : getCallAudioState();
        if (s == null) return Route.EARPIECE;
        switch (s.getRoute()) {
            case CallAudioState.ROUTE_SPEAKER: return Route.SPEAKER;
            case CallAudioState.ROUTE_BLUETOOTH: return Route.BLUETOOTH;
            case CallAudioState.ROUTE_WIRED_HEADSET: return Route.WIRED;
            default: return Route.EARPIECE;
        }
    }

    @SuppressWarnings("deprecation")
    List<Route> routes() {
        List<Route> list = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 34) {
            for (Object o : endpoints) {
                CallEndpoint e = (CallEndpoint) o;
                int t = type(e.getEndpointType());
                list.add(new Route(t, t == Route.BLUETOOTH ? e.getEndpointName().toString() : routeName(t), e));
            }
            return list;
        }
        CallAudioState s = audio != null ? audio : getCallAudioState();
        int mask = s == null ? CallAudioState.ROUTE_SPEAKER | CallAudioState.ROUTE_EARPIECE : s.getSupportedRouteMask();
        int[][] bits = {{CallAudioState.ROUTE_EARPIECE, Route.EARPIECE}, {CallAudioState.ROUTE_WIRED_HEADSET, Route.WIRED},
                {CallAudioState.ROUTE_SPEAKER, Route.SPEAKER}, {CallAudioState.ROUTE_BLUETOOTH, Route.BLUETOOTH}};
        for (int[] b : bits) if ((mask & b[0]) != 0) list.add(new Route(b[1], routeName(b[1]), b[0]));
        return list;
    }

    String routeName(int type) {
        return getString(type == Route.SPEAKER ? R.string.speaker : type == Route.BLUETOOTH ? R.string.bluetooth
                : type == Route.WIRED ? R.string.wired : R.string.earpiece);
    }

    @SuppressWarnings("deprecation")
    void setRoute(Route r) {
        pending = r.type;
        if (Build.VERSION.SDK_INT >= 34) {
            requestCallEndpointChange((CallEndpoint) r.endpoint, getMainExecutor(), new OutcomeReceiver<Void, CallEndpointException>() {
                @Override public void onResult(Void v) {}

                @Override public void onError(CallEndpointException e) {
                    pending = -1;
                    update();
                }
            });
        } else {
            setAudioRoute((Integer) r.endpoint);
        }
        update();
    }

    /** Between the speaker and whatever else is there: headphones if plugged in, the earpiece if not. */
    void toggleSpeaker() {
        boolean on = route() == Route.SPEAKER;
        Route best = null;
        for (Route r : routes()) {
            if (!on && r.type == Route.SPEAKER) best = r;
            else if (on && (r.type == Route.WIRED || r.type == Route.EARPIECE && best == null)) best = r;
        }
        if (best != null) setRoute(best);
    }

    // Screen, notification and darkness

    void watch(Runnable r) {
        screen = r;
        update();
    }

    void show() {
        try {
            startActivity(new Intent(this, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            android.util.Log.e("phone", "show", e);
        }
    }

    void repost() {
        posted = "";
        update();
    }

    private void unpost() {
        posted = "";
        stopForeground(true);
        Notices.manager(this).cancel(Notices.ONGOING);
        Notices.manager(this).cancel(Notices.INCOMING);
    }

    /** Built from a fresh read every time, on the main thread, and posted only when what it says changes. */
    private void update() {
        CallModel m = model();
        Info main = m.main == null ? null : info(m.main.id);
        if (main == null) {
            unpost();
            darken(false);
        } else {
            post(m, main);
            darken(m.nearEar && route() == Route.EARPIECE);
        }
        // Also with no calls left: the screen closes itself.
        if (screen != null) screen.run();
        if (listener != null) listener.run();
    }

    private void post(CallModel m, Info main) {
        Notices.Call n = new Notices.Call();
        n.id = main.id;
        n.name = name(main);
        n.ringing = m.ringing;
        // The call screen already shows it: no banner over it.
        n.quiet = screen != null;
        if (m.main.state == CallModel.ACTIVE) n.since = main.call.getDetails().getConnectTimeMillis();
        n.text = getString(m.ringing ? R.string.incoming : m.main.state == CallModel.HOLDING ? R.string.on_hold
                : m.main.state == CallModel.ACTIVE ? R.string.on_call : R.string.calling);
        if (!main.sim.isEmpty()) n.text += " · " + main.sim;
        n.person = main.who != null ? main.who.contact : main.number.isEmpty() ? null : Uri.fromParts("tel", main.number, null);
        String now = n.id + "|" + n.name + "|" + n.text + "|" + n.ringing + n.quiet + "|" + n.since + "|" + (n.person != null);
        if (now.equals(posted)) return;
        posted = now;
        int id = n.ringing ? Notices.INCOMING : Notices.ONGOING;
        try {
            Notification built = Notices.call(this, n, false);
            startForeground(id, built, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL);
        } catch (RuntimeException refused) {
            // Without a foreground service: a plain notification.
            android.util.Log.e("phone", "foreground", refused);
            try {
                Notices.manager(this).notify(id, Notices.call(this, n, true));
            } catch (RuntimeException e) {
                android.util.Log.e("phone", "notify", e);
            }
        }
        // Notifications can be blocked, or refused the whole screen: a ringing call must be seen anyway.
        if (n.ringing && !n.quiet && !Notices.canRing(this)) show();
        // The service only drops the other one when it replaced it itself.
        Notices.manager(this).cancel(n.ringing ? Notices.ONGOING : Notices.INCOMING);
    }

    /** The screen off while the phone is at the ear. */
    private void darken(boolean on) {
        try {
            if (on) {
                if (dark == null) {
                    PowerManager p = getSystemService(PowerManager.class);
                    if (!p.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return;
                    dark = p.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "phone:ear");
                    dark.setReferenceCounted(false);
                }
                // A limit in case a call is never reported as ended.
                if (!dark.isHeld()) dark.acquire(4 * 60 * 60 * 1000L);
            } else if (dark != null && dark.isHeld()) {
                // The screen comes back when the phone leaves the ear, not against it.
                dark.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY);
            }
        } catch (RuntimeException e) {
            android.util.Log.e("phone", "proximity", e);
        }
    }
}
