package pe.grabalo.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Rectángulo sobre cualquier app para elegir qué parte de la pantalla se graba. */
final class SelectorArea {
    private static View abierto;

    static Point pantalla(Context c) {
        Point p = new Point();
        c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
        return p;
    }

    /** El área guardada en píxeles de la pantalla, o null si se graba toda. */
    static RectF guardada(Context c) {
        if (Ajustes.num(c, "area") == 0) return null;
        Point p = pantalla(c);
        return new RectF(Ajustes.num(c, "ar_x0") * p.x / 10000f, Ajustes.num(c, "ar_y0") * p.y / 10000f,
                Ajustes.num(c, "ar_x1") * p.x / 10000f, Ajustes.num(c, "ar_y1") * p.y / 10000f);
    }

    /** false si el celular está girado distinto a cuando se eligió. */
    static boolean mismaPosicion(Context c) {
        Point p = pantalla(c);
        return Ajustes.num(c, "area") == 0 || (Ajustes.num(c, "ar_parado") == 1) == (p.y >= p.x);
    }

    static void cerrar(Context c) {
        if (abierto == null) return;
        c.getSystemService(WindowManager.class).removeView(abierto);
        abierto = null;
    }

    static void abrir(Context base, String accion, Runnable alAceptar, Runnable alCerrar) {
        Context app = base.getApplicationContext();
        cerrar(app);
        Context c = new ContextThemeWrapper(app, R.style.Tema);
        Point p = pantalla(app);
        float dp = c.getResources().getDisplayMetrics().density;
        FrameLayout f = new FrameLayout(c);
        Marco m = new Marco(c, p, mismaPosicion(app) ? guardada(app) : null);
        f.addView(m);
        LinearLayout b = new LinearLayout(c);
        b.setBackgroundResource(R.drawable.pildora);
        b.addView(boton(c, "Cancelar", v -> { cerrar(app); alCerrar.run(); }));
        b.addView(boton(c, accion, v -> { m.guardar(app); cerrar(app); alAceptar.run(); }));
        FrameLayout.LayoutParams lb = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        lb.bottomMargin = (int) (64 * dp);
        f.addView(b, lb);
        WindowManager.LayoutParams l = new WindowManager.LayoutParams(p.x, p.y, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        l.gravity = Gravity.TOP | Gravity.START;
        l.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) l.setFitInsetsTypes(0);
        app.getSystemService(WindowManager.class).addView(f, l);
        abierto = f;
    }

    private static TextView boton(Context c, String t, View.OnClickListener o) {
        TextView v = new TextView(c);
        float dp = c.getResources().getDisplayMetrics().density;
        v.setText(t);
        v.setTextSize(16);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(c.getColor(R.color.papel));
        v.setMinHeight((int) (52 * dp));
        v.setPadding((int) (22 * dp), 0, (int) (22 * dp), 0);
        v.setOnClickListener(o);
        return v;
    }

    @SuppressLint("ViewConstructor")
    private static final class Marco extends View {
        private final RectF r;
        private final Point p;
        private final Paint pin = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp = getResources().getDisplayMetrics().density;
        private final int[] donde = new int[2];
        private float x0, y0;
        private boolean iz, de, ar, ab, mueve;

        Marco(Context c, Point p, RectF r) {
            super(c);
            this.p = p;
            this.r = r != null ? r : new RectF(p.x * .1f, p.y * .25f, p.x * .9f, p.y * .6f);
            setContentDescription("Área que se va a grabar. Arrastra las esquinas o el centro.");
        }

        void guardar(Context c) {
            Ajustes.poner(c, "ar_x0", Math.round(r.left * 10000 / p.x));
            Ajustes.poner(c, "ar_x1", Math.round(r.right * 10000 / p.x));
            Ajustes.poner(c, "ar_y0", Math.round(r.top * 10000 / p.y));
            Ajustes.poner(c, "ar_y1", Math.round(r.bottom * 10000 / p.y));
            Ajustes.poner(c, "ar_parado", p.y >= p.x ? 1 : 0);
            Ajustes.poner(c, "area", 1);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getRawX(), y = e.getRawY(), t = 32 * dp, min = 96 * dp;
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                boolean cx = x > r.left - t && x < r.right + t, cy = y > r.top - t && y < r.bottom + t;
                iz = cy && Math.abs(x - r.left) < t; de = !iz && cy && Math.abs(x - r.right) < t;
                ar = cx && Math.abs(y - r.top) < t; ab = !ar && cx && Math.abs(y - r.bottom) < t;
                mueve = !iz && !de && !ar && !ab && r.contains(x, y);
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = x - x0, dy = y - y0;
                if (iz) r.left = Math.max(0, Math.min(r.right - min, r.left + dx));
                if (de) r.right = Math.min(p.x, Math.max(r.left + min, r.right + dx));
                if (ar) r.top = Math.max(0, Math.min(r.bottom - min, r.top + dy));
                if (ab) r.bottom = Math.min(p.y, Math.max(r.top + min, r.bottom + dy));
                if (mueve) r.offset(Math.max(-r.left, Math.min(p.x - r.right, dx)), Math.max(-r.top, Math.min(p.y - r.bottom, dy)));
                invalidate();
            }
            x0 = x; y0 = y;
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            getLocationOnScreen(donde);
            c.translate(-donde[0], -donde[1]);
            pin.setStyle(Paint.Style.FILL);
            pin.setColor(0x99000000);
            c.drawRect(0, 0, p.x, r.top, pin); c.drawRect(0, r.bottom, p.x, p.y, pin);
            c.drawRect(0, r.top, r.left, r.bottom, pin); c.drawRect(r.right, r.top, p.x, r.bottom, pin);
            pin.setStyle(Paint.Style.STROKE);
            pin.setStrokeWidth(2 * dp);
            pin.setColor(getContext().getColor(R.color.ambar));
            c.drawRect(r, pin);
            pin.setStyle(Paint.Style.FILL);
            for (float x : new float[]{r.left, r.centerX(), r.right}) for (float y : new float[]{r.top, r.centerY(), r.bottom})
                if (x != r.centerX() || y != r.centerY()) c.drawCircle(x, y, 8 * dp, pin);
            String t = Math.round(r.width()) + " × " + Math.round(r.height());
            pin.setTextSize(15 * dp);
            float w = pin.measureText(t);
            pin.setColor(0xCC12211E);
            c.drawRoundRect(r.centerX() - w / 2 - 10 * dp, r.centerY() - 15 * dp, r.centerX() + w / 2 + 10 * dp, r.centerY() + 13 * dp, 8 * dp, 8 * dp, pin);
            pin.setColor(getContext().getColor(R.color.papel));
            c.drawText(t, r.centerX() - w / 2, r.centerY() + 5 * dp, pin);
        }
    }
}
