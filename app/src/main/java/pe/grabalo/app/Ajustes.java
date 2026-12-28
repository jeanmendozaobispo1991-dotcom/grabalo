package pe.grabalo.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Preferencias y foto fija de lo que se va a grabar. */
final class Ajustes {
    static final int CAMARA = 0, PANTALLA = 1, SONIDO = 2;
    /** El modo cámara está apagado por ahora. Para volver a usarlo: true aquí y los permisos de cámara en el manifiesto. */
    static final boolean CON_CAMARA = false;
    static final int MICRO = 0, INTERNO = 1, AMBOS = 2;

    static SharedPreferences de(Context c) { return c.getSharedPreferences("ajustes", Context.MODE_PRIVATE); }

    static int num(Context c, String clave) { return de(c).getInt(clave, defecto(clave)); }

    static void poner(Context c, String clave, int v) { de(c).edit().putInt(clave, v).apply(); }

    static int defecto(String clave) {
        switch (clave) {
            case "origen": return PANTALLA;
            case "alto": return 1080;
            case "fps": return 30;
            case "imagen": return 1;
            case "hz": return 48000;
            case "bits": return 24;
            case "mp3": return 320;
            case "v_completo": case "s_wav": case "burbuja": case "int1": case "mic2": return 1;
            default: return 0;
        }
    }

    // Qué grabar
    int origen, audio;
    boolean completo, soloVideo, wav, mp3;
    // Cómo
    int alto, fps, imagen, hz, bits, kbps, micro, ganancia, giro;
    boolean h265;
    /** Área de la pantalla en píxeles; null es toda. */
    android.graphics.RectF area;

    static int audio(Context c, int origen) {
        boolean m = num(c, "mic" + origen) == 1, i = num(c, "int" + origen) == 1;
        return m && i ? AMBOS : m ? MICRO : INTERNO;
    }

    static Ajustes leer(Context c) {
        Ajustes a = new Ajustes();
        a.origen = num(c, "origen");
        a.audio = a.origen == CAMARA ? MICRO : audio(c, a.origen);
        boolean video = a.origen != SONIDO;
        a.completo = video && num(c, "v_completo") == 1;
        a.soloVideo = video && num(c, "v_solo") == 1;
        a.wav = num(c, video ? "v_wav" : "s_wav") == 1;
        a.mp3 = num(c, video ? "v_mp3" : "s_mp3") == 1;
        a.alto = num(c, "alto");
        a.fps = num(c, "fps");
        a.imagen = num(c, "imagen");
        a.h265 = num(c, "h265") == 1;
        a.hz = num(c, "hz");
        // El audio de los videos llega hasta 48 kHz.
        if (video && a.hz > 48000) a.hz = 48000;
        a.bits = num(c, "bits");
        a.kbps = num(c, "mp3");
        a.micro = num(c, "micro");
        a.ganancia = num(c, "ganancia");
        return a;
    }

    boolean video() { return completo || soloVideo; }
    boolean sonido() { return completo || wav || mp3; }
    boolean usaMicro() { return sonido() && audio != INTERNO; }
    boolean usaInterno() { return sonido() && audio != MICRO; }
    boolean usaProyeccion() { return (origen == PANTALLA && video()) || usaInterno(); }
    boolean usaCamara() { return origen == CAMARA && video(); }
}
