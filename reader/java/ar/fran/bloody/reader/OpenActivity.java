package ar.fran.bloody.reader;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** "Open with" from another app. The grant lasts only as long as this screen, so the book is copied here. */
public final class OpenActivity extends BloodyActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        if (uri == null || !("content".equals(uri.getScheme()) || "file".equals(uri.getScheme()))) {
            finish();
            return;
        }
        setScreen(Ui.empty(this, R.drawable.ic_book, getString(R.string.opening), null));
        Context app = getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String id = null;
            int error = 0;
            try {
                // Never one of our own files handed back to us.
                if ("file".equals(uri.getScheme()) && uri.getPath() != null && uri.getPath().contains(app.getPackageName())) {
                    throw new Problem(R.string.error_gone);
                }
                id = Importer.take(app, uri, false, "");
            } catch (Throwable t) {
                error = Problem.of(t);
            }
            Store.Book b = id == null ? null : Store.of(app).book(id);
            int why = error;
            main.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (b == null) {
                    setScreen(Ui.empty(this, R.drawable.ic_book, getString(why), Ui.primary(this, getString(R.string.close), v -> finish())));
                    return;
                }
                Intent library = new Intent(this, LibraryActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivities(new Intent[] {library, LibraryActivity.reader(this, b)});
                finish();
            });
        }).start();
    }
}
