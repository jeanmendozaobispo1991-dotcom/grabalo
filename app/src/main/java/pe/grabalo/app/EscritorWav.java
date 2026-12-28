package pe.grabalo.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** WAV PCM estéreo de 16 o 24 bits. Pasa solo a RF64 si el archivo supera 4 GB. */
final class EscritorWav {
    static final int CABECERA = 80;
    private final FileChannel canal;
    private final int hz, bits;
    private long datos, avisado;
    private ByteBuffer buf = ByteBuffer.allocate(0);
    private int semilla = 1;

    EscritorWav(FileChannel canal, int hz, int bits) throws IOException {
        this.canal = canal; this.hz = hz; this.bits = bits;
        canal.truncate(0);
        cabecera();
        canal.position(CABECERA);
    }

    void escribir(float[] pcm, int desde, int cuadros) throws IOException {
        int n = cuadros * 2, b = bits / 8;
        if (buf.capacity() < n * b) buf = ByteBuffer.allocate(n * b).order(ByteOrder.LITTLE_ENDIAN);
        buf.clear();
        for (int i = desde * 2, fin = i + n; i < fin; i++) {
            if (bits == 24) {
                int v = Math.round(Math.max(-1f, Math.min(1f, pcm[i])) * 8388607f);
                buf.put((byte) v).put((byte) (v >> 8)).put((byte) (v >> 16));
            } else buf.putShort(a16(pcm[i]));
        }
        buf.flip();
        while (buf.hasRemaining()) datos += canal.write(buf);
        // La cabecera se actualiza cada pocos segundos: si se corta la luz, el archivo se puede abrir.
        if (datos - avisado > hz * 2L * b * 5) { avisado = datos; cabecera(); canal.position(CABECERA + datos); }
    }

    /** A 16 bits con dither triangular, para que los sonidos muy bajos no suenen ásperos. */
    private short a16(float x) {
        float d = x == 0 ? 0 : (azar() - azar());
        return (short) Math.max(-32768, Math.min(32767, Math.round(x * 32767f + d)));
    }

    private float azar() { semilla = semilla * 1664525 + 1013904223; return (semilla >>> 8) / 16777216f; }

    void cerrar() throws IOException {
        if ((datos & 1) == 1) canal.write(ByteBuffer.allocate(1));
        cabecera();
        canal.force(true);
    }

    private void cabecera() throws IOException { poner(canal, hz, bits, datos); }

    private static void poner(FileChannel canal, int hz, int bits, long datos) throws IOException {
        boolean grande = datos + CABECERA > 0xFFFFFFF0L;
        int cuadro = 2 * bits / 8;
        ByteBuffer c = ByteBuffer.allocate(CABECERA).order(ByteOrder.LITTLE_ENDIAN);
        c.put((grande ? "RF64" : "RIFF").getBytes()).putInt(grande ? -1 : (int) (datos + (datos & 1) + CABECERA - 8)).put("WAVE".getBytes());
        c.put((grande ? "ds64" : "JUNK").getBytes()).putInt(28);
        if (grande) c.putLong(datos + (datos & 1) + CABECERA - 8).putLong(datos).putLong(datos / cuadro).putInt(0);
        else c.put(new byte[28]);
        c.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 2).putInt(hz)
                .putInt(hz * cuadro).putShort((short) cuadro).putShort((short) bits);
        c.put("data".getBytes()).putInt(grande ? -1 : (int) datos);
        c.flip();
        canal.write(c, 0);
    }

    /** Arregla la cabecera de una grabación que quedó cortada. */
    static boolean reparar(FileChannel canal, FileChannel escribe) throws IOException {
        if (canal.size() <= CABECERA) return false;
        ByteBuffer c = ByteBuffer.allocate(CABECERA).order(ByteOrder.LITTLE_ENDIAN);
        canal.read(c, 0);
        int hz = c.getInt(60), bits = c.getShort(70);
        if (hz < 8000 || (bits != 16 && bits != 24)) return false;
        long datos = canal.size() - CABECERA;
        poner(escribe, hz, bits, datos - datos % (bits / 4));
        return true;
    }
}
