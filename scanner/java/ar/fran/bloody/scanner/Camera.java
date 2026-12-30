package ar.fran.bloody.scanner;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * The back camera, for one screen: a preview, and either still pictures or gray frames. Everything happens on its own
 * thread, which ends with it. Works with the oldest ("legacy") cameras: nothing optional is taken for granted.
 */
final class Camera {
    interface Listener {
        /** The camera could not be used. On the main thread. */
        void failed();
        /** A still picture, as the JPEG it came in. On the camera thread. */
        default void picture(byte[] jpeg) {}
        /** Whether a frame would be looked at now; otherwise none is copied. On the camera thread. */
        default boolean wants() { return true; }
        /** A gray frame, on the camera thread; return fast. */
        default void frame(byte[] gray, int width, int height) {}
        /** The camera is showing. On the main thread. */
        default void ready() {}
    }

    private final Activity activity;
    private final TextureView view;
    private final boolean stills;
    private final Listener listener;
    /** The camera while it is open. Each opening is its own, so that a late answer cannot touch the next one. */
    private Run run;
    private String id;
    private int sensor;
    private boolean front, autofocus;
    private Size previewSize, pictureSize;
    boolean hasTorch;
    private volatile boolean torch;

    Camera(Activity activity, TextureView view, boolean stills, Listener listener) {
        this.activity = activity;
        this.view = view;
        this.stills = stills;
        this.listener = listener;
        choose();
    }

    private static long area(Size s) { return (long) s.getWidth() * s.getHeight(); }

    /** The largest size of the shape wanted with a long side up to {@code most}; failing that, the smallest. */
    private static Size pick(Size[] sizes, int most, float shape) {
        Size best = null, small = null;
        for (Size s : sizes) {
            float r = s.getWidth() / (float) s.getHeight();
            if (small == null || area(s) < area(small)) small = s;
            if (Math.max(s.getWidth(), s.getHeight()) > most || Math.abs(r - shape) > 0.02f) continue;
            if (best == null || area(s) > area(best)) best = s;
        }
        if (best != null) return best;
        for (Size s : sizes) {
            if (Math.max(s.getWidth(), s.getHeight()) <= most && (best == null || area(s) > area(best))) best = s;
        }
        return best != null ? best : small;
    }

