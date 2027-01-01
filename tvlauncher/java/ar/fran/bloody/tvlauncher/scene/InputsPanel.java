package ar.fran.bloody.tvlauncher.scene;

import android.content.Context;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;

import java.util.ArrayList;
import java.util.List;

import ar.fran.bloody.tvlauncher.R;
import ar.fran.bloody.tvlauncher.anim.Animator;
import ar.fran.bloody.tvlauncher.tv.InputsRepository;

/** Inputs: name, status dot and "Signal / No signal". No signal at 60% alpha. */
public final class InputsPanel extends RowsPanel {
    private final InputsRepository repo;
    private final Context context;
    private final List<TvInputInfo> inputs = new ArrayList<>();

    public InputsPanel(Context c, Animator a, InputsRepository repo) {
        super(c, a, c.getString(R.string.inputs), 92);
        this.context = c;
        this.repo = repo;
    }

    public void refresh() {
        inputs.clear();
        inputs.addAll(repo.list());
        rows.clear();
        for (TvInputInfo i : inputs) {
            Row r = new Row(repo.label(i));
            int st = repo.state(i);
            boolean on = st == TvInputManager.INPUT_STATE_CONNECTED;
            r.value = context.getString(on ? R.string.signal_on
                : st == TvInputManager.INPUT_STATE_CONNECTED_STANDBY ? R.string.signal_standby : R.string.signal_off);
            r.dot = on ? 0xFF4CD08A : st == TvInputManager.INPUT_STATE_CONNECTED_STANDBY ? 0xFFE0B04A : 0xFF8A8F9C;
            r.dim = !on;
            rows.add(r);
        }
        rebuild();
    }

    public TvInputInfo get(int i) {
        return i >= 0 && i < inputs.size() ? inputs.get(i) : null;
    }
}
