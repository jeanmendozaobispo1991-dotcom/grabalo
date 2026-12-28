package pe.grabalo.app;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Recibe la pantalla entera y le pasa al codificador solo el área elegida, sin perder nitidez. */
final class Recorte {
    private final HandlerThread hilo = new HandlerThread("recorte");
    private final Handler h;
    private final int an, al;
    private final FloatBuffer puntos;
    private final float[] matriz = new float[16];
    private EGLDisplay d = EGL14.EGL_NO_DISPLAY;
    private EGLContext c;
    private EGLSurface s;
    private SurfaceTexture tex;
    private int programa;
    private boolean cerrado;
    private volatile String error;
    Surface entrada;

    /** x, y: esquina del área dentro de una pantalla de w × t; an × al: tamaño del área y del video. */
    Recorte(Surface salida, int w, int t, int x, int y, int an, int al) throws IOException {
        this.an = an; this.al = al;
        float x0 = x / (float) w, x1 = (x + an) / (float) w, y0 = 1 - (y + al) / (float) t, y1 = 1 - y / (float) t;
        puntos = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
        puntos.put(new float[]{-1, -1, x0, y0, 1, -1, x1, y0, -1, 1, x0, y1, 1, 1, x1, y1});
        hilo.start();
        h = new Handler(hilo.getLooper());
        CountDownLatch listo = new CountDownLatch(1);
        h.post(() -> {
            try { preparar(salida, w, t); } catch (RuntimeException e) { Log.e("Grabalo", "recorte", e); error = e.getMessage(); }
            listo.countDown();
        });
        try { if (!listo.await(5, TimeUnit.SECONDS)) error = "tardó demasiado"; } catch (InterruptedException e) { error = "interrumpido"; }
        if (error != null) { cerrar(); throw new IOException("No se pudo recortar la pantalla"); }
    }

    private static void ver(boolean bien, String que) { if (!bien) throw new IllegalStateException(que + " " + EGL14.eglGetError()); }

    private void preparar(Surface salida, int w, int t) {
        d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        ver(EGL14.eglInitialize(d, v, 0, v, 1), "init");
        EGLConfig[] cf = new EGLConfig[1];
        int[] pide = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
        ver(EGL14.eglChooseConfig(d, pide, 0, cf, 0, 1, v, 0) && v[0] > 0, "config");
        c = EGL14.eglCreateContext(d, cf[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        s = EGL14.eglCreateWindowSurface(d, cf[0], salida, new int[]{EGL14.EGL_NONE}, 0);
        ver(EGL14.eglMakeCurrent(d, s, s, c), "current");
        programa = GLES20.glCreateProgram();
        parte(GLES20.GL_VERTEX_SHADER, "attribute vec2 p; attribute vec4 q; uniform mat4 m; varying vec2 u; void main(){ gl_Position=vec4(p,0.,1.); u=(m*q).xy; }");
        parte(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision highp float; varying vec2 u; uniform samplerExternalOES t; void main(){ gl_FragColor=vec4(texture2D(t,u).rgb,1.); }");
        GLES20.glLinkProgram(programa);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(programa, GLES20.GL_LINK_STATUS, ok, 0);
        ver(ok[0] == 1, "programa " + GLES20.glGetProgramInfoLog(programa));
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0]);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        tex = new SurfaceTexture(id[0]);
        tex.setDefaultBufferSize(w, t);
        tex.setOnFrameAvailableListener(x -> dibujar(), h);
        entrada = new Surface(tex);
    }

    private void parte(int tipo, String codigo) {
        int x = GLES20.glCreateShader(tipo);
        GLES20.glShaderSource(x, codigo);
        GLES20.glCompileShader(x);
        GLES20.glAttachShader(programa, x);
    }

    private void dibujar() {
        if (cerrado) return;
        try {
            tex.updateTexImage();
            tex.getTransformMatrix(matriz);
            GLES20.glViewport(0, 0, an, al);
            GLES20.glUseProgram(programa);
            int p = GLES20.glGetAttribLocation(programa, "p"), q = GLES20.glGetAttribLocation(programa, "q");
            puntos.position(0);
            GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 16, puntos);
            puntos.position(2);
            GLES20.glVertexAttribPointer(q, 2, GLES20.GL_FLOAT, false, 16, puntos);
            GLES20.glEnableVertexAttribArray(p);
            GLES20.glEnableVertexAttribArray(q);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(programa, "m"), 1, false, matriz, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            EGLExt.eglPresentationTimeANDROID(d, s, System.nanoTime());
            EGL14.eglSwapBuffers(d, s);
        } catch (RuntimeException e) { Log.w("Grabalo", "recorte", e); }
    }

    void cerrar() {
        CountDownLatch fin = new CountDownLatch(1);
        h.post(() -> {
            cerrado = true;
            if (entrada != null) entrada.release();
            if (tex != null) tex.release();
            if (d != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (s != null) EGL14.eglDestroySurface(d, s);
                if (c != null) EGL14.eglDestroyContext(d, c);
                EGL14.eglReleaseThread();
            }
            fin.countDown();
        });
        try { fin.await(2, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        hilo.quitSafely();
    }
}
