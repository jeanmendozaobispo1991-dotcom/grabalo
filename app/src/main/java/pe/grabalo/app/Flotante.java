package pe.grabalo.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

/** Control flotante para pausar y parar sin salir de la app que se está grabando. */
final class Flotante {
    private final WindowManager wm;
    private final View v;
    private final WindowManager.LayoutParams p;
    private final Handler h = new Handler(Looper.getMainLooper());
    private float x0, y0; private int px, py;

    @SuppressLint("ClickableViewAccessibility")
    Flotante(Context c) {
        wm = c.getSystemService(WindowManager.class);
        v = LayoutInflater.from(new android.view.ContextThemeWrapper(c, R.style.Tema)).inflate(R.layout.flotante, null);
        p = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = 24; p.y = 240;
        v.findViewById(R.id.f_pausa).setOnClickListener(b -> Servicio.pausar(c));
        v.findViewById(R.id.f_parar).setOnClickListener(b -> Servicio.parar(c));
        v.findViewById(R.id.f_tiempo).setOnTouchListener((b, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { x0 = e.getRawX(); y0 = e.getRawY(); px = p.x; py = p.y; }
            else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                p.x = px + (int) (e.getRawX() - x0); p.y = py + (int) (e.getRawY() - y0);
                wm.updateViewLayout(v, p);
            }
            return true;
        });
        wm.addView(v, p);
        h.post(tic);
    }

    private final Runnable tic = new Runnable() {
        @Override public void run() {
            Grabador g = Servicio.actual;
            if (g != null) {
                ((TextView) v.findViewById(R.id.f_tiempo)).setText(MainActivity.reloj(g.duracionMs()));
                ((ImageView) v.findViewById(R.id.f_pausa)).setImageResource(g.enPausa() ? R.drawable.i_seguir : R.drawable.i_pausa);
            }
            h.postDelayed(this, 300);
        }
    };

    void quitar() { h.removeCallbacks(tic); wm.removeView(v); }
}
