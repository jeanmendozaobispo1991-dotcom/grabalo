package pe.grabalo.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.net.Uri;
import android.os.Environment;
import android.os.Process;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Display;
import android.view.Surface;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Graba una toma y escribe a la vez todos los archivos pedidos: video completo, video mudo, WAV y MP3.
 * WAV y MP3 salen del sonido original, no del comprimido del video, y todos empiezan en el mismo instante.
 */
final class Grabador {
    private static final int TROZO = 1024;
    private static final long LIBRE_MINIMO = 200L << 20;

    final Ajustes a;
    private final Context c;
    private final MediaProjection proy;
    private final List<EscritorMp4> mp4 = new ArrayList<>();
    private final List<Uri> listos = new ArrayList<>();
    private final String nombre;

    private MediaCodec cVideo, cAac;
    private Surface entrada;
    private VirtualDisplay pantalla;
    private Recorte recorte;
    private int[] corte;   // ancho y alto de la pantalla entera, x, y del área
    private Size tam;
    private int fps;
    private AudioRecord rMicro, rInterno;
    private boolean microFlotante, microMono;
    private Salida sWav, sMp3;
    private FileOutputStream fWav;
    private EscritorWav wav;
    private EscritorMp3 mp3;
    private Thread hVideo, hSonido, hEscribe;
    /** Lo leído del micrófono y aún sin escribir. Leer y escribir van aparte: una pausa del disco no pierde sonido. */
    private final LinkedBlockingQueue<Trozo> cola = new LinkedBlockingQueue<>();

    private static final class Trozo {
        final float[] m; final long us;
        Trozo(float[] m, long us) { this.m = m; this.us = us; }
    }

    private volatile boolean corriendo;
    private volatile long baseUs = -1, finUs;
    volatile String error;
    /** Pico reciente de cada canal, de 0 a 1. Quien lo muestra lo pone en cero. */
    volatile float picoI, picoD;

    // Pausas: pares [desde, hasta) en microsegundos de System.nanoTime.
    private final ArrayList<long[]> pausas = new ArrayList<>();
    private volatile boolean pausado;

    Grabador(Context c, Ajustes a, MediaProjection proy) {
        this.c = c; this.a = a; this.proy = proy;
        String tipo = a.origen == Ajustes.CAMARA ? "Video" : a.origen == Ajustes.PANTALLA ? "Pantalla" : "Sonido";
        nombre = tipo + " " + new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(new Date());
    }

    private static long ahora() { return System.nanoTime() / 1000; }

    // ───────── Empezar

