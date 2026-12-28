package pe.grabalo.app;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Burbuja sobre las demás apps: empezar, pausar y parar sin salir de donde estás. */
public final class Burbuja extends Service {
    private static final String QUITAR = "quitar", CANAL = "burbuja";
    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private LinearLayout v;
    private View menu, quieto, activo;
    private TextView bola, pausa;
    private WindowManager.LayoutParams p;
    private boolean derecha = true, abierta, movida, eligiendo;
    private float x0, y0;
    private int px, py;

    static boolean puede(Context c) { return Settings.canDrawOverlays(c); }

    /** Muestra u oculta la burbuja según el ajuste y el permiso. */
    static void actualizar(Context c) {
        Intent i = new Intent(c, Burbuja.class);
        if (Ajustes.num(c, "burbuja") == 1 && puede(c)) c.startForegroundService(i); else c.stopService(i);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int marcas, int id) {
        if (i != null && QUITAR.equals(i.getAction())) { Ajustes.poner(this, "burbuja", 0); stopSelf(); return START_NOT_STICKY; }
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CANAL, "Burbuja flotante", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CANAL).setSmallIcon(R.drawable.i_punto).setContentTitle("Burbuja lista para grabar").setGroup("burbuja")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, "Quitar burbuja",
                        PendingIntent.getService(this, 3, new Intent(this, Burbuja.class).setAction(QUITAR), PendingIntent.FLAG_IMMUTABLE)).build()).build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); else startForeground(2, n);
        if (v == null) {
            if (!puede(this)) { stopSelf(); return START_NOT_STICKY; }
            mostrar();
        }
        return START_STICKY;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void mostrar() {
        wm = getSystemService(WindowManager.class);
        v = (LinearLayout) LayoutInflater.from(new ContextThemeWrapper(this, R.style.Tema)).inflate(R.layout.burbuja, null);
        bola = v.findViewById(R.id.b_bola);
        menu = v.findViewById(R.id.b_menu);
        quieto = v.findViewById(R.id.b_quieto);
        activo = v.findViewById(R.id.b_activo);
        pausa = v.findViewById(R.id.b_pausa);
        p = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.END;
        p.y = SelectorArea.pantalla(this).y / 4;
        v.setOnTouchListener((b, e) -> { if (e.getAction() == MotionEvent.ACTION_OUTSIDE) abrir(false); return false; });
        bola.setOnClickListener(b -> abrir(!abierta));
        bola.setOnTouchListener(this::arrastrar);
        v.findViewById(R.id.b_pantalla).setOnClickListener(b -> { abrir(false); Ajustes.poner(this, "area", 0); lanzar(Ajustes.PANTALLA); });
        v.findViewById(R.id.b_area).setOnClickListener(b -> {
            abrir(false);
            eligiendo = true;
            pintar();
            SelectorArea.abrir(this, "Grabar esta área", () -> { eligiendo = false; lanzar(Ajustes.PANTALLA); }, () -> eligiendo = false);
        });
        v.findViewById(R.id.b_sonido).setOnClickListener(b -> { abrir(false); lanzar(Ajustes.SONIDO); });
        v.findViewById(R.id.b_app).setOnClickListener(b -> { abrir(false); startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); });
        pausa.setOnClickListener(b -> { Servicio.pausar(this); abrir(false); });
        v.findViewById(R.id.b_parar).setOnClickListener(b -> { abrir(false); Servicio.parar(this); });
        wm.addView(v, p);
        h.post(tic);
    }

    private void lanzar(int origen) {
        if (Servicio.ocupado) return;
        Ajustes.poner(this, "origen", origen);
        startActivity(new Intent(this, LanzarActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    private void abrir(boolean si) {
        abierta = si;
        menu.setVisibility(si ? View.VISIBLE : View.GONE);
        // El menú se abre hacia el centro de la pantalla.
        v.removeView(bola);
        v.addView(bola, derecha ? 1 : 0);
        pintar();
    }

    private boolean arrastrar(View b, MotionEvent e) {
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                x0 = e.getRawX(); y0 = e.getRawY(); px = p.x; py = p.y; movida = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                if (!movida && Math.hypot(dx, dy) < 12 * getResources().getDisplayMetrics().density) return false;
                movida = true;
                bola.setPressed(false);
                p.x = px + (int) (derecha ? -dx : dx);
                p.y = Math.max(0, py + (int) dy);
                wm.updateViewLayout(v, p);
                return true;
            case MotionEvent.ACTION_UP:
                if (!movida) return false;
                Point s = SelectorArea.pantalla(this);
                derecha = e.getRawX() > s.x / 2f;
                p.gravity = Gravity.TOP | (derecha ? Gravity.END : Gravity.START);
                p.x = 0;
                p.y = Math.min(p.y, s.y - v.getHeight() * 2);
                abrir(abierta);
                wm.updateViewLayout(v, p);
                return true;
            default: return movida;
        }
    }

    private void pintar() {
        v.setVisibility(eligiendo || App.enPantalla() ? View.GONE : View.VISIBLE);
        Grabador g = Servicio.actual;
        boolean si = Servicio.ocupado;
        quieto.setVisibility(si ? View.GONE : View.VISIBLE);
        activo.setVisibility(g != null ? View.VISIBLE : View.GONE);
        boolean enPausa = g != null && g.enPausa();
        bola.setText(g == null ? "" : Servicio.guardando ? "…" : MainActivity.reloj(g.duracionMs()));
        bola.setActivated(g != null);
        bola.setTextColor(getColor(enPausa ? R.color.ambar : R.color.papel));
        bola.setContentDescription(g == null ? "Grábalo: abrir opciones" : enPausa ? "En pausa. Abrir controles" : "Grabando. Abrir controles");
        pausa.setText(enPausa ? "Seguir" : "Pausar");
        pausa.setCompoundDrawablesRelativeWithIntrinsicBounds(enPausa ? R.drawable.i_seguir : R.drawable.i_pausa, 0, 0, 0);
    }

    private final Runnable tic = new Runnable() {
        @Override public void run() { pintar(); h.postDelayed(this, Servicio.actual != null ? 250 : 400); }
    };

    @Override public void onDestroy() {
        h.removeCallbacks(tic);
        SelectorArea.cerrar(this);
        if (v != null) wm.removeView(v);
        super.onDestroy();
    }
}
