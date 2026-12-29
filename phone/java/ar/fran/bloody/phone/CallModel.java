package ar.fran.bloody.phone;

import java.util.List;

/**
 * From the calls there are to what the screen shows. Plain Java, so that it works without the Blood core, and pure, so
 * that every combination is tested on the PC. The numbers are those of android.telecom.Call.
 */
final class CallModel {
    static final int NEW = 0, DIALING = 1, RINGING = 2, HOLDING = 3, ACTIVE = 4, DISCONNECTED = 7, SELECT_ACCOUNT = 8,
            CONNECTING = 9, DISCONNECTING = 10, PULLING = 11, AUDIO_PROCESSING = 12, SIMULATED_RINGING = 13;
    static final int CAN_HOLD = 0x1, SUPPORTS_HOLD = 0x2, CAN_MERGE = 0x4, CAN_SWAP = 0x8, CAN_SEPARATE = 0x1000, CAN_DROP = 0x2000;

    static final class Entry {
        final int id, state, abilities;
        final boolean child, conference, conferenceable;

        Entry(int id, int state, int abilities, boolean child, boolean conference, boolean conferenceable) {
            this.id = id;
            this.state = state;
            this.abilities = abilities;
            this.child = child;
            this.conference = conference;
            this.conferenceable = conferenceable;
        }

        boolean can(int ability) { return (abilities & ability) != 0; }
    }

    /** The call shown large, and another one shown as a banner; either may be null. */
    Entry main, other;
    boolean ringing, canHold, held, canMerge, canSwap, canAddCall, manage;
    /** The screen should go dark near the ear, if the sound comes out of the earpiece. */
    boolean nearEar;

    private static int rank(int state) {
        switch (state) {
            case RINGING: case SIMULATED_RINGING: return 8;
            case SELECT_ACCOUNT: return 7;
            case DIALING: case CONNECTING: case PULLING: return 6;
            case ACTIVE: return 5;
            case HOLDING: return 3;
            case NEW: case AUDIO_PROCESSING: return 2;
            case DISCONNECTING: return 1;
            default: return 0;
        }
    }

    static CallModel of(List<Entry> calls) {
        CallModel m = new CallModel();
        int count = 0;
        for (Entry e : calls) {
            // The members of a conference are shown inside it, and what already ended is not shown.
            if (e.child || e.state == DISCONNECTED) continue;
            count++;
            if (m.main == null || rank(e.state) > rank(m.main.state)) {
                m.other = m.main;
                m.main = e;
            } else if (m.other == null || rank(e.state) > rank(m.other.state)) {
                m.other = e;
            }
            if (e.state == DIALING || e.state == CONNECTING || e.state == ACTIVE || e.state == PULLING) m.nearEar = true;
        }
        Entry a = m.main, b = m.other;
        if (a == null) return m;
        m.ringing = a.state == RINGING || a.state == SIMULATED_RINGING;
        if (m.ringing) {
            m.nearEar = false;
            return m;
        }
        boolean talking = a.state == ACTIVE || a.state == HOLDING;
        m.held = a.state == HOLDING;
        m.canHold = talking && a.can(CAN_HOLD);
        m.canMerge = talking && (a.conferenceable || a.can(CAN_MERGE));
        m.canSwap = talking && (a.can(CAN_SWAP) || b != null && b.state == HOLDING);
        // Phones hold one call while there is another: a third one is refused by the network.
        m.canAddCall = talking && count == 1;
        m.manage = a.conference;
        return m;
    }

    /** True if answering can leave the current call waiting instead of ending it. */
    boolean canAnswerAndHold() {
        // While another call rings, telephony takes CAN_HOLD away and leaves only SUPPORTS_HOLD.
        return ringing && other != null && other.state == ACTIVE && other.can(CAN_HOLD | SUPPORTS_HOLD);
    }

    /** True if there is a call that answering could end first. */
    boolean canEndAndAnswer() {
        return ringing && other != null && (other.state == ACTIVE || other.state == HOLDING);
    }
}
