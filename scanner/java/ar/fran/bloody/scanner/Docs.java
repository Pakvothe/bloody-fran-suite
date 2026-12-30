package ar.fran.bloody.scanner;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.widget.EditText;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import ar.fran.bloody.Sheet;
import ar.fran.bloody.Ui;

/** What can be done with a saved document, from the list and from the viewer. */
final class Docs {
    private Docs() {}

    interface Named { void name(String clean); }

    /** Asks for a file name. */
    static void ask(Activity a, int title, String now, Named done) {
        EditText field = Ui.field(new EditText(a));
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setHint(R.string.name_hint);
        field.setText(now);
        field.setSelectAllOnFocus(true);
        field.requestFocus();
        new Sheet(a, a.getString(title)).view(field).keyboard().primary(a.getString(R.string.save), () -> {
            String clean = Core.fileName(field.getText().toString());
            if (clean == null) Screen.toast(a, R.string.bad_name);
            else done.name(clean);
        }).show();
    }

    private static final int REQUEST_STORAGE = 3;
    private static Runnable waiting;

    /** Runs {@code then} once the app may remove a file: at once, except on Android 10 the first time. */
    private static void mayRemove(Activity a, Runnable then) {
        if (Build.VERSION.SDK_INT != 29
                || a.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            then.run();
            return;
        }
        waiting = then;
        a.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
    }

    /** From the screen's answer to the permission question. */
    static void result(Activity a, int request, int[] results) {
        if (request != REQUEST_STORAGE) return;
        Runnable then = waiting;
        waiting = null;
        if (then == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) then.run();
        else Screen.toast(a, R.string.needs_storage);
    }

    static void menu(Activity a, Library.Doc d, Runnable changed, Runnable gone) {
        new Sheet(a, d.title())
                .row(R.drawable.b_share, a.getString(R.string.share_pdf), null, () -> share(a, d))
                .row(R.drawable.ic_picture, a.getString(R.string.share_pictures), null, () -> sharePictures(a, d))
                .row(R.drawable.ic_open, a.getString(R.string.open_with), null, () -> Screen.start(a, new android.content.Intent(
                        android.content.Intent.ACTION_VIEW).setDataAndType(d.uri(), "application/pdf")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)))
                .row(R.drawable.b_edit, a.getString(R.string.rename), null,
                        () -> mayRemove(a, () -> ask(a, R.string.rename, d.title(), name -> {
                            Jobs.run(() -> {
                                boolean renamed = Library.rename(a.getApplicationContext(), d, name);
                                Jobs.MAIN.post(() -> {
                                    if (!renamed) Screen.toast(a.getApplicationContext(), R.string.rename_failed);
                                    else if (!a.isDestroyed()) changed.run();
                                });
                            });
                        })))
                .danger(R.drawable.b_delete, a.getString(R.string.delete), () -> mayRemove(a, () ->
                        new Sheet(a, d.title()).text(a.getString(R.string.delete_doc_ask))
                                .primary(a.getString(R.string.delete), () -> {
                                    if (Library.delete(a, d)) gone.run();
                                    else Screen.toast(a, R.string.delete_failed);
                                })
                                .secondary(a.getString(R.string.cancel), () -> {})
                                .show()))
                .show();
    }

    static void share(Activity a, Library.Doc d) {
        List<Uri> one = new ArrayList<>();
        one.add(d.uri());
        Screen.start(a, Shares.send(one, "application/pdf"));
    }

    /** The pages of a saved document as JPEG files, made one at a time. */
    static void sharePictures(Activity a, Library.Doc d) {
        Screen.toast(a, R.string.working);
        Jobs.run(() -> {
            List<Uri> uris = new ArrayList<>();
            boolean ok = false;
            try (android.graphics.pdf.PdfRenderer pdf = Library.open(a, d.uri())) {
                File folder = Shares.folder(a);
                String name = Core.fileName(d.title());
                for (int i = 0; i < pdf.getPageCount() && i < 200; i++) {
                    android.graphics.Bitmap b = Library.page(pdf, i, 1240);
                    File f = new File(folder, (name == null ? "page" : name) + " " + (i + 1) + ".jpg");
                    try (OutputStream out = new FileOutputStream(f)) {
                        if (!b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)) throw new IOException();
                    } finally {
                        b.recycle();
                    }
                    uris.add(Shares.uri(f));
                }
                ok = !uris.isEmpty();
            } catch (IOException | RuntimeException failed) {
                android.util.Log.w("scanner", "share", failed);
            }
            boolean done = ok;
            Jobs.MAIN.post(() -> {
                if (a.isDestroyed()) return;
                if (done) Screen.start(a, Shares.send(uris, "image/jpeg"));
                else Screen.toast(a, R.string.share_failed);
            });
        });
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
    }
}
