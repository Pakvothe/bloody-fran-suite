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
    private String searchable;
    String query;
    private EditText input;
    private View none;

    CityScreen(MainActivity a, String query) {
        super(a);
        this.query = query;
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
        root.addView(Ui.bar(a, a.getString(R.string.add_city), v -> a.closePanel()));
        input = Ui.field(new EditText(a));
        input.setHint(R.string.search);
        input.setText(query);
        input.setSingleLine();
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
            @Override public void afterTextChanged(Editable s) {
                query = Store.clean(s.toString());
                search();
            }
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), 0, dp(16), dp(8));
        root.addView(input, p);
        ListView list = list(adapter);
        list.setItemsCanFocus(false);
        list.setSelector(Ui.round(a, 0, 14));
        list.setOnItemClickListener((l, v, i, row) -> {
            Store s = Store.get(a);
            String id = found.get(i)[0];
            if (!s.cities.contains(id)) {
                s.cities.add(id);
                s.save();
            }
            a.closePanel();
        });
        View results = withEmpty(list, R.drawable.b_search, R.string.no_match);
        none = list.getEmptyView();
        if (searchable == null) none.setVisibility(View.INVISIBLE);
        root.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @Override void start() {
        input.requestFocus();
        input.post(() -> a.getSystemService(InputMethodManager.class).showSoftInput(input, 0));
    }

    private void search() {
        if (searchable == null) return;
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
            LinearLayout row = (LinearLayout) old;
            if (row == null) row = Ui.row(a, 0, " ", " ", null);
            String[] c = found.get(i);
            LinearLayout texts = (LinearLayout) row.getChildAt(0);
            ((TextView) texts.getChildAt(0)).setText(c[1]);
            ((TextView) texts.getChildAt(1)).setText(c[2]);
            return row;
        }
    }
}
