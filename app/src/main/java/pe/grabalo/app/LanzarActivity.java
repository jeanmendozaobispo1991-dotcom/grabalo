package pe.grabalo.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

/** Pantalla transparente que pide el permiso y empieza a grabar lo que hay detrás. La abre la burbuja. */
public final class LanzarActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView cuenta;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        cuenta = new TextView(this);
        cuenta.setGravity(Gravity.CENTER);
        cuenta.setTextSize(140);
        cuenta.setShadowLayer(16, 0, 0, 0xFF000000);
        setContentView(cuenta);
        if (b != null) return;
        if (Servicio.ocupado) { finish(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        } else pedir();
    }

    @Override public void onRequestPermissionsResult(int q, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) { pedir(); return; }
        Toast.makeText(this, "Falta permitir el sonido. Abre Grábalo y toca grabar.", Toast.LENGTH_LONG).show();
        finish();
    }

    static Intent permiso(MediaProjectionManager m) {
        return Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) : m.createScreenCaptureIntent();
    }

    private void pedir() {
        if (Ajustes.leer(this).usaProyeccion()) startActivityForResult(permiso(getSystemService(MediaProjectionManager.class)), 2);
        else contar(Ajustes.num(this, "cuenta"), 0, null);
    }

    @Override protected void onActivityResult(int q, int r, Intent d) {
        if (r == RESULT_OK && d != null) contar(Ajustes.num(this, "cuenta"), r, d); else finish();
    }

    private void contar(int faltan, int codigo, Intent d) {
        if (faltan > 0) {
            cuenta.setText(String.valueOf(faltan));
            h.postDelayed(() -> contar(faltan - 1, codigo, d), 1000);
            return;
        }
        cuenta.setText("");
        Servicio.empezar(this, 0, codigo, d);
        cerrar(0);
    }

    /** Se queda hasta que la grabación arranca: Android exige una pantalla visible para usar el micrófono. */
    private void cerrar(int n) {
        if (Servicio.actual != null || !Servicio.ocupado || n > 200) { finish(); overridePendingTransition(0, 0); }
        else h.postDelayed(() -> cerrar(n + 1), 50);
    }

    @Override protected void onDestroy() { h.removeCallbacksAndMessages(null); super.onDestroy(); }
}