    private void choose() {
        CameraManager manager = activity.getSystemService(CameraManager.class);
        try {
            for (String camera : manager.getCameraIdList()) {
                CameraCharacteristics c = manager.getCameraCharacteristics(camera);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (id != null && (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK)) continue;
                StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null) continue;
                Size[] live = map.getOutputSizes(SurfaceTexture.class);
                Size[] out = map.getOutputSizes(stills ? ImageFormat.JPEG : ImageFormat.YUV_420_888);
                if (live == null || live.length == 0 || out == null || out.length == 0) continue;
                id = camera;
                front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
                Integer o = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
                sensor = o == null ? 90 : o;
                pictureSize = pick(out, stills ? (Images.lowRam(activity) ? 2700 : 3300) : 1280, stills ? 4f / 3 : 16f / 9);
                float shape = pictureSize.getWidth() / (float) pictureSize.getHeight();
                previewSize = pick(live, 1280, shape);
                Boolean flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                hasTorch = flash != null && flash;
                int[] modes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                autofocus = false;
                if (modes != null) for (int m : modes) autofocus |= m == CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
            }
        } catch (CameraAccessException | RuntimeException none) {
            id = null;
        }
    }

    boolean exists() { return id != null; }

    private int displayDegrees() {
        return activity.getWindowManager().getDefaultDisplay().getRotation() * 90;
    }

    /** Width over height of what is seen, as the screen is held. */
    float shape() {
        if (previewSize == null) return 3f / 4;
        boolean turned = (sensor - displayDegrees() + 360) % 180 != 0;
        float r = previewSize.getWidth() / (float) previewSize.getHeight();
        return turned ? 1 / r : r;
    }

    /** Lays the camera's picture over a view of {@link #shape}, whichever way the phone is held. */
    void fit() {
        int w = view.getWidth(), h = view.getHeight(), rotation = activity.getWindowManager().getDefaultDisplay().getRotation();
        if (w == 0 || h == 0 || previewSize == null) return;
        Matrix m = new Matrix();
        RectF all = new RectF(0, 0, w, h);
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            RectF buffer = new RectF(0, 0, previewSize.getHeight(), previewSize.getWidth());
            buffer.offset(all.centerX() - buffer.centerX(), all.centerY() - buffer.centerY());
            m.setRectToRect(all, buffer, Matrix.ScaleToFit.FILL);
            float scale = Math.max(h / (float) previewSize.getHeight(), w / (float) previewSize.getWidth());
            m.postScale(scale, scale, all.centerX(), all.centerY());
            m.postRotate(90 * (rotation - 2), all.centerX(), all.centerY());
        } else if (rotation == Surface.ROTATION_180) {
            m.postRotate(180, all.centerX(), all.centerY());
        }
        view.setTransform(m);
    }

    /** Opens the camera once the view has its surface. CAMERA must be granted. */
    void start() {
        if (run != null || id == null || !view.isAvailable()) return;
        SurfaceTexture texture = view.getSurfaceTexture();
        texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
        fit();
        Run r = run = new Run();
        r.handler.post(() -> r.open(texture));
    }

    void torch(boolean on) {
        torch = on;
        Run r = run;
        if (r != null) r.handler.post(r::repeat);
    }

    /** Takes a still picture; it arrives at {@link Listener#picture}. */
    void capture() {
        Run r = run;
        if (r != null) r.handler.post(r::capture);
    }

    /** Gives the camera back. Safe to call at any time. */
    void stop() {
        Run r = run;
        if (r == null) return;
        run = null;
        r.handler.post(r::close);
        // A camera still opening answers on this thread: give it time to be closed before the thread goes.
        r.handler.postDelayed(r.thread::quitSafely, 4000);
    }

    /** Everything here happens on its thread. */
    private final class Run {
        final HandlerThread thread = new HandlerThread("camera");
        final Handler handler;
        private CameraDevice device;
        private CameraCaptureSession session;
        private CaptureRequest.Builder preview;
        private ImageReader reader;
        private Surface surface;
        private boolean closed, taking;
        private long lastFrame;

        Run() {
            thread.start();
            handler = new Handler(thread.getLooper());
        }

        private void fail() {
            if (closed) return;
            close();
            Jobs.MAIN.post(() -> {
                if (run == this) listener.failed();
            });
        }

        @SuppressLint("MissingPermission")
        void open(SurfaceTexture texture) {
            if (closed) return;
            try {
                surface = new Surface(texture);
                reader = ImageReader.newInstance(pictureSize.getWidth(), pictureSize.getHeight(),
                        stills ? ImageFormat.JPEG : ImageFormat.YUV_420_888, 2);
                reader.setOnImageAvailableListener(this::image, handler);
                activity.getSystemService(CameraManager.class).openCamera(id, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice camera) {
                        if (closed) {
                            camera.close();
                            return;
                        }
                        device = camera;
                        connect();
                    }

                    @Override public void onDisconnected(CameraDevice camera) {
                        camera.close();
                        fail();
                    }

                    @Override public void onError(CameraDevice camera, int error) {
                        camera.close();
                        fail();
                    }
                }, handler);
            } catch (CameraAccessException | RuntimeException refused) {
                fail();
            }
        }

        private void connect() {
            try {
                preview = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                preview.addTarget(surface);
                // Stills come only when asked for; gray frames come with the preview.
                if (!stills) preview.addTarget(reader.getSurface());
                device.createCaptureSession(Arrays.asList(surface, reader.getSurface()), new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        if (closed) return;
                        session = s;
                        repeat();
                        Jobs.MAIN.post(listener::ready);
                    }

                    @Override public void onConfigureFailed(CameraCaptureSession s) { fail(); }
                }, handler);
            } catch (CameraAccessException | RuntimeException refused) {
                fail();
            }
        }

        private void settings(CaptureRequest.Builder b) {
            if (autofocus) b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            if (hasTorch) b.set(CaptureRequest.FLASH_MODE, torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
        }

        void repeat() {
            if (session == null || closed) return;
            try {
                settings(preview);
                session.setRepeatingRequest(preview.build(), null, handler);
            } catch (CameraAccessException | RuntimeException gone) {
                fail();
            }
        }

        void capture() {
            if (session == null || closed || taking) return;
            try {
                CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(reader.getSurface());
                settings(b);
                int degrees = displayDegrees();
                b.set(CaptureRequest.JPEG_ORIENTATION, (sensor + (front ? degrees : 360 - degrees)) % 360);
                b.set(CaptureRequest.JPEG_QUALITY, (byte) 92);
                taking = true;
                session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                    @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                        // Some old cameras stop the preview after a still.
                        repeat();
                    }

                    @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r,
                                                          android.hardware.camera2.CaptureFailure failure) {
                        fail();
                    }
                }, handler);
            } catch (CameraAccessException | RuntimeException gone) {
                fail();
            }
        }

        private void image(ImageReader from) {
            try (Image image = from.acquireLatestImage()) {
                if (image == null || closed) return;
                if (stills) {
                    ByteBuffer b = image.getPlanes()[0].getBuffer();
                    byte[] jpeg = new byte[b.remaining()];
                    b.get(jpeg);
                    taking = false;
                    listener.picture(jpeg);
                    return;
                }
                // At most five a second are looked at.
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastFrame < 200 || !listener.wants()) return;
                lastFrame = now;
                // The middle square of the brightness plane, which is what the screen marks.
                int w = image.getWidth(), h = image.getHeight(), side = Math.min(Math.min(w, h), 720);
                Image.Plane y = image.getPlanes()[0];
                ByteBuffer pixels = y.getBuffer();
                int stride = y.getRowStride(), left = (w - side) / 2, top = (h - side) / 2;
                byte[] gray = Core.gray(4, side, side);
                for (int row = 0; row < side; row++) {
                    pixels.position((top + row) * stride + left);
                    pixels.get(gray, 12 + row * side, side);
                }
                listener.frame(gray, side, side);
            } catch (IllegalStateException closing) {
                // The reader was closed under us.
            }
        }

        void close() {
            closed = true;
            try {
                if (session != null) session.close();
                if (device != null) device.close();
            } catch (RuntimeException already) { /* the camera service went away first */ }
            if (reader != null) reader.close();
            if (surface != null) surface.release();
            session = null;
            device = null;
            reader = null;
            surface = null;
        }
    }
}
