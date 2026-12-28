package pe.grabalo.app;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.widget.Toast;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** Mantiene viva la grabación aunque la app no esté en pantalla. */
public final class Servicio extends Service {
    private static final String PAUSA = "pausa", PARAR = "parar", CANAL = "grabando";
    static volatile Grabador actual;
    /** true desde que se toca grabar hasta que los archivos quedan guardados. */
    static volatile boolean ocupado, guardando;
    static volatile List<Uri> ultimos = Collections.emptyList();
    static volatile String aviso;

    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaProjection proy;
    private boolean proyCortada;
    private PowerManager.WakeLock despierto;

    static void empezar(Context c, int giro, int codigo, Intent permiso) {
        ocupado = true;
        aviso = null;
        c.startForegroundService(new Intent(c, Servicio.class).putExtra("giro", giro).putExtra("codigo", codigo).putExtra("permiso", permiso));
    }

    static void pausar(Context c) { c.startService(new Intent(c, Servicio.class).setAction(PAUSA)); }
    static void parar(Context c) { c.startService(new Intent(c, Servicio.class).setAction(PARAR)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int marcas, int id) {
        String que = i == null ? null : i.getAction();
        if (PAUSA.equals(que)) alternarPausa();
        else if (PARAR.equals(que)) terminar();
        else if (i != null && actual == null && !guardando) iniciar(i);
        if (!ocupado) stopSelf();
        return START_NOT_STICKY;
    }

    private void iniciar(Intent i) {
        Ajustes a = Ajustes.leer(this);
        a.giro = a.origen == Ajustes.CAMARA ? i.getIntExtra("giro", 0) : 0;
        try {
            int tipo = 0;
            if (a.usaProyeccion()) tipo |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (Build.VERSION.SDK_INT >= 30) {
                if (a.usaMicro()) tipo |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                if (a.usaCamara()) tipo |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
            }
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CANAL, "Grabación en curso", NotificationManager.IMPORTANCE_LOW));
            startForeground(1, notificacion(), tipo);
            if (a.origen == Ajustes.PANTALLA) {
                if (!SelectorArea.mismaPosicion(this)) throw new IOException("El área se eligió con el celular en otra posición. Elígela de nuevo.");
                a.area = SelectorArea.guardada(this);
            }
            if (a.usaProyeccion()) {
                Intent permiso = i.getParcelableExtra("permiso");
                proy = getSystemService(MediaProjectionManager.class).getMediaProjection(i.getIntExtra("codigo", Activity.RESULT_CANCELED), permiso);
                if (proy == null) throw new IOException("Falta el permiso para grabar la pantalla");
                proy.registerCallback(new MediaProjection.Callback() {
                    @Override public void onStop() { proyCortada = true; terminar(); }
                }, h);
            }
            despierto = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "grabalo:grabando");
            despierto.acquire(24 * 3600_000L);
            Grabador g = new Grabador(getApplicationContext(), a, proy);
            new Thread(() -> {
                try { g.iniciar(); h.post(() -> empezo(g)); }
                catch (IOException e) { h.post(() -> fallo(e)); }
            }, "empezar").start();
        } catch (IOException | RuntimeException e) { fallo(e); }
    }

    private void empezo(Grabador g) {
        actual = g;
        Ajustes a = g.a;
        getSystemService(NotificationManager.class).notify(1, notificacion());
        h.post(vigilar);
        if (a.usaProyeccion() && proyCortada) terminar();
    }

    private void fallo(Exception e) {
        Log.e("Grabalo", "servicio", e);
        aviso = e instanceof SecurityException ? "Falta un permiso para grabar" : e.getMessage() != null ? e.getMessage() : "No se pudo grabar";
        Toast.makeText(this, aviso, Toast.LENGTH_LONG).show();
        cerrar();
    }

    private final Runnable vigilar = new Runnable() {
        @Override public void run() {
            Grabador g = actual;
            if (g == null) return;
            g.vigilar();
            if (g.error != null) { terminar(); return; }
            h.postDelayed(this, 1000);
        }
    };

    private void alternarPausa() {
        Grabador g = actual;
        if (g == null) return;
        g.pausar(!g.enPausa());
        getSystemService(NotificationManager.class).notify(1, notificacion());
    }

    private void terminar() {
        Grabador g = actual;
        if (g == null || guardando) return;
        guardando = true;
        h.removeCallbacks(vigilar);
        new Thread(() -> {
            List<Uri> l = g.parar();
            h.post(() -> {
                ultimos = l;
                aviso = g.error;
                String que = g.error != null ? g.error : l.isEmpty() ? "No se guardó nada" : l.size() == 1 ? "Grabación guardada" : l.size() + " archivos guardados";
                Toast.makeText(this, que, Toast.LENGTH_LONG).show();
                cerrar();
            });
        }, "guardar").start();
    }

    private void cerrar() {
        actual = null;
        guardando = ocupado = false;
        if (proy != null) { MediaProjection p = proy; proy = null; p.stop(); }
        if (despierto != null && despierto.isHeld()) despierto.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private PendingIntent accion(String que, int n) {
        return PendingIntent.getService(this, n, new Intent(this, Servicio.class).setAction(que), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notificacion() {
        Grabador g = actual;
        boolean pausa = g != null && g.enPausa();
        Notification.Builder b = new Notification.Builder(this, CANAL)
                .setSmallIcon(R.drawable.i_punto)
                .setContentTitle(pausa ? "En pausa" : "Grabando")
                .setContentText(Ajustes.audio(this, Ajustes.num(this, "origen")) == Ajustes.INTERNO ? "Micrófono apagado" : "Micrófono encendido")
                .setOngoing(true)
                .setGroup("grabando")
                .setColor(getColor(R.color.rojo))
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.i_pausa), pausa ? "Seguir" : "Pausar", accion(PAUSA, 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.i_parar), "Parar", accion(PARAR, 2)).build());
        if (!pausa) b.setUsesChronometer(true).setWhen(System.currentTimeMillis() - (g == null ? 0 : g.duracionMs()));
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    @Override public void onDestroy() {
        // Último recurso si el sistema mata el servicio: cerrar los archivos para no perder la toma.
        Grabador g = actual;
        if (g != null && !guardando) { g.parar(); actual = null; ocupado = false; }
        super.onDestroy();
    }
}
