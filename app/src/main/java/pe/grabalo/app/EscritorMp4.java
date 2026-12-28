package pe.grabalo.app;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Un MP4 (con o sin sonido). Al acercarse a 4 GB sigue en otro archivo: «parte 2», «parte 3»… */
final class EscritorMp4 {
    private static final long TOPE = 3_800_000_000L;
    private final Context c;
    private final String nombre;
    private final int giro;
    private final boolean conSonido;
    private final List<Uri> listos = new ArrayList<>();
    private final ArrayDeque<Muestra> espera = new ArrayDeque<>();

    private MediaFormat fVideo, fSonido;
    private Salida salida;
    private MediaMuxer muxer;
    private int pVideo, pSonido, parte = 1;
    private long bytes, base, ultV = -1, ultA = -1;
    private boolean hayVideo;

    private static final class Muestra {
        boolean video; ByteBuffer datos; long us; int marcas;
    }

    EscritorMp4(Context c, String nombre, int giro, boolean conSonido) {
        this.c = c; this.nombre = nombre; this.giro = giro; this.conSonido = conSonido;
    }

    synchronized void formato(boolean video, MediaFormat f) throws IOException {
        if (video) fVideo = f; else { if (!conSonido) return; fSonido = f; }
        if (muxer == null && fVideo != null && (fSonido != null || !conSonido)) {
            abrir(0);
            while (!espera.isEmpty()) { Muestra m = espera.poll(); poner(m.video, m.datos, m.us, m.marcas); }
        }
    }

    private void abrir(long base) throws IOException {
        this.base = base;
        ultV = ultA = -1; bytes = 0; hayVideo = false;
        salida = new Salida(c, nombre + (parte > 1 ? " parte " + parte : "") + ".mp4", "video/mp4");
        muxer = new MediaMuxer(salida.pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        muxer.setOrientationHint(giro);
        pVideo = muxer.addTrack(fVideo);
        if (conSonido) pSonido = muxer.addTrack(fSonido);
        muxer.start();
    }

    synchronized void escribir(boolean video, ByteBuffer datos, long us, int marcas) throws IOException {
        if (!video && !conSonido) return;
        if (muxer == null) {
            Muestra m = new Muestra();
            m.video = video; m.us = us; m.marcas = marcas;
            m.datos = ByteBuffer.allocateDirect(datos.remaining());
            m.datos.put(datos.duplicate()).flip();
            espera.add(m);
            return;
        }
        poner(video, datos.duplicate(), us, marcas);
    }

    private void poner(boolean video, ByteBuffer datos, long us, int marcas) throws IOException {
        boolean clave = (marcas & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
        if (video && clave && bytes > TOPE) { cerrarParte(us); parte++; abrir(us); }
        long t = us - base;
        if (t < 0) return;
        long ult = video ? ultV : ultA;
        if (t <= ult) t = ult + 1;
        MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
        i.set(datos.position(), datos.remaining(), t, clave ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
        try {
            muxer.writeSampleData(video ? pVideo : pSonido, datos, i);
        } catch (IllegalStateException e) { throw new IOException("No se pudo escribir el video", e); }
        bytes += i.size;
        if (video) { ultV = t; hayVideo = true; } else ultA = t;
    }

    private void cerrarParte(long finUs) {
        if (muxer == null) return;
        boolean bien = hayVideo;
        try {
            if (hayVideo) {
                // Una muestra vacía al final fija cuánto dura el último cuadro.
                MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
                i.set(0, 0, Math.max(finUs - base, ultV + 1), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                muxer.writeSampleData(pVideo, ByteBuffer.allocateDirect(1), i);
            }
            muxer.stop();
        } catch (IllegalStateException e) { bien = false; android.util.Log.w("Grabalo", "cerrar mp4", e); }
        try { muxer.release(); } catch (IllegalStateException ignorado) { }
        muxer = null;
        try {
            if (bien) { salida.publicar(); listos.add(salida.uri); } else salida.borrar();
        } catch (IOException e) { android.util.Log.w("Grabalo", "publicar mp4", e); }
    }

    synchronized List<Uri> cerrar(long finUs) {
        cerrarParte(finUs);
        return listos;
    }
}
