package ar.fran.bloody.phone;

import java.util.ArrayList;
import java.util.List;

/** Every combination of up to four calls, and the dialing rules. */
public class CallModelTest {
    static final int[] STATES = {0, 1, 2, 3, 4, 7, 8, 9, 10, 11, 12, 13};

    static CallModel.Entry call(int id, int state) {
        return new CallModel.Entry(id, state, CallModel.CAN_HOLD, false, false, false);
    }

    static CallModel of(CallModel.Entry... e) { return CallModel.of(java.util.Arrays.asList(e)); }

    public static void main(String[] args) {
        assert of().main == null;
        CallModel m = of(call(1, CallModel.ACTIVE), call(2, CallModel.RINGING));
        assert m.main.id == 2 && m.other.id == 1 && m.ringing && !m.nearEar;
        assert m.canAnswerAndHold() && m.canEndAndAnswer() && !m.canAddCall;
        m = of(new CallModel.Entry(1, CallModel.ACTIVE, CallModel.SUPPORTS_HOLD, false, false, false), call(2, CallModel.RINGING));
        assert m.canAnswerAndHold();
        m = of(call(1, CallModel.ACTIVE));
        assert m.canHold && !m.held && m.canAddCall && !m.canSwap && !m.canMerge && m.nearEar;
        m = of(call(1, CallModel.HOLDING));
        assert m.held && m.canHold && !m.nearEar;
        m = of(call(1, CallModel.HOLDING), call(2, CallModel.ACTIVE));
        assert m.main.id == 2 && m.other.id == 1 && m.canSwap && !m.canAddCall;
        m = of(call(1, CallModel.HOLDING), call(2, CallModel.DIALING));
        assert m.main.id == 2 && !m.canHold && m.nearEar;
        m = of(call(1, CallModel.HOLDING), call(2, CallModel.RINGING));
        assert m.ringing && !m.canAnswerAndHold() && m.canEndAndAnswer();
        // Children of a conference are not calls of their own; a finished call is not shown.
        m = of(new CallModel.Entry(1, CallModel.ACTIVE, 0, true, false, false),
                new CallModel.Entry(2, CallModel.ACTIVE, 0, true, false, false),
                new CallModel.Entry(3, CallModel.ACTIVE, 0, false, true, false), call(4, CallModel.DISCONNECTED));
        assert m.main.id == 3 && m.other == null && m.manage && !m.canHold;

        // Every mix of up to four calls: something is shown whenever something is alive, and a ringing call wins.
        int n = STATES.length, checked = 0;
        for (int size = 1; size <= 4; size++) {
            for (int code = 0; code < Math.pow(n, size); code++) {
                List<CallModel.Entry> list = new ArrayList<>();
                boolean alive = false, ringing = false;
                for (int i = 0, c = code; i < size; i++, c /= n) {
                    int s = STATES[c % n];
                    list.add(call(i + 1, s));
                    alive |= s != CallModel.DISCONNECTED;
                    ringing |= s == CallModel.RINGING || s == CallModel.SIMULATED_RINGING;
                }
                CallModel x = CallModel.of(list);
                assert (x.main != null) == alive;
                assert x.ringing == ringing;
                assert x.other == null || x.other != x.main;
                assert !ringing || !x.nearEar;
                checked++;
            }
        }
        assert checked == 12 + 144 + 1728 + 20736;

        assert "4636".equals(Rules.secretCode("*#*#4636#*#*"));
        assert Rules.secretCode("*#*##*#*") == null && Rules.secretCode("*#06#") == null;
        assert Rules.secretCode("*#*#12a#*#*") == null;
        assert Rules.isCode("*150#") && Rules.isCode("#31#5550101") && !Rules.isCode("5550101");
    }
}
