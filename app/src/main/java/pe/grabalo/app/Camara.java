package pe.grabalo.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * La cámara, compartida entre la pantalla (vista previa) y el servicio que graba.
 * Puede seguir grabando sin vista previa cuando la app pasa a segundo plano.
 */
final class Camara {
    private static Camara unica;

    static synchronized Camara de(Context c) {
        if (unica == null) unica = new Camara(c.getApplicationContext());
        return unica;
    }

    private final CameraManager cm;
    private final Handler h;
    private CameraDevice equipo;
    private CameraCaptureSession sesion;
    private CameraCharacteristics datos;
    private Surface vista, codificador;
    private boolean abriendo, quiereAbierta, luz;
    private int fps = 30, turno;
    private float zoom = 1;
    private String id;
    volatile boolean frontal;
    volatile String error;

    private Camara(Context c) {
        cm = c.getSystemService(CameraManager.class);
        HandlerThread t = new HandlerThread("camara");
        t.start();
        h = new Handler(t.getLooper());
    }

    private String buscar(boolean frontal) throws CameraAccessException {
        String otra = null;
        for (String i : cm.getCameraIdList()) {
            Integer lado = cm.getCameraCharacteristics(i).get(CameraCharacteristics.LENS_FACING);
            if (lado != null && lado == (frontal ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK)) return i;
            if (otra == null) otra = i;
        }
        return otra;
    }

    private String deseada() {
        try { return buscar(frontal); } catch (CameraAccessException | RuntimeException e) { return null; }
    }

    private CameraCharacteristics datosDe(boolean frontal) throws CameraAccessException {
        String i = buscar(frontal);
        return i == null ? null : cm.getCameraCharacteristics(i);
    }

    boolean hayDos() {
        try {
            String a = buscar(true), b = buscar(false);
            return a != null && !a.equals(b);
        } catch (CameraAccessException | RuntimeException e) { return false; }
    }

    boolean hayLuz() {
        try {
            CameraCharacteristics d = datosDe(frontal);
            return d != null && Boolean.TRUE.equals(d.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
        } catch (CameraAccessException | RuntimeException e) { return false; }
    }

    /** El mejor tamaño 16:9 que no pase de «alto». */
    private static Size elegir(Size[] todos, int alto) {
        Size mejor = null;
        for (Size s : todos) {
            if (Math.abs(s.getWidth() * 9 - s.getHeight() * 16) > 16 * 8 || s.getHeight() > alto) continue;
            if (mejor == null || s.getHeight() > mejor.getHeight()) mejor = s;
        }
        if (mejor != null) return mejor;
        for (Size s : todos)
            if (s.getHeight() <= alto && (mejor == null || (long) s.getWidth() * s.getHeight() > (long) mejor.getWidth() * mejor.getHeight())) mejor = s;
        return mejor != null ? mejor : new Size(640, 480);
    }

    Size tamano(int alto) {
        try {
            StreamConfigurationMap m = datosDe(frontal).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            return elegir(m.getOutputSizes(MediaRecorder.class), alto);
        } catch (CameraAccessException | RuntimeException e) { return new Size(1280, 720); }
    }

    Size tamanoVista() {
        try {
            StreamConfigurationMap m = datosDe(frontal).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            return elegir(m.getOutputSizes(SurfaceHolder.class), 1080);
        } catch (CameraAccessException | RuntimeException e) { return new Size(1280, 720); }
    }

    /** Los cuadros por segundo pedidos, o 30 si esta cámara no llega con ese tamaño. */
    int fpsPosibles(int pedidos, Size s) {
        if (pedidos <= 30) return 30;
        try {
            CameraCharacteristics d = datosDe(frontal);
            long min = d.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputMinFrameDuration(MediaRecorder.class, s);
            if (min > 1_000_000_000L / pedidos + 100_000) return 30;
            for (Range<Integer> r : d.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))
                if (r.getUpper() == pedidos) return pedidos;
        } catch (CameraAccessException | RuntimeException ignorado) { }
        return 30;
    }

    /** Cuánto girar el video según cómo se sostiene el celular. */
    int giro(int celular) {
        try {
            int sensor = datosDe(frontal).get(CameraCharacteristics.SENSOR_ORIENTATION);
            return frontal ? (sensor - celular + 360) % 360 : (sensor + celular) % 360;
        } catch (CameraAccessException | RuntimeException e) { return 90; }
    }

    void ponerVista(Surface s) {
        h.post(() -> {
            if (s == vista) return;
            vista = s;
            if (s != null) { quiereAbierta = true; abrir(); }
            else if (codificador == null) cerrarYa();
            reconfigurar(null);
        });
    }

    /** Quita la vista y espera: la superficie va a desaparecer. */
    void quitarVista() {
        CountDownLatch fin = new CountDownLatch(1);
        h.post(() -> {
            vista = null;
            if (codificador == null) { cerrarYa(); fin.countDown(); } else reconfigurar(fin);
        });
        esperar(fin);
    }

    void ponerCodificador(Surface s, int fps) {
        CountDownLatch fin = new CountDownLatch(1);
        h.post(() -> {
            codificador = s;
            this.fps = s == null ? 30 : fps;
            if (s != null) { quiereAbierta = true; abrir(); }
            else if (vista == null) { cerrarYa(); fin.countDown(); return; }
            reconfigurar(fin);
        });
        esperar(fin);
    }