    void iniciar() throws IOException {
        try {
            if (a.sonido()) prepararSonido();
            if (a.video()) prepararVideo();
            if (a.completo) mp4.add(new EscritorMp4(c, nombre, a.giro, true));
            if (a.soloVideo) mp4.add(new EscritorMp4(c, nombre + " solo video", a.giro, false));
            String ns = nombre + (a.video() ? " solo sonido" : "");
            if (a.wav) {
                sWav = new Salida(c, ns + ".wav", "audio/x-wav");
                fWav = new FileOutputStream(sWav.pfd.getFileDescriptor());
                wav = new EscritorWav(fWav.getChannel(), a.hz, a.bits);
            }
            if (a.mp3) {
                sMp3 = new Salida(c, ns + ".mp3", "audio/mpeg");
                mp3 = new EscritorMp3(new BufferedOutputStream(new FileOutputStream(sMp3.pfd.getFileDescriptor()), 1 << 16), a.hz, a.kbps);
            }
            corriendo = true;
            if (a.sonido()) {
                if (rMicro != null) empezar(rMicro, "el micrófono");
                if (rInterno != null) empezar(rInterno, "el sonido interno");
                hSonido = new Thread(this::cicloSonido, "sonido");
                hSonido.start();
                hEscribe = new Thread(this::cicloEscribe, "escribe");
                hEscribe.start();
            }
            if (a.video()) {
                cVideo.start();
                hVideo = new Thread(this::cicloVideo, "video");
                hVideo.start();
                if (a.origen == Ajustes.CAMARA) Camara.de(c).ponerCodificador(entrada, fps);
                else {
                    int w = tam.getWidth(), t = tam.getHeight();
                    if (corte != null) { w = corte[0]; t = corte[1]; recorte = new Recorte(entrada, w, t, corte[2], corte[3], tam.getWidth(), tam.getHeight()); }
                    pantalla = proy.createVirtualDisplay("Grabalo", w, t,
                        c.getResources().getDisplayMetrics().densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, recorte != null ? recorte.entrada : entrada, null, null);
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.e("Grabalo", "iniciar", e);
            corriendo = false;
            finUs = ahora();
            unir(hSonido); unir(hEscribe); unir(hVideo);
            if (a.usaCamara()) Camara.de(c).ponerCodificador(null, 30);
            soltar();
            for (EscritorMp4 m : mp4) for (Uri u : m.cerrar(finUs)) c.getContentResolver().delete(u, null, null);
            if (sWav != null) sWav.borrar();
            if (sMp3 != null) sMp3.borrar();
            throw e instanceof IOException ? (IOException) e : new IOException("No se pudo empezar a grabar", e);
        }
    }

    private static void empezar(AudioRecord r, String que) throws IOException {
        r.startRecording();
        if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("Otra app está usando " + que);
    }

    @SuppressLint("MissingPermission")
    private void prepararSonido() throws IOException {
        if (a.usaMicro()) {
            int fuente = MediaRecorder.AudioSource.MIC;
            if (a.micro == 1 && "true".equals(c.getSystemService(AudioManager.class).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)))
                fuente = MediaRecorder.AudioSource.UNPROCESSED;
            if (a.micro == 2) fuente = MediaRecorder.AudioSource.VOICE_RECOGNITION;
            int[][] pruebas = {
                    {AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.CHANNEL_IN_STEREO}, {AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_IN_STEREO},
                    {AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.CHANNEL_IN_MONO}, {AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_IN_MONO}};
            for (int[] p : pruebas) {
                try {
                    int min = AudioRecord.getMinBufferSize(a.hz, p[1], p[0]);
                    if (min <= 0) continue;
                    AudioRecord r = new AudioRecord(fuente, a.hz, p[1], p[0], Math.max(min * 4, a.hz * 8));
                    if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                        rMicro = r;
                        microFlotante = p[0] == AudioFormat.ENCODING_PCM_FLOAT;
                        microMono = p[1] == AudioFormat.CHANNEL_IN_MONO;
                        break;
                    }
                    r.release();
                } catch (RuntimeException ignorado) { }
            }
            if (rMicro == null) throw new IOException("No se pudo abrir el micrófono");
        }
        if (a.usaInterno()) {
            rInterno = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(proy)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(a.hz).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                    .setBufferSizeInBytes(a.hz * 4)
                    .build();
        }
        if (a.completo) {
            MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, a.hz, 2);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 256000);
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, TROZO * 4);
            cAac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            cAac.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            cAac.start();
        }
    }

    private void prepararVideo() throws IOException {
        IOException ultimo = null;
        // Si el celular no puede con lo pedido, se baja un escalón cada vez.
        int[][] pruebas = {{a.alto, a.fps, 1}, {a.alto, 30, 0}, {1080, 30, 0}, {720, 30, 0}};
        for (int[] p : pruebas) {
            if (p[0] > a.alto) continue;
            tam = medida(p[0]);
            fps = a.origen == Ajustes.CAMARA ? Camara.de(c).fpsPosibles(p[1], tam) : p[1];
            try {
                codificadorVideo(a.h265 && p[2] == 1);
                return;
            } catch (IOException | RuntimeException e) {
                Log.w("Grabalo", "codificador " + tam + " " + fps, e);
                if (entrada != null) { entrada.release(); entrada = null; }
                if (cVideo != null) { cVideo.release(); cVideo = null; }
                ultimo = new IOException("Este celular no puede codificar el video", e);
            }
        }
        throw ultimo;
    }

    private Size medida(int alto) {
        if (a.origen == Ajustes.CAMARA) return Camara.de(c).tamano(alto);
        Display d = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        android.graphics.Point p = new android.graphics.Point();
        d.getRealSize(p);
        float k = Math.min(1f, alto / (float) Math.min(p.x, p.y));
        int w = Math.round(p.x * k / 8) * 8, t = Math.round(p.y * k / 8) * 8;
        corte = null;
        if (a.area == null) return new Size(w, t);
        float kx = w / (float) p.x, ky = t / (float) p.y;
        int an = Math.min(w, Math.max(128, Math.round(a.area.width() * kx / 8) * 8)), al = Math.min(t, Math.max(128, Math.round(a.area.height() * ky / 8) * 8));
        corte = new int[]{w, t, Math.min(w - an, Math.round(a.area.left * kx)), Math.min(t - al, Math.round(a.area.top * ky))};
        return new Size(an, al);
    }

    private void codificadorVideo(boolean hevc) throws IOException {
        String mime = hevc ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
        cVideo = MediaCodec.createEncoderByType(mime);
        double porPunto = new double[]{0.16, 0.30, 0.55}[a.imagen] * (hevc ? 0.6 : 1) * (fps > 30 ? 0.75 : 1);
        long tasa = (long) (tam.getWidth() * (double) tam.getHeight() * fps * porPunto);
        MediaCodecInfo.VideoCapabilities vc = cVideo.getCodecInfo().getCapabilitiesForType(mime).getVideoCapabilities();
        tasa = vc.getBitrateRange().clamp((int) Math.min(tasa, 160_000_000));
        MediaFormat f = MediaFormat.createVideoFormat(mime, tam.getWidth(), tam.getHeight());
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, (int) tasa);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        if (a.origen == Ajustes.PANTALLA) {
            f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
            f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        }
        cVideo.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        entrada = cVideo.createInputSurface();
        Log.i("Grabalo", "video " + tam + " " + fps + " fps " + tasa / 1000 + " kbps " + mime);
    }

    // ───────── Reloj y pausas

    void pausar(boolean si) {
        synchronized (pausas) {
            if (si == pausado) return;
            pausado = si;
            if (si) pausas.add(new long[]{ahora(), Long.MAX_VALUE});
            else pausas.get(pausas.size() - 1)[1] = ahora();
        }
        if (!si && cVideo != null) {
            android.os.Bundle b = new android.os.Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            try { cVideo.setParameters(b); } catch (IllegalStateException ignorado) { }
        }
    }

    boolean enPausa() { return pausado; }

    /** Del reloj del sistema al de la grabación; -1 si cae antes del inicio o en una pausa. */
    private long tiempo(long us, boolean fin) {
        long base = baseUs;
        if (base < 0 || us < base) return -1;
        long t = us - base;
        synchronized (pausas) {
            for (long[] p : pausas) {
                if (us >= p[1]) t -= p[1] - Math.max(p[0], base);
                else if (us >= p[0]) return fin ? t - (us - Math.max(p[0], base)) : -1;
            }
        }
        return Math.max(t, 0);
    }

    long duracionMs() { return Math.max(0, tiempo(ahora(), true)) / 1000; }

    // ───────── Video

    private void cicloVideo() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
        MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
        boolean esperaClave = true;
        long desfase = Long.MIN_VALUE;
        long limite = 0;
        try {
            while (true) {
                int n = cVideo.dequeueOutputBuffer(i, 20_000);
                if (!corriendo) {
                    if (limite == 0) limite = SystemClock.elapsedRealtime() + 3000;
                    else if (SystemClock.elapsedRealtime() > limite) break;
                    if (n >= 0) limite = SystemClock.elapsedRealtime() + 5000;   // sigue llegando video pendiente
                }
                if (n == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    for (EscritorMp4 m : mp4) m.formato(true, cVideo.getOutputFormat());
                } else if (n >= 0) {
                    boolean fin = (i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (i.size > 0 && (i.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (desfase == Long.MIN_VALUE) {
                            // Algunas cámaras marcan el tiempo contando también lo que el celular durmió.
                            long dormido = SystemClock.elapsedRealtimeNanos() / 1000 - ahora();
                            desfase = Math.abs(i.presentationTimeUs - ahora() - dormido) < Math.abs(i.presentationTimeUs - ahora()) ? dormido : 0;
                        }
                        long us = i.presentationTimeUs - desfase;
                        boolean clave = (i.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        if (baseUs < 0 && clave) baseUs = us;
                        long t = tiempo(us, false);
                        if (t < 0) esperaClave = true;
                        else if (!corriendo && t > tiempo(finUs, true)) { /* llegó después de parar */ }
                        else if (!esperaClave || clave) {
                            esperaClave = false;
                            ByteBuffer b = cVideo.getOutputBuffer(n);
                            for (EscritorMp4 m : mp4) m.escribir(true, b, t, i.flags);
                        }
                    }
                    cVideo.releaseOutputBuffer(n, false);
                    if (fin) break;
                }
            }
        } catch (IOException | RuntimeException e) { fallar(e); }
    }

    // ───────── Sonido

    private void cicloSonido() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioRecord reloj = rMicro != null ? rMicro : rInterno;
        float ganancia = (float) Math.pow(10, a.ganancia / 20.0);
        float[] fm = new float[TROZO * 2];
        short[] sm = new short[TROZO * 2], si = new short[TROZO * 2];
        AudioTimestamp ts = new AudioTimestamp();
        long cuadros = 0;
        double estimado = 0;
        boolean primero = true;
        if (!a.video()) baseUs = ahora();
        try {
            while (corriendo) {
                float[] m = new float[TROZO * 2];
                if (rMicro != null) leerMicro(m, fm, sm, ganancia);
                if (rInterno != null) {
                    leer(rInterno, si, TROZO * 2);
                    // Con las dos fuentes se suman y solo se recorta lo que pase del máximo.
                    for (int k = 0; k < m.length; k++) m[k] = Math.max(-1f, Math.min(1f, m[k] + si[k] / 32768f));
                }
                // Hora real de este trozo, suavizada para que sonido y video no se separen en tomas largas.
                double medido = System.nanoTime() - TROZO * 1e9 / a.hz;
                if (reloj.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    double x = ts.nanoTime + (cuadros - ts.framePosition) * 1e9 / a.hz;
                    if (Math.abs(x - medido) < 1e9) medido = x;
                }
                cuadros += TROZO;
                if (primero) { estimado = medido; primero = false; }
                else {
                    estimado += TROZO * 1e9 / a.hz;
                    double dif = medido - estimado;
                    if (dif > 3e8) {
                        // Se perdió sonido (celular saturado): silencio en su lugar para que nada se desfase.
                        for (int k = (int) (dif * a.hz / 1e9 / TROZO); k > 0; k--) {
                            cola.add(new Trozo(new float[TROZO * 2], (long) (estimado / 1000)));
                            estimado += TROZO * 1e9 / a.hz;
                        }
                        Log.w("Grabalo", "hueco de sonido: " + (long) (dif / 1e6) + " ms");
                    } else estimado += dif * 0.002;
                }
                medir(m);
                cola.add(new Trozo(m, (long) (estimado / 1000)));
                if (baseUs < 0 && cola.size() > a.hz * 5 / TROZO) cola.poll();
            }
        } catch (IOException | RuntimeException e) { fallar(e); }
    }

    private void cicloEscribe() {
        try {
            while (true) {
                if (baseUs < 0) { if (!corriendo) break; SystemClock.sleep(10); continue; }
                Trozo t = cola.poll(50, TimeUnit.MILLISECONDS);
                if (t != null) repartir(t.m, t.us);
                else if (!corriendo && !hSonido.isAlive()) break;
            }
            if (cAac != null) terminarAac();
        } catch (IOException | RuntimeException e) { fallar(e); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void leer(AudioRecord r, short[] d, int n) throws IOException {
        for (int k = 0; k < n; ) {
            int x = r.read(d, k, n - k, AudioRecord.READ_BLOCKING);
            if (x <= 0) throw new IOException("Se cortó el sonido (" + x + ")");
            k += x;
        }
    }

    private void leerMicro(float[] m, float[] fm, short[] sm, float g) throws IOException {
        int canales = microMono ? 1 : 2, n = TROZO * canales;
        if (microFlotante) {
            for (int k = 0; k < n; ) {
                int x = rMicro.read(fm, k, n - k, AudioRecord.READ_BLOCKING);
                if (x <= 0) throw new IOException("Se cortó el micrófono (" + x + ")");
                k += x;
            }
        } else {
            leer(rMicro, sm, n);
            for (int k = 0; k < n; k++) fm[k] = sm[k] / 32768f;
        }
        for (int k = 0; k < TROZO; k++) {
            m[2 * k] = Math.max(-1f, Math.min(1f, fm[k * canales] * g));
            m[2 * k + 1] = Math.max(-1f, Math.min(1f, fm[k * canales + canales - 1] * g));
        }
    }

    private void medir(float[] m) {
        float i = 0, d = 0;
        for (int k = 0; k < m.length; k += 2) { i = Math.max(i, Math.abs(m[k])); d = Math.max(d, Math.abs(m[k + 1])); }
        if (i > picoI) picoI = i;
        if (d > picoD) picoD = d;
    }

    private void repartir(float[] m, long us) throws IOException {
        int desde = 0;
        // El primer trozo se corta justo donde empieza el video.
        if (us < baseUs) {
            desde = (int) Math.min(TROZO, (baseUs - us) * a.hz / 1_000_000);
            if (desde >= TROZO) return;
            us = baseUs;
        }
        long t = tiempo(us, false);
        if (t < 0) return;
        int n = TROZO - desde;
        if (wav != null) wav.escribir(m, desde, n);
        if (mp3 != null) mp3.escribir(m, desde, n);
        if (cAac != null) alAac(m, desde, n, t);
    }

    private void alAac(float[] m, int desde, int n, long t) throws IOException {
        int k;
        while ((k = cAac.dequeueInputBuffer(10_000)) < 0) sacarAac(false);
        ByteBuffer b = cAac.getInputBuffer(k);
        b.clear();
        b.order(ByteOrder.nativeOrder());
        for (int j = desde * 2; j < (desde + n) * 2; j++) b.putShort((short) Math.round(m[j] * 32767));
        cAac.queueInputBuffer(k, 0, n * 4, t, 0);
        sacarAac(false);
    }

    private final MediaCodec.BufferInfo iAac = new MediaCodec.BufferInfo();

    private boolean sacarAac(boolean esperar) throws IOException {
        int k;
        while ((k = cAac.dequeueOutputBuffer(iAac, esperar ? 100_000 : 0)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
            if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                for (EscritorMp4 e : mp4) e.formato(false, cAac.getOutputFormat());
            } else if (k >= 0) {
                if (iAac.size > 0 && (iAac.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0)
                    for (EscritorMp4 e : mp4) e.escribir(false, cAac.getOutputBuffer(k), iAac.presentationTimeUs, 0);
                cAac.releaseOutputBuffer(k, false);
                if ((iAac.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
            }
        }
        return false;
    }

    private void terminarAac() throws IOException {
        int k = -1;
        for (int j = 0; j < 50 && (k = cAac.dequeueInputBuffer(10_000)) < 0; j++) sacarAac(false);
        if (k < 0) return;
        cAac.queueInputBuffer(k, 0, 0, Math.max(0, tiempo(ahora(), true)), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        for (int j = 0; j < 20; j++) if (sacarAac(true)) return;
    }

    // ───────── Terminar

    private final long nacio = SystemClock.elapsedRealtime();

    /** Se llama cada segundo: detecta falta de espacio y cámaras que no entregan imagen. */
    void vigilar() {
        revisarEspacio();
        if (a.video() && baseUs < 0 && error == null && SystemClock.elapsedRealtime() - nacio > 8000) {
            String e = a.usaCamara() ? Camara.de(c).error : null;
            error = e != null ? e : "No llegó imagen para grabar";
        }
    }

    private void revisarEspacio() {
        try {
            if (new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes() < LIBRE_MINIMO && error == null)
                error = "Se acabó el espacio: la grabación se guardó hasta aquí";
        } catch (RuntimeException ignorado) { }
    }

    private void fallar(Exception e) {
        Log.e("Grabalo", "grabando", e);
        if (error == null) error = e instanceof IOException && e.getMessage() != null && !e.getMessage().contains("ENOSPC") ? e.getMessage()
                : "La grabación se detuvo antes de tiempo. Se guardó hasta ahí.";
    }

    private static void unir(Thread t) {
        if (t == null) return;
        // En un celular muy cargado puede quedar bastante por escribir; se espera a que termine.
        try { t.join(300_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Cierra todo y devuelve los archivos guardados. Tarda un poco: no llamar desde la pantalla. */
    List<Uri> parar() {
        if (pausado) pausar(false);
        finUs = ahora();
        long fin = Math.max(0, tiempo(finUs, true));
        corriendo = false;
        unir(hSonido);
        unir(hEscribe);
        if (a.video()) {
            if (a.origen == Ajustes.CAMARA) Camara.de(c).ponerCodificador(null, 30);
            else if (pantalla != null) { pantalla.release(); pantalla = null; }
            if (recorte != null) { recorte.cerrar(); recorte = null; }
            try { cVideo.signalEndOfInputStream(); } catch (IllegalStateException e) { Log.w("Grabalo", "fin video", e); }
            unir(hVideo);
        }
        soltar();
        for (EscritorMp4 m : mp4) listos.addAll(m.cerrar(fin));
        if (wav != null) { try { wav.cerrar(); } catch (IOException e) { fallar(e); } publicar(sWav); }
        if (mp3 != null) { try { mp3.cerrar(); } catch (IOException e) { fallar(e); } publicar(sMp3); }
        return listos;
    }

    private void publicar(Salida s) {
        if (baseUs < 0) { s.borrar(); return; }
        try { s.publicar(); listos.add(s.uri); } catch (IOException e) { fallar(e); }
    }

    private void soltar() {
        if (pantalla != null) { pantalla.release(); pantalla = null; }
        if (recorte != null) { recorte.cerrar(); recorte = null; }
        for (AudioRecord r : new AudioRecord[]{rMicro, rInterno}) if (r != null) {
            try { r.stop(); } catch (IllegalStateException ignorado) { }
            r.release();
        }
        for (MediaCodec m : new MediaCodec[]{cVideo, cAac}) if (m != null) {
            try { m.stop(); } catch (IllegalStateException ignorado) { }
            m.release();
        }
        if (entrada != null) entrada.release();
    }
}
