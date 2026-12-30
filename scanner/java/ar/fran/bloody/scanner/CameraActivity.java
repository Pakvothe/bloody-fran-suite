package ar.fran.bloody.scanner;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import ar.fran.bloody.BloodyActivity;
import ar.fran.bloody.Ui;

/** The camera, to take a page or to read a code. Pictures already taken work without it. */
public final class CameraActivity extends BloodyActivity implements Camera.Listener, TextureView.SurfaceTextureListener {
    static final String CODE = "code", REPLACE = "replace";
    private static final int ASK = 1, PICK = 2;

    private boolean code;
    private Draft draft;
    private Camera camera;
    private TextureView preview;
    private View working;
    private ImageView torch;
    private View shutter;
    private boolean torchOn, started, busy, asked, broken;
    /** A frame is being read: the next ones are dropped. */
    private volatile boolean reading;
    private volatile boolean looking;
    /** Until then the processor rests: after a frame, as long as it took, so that a slow phone stays cool. */
    private volatile long rested;
    private int frames;
    private String last;
    private long quietUntil;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        code = getIntent().getBooleanExtra(CODE, false);
        asked = saved != null && saved.getBoolean("asked");
        draft = Screen.draft(this);
        preview = new TextureView(this);
        preview.setSurfaceTextureListener(this);
        camera = new Camera(this, preview, !code, this);
        build();
        if (code) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("asked", asked);
    }

    private boolean allowed() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        broken = false;
        quietUntil = android.os.SystemClock.uptimeMillis() + 3000;
        build();
        if (camera.exists() && !allowed() && !asked) {
            asked = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, ASK);
        }
        open();
    }

    @Override protected void onStop() {
        started = false;
        looking = false;
        torchOn = false;
        camera.torch(false);
        camera.stop();
        super.onStop();
    }

    private void open() {
        if (started && camera.exists() && allowed() && !broken && !busy) {
            looking = true;
            camera.start();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (request != ASK) return;
        build();
        open();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        camera.stop();
        build();
        open();
    }

    private ImageView button(int icon, int description, View.OnClickListener click) {
        ImageView v = Ui.iconButton(this, icon, getString(description), false, click);
        v.setImageDrawable(Ui.icon(this, icon, R.color.on_accent, 26));
        v.setBackground(Ui.round(this, 0x33FFFFFF, 999));
        return v;
    }

    private TextView pill(CharSequence s, View.OnClickListener click) {
        TextView t = Ui.text(this, s, 16, R.color.on_accent);
        t.setTypeface(Ui.strong(this));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 56));
        t.setMinWidth(Ui.dp(this, 56));
        Screen.pad(t, 16, 8);
        t.setBackground(Ui.round(this, 0x33FFFFFF, 999));
        t.setFocusable(true);
        t.setOnClickListener(click);
        return t;
    }

    private void build() {
        Screen.detach(preview);
        boolean wide = Screen.wide(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        // Back and the light: at the top, or at the start when the screen lies on its side.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        Screen.pad(top, 8, 8);
        top.addView(button(R.drawable.b_back, R.string.b_back, v -> finish()),
                new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        top.addView(new View(this), new LinearLayout.LayoutParams(wide ? 1 : 0, wide ? 0 : 1, 1));
        torch = null;
        if (camera.hasTorch && allowed()) {
            torch = button(R.drawable.ic_light, torchOn ? R.string.flash_off : R.string.flash_on, v -> light());
            top.addView(torch, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
            tint();
        }
        root.addView(top, new LinearLayout.LayoutParams(wide ? -2 : -1, wide ? -1 : -2));

        root.addView(view(), new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1));
        root.addView(controls(wide), new LinearLayout.LayoutParams(wide ? -2 : -1, wide ? -1 : -2));

        FrameLayout all = new FrameLayout(this);
        all.addView(root);
        Screen.detach(working == null ? new View(this) : working);
        working = Screen.working(this);
        working.setVisibility(busy ? View.VISIBLE : View.GONE);
        all.addView(working);
        setScreen(all);
        all.setBackgroundColor(0xFF000000);
    }

    /** The preview in its own shape, or why there is none. */
    private View view() {
        if (!camera.exists() || !allowed() || broken) {
            View action = null;
            int why = !camera.exists() ? R.string.camera_none : !allowed() ? R.string.camera_off : R.string.camera_failed;
            if (camera.exists() && !allowed()) action = Ui.primary(this, getString(R.string.camera_allow), v -> allow());
            else if (broken) action = Ui.primary(this, getString(R.string.retry), v -> {
                broken = false;
                build();
                open();
            });
            LinearLayout empty = Ui.empty(this, R.drawable.ic_picture, getString(why), action);
            empty.setBackground(Ui.shape(this, getColor(R.color.bg), 14));
            FrameLayout box = new FrameLayout(this);
            box.addView(empty, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
            return box;
        }
        float shape = camera.shape();
        FrameLayout framed = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h);
                if (width > height * shape) width = Math.round(height * shape);
                else height = Math.round(width / shape);
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        };
        framed.addView(preview);
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(camera::fit));
        if (code) framed.addView(new Aim(this));
        FrameLayout box = new FrameLayout(this);
        box.addView(framed, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        TextView hint = Ui.text(this, getString(code ? R.string.point_code : R.string.point_paper), 15, R.color.on_accent);
        hint.setGravity(Gravity.CENTER);
        // With very large system text it would cover what is aimed at.
        hint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.min(hint.getTextSize(), Ui.dp(this, 20)));
        hint.setBackground(Ui.shape(this, 0x99000000, 999));
        Screen.pad(hint, 16, 8);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        p.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 12));
        box.addView(hint, p);
        return box;
    }

    private View controls(boolean wide) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER);
        Screen.pad(l, 12, 12);
        shutter = null;
        if (code) {
            TextView from = pill(getString(R.string.from_picture), v -> Screen.choosePicture(this, PICK));
            from.setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(this, R.drawable.ic_picture, R.color.on_accent, 24), null, null, null);
            from.setCompoundDrawablePadding(Ui.dp(this, 8));
            l.addView(from, new LinearLayout.LayoutParams(-2, -2));
            return l;
        }
        FrameLayout first = new FrameLayout(this), last = new FrameLayout(this);
        ImageView gallery = button(R.drawable.ic_picture, R.string.from_gallery, v -> Screen.choosePicture(this, PICK));
        first.addView(gallery, new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.CENTER));
        int n = draft.pages.size();
        if (n > 0 && getIntent().getStringExtra(REPLACE) == null) {
            last.addView(pill(getString(R.string.done_pages, n), v -> toPages(null)),
                    new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        }
        shutter = new Shutter(this);
        shutter.setContentDescription(getString(R.string.take_photo));
        shutter.setOnClickListener(v -> take());
        boolean can = camera.exists() && allowed() && !broken;
        shutter.setEnabled(can);
        shutter.setAlpha(can ? 1 : 0.3f);
        View[] order = wide ? new View[]{last, shutter, first} : new View[]{first, shutter, last};
        for (View v : order) {
            if (v == shutter) l.addView(v, new LinearLayout.LayoutParams(Ui.dp(this, 80), Ui.dp(this, 80)));
            else l.addView(v, new LinearLayout.LayoutParams(wide ? Ui.dp(this, 96) : 0, wide ? 0 : -2, 1));
        }
        return l;
    }

    /** A white ring and disc, the shape every camera uses. */
    private static final class Shutter extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Shutter(android.content.Context c) {
            super(c);
            setFocusable(true);
            setClickable(true);
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) / 2f, ring = r / 10;
            paint.setColor(0xFFFFFFFF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ring);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r - ring, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isPressed() ? getContext().getColor(R.color.action) : 0xFFFFFFFF);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r - ring * 2.5f, paint);
        }
    }

    /** The corners of the square that is read. */
    private static final class Aim extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Aim(android.content.Context c) {
            super(c);
        }

        @Override protected void onDraw(Canvas c) {
            float side = Math.min(getWidth(), getHeight()) * 0.8f, l = (getWidth() - side) / 2, t = (getHeight() - side) / 2;
            float arm = side / 8;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            // White over a dark edge: seen on paper and on a black table alike.
            for (int pass = 0; pass < 2; pass++) {
                paint.setStrokeWidth(Ui.dp(getContext(), pass == 0 ? 7 : 4));
                paint.setColor(pass == 0 ? 0x80000000 : 0xFFFFFFFF);
                for (int i = 0; i < 4; i++) {
                    float x = i % 2 == 0 ? l : l + side, y = i < 2 ? t : t + side;
                    c.drawLine(x, y, x + (i % 2 == 0 ? arm : -arm), y, paint);
                    c.drawLine(x, y, x, y + (i < 2 ? arm : -arm), paint);
                }
            }
        }
    }

    private void allow() {
        // After "don't ask again" Android answers no without showing anything: send to the app's settings.
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, ASK);
        } else {
            Screen.start(this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        }
    }

    private void tint() {
        torch.setBackground(Ui.round(this, torchOn ? getColor(R.color.action) : 0x33FFFFFF, 999));
        torch.setContentDescription(getString(torchOn ? R.string.flash_off : R.string.flash_on));
    }

    private void light() {
        torchOn = !torchOn;
        camera.torch(torchOn);
        tint();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { open(); }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { camera.fit(); }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
        camera.stop();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}

    @Override public void failed() {
        broken = true;
        busy = false;
        camera.stop();
        build();
    }

    private void busy(boolean on) {
        busy = on;
        working.setVisibility(on ? View.VISIBLE : View.GONE);
        // Coming back from the picture chooser the camera was left closed while busy.
        if (!on) open();
    }

    private void take() {
        if (busy) return;
        busy(true);
        camera.capture();
    }

    // ---- a page ----

    @Override public void picture(byte[] jpeg) {
        Jobs.run(() -> {
            String id = draft.freshId();
            File file = new File(draft.dir, id + ".photo.jpg"), part = new File(draft.dir, id + ".photo.jpg.part");
            try (FileOutputStream out = new FileOutputStream(part)) {
                out.write(jpeg);
                out.getFD().sync();
            } catch (IOException full) {
                part.delete();
                rejected(R.string.photo_failed);
                return;
            }
            if (!part.renameTo(file)) {
                rejected(R.string.photo_failed);
                return;
            }
            page(id, file, Images.orientation(new ByteArrayInputStream(jpeg)));
        });
    }

    private void rejected(int message) {
        Jobs.MAIN.post(() -> {
            if (isDestroyed()) return;
            busy(false);
            Screen.toast(this, message);
        });
    }

    /** On the job thread: finds the sheet of a kept photo and takes it into the document. */
    private void page(String id, File file, int orientation) {
        Draft.Page p = new Draft.Page();
        p.id = id;
        p.orientation = orientation;
        p.look = getSharedPreferences("scanner", MODE_PRIVATE).getInt("look", Draft.COLOR);
        try {
            Images.findCorners(file, orientation, p.corners);
        } catch (IOException | RuntimeException bad) {
            file.delete();
            rejected(R.string.picture_failed);
            return;
        }
        Jobs.MAIN.post(() -> {
            String replace = getIntent().getStringExtra(REPLACE);
            Draft.Page old = replace == null ? null : draft.byId(replace);
            if (old == null) {
                draft.add(p, draft.pages.size());
            } else {
                p.look = old.look;
                draft.add(p, draft.indexOf(replace));
                draft.remove(old);
            }
            if (isDestroyed()) return;
            busy = false;
            toPages(id);
        });
    }

    private void toPages(String crop) {
        startActivity(new Intent(this, PagesActivity.class).putExtra(PagesActivity.CROP, crop)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    // ---- a code ----

    @Override public boolean wants() { return looking && !reading && android.os.SystemClock.uptimeMillis() >= rested; }

    @Override public void frame(byte[] gray, int width, int height) {
        if (!wants()) return;
        reading = true;
        int n = frames++;
        gray[0] = (byte) n;
        gray[1] = (byte) (n >> 8);
        gray[2] = 0;
        gray[3] = 0;
        Jobs.run(() -> {
            Core.Code found = null;
            long start = android.os.SystemClock.uptimeMillis();
            try {
                found = Core.frame(gray);
            } finally {
                long now = android.os.SystemClock.uptimeMillis();
                rested = now + Math.min(600, now - start);
                Core.Code f = found;
                Jobs.MAIN.post(() -> {
                    reading = false;
                    seen(f);
                });
            }
        });
    }

    private void seen(Core.Code found) {
        if (found == null || !looking || isDestroyed()) return;
        long now = android.os.SystemClock.uptimeMillis();
        // Coming back from a result the phone still points at the same code.
        if (found.text.equals(last) && now < quietUntil) return;
        last = found.text;
        looking = false;
        preview.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        show(found);
    }

    private void show(Core.Code found) {
        startActivity(new Intent(this, ResultActivity.class).putExtra(ResultActivity.TEXT, found.text)
                .putExtra(ResultActivity.FORMAT, found.format));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        busy(true);
        if (code) {
            Jobs.run(() -> {
                Core.Code found = null;
                boolean readable = true;
                // Small first; a dense code in a large picture needs its detail.
                for (int most : new int[]{800, 1600}) {
                    try {
                        Bitmap b = Images.decode(getContentResolver(), uri, most, Bitmap.Config.RGB_565);
                        byte[] gray = Images.gray(b, 0, most);
                        b.recycle();
                        found = Core.read(gray);
                    } catch (IOException | RuntimeException bad) {
                        readable = false;
                    }
                    if (found != null || !readable) break;
                }
                Core.Code f = found;
                boolean ok = readable;
                Jobs.MAIN.post(() -> {
                    if (isDestroyed()) return;
                    busy(false);
                    if (f != null) show(f);
                    else Screen.toast(this, ok ? R.string.nothing_found : R.string.picture_failed);
                });
            });
            return;
        }
        looking = false;
        Jobs.run(() -> {
            String id = draft.freshId();
            File file = new File(draft.dir, id + ".photo.jpg");
            try {
                int orientation = Images.keep(this, uri, file);
                page(id, file, orientation);
            } catch (IOException | RuntimeException bad) {
                file.delete();
                rejected(R.string.picture_failed);
            }
        });
    }
}
