package ar.fran.bloody.scanner;

import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** One saved document, page by page. */
public final class DocumentActivity extends BloodyActivity {
    static final String ID = "id";

    private final Library.Doc doc = new Library.Doc();
    /** Touched only on the job thread. */
    private PdfRenderer pdf;
    private float[] shapes;
    private boolean broken;
    private ListView list;
    private final Set<Integer> pending = new HashSet<>();
    private final LruCache<Integer, Bitmap> pages = new LruCache<Integer, Bitmap>(16 << 20) {
        @Override protected int sizeOf(Integer key, Bitmap b) { return b.getByteCount(); }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        doc.id = getIntent().getLongExtra(ID, -1);
        Uri uri = getIntent().getData();
        if (uri == null || doc.id < 0) {
            finish();
            return;
        }
        doc.name = "";
        build();
        Jobs.run(() -> {
            String name = null;
            float[] found = null;
            try (Cursor q = getContentResolver().query(doc.uri(), new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (q != null && q.moveToFirst()) name = q.getString(0);
                pdf = Library.open(this, doc.uri());
                int n = Math.min(pdf.getPageCount(), 2000);
                found = new float[n];
                for (int i = 0; i < n; i++) {
                    try (PdfRenderer.Page p = pdf.openPage(i)) {
                        found[i] = p.getHeight() / (float) Math.max(1, p.getWidth());
                    }
                }
            } catch (IOException | RuntimeException unreadable) {
                android.util.Log.w("scanner", "open", unreadable);
            }
            String called = name;
            float[] measured = found;
            Jobs.MAIN.post(() -> {
                if (isDestroyed()) return;
                if (called == null) {
                    finish();
                    return;
                }
                doc.name = called;
                shapes = measured;
                broken = measured == null;
                build();
            });
        });
    }

    @Override protected void onDestroy() {
        Jobs.run(() -> {
            if (pdf != null) pdf.close();
            pdf = null;
        });
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        Docs.result(this, request, results);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        pages.evictAll();
        build();
    }

    private void renamed() {
        // The copy made on Android 10 is another file: a screen restored later must find that one.
        setIntent(getIntent().setData(doc.uri()).putExtra(ID, doc.id));
        build();
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.bar(this, doc.title(), v -> finish(),
                Ui.iconButton(this, R.drawable.b_share, getString(R.string.share_pdf), false, v -> Docs.share(this, doc)),
                Ui.iconButton(this, R.drawable.b_more, getString(R.string.options), false,
                        v -> Docs.menu(this, doc, this::renamed, this::finish))));
        if (broken) {
            root.addView(Ui.empty(this, R.drawable.ic_pdf, getString(R.string.open_failed), null),
                    new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            list = new ListView(this);
            list.setDivider(null);
            list.setSelector(new android.graphics.drawable.ColorDrawable(0));
            list.setAdapter(adapter);
            root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        setScreen(Screen.centered(root, 800));
    }

    private void make(int i, int width) {
        if (!pending.add(i)) return;
        Jobs.run(() -> {
            Bitmap b = null;
            try {
                if (pdf != null) b = Library.page(pdf, i, width);
            } catch (RuntimeException | OutOfMemoryError bad) {
                android.util.Log.w("scanner", "page", bad);
            }
            Bitmap made = b;
            Jobs.MAIN.post(() -> {
                if (made == null) return;
                pending.remove(i);
                pages.put(i, made);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return shapes == null ? 0 : shapes.length; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            FrameLayout row = (FrameLayout) old;
            if (row == null) {
                row = new FrameLayout(DocumentActivity.this) {
                    @Override protected void onMeasure(int w, int h) {
                        int width = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight();
                        int height = Math.round(width * (Float) getTag()) + getPaddingTop() + getPaddingBottom();
                        super.onMeasure(w, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
                    }
                };
                Screen.pad(row, 12, 6);
                ImageView v = new ImageView(DocumentActivity.this);
                v.setBackgroundColor(0xFFFFFFFF);
                v.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(v, new FrameLayout.LayoutParams(-1, -1));
            }
            row.setTag(shapes[i]);
            ImageView v = (ImageView) row.getChildAt(0);
            Bitmap b = pages.get(i);
            v.setImageBitmap(b);
            v.setContentDescription(getString(R.string.page_of, i + 1, shapes.length));
            if (b == null) {
                make(i, Math.min(1400, parent.getWidth() - Ui.dp(DocumentActivity.this, 24)));
            }
            return row;
        }
    };
}
