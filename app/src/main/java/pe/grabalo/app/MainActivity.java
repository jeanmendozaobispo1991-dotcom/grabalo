package pe.grabalo.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.OrientationEventListener;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final int PIDE_PERMISOS = 1, PIDE_PANTALLA = 2, PIDE_CAMARA = 3;
    private final Handler h = new Handler(Looper.getMainLooper());
    private SurfaceView vista;
    private MedidorView medidor;
    private TextView tiempo, guia, cuenta, pausa;
    private View grabar, opciones, panel;
    private OrientationEventListener sensor;
    private int celular;
    private boolean luz, visible, contando;
    private Boolean mostrado;
    private String mensaje;

    static String reloj(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.principal);
        vista = findViewById(R.id.vista);
        medidor = findViewById(R.id.medidor);
        tiempo = findViewById(R.id.tiempo);
        guia = findViewById(R.id.guia);
        cuenta = findViewById(R.id.cuenta);
        pausa = findViewById(R.id.pausa);
        grabar = findViewById(R.id.grabar);
        opciones = findViewById(R.id.opciones);
        panel = findViewById(R.id.panel);
        vista.getHolder().addCallback(this);

        int[] pest = {R.id.t_camara, R.id.t_pantalla, R.id.t_sonido};
        for (int k = 0; k < 3; k++) { int o = k; findViewById(pest[k]).setOnClickListener(v -> origen(o)); }
        findViewById(R.id.t_camara).setVisibility(Ajustes.CON_CAMARA ? View.VISIBLE : View.GONE);
        findViewById(R.id.a_interno).setOnClickListener(v -> fuente("int", "mic"));
        findViewById(R.id.a_micro).setOnClickListener(v -> fuente("mic", "int"));
        findViewById(R.id.z_toda).setOnClickListener(v -> { Ajustes.poner(this, "area", 0); mensaje = null; pintar(); });
        findViewById(R.id.z_area).setOnClickListener(v -> {
            if (!Burbuja.puede(this)) { pedirBurbuja("Para marcar el área"); return; }
            SelectorArea.abrir(this, "Usar esta área", () -> { mensaje = null; pintar(); }, () -> { });
        });
        int[] gua = {R.id.g_completo, R.id.g_solo, R.id.g_wav, R.id.g_mp3};
        for (int k = 0; k < 4; k++) { int o = k; findViewById(gua[k]).setOnClickListener(v -> alternar(o)); }

        findViewById(R.id.ajustes).setOnClickListener(v -> startActivity(new Intent(this, AjustesActivity.class)));
        findViewById(R.id.lista).setOnClickListener(v -> startActivity(new Intent(this, GrabacionesActivity.class)));
        findViewById(R.id.luz).setOnClickListener(v -> { luz = !luz; Camara.de(this).luz(luz); pintarLuz(); });
        findViewById(R.id.girar).setOnClickListener(v -> {
            luz = false;
            Camara.de(this).cambiar();
            vista.setVisibility(View.GONE);
            h.post(this::pintar);
        });
        grabar.setOnClickListener(v -> tocarGrabar());
        pausa.setOnClickListener(v -> Servicio.pausar(this));
        cuenta.setOnClickListener(v -> cancelarCuenta());

        ScaleGestureDetector dedos = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float z = Camara.de(MainActivity.this).zoom(d.getScaleFactor());
                if (Servicio.actual == null) { mensaje = String.format(Locale.ROOT, "%.1f×", z); guia.setText(mensaje); }
                return true;
            }
        });
        findViewById(R.id.raiz).setOnTouchListener((v, e) -> { if (vista.getVisibility() == View.VISIBLE) dedos.onTouchEvent(e); return true; });

        sensor = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int g) {
                if (g != ORIENTATION_UNKNOWN) celular = (g + 45) / 90 * 90 % 360;
            }
        };
        if (b == null) {
            atajo(getIntent());
            if (!Servicio.ocupado) {
                int n = Salida.recuperar(this);
                if (n > 0) mensaje = "Se recuperó una grabación que había quedado cortada";
            }
        }
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); atajo(i); if (visible) pintar(); }

    /** Los accesos directos del icono abren el modo elegido, pero nunca graban solos. */
    private void atajo(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (u == null || Servicio.ocupado) return;
        String s = u.getSchemeSpecificPart();
        if (("0".equals(s) && Ajustes.CON_CAMARA) || "1".equals(s) || "2".equals(s)) Ajustes.poner(this, "origen", Integer.parseInt(s));
    }

    private int num(String k) { return Ajustes.num(this, k); }
    private boolean tengo(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void origen(int o) {
        Ajustes.poner(this, "origen", o);
        mensaje = null;
        pintar();
        if (o == Ajustes.CAMARA && !tengo(Manifest.permission.CAMERA)) requestPermissions(new String[]{Manifest.permission.CAMERA}, PIDE_CAMARA);
    }

    private void fuente(String esta, String otra) {
        int o = num("origen");
        boolean si = num(esta + o) == 1;
        if (si && num(otra + o) == 0) mensaje = o == Ajustes.PANTALLA ? "Para grabar sin sonido, deja elegido solo «Solo video»" : "Deja encendida al menos una fuente";
        else { Ajustes.poner(this, esta + o, si ? 0 : 1); mensaje = null; }
        pintar();
    }

    private void pedirBurbuja(String para) {
        new AlertDialog.Builder(this).setTitle("Permite mostrar sobre otras apps")
                .setMessage(para + " hay que activar ese permiso para Grábalo en la pantalla que se abre.\n\nSi sale bloqueado: Ajustes del celular → Apps → Grábalo → ⋮ → Permitir ajustes restringidos.")
                .setNegativeButton("Ahora no", null)
                .setPositiveButton("Activar", (d, w) -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))))
                .show();
    }

    private void alternar(int k) {
        boolean video = num("origen") != Ajustes.SONIDO;
        String[] claves = video ? new String[]{"v_completo", "v_solo", "v_wav", "v_mp3"} : new String[]{null, null, "s_wav", "s_mp3"};
        int si = 0;
        for (String c : claves) if (c != null) si += num(c);
        boolean estaba = num(claves[k]) == 1;
        if (estaba && si == 1) { mensaje = "Deja al menos un formato elegido"; pintar(); return; }
        Ajustes.poner(this, claves[k], estaba ? 0 : 1);
        mensaje = null;
        pintar();
    }

    // ───────── Grabar

    private void tocarGrabar() {
        if (contando) { cancelarCuenta(); return; }
        if (Servicio.actual != null) { Servicio.parar(this); return; }
        if (Servicio.ocupado) return;
        List<String> faltan = new ArrayList<>();
        Ajustes a = Ajustes.leer(this);
        if (a.sonido() && !tengo(Manifest.permission.RECORD_AUDIO)) faltan.add(Manifest.permission.RECORD_AUDIO);
        if (a.usaCamara() && !tengo(Manifest.permission.CAMERA)) faltan.add(Manifest.permission.CAMERA);
        // Las notificaciones se piden una sola vez; sin ellas también se puede grabar.
        if (Build.VERSION.SDK_INT >= 33 && !tengo(Manifest.permission.POST_NOTIFICATIONS) && num("pidio_avisos") == 0) {
            faltan.add(Manifest.permission.POST_NOTIFICATIONS);
            Ajustes.poner(this, "pidio_avisos", 1);
        }
        if (!faltan.isEmpty()) { requestPermissions(faltan.toArray(new String[0]), PIDE_PERMISOS); return; }
        if (a.usaProyeccion()) {
            MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
            startActivityForResult(LanzarActivity.permiso(m), PIDE_PANTALLA);
        } else contar(num("cuenta"), 0, null);
    }

    @Override public void onRequestPermissionsResult(int que, String[] p, int[] r) {
        if (que == PIDE_CAMARA) { pintar(); return; }
        if (p.length == 0) return;
        Ajustes a = Ajustes.leer(this);
        boolean falta = (a.sonido() && !tengo(Manifest.permission.RECORD_AUDIO)) || (a.usaCamara() && !tengo(Manifest.permission.CAMERA));
        if (!falta) { tocarGrabar(); return; }
        new AlertDialog.Builder(this).setTitle("Falta un permiso")
                .setMessage("Para grabar esto hay que permitir " + (a.usaCamara() ? "la cámara y el micrófono." : "el micrófono (Android lo exige también para el sonido del celular)."))
                .setNegativeButton("Ahora no", null)
                .setPositiveButton("Abrir permisos", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                .show();
    }

    @Override protected void onActivityResult(int que, int r, Intent datos) {
        if (que != PIDE_PANTALLA) return;
        if (r == RESULT_OK && datos != null) contar(num("cuenta"), r, datos);
        else { mensaje = "Sin ese permiso no se puede grabar la pantalla ni el sonido del celular"; pintar(); }
    }

    private void contar(int faltan, int codigo, Intent permiso) {
        contando = faltan > 0;
        if (faltan > 0) {
            cuenta.setVisibility(View.VISIBLE);
            cuenta.setText(String.valueOf(faltan));
            h.postAtTime(() -> contar(faltan - 1, codigo, permiso), cuenta, android.os.SystemClock.uptimeMillis() + 1000);
            return;
        }
        cuenta.setVisibility(View.GONE);
        int o = num("origen");
        int giro = o == Ajustes.CAMARA ? Camara.de(this).giro(celular) : 0;
        mensaje = null;
        Servicio.empezar(this, giro, codigo, permiso);
        if (o == Ajustes.PANTALLA) h.post(() -> esperarYSalir(0));
    }

    private void esperarYSalir(int n) {
        if (Servicio.actual != null) moveTaskToBack(true);
        else if (Servicio.ocupado && n < 200) h.postDelayed(() -> esperarYSalir(n + 1), 50);
    }

    private void cancelarCuenta() {
        h.removeCallbacksAndMessages(cuenta);
        contando = false;
        cuenta.setVisibility(View.GONE);
    }

    // ───────── Pantalla

    private void pintarLuz() {
        android.widget.ImageButton b = findViewById(R.id.luz);
        b.setColorFilter(getColor(luz ? R.color.ambar : R.color.papel));
        b.setContentDescription(luz ? "Apagar linterna" : "Linterna");
    }

    private void pintar() {
        pintarLuz();
        int o = num("origen");
        boolean g = Servicio.ocupado, cam = o == Ajustes.CAMARA, son = o == Ajustes.SONIDO;
        int[] pest = {R.id.t_camara, R.id.t_pantalla, R.id.t_sonido};
        for (int k = 0; k < 3; k++) findViewById(pest[k]).setSelected(k == o);
        findViewById(R.id.fila_audio).setVisibility(cam ? View.GONE : View.VISIBLE);
        TextView ai = findViewById(R.id.a_interno), am = findViewById(R.id.a_micro), za = findViewById(R.id.z_area);
        boolean interno = num("int" + o) == 1, micro = num("mic" + o) == 1;
        ai.setSelected(interno); am.setSelected(micro);
        ai.setText("Sonido del celular\n" + (interno ? "encendido" : "apagado"));
        am.setText("Micrófono\n" + (micro ? "encendido" : "apagado"));
        findViewById(R.id.fila_area).setVisibility(o == Ajustes.PANTALLA ? View.VISIBLE : View.GONE);
        android.graphics.RectF zona = SelectorArea.guardada(this);
        findViewById(R.id.z_toda).setSelected(zona == null);
        za.setSelected(zona != null);
        za.setText(zona == null ? "Elegir área" : "Área elegida\n" + Math.round(zona.width()) + " × " + Math.round(zona.height()));
        findViewById(R.id.g_completo).setVisibility(son ? View.GONE : View.VISIBLE);
        findViewById(R.id.g_solo).setVisibility(son ? View.GONE : View.VISIBLE);
        findViewById(R.id.g_completo).setSelected(num("v_completo") == 1);
        findViewById(R.id.g_solo).setSelected(num("v_solo") == 1);
        TextView w = findViewById(R.id.g_wav), m = findViewById(R.id.g_mp3);
        w.setSelected(num(son ? "s_wav" : "v_wav") == 1);
        m.setSelected(num(son ? "s_mp3" : "v_mp3") == 1);
        w.setText(son ? "WAV sin pérdida\n" + num("bits") + " bits · " + num("hz") / 1000f + " kHz" : "Solo sonido\nWAV");
        m.setText(son ? "MP3\n" + num("mp3") + " kbps" : "Solo sonido\nMP3");

        opciones.setVisibility(g ? View.GONE : View.VISIBLE);
        findViewById(R.id.lista).setVisibility(g ? View.GONE : View.VISIBLE);
        findViewById(R.id.ajustes).setVisibility(g ? View.GONE : View.VISIBLE);
        pausa.setVisibility(g ? View.VISIBLE : View.GONE);
        grabar.setActivated(g);
        grabar.setContentDescription(g ? "Parar" : "Grabar");
        boolean conCam = cam && tengo(Manifest.permission.CAMERA);
        Camara c = Camara.de(this);
        findViewById(R.id.luz).setVisibility(conCam && c.hayLuz() ? View.VISIBLE : View.GONE);
        findViewById(R.id.girar).setVisibility(conCam && !g && c.hayDos() ? View.VISIBLE : View.GONE);
        panel.setBackgroundColor(cam && !g ? 0xD912211E : 0);
        tiempo.setTextSize(cam ? 28 : 56);
        tiempo.setBackgroundResource(cam ? R.drawable.pildora : 0);
        tiempo.setVisibility(cam && !g ? View.INVISIBLE : View.VISIBLE);
        medidor.soloNivel = cam;
        medidor.setVisibility(cam && !(g && Ajustes.leer(this).sonido()) ? View.INVISIBLE : View.VISIBLE);
        if (!g) { medidor.limpiar(); tiempo.setText(reloj(0)); tiempo.setTextColor(getColor(R.color.tenue)); }
        guia.setTextColor(getColor(cam ? R.color.papel : R.color.tenue));
        guia.setBackgroundResource(cam ? R.drawable.pildora : 0);
        findViewById(R.id.titulo).setVisibility(cam ? View.INVISIBLE : View.VISIBLE);
        if (visible) getWindow().setFlags(g || cam ? WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON : 0, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if (conCam && visible) {
            Size t = c.tamanoVista();
            View raiz = findViewById(R.id.raiz);
            if (raiz.getWidth() == 0) { h.post(this::pintar); return; }
            int an = raiz.getWidth(), al = an * t.getWidth() / t.getHeight();
            if (al > raiz.getHeight()) { al = raiz.getHeight(); an = al * t.getHeight() / t.getWidth(); }
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) vista.getLayoutParams();
            if (lp.width != an || lp.height != al) { lp.width = an; lp.height = al; lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; vista.setLayoutParams(lp); }
            vista.getHolder().setFixedSize(t.getWidth(), t.getHeight());
            vista.setVisibility(View.VISIBLE);
        } else vista.setVisibility(View.GONE);
        guia.setText(g ? guardando() : mensaje != null ? mensaje : guiaDe(o, conCam));
    }

    private String guiaDe(int o, boolean conCam) {
        if (o == Ajustes.CAMARA) return conCam ? num("alto") + "p · " + num("fps") + " fps" : "Permite la cámara para ver la imagen";
        int a = Ajustes.audio(this, o);
        if (o == Ajustes.SONIDO && a == Ajustes.MICRO) return "Puedes apagar la pantalla: sigue grabando.";
        String que = a == Ajustes.INTERNO ? "El micrófono está apagado: solo se graba lo que suena en el celular." : a == Ajustes.MICRO ? "Se graba lo que oye el micrófono." : "Se mezclan el celular y el micrófono.";
        return que + (a == Ajustes.MICRO ? "" : " Algunas apps no dejan grabar su sonido.");
    }

    private String guardando() {
        Ajustes a = Ajustes.leer(this);
        List<String> l = new ArrayList<>();
        if (a.completo) l.add("completo");
        if (a.soloVideo) l.add("solo video");
        if (a.wav) l.add("WAV");
        if (a.mp3) l.add("MP3");
        return "Guardando " + String.join(" + ", l) + (!a.sonido() ? "" : a.usaMicro() ? "\nMicrófono encendido" : "\nMicrófono apagado");
    }

    private final Runnable tic = new Runnable() {
        @Override public void run() {
            boolean g = Servicio.ocupado;
            if (mostrado == null || mostrado != g) {
                if (mostrado != null && !g) {
                    int n = Servicio.ultimos.size();
                    mensaje = Servicio.aviso != null ? Servicio.aviso : n == 1 ? "Guardado. Míralo en Grabaciones." : n + " archivos guardados. Míralos en Grabaciones.";
                }
                mostrado = g;
                pintar();
            }
            Grabador r = Servicio.actual;
            if (r != null) {
                tiempo.setText(Servicio.guardando ? "Guardando…" : reloj(r.duracionMs()));
                tiempo.setTextColor(getColor(r.enPausa() ? R.color.ambar : R.color.papel));
                pausa.setText(r.enPausa() ? "Seguir" : "Pausar");
                pausa.setCompoundDrawablesRelativeWithIntrinsicBounds(r.enPausa() ? R.drawable.i_seguir : R.drawable.i_pausa, 0, 0, 0);
                float i = r.picoI, d = r.picoD;
                r.picoI = r.picoD = 0;
                if (!r.enPausa()) medidor.nivel(i, d);
            } else if (!g && num("origen") == Ajustes.CAMARA && Camara.de(MainActivity.this).error != null && mensaje == null) {
                mensaje = Camara.de(MainActivity.this).error;
                guia.setText(mensaje);
            }
            h.postDelayed(this, 40);
        }
    };

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        mostrado = null;
        sensor.enable();
        pintar();
        h.post(tic);
        Burbuja.actualizar(this);
        if (num("burbuja") == 1 && !Burbuja.puede(this) && num("pidio_burbuja") == 0) {
            Ajustes.poner(this, "pidio_burbuja", 1);
            pedirBurbuja("Para tener la burbuja flotante y grabar desde cualquier app");
        }
    }

    @Override protected void onStop() {
        visible = false;
        if (!isChangingConfigurations() && Ajustes.num(this, "burbuja") == 0) SelectorArea.cerrar(this);
        if (Servicio.actual == null) luz = false;
        sensor.disable();
        h.removeCallbacks(tic);
        cancelarCuenta();
        vista.setVisibility(View.GONE);
        super.onStop();
    }

    @Override public void surfaceCreated(SurfaceHolder s) { }

    @Override public void surfaceChanged(SurfaceHolder s, int f, int w, int al) {
        Size t = Camara.de(this).tamanoVista();
        if (w == t.getWidth() && al == t.getHeight()) Camara.de(this).ponerVista(s.getSurface());
    }

    @Override public void surfaceDestroyed(SurfaceHolder s) { Camara.de(this).quitarVista(); }

    @Override public void onBackPressed() {
        // Al grabar, «atrás» deja la app en segundo plano sin cortar la toma.
        if (Servicio.ocupado) moveTaskToBack(true); else super.onBackPressed();
    }
}
