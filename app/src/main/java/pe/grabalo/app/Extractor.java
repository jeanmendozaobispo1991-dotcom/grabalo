package pe.grabalo.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Saca de un video ya grabado solo la imagen o solo el sonido. */
final class Extractor {
    static final int VIDEO = 0, WAV = 1, MP3 = 2;

    static void sacar(Context c, Uri u, String nombre, int que) throws IOException {
        String base = nombre.replaceAll("\\.[^.]+$", "");
        MediaExtractor x = new MediaExtractor();
        Salida s = null;
        try {
            x.setDataSource(c, u, null);
            MediaFormat f = pista(x, que == VIDEO ? "video/" : "audio/");
            if (f == null) throw new IOException(que == VIDEO ? "No tiene video" : "Este video no tiene sonido");
            s = que == VIDEO ? new Salida(c, base + " solo video.mp4", "video/mp4")
                    : que == WAV ? new Salida(c, base + " solo sonido.wav", "audio/x-wav") : new Salida(c, base + " solo sonido.mp3", "audio/mpeg");
            if (que == VIDEO) copiarVideo(c, u, x, f, s); else decodificar(c, x, f, s, que);
            s.publicar();
        } catch (IOException | RuntimeException e) {
            if (s != null) s.borrar();
            throw e instanceof IOException ? (IOException) e : new IOException("No se pudo leer el archivo", e);
        } finally { x.release(); }
    }

    private static MediaFormat pista(MediaExtractor x, String tipo) {
        for (int k = 0; k < x.getTrackCount(); k++) {
            MediaFormat f = x.getTrackFormat(k);
            if (f.getString(MediaFormat.KEY_MIME).startsWith(tipo)) { x.selectTrack(k); return f; }
        }
        return null;
    }

    private static void copiarVideo(Context c, Uri u, MediaExtractor x, MediaFormat f, Salida s) throws IOException {
        int giro = 0;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, u);
            String g = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (g != null) giro = Integer.parseInt(g);
        } finally { r.release(); }
        MediaMuxer m = new MediaMuxer(s.pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            m.setOrientationHint(giro);
            int p = m.addTrack(f);
            m.start();
            int cabe = f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
            ByteBuffer b = ByteBuffer.allocateDirect(Math.max(cabe, 8 << 20));
            MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
            int n;
            while ((n = x.readSampleData(b, 0)) >= 0) {
                i.set(0, n, x.getSampleTime(), (x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                m.writeSampleData(p, b, i);
                x.advance();
            }
            // Marca dónde termina el último cuadro, para que dure igual que el original.
            if (f.containsKey(MediaFormat.KEY_DURATION) && f.getLong(MediaFormat.KEY_DURATION) > i.presentationTimeUs) {
                i.set(0, 0, f.getLong(MediaFormat.KEY_DURATION), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                m.writeSampleData(p, b, i);
            }
            m.stop();
        } finally { m.release(); }
    }

    private static void decodificar(Context c, MediaExtractor x, MediaFormat f, Salida s, int que) throws IOException {
        MediaCodec d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        EscritorWav wav = null;
        EscritorMp3 mp3 = null;
        FileOutputStream sal = new FileOutputStream(s.pfd.getFileDescriptor());
        try {
            d.configure(f, null, null, 0);
            d.start();
            MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
            int hz = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), canales = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            boolean flotante = false, leido = false;
            while (true) {
                if (!leido) {
                    int k = d.dequeueInputBuffer(10_000);
                    if (k >= 0) {
                        int n = x.readSampleData(d.getInputBuffer(k), 0);
                        if (n < 0) { d.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); leido = true; }
                        else { d.queueInputBuffer(k, 0, n, x.getSampleTime(), 0); x.advance(); }
                    }
                }
                int k = d.dequeueOutputBuffer(i, 10_000);
                if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat o = d.getOutputFormat();
                    hz = o.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    canales = o.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    flotante = o.containsKey(MediaFormat.KEY_PCM_ENCODING) && o.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                } else if (k >= 0) {
                    if (i.size > 0) {
                        if (wav == null && mp3 == null) {
                            if (que == WAV) wav = new EscritorWav(sal.getChannel(), hz, 24);
                            else mp3 = new EscritorMp3(new BufferedOutputStream(sal), hz, Ajustes.num(c, "mp3"));
                        }
                        ByteBuffer b = d.getOutputBuffer(k).order(ByteOrder.nativeOrder());
                        int cuadros = i.size / canales / (flotante ? 4 : 2);
                        float[] m = new float[cuadros * 2];
                        for (int q = 0; q < cuadros; q++) for (int h = 0; h < canales; h++) {
                            float v = flotante ? b.getFloat() : b.getShort() / 32768f;
                            if (h < 2) m[2 * q + h] = v;
                            if (canales == 1) m[2 * q + 1] = v;
                        }
                        if (wav != null) wav.escribir(m, 0, cuadros); else mp3.escribir(m, 0, cuadros);
                    }
                    d.releaseOutputBuffer(k, false);
                    if ((i.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            if (wav == null && mp3 == null) throw new IOException("El sonido está vacío");
        } finally {
            d.release();
            if (mp3 != null) mp3.cerrar();
            if (wav != null) wav.cerrar();
        }
    }
}