    private static void esperar(CountDownLatch l) {
        try { l.await(1500, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    void cambiar() {
        frontal = !frontal;   // enseguida, para que la pantalla ya pida el tamaño de la otra
        h.post(() -> {
            luz = false; zoom = 1;
            boolean habia = quiereAbierta;
            cerrarYa();
            vista = null;   // la pantalla la vuelve a dar con el tamaño nuevo
            quiereAbierta = habia;
        });
    }

    void luz(boolean si) { h.post(() -> { luz = si; repetir(); }); }

    float zoom(float factor) {
        float[] r = limites();
        zoom = Math.max(r[0], Math.min(r[1], zoom * factor));
        h.post(this::repetir);
        return zoom;
    }

    private float[] limites() {
        CameraCharacteristics d = datos;
        if (d == null) return new float[]{1, 1};
        if (Build.VERSION.SDK_INT >= 30) {
            Range<Float> r = d.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
            if (r != null) return new float[]{r.getLower(), Math.min(r.getUpper(), 20)};
        }
        Float m = d.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        return new float[]{1, m == null ? 1 : m};
    }

    @SuppressLint("MissingPermission")
    private void abrir() {
        if (equipo != null || abriendo) return;
        try {
            id = buscar(frontal);
            if (id == null) { error = "Este celular no tiene cámara"; return; }
            datos = cm.getCameraCharacteristics(id);
            abriendo = true;
            error = null;
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    abriendo = false;
                    if (!quiereAbierta || !d.getId().equals(deseada())) { d.close(); if (quiereAbierta) abrir(); return; }
                    equipo = d;
                    reconfigurar(null);
                }
                @Override public void onDisconnected(CameraDevice d) { fallo(d, "Otra app está usando la cámara"); }
                @Override public void onError(CameraDevice d, int e) { fallo(d, "La cámara falló (" + e + ")"); }
            }, h);
        } catch (CameraAccessException | RuntimeException e) {
            abriendo = false;
            error = "No se pudo abrir la cámara";
            Log.w("Grabalo", "abrir camara", e);
        }
    }

    private void fallo(CameraDevice d, String que) {
        abriendo = false;
        d.close();
        if (equipo == d || equipo == null) { equipo = null; sesion = null; error = que; }
    }

    private void cerrarYa() {
        quiereAbierta = false;
        turno++;
        luz = false;
        if (sesion != null) { try { sesion.close(); } catch (RuntimeException ignorado) { } sesion = null; }
        if (equipo != null) { equipo.close(); equipo = null; }
    }

    private void reconfigurar(CountDownLatch fin) {
        if (equipo == null) { if (fin != null && !abriendo) fin.countDown(); return; }
        List<Surface> s = new ArrayList<>();
        if (vista != null && vista.isValid()) s.add(vista);
        if (codificador != null) s.add(codificador);
        int mio = ++turno;
        sesion = null;
        if (s.isEmpty()) { if (fin != null) fin.countDown(); return; }
        try {
            equipo.createCaptureSession(s, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession n) {
                    if (mio == turno && equipo != null) { sesion = n; repetir(); }
                    if (fin != null) fin.countDown();
                }
                @Override public void onConfigureFailed(CameraCaptureSession n) {
                    error = "La cámara no acepta esta calidad";
                    if (fin != null) fin.countDown();
                }
            }, h);
        } catch (CameraAccessException | RuntimeException e) {
            Log.w("Grabalo", "sesion", e);
            if (fin != null) fin.countDown();
        }
    }

    private void repetir() {
        if (sesion == null || equipo == null) return;
        try {
            CaptureRequest.Builder b = equipo.createCaptureRequest(codificador != null ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
            if (vista != null && vista.isValid()) b.addTarget(vista);
            if (codificador != null) b.addTarget(codificador);
            b.set(CaptureRequest.CONTROL_AF_MODE, tiene(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                    ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO : CaptureRequest.CONTROL_AF_MODE_OFF);
            Range<Integer> mejor = null;
            for (Range<Integer> r : datos.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))
                if (r.getUpper() == fps && (mejor == null || r.getLower() > mejor.getLower())) mejor = r;
            if (mejor != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, mejor);
            if (tiene(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON) && fps <= 30)
                b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON);
            if (Boolean.TRUE.equals(datos.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)))
                b.set(CaptureRequest.FLASH_MODE, luz ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            if (Build.VERSION.SDK_INT >= 30 && datos.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null)
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
            else if (zoom > 1) {
                Rect r = datos.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                int w = (int) (r.width() / zoom), al = (int) (r.height() / zoom);
                int x = (r.width() - w) / 2, y = (r.height() - al) / 2;
                b.set(CaptureRequest.SCALER_CROP_REGION, new Rect(x, y, x + w, y + al));
            }
            sesion.setRepeatingRequest(b.build(), null, h);
        } catch (CameraAccessException | RuntimeException e) { Log.w("Grabalo", "repetir", e); }
    }

    private boolean tiene(CameraCharacteristics.Key<int[]> k, int v) {
        int[] a = datos.get(k);
        if (a != null) for (int x : a) if (x == v) return true;
        return false;
    }
}
