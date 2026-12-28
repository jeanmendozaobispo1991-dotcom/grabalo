package pe.grabalo.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class AjustesActivity extends Activity {
    private LinearLayout cuerpo;
    private float dp;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.pagina);
        dp = getResources().getDisplayMetrics().density;
        ((TextView) findViewById(R.id.titulo)).setText("Ajustes");
        findViewById(R.id.atras).setOnClickListener(v -> finish());
        ((ScrollView) findViewById(R.id.rollo)).setVisibility(android.view.View.VISIBLE);
        cuerpo = findViewById(R.id.cuerpo);
        titulo("Sonido");
        opcion("Calidad WAV", "bits", "24 bits guarda más detalle en lo suave. 16 bits ocupa menos.", new int[]{16, 24}, "16 bits", "24 bits");
        opcion("Frecuencia", "hz", "96 kHz solo se usa al grabar solo sonido; los videos usan 48.", new int[]{44100, 48000, 96000}, "44.1 kHz", "48 kHz", "96 kHz");
        opcion("Calidad MP3", "mp3", "320 es lo máximo que permite el formato.", new int[]{192, 256, 320}, "192 kbps", "256 kbps", "320 kbps");
        opcion("Micrófono", "micro", "Natural evita los filtros del celular, si el modelo lo permite: mejor para música. Voz destaca el habla.", new int[]{0, 1, 2}, "Normal", "Natural", "Voz");
        opcion("Subir volumen del micrófono", "ganancia", "Si la aguja se pone roja, el sonido se está distorsionando: bájalo.", new int[]{0, 6, 12, 20}, "No", "+6 dB", "+12 dB", "+20 dB");
        titulo("Video");
        opcion("Resolución", "alto", "Nunca más que la de tu pantalla.", new int[]{720, 1080, 2160}, "720p", "1080p", "4K");
        opcion("Cuadros por segundo", "fps", null, new int[]{30, 60}, "30", "60");
        opcion("Calidad de imagen", "imagen", "Más calidad ocupa más espacio.", new int[]{0, 1, 2}, "Normal", "Alta", "Máxima");
        opcion("Compresión", "h265", "H.265 ocupa casi la mitad, pero no abre en todos los programas.", new int[]{0, 1}, "H.264", "H.265");
        titulo("Al grabar");
        opcion("Cuenta regresiva", "cuenta", null, new int[]{0, 3, 5, 10}, "No", "3 s", "5 s", "10 s");
        opcion("Burbuja flotante", "burbuja", "Para empezar, pausar y parar desde cualquier app. Si está dentro de lo que grabas, sale en el video.", new int[]{0, 1}, "No", "Sí");
    }

    @Override protected void onResume() {
        super.onResume();
        // Si no dio el permiso para el botón flotante, el ajuste vuelve a «No».
        if (Ajustes.num(this, "burbuja") == 1 && !Settings.canDrawOverlays(this) && pidio) { Ajustes.poner(this, "burbuja", 0); recreate(); }
        Burbuja.actualizar(this);
    }
    private boolean pidio;

    private TextView texto(String t, float sp, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(getColor(color));
        v.setPadding((int) (3 * dp), 0, (int) (3 * dp), 0);
        cuerpo.addView(v);
        return v;
    }

    private void titulo(String t) {
        TextView v = texto(t, 15, R.color.ambar);
        v.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        ((LinearLayout.LayoutParams) v.getLayoutParams()).topMargin = (int) (20 * dp);
        v.setAccessibilityHeading(true);
    }

    private void opcion(String nombre, String clave, String nota, int[] valores, String... textos) {
        TextView n = texto(nombre, 16, R.color.papel);
        ((LinearLayout.LayoutParams) n.getLayoutParams()).topMargin = (int) (16 * dp);
        if (nota != null) texto(nota, 13, R.color.tenue);
        LinearLayout f = new LinearLayout(this);
        f.setPadding(0, (int) (5 * dp), 0, 0);
        TextView[] todos = new TextView[valores.length];
        for (int k = 0; k < valores.length; k++) {
            TextView c = new TextView(this);
            todos[k] = c;
            c.setText(textos[k]);
            c.setTextSize(14);
            c.setGravity(Gravity.CENTER);
            c.setTextColor(getColorStateList(R.color.en_chip));
            c.setBackgroundResource(R.drawable.chip);
            c.setMinHeight((int) (48 * dp));
            c.setSelected(Ajustes.num(this, clave) == valores[k]);
            c.setContentDescription(nombre + ": " + textos[k]);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            int m = (int) (3 * dp);
            p.setMargins(m, m, m, m);
            f.addView(c, p);
            int v = valores[k];
            c.setOnClickListener(x -> {
                Ajustes.poner(this, clave, v);
                for (TextView t : todos) t.setSelected(t == c);
                if (clave.equals("burbuja") && v == 1 && !Settings.canDrawOverlays(this)) {
                    pidio = true;
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } else if (clave.equals("burbuja")) Burbuja.actualizar(this);
            });
        }
        cuerpo.addView(f);
    }
}
