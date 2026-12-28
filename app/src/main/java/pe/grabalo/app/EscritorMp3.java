package pe.grabalo.app;

import java.io.IOException;
import java.io.OutputStream;

/** MP3 con LAME, a tasa fija. */
final class EscritorMp3 {
    static { System.loadLibrary("mp3"); }

    private static native long nuevo(int hz, int kbps);
    private static native int codificar(long h, float[] pcm, int cuadros, byte[] salida);
    private static native int terminar(long h, byte[] salida);

    private final OutputStream sal;
    private long h;
    private byte[] buf = new byte[16384];
    private float[] parte = new float[0];

    EscritorMp3(OutputStream sal, int hz, int kbps) throws IOException {
        this.sal = sal;
        h = nuevo(hz, kbps);
        if (h == 0) throw new IOException("No se pudo iniciar el MP3");
    }

    void escribir(float[] pcm, int desde, int cuadros) throws IOException {
        if (desde > 0) {
            if (parte.length < cuadros * 2) parte = new float[cuadros * 2];
            System.arraycopy(pcm, desde * 2, parte, 0, cuadros * 2);
            pcm = parte;
        }
        int hace = cuadros * 5 / 4 + 7200;
        if (buf.length < hace) buf = new byte[hace];
        int n = codificar(h, pcm, cuadros, buf);
        if (n < 0) throw new IOException("Error de MP3 " + n);
        sal.write(buf, 0, n);
    }

    void cerrar() throws IOException {
        if (h == 0) return;
        int n = terminar(h, buf);
        h = 0;
        if (n > 0) sal.write(buf, 0, n);
        sal.flush();
    }
}
