package ar.fran.bloody.alarm;

import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import ar.fran.bloody.Ui;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Search among the system's time zones. */
final class CityScreen extends Screen {
    private final Rows adapter = new Rows();
    // In name order: {id, name, country}.
    private final List<String[]> all = new ArrayList<>();
    private final List<String[]> found = new ArrayList<>();
    private String searchable, query = "";
    private EditText input;
    private TextView none;

    CityScreen(MainActivity a) {
        super(a);
        // Some 400 names: off the main thread, so the screen opens at once.
        new Thread(() -> {
            List<String[]> list = new ArrayList<>();
            for (String id : Cities.all()) list.add(new String[]{id, Cities.name(id), Cities.country(id)});
            Collator order = Collator.getInstance();
            list.sort((x, y) -> order.compare(x[1], y[1]));
            StringBuilder s = new StringBuilder();
            for (String[] c : list) s.append('\n').append(Store.clean(c[1] + " " + c[2] + " " + c[0]));
            a.runOnUiThread(() -> {
                all.addAll(list);
                searchable = s.toString();
                search();
            });
        }).start();
    }

    @Override View create() {
        LinearLayout root = column();
        LinearLayout bar = new LinearLayout(a);
        bar.addView(Ui.button(a, "←", 22, R.color.text, 0, a.getString(R.string.cancel), v -> a.closePanel()));
        input = new EditText(a);
        input.setHint(R.string.search);
        input.setText(query);
        input.setSingleLine();
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        input.setTextColor(a.getColor(R.color.text));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void afterTextChanged(Editable s) {
                query = Store.clean(s.toString());
                search();
            }
        });
        bar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        ListView list = list(adapter);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((p, v, i, row) -> {
            Store s = Store.get(a);
            String id = found.get(i)[0];
            if (!s.cities.contains(id)) {
                s.cities.add(id);
                s.save();
            }
            a.closePanel();
        });
        View results = withEmpty(list, R.string.no_match);
        none = (TextView) list.getEmptyView();
        if (searchable == null) none.setText("…");
        root.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @Override void start() {
        input.requestFocus();
        input.post(() -> a.getSystemService(InputMethodManager.class).showSoftInput(input, 0));
    }

    private void search() {
        if (searchable == null) return;
        if (none != null) none.setText(R.string.no_match);
        found.clear();
        String r = Core.run(Core.SEARCH, query + searchable);
        if (r != null && !r.isEmpty()) {
            for (String i : r.split("\n")) found.add(all.get(Integer.parseInt(i)));
        }
        adapter.notifyDataSetChanged();
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return found.size(); }
        @Override public Object getItem(int i) { return Arrays.asList(found.get(i)); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            TextView t = (TextView) old;
            if (t == null) {
                t = Ui.text(a, "", 17, R.color.text);
                t.setPadding(dp(20), dp(12), dp(20), dp(12));
                t.setMinHeight(dp(52));
            }
            String[] c = found.get(i);
            t.setText(c[2].isEmpty() ? c[1] : c[1] + ", " + c[2]);
            return t;
        }
    }
}
