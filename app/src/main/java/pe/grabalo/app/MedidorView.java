package pe.grabalo.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Onda de los últimos segundos y nivel en dB de cada canal. */
public final class MedidorView extends View {
    private static final float[] MARCAS = {-60, -40, -20, -12, -6, 0};
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp = getResources().getDisplayMetrics().density;
    private final float[] ondas = new float[512];
    private int pos;
    private float nI = -60, nD = -60;
    private boolean activo;
    /** Sobre la cámara solo se ven las barras de nivel. */
    boolean soloNivel;
    private long golpe;

    public MedidorView(Context c, AttributeSet a) { super(c, a); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

    private static float db(float x) { return x < 0.001f ? -60 : (float) Math.max(-60, 20 * Math.log10(x)); }

    void nivel(float i, float d) {
        activo = true;
        ondas[pos] = Math.max(i, d);
        pos = (pos + 1) % ondas.length;
        nI = Math.max(db(i), nI - 1.5f);
        nD = Math.max(db(d), nD - 1.5f);
        if (Math.max(i, d) > 0.98f) golpe = System.currentTimeMillis();
        invalidate();
    }

    void limpiar() {
        if (!activo) return;
        activo = false;
        java.util.Arrays.fill(ondas, 0);
        nI = nD = -60;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), lado = 24 * dp, abajo = 58 * dp;
        int papel = getContext().getColor(R.color.papel), ambar = getContext().getColor(R.color.ambar),
                rojo = getContext().getColor(R.color.rojo), borde = getContext().getColor(R.color.borde), tenue = getContext().getColor(R.color.tenue);
        if (soloNivel && !activo) return;
        float zona = h - abajo, medio = zona / 2, paso = 5 * dp;
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(2.5f * dp);
        int n = (int) ((w - 2 * lado) / paso);
        if (soloNivel) { p.setColor(0xCC12211E); c.drawRoundRect(lado - 12 * dp, zona - 8 * dp, w - lado + 12 * dp, h - 16 * dp, 10 * dp, 10 * dp, p); }
        else if (zona > 40 * dp) for (int k = 0; k < n; k++) {
            float v = k < ondas.length ? ondas[(pos - 1 - k + ondas.length * 2) % ondas.length] : 0;
            float alto = Math.max(1, (db(v) + 60) / 60 * Math.min(medio - 8 * dp, 130 * dp));
            float x = w - lado - k * paso;
            p.setColor(v > 0.98f ? rojo : v > 0.001f ? papel : borde);
            c.drawLine(x, medio - alto, x, medio + alto, p);
        }
        if (!activo) return;
        float largo = w - 2 * lado - 16 * dp, x0 = lado + 16 * dp;
        p.setTextSize(11 * dp);
        boolean satura = System.currentTimeMillis() - golpe < 1500;
        for (int k = 0; k < 2; k++) {
            float y = h - abajo + (6 + k * 12) * dp, v = k == 0 ? nI : nD;
            p.setColor(tenue);
            c.drawText(k == 0 ? "I" : "D", lado, y + 4 * dp, p);
            p.setStrokeWidth(5 * dp);
            p.setColor(borde);
            c.drawLine(x0, y, x0 + largo, y, p);
            p.setColor(satura ? rojo : ambar);
            if (v > -60) c.drawLine(x0, y, x0 + largo * (v + 60) / 60, y, p);
        }
        p.setColor(tenue);
        for (float m : MARCAS) {
            String t = String.valueOf((int) m);
            float a = p.measureText(t), x = x0 + largo * (m + 60) / 60 - a / 2;
            c.drawText(t, Math.min(x, w - lado - a + 4 * dp), h - abajo + 34 * dp, p);
        }
    }
}
