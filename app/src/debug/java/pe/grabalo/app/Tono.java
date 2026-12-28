package pe.grabalo.app;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.view.View;

/** Solo para pruebas: toca 440 Hz a la izquierda y 1000 Hz a la derecha mientras cambia el color de fondo. */
public final class Tono extends Activity {
    private volatile boolean sigue = true;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        View v = new View(this);
        setContentView(v);
        v.post(new Runnable() { int n; public void run() { v.setBackgroundColor(0xFF000000 | (n++ * 70000)); if (sigue) v.postDelayed(this, 33); } });
        new Thread(() -> {
            AudioTrack t = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()).build();
            t.play();
            short[] s = new short[960];
            for (long k = 0; sigue; ) {
                for (int i = 0; i < 480; i++, k++) { s[2 * i] = (short) (16000 * Math.sin(k * 2 * Math.PI * 440 / 48000)); s[2 * i + 1] = (short) (8000 * Math.sin(k * 2 * Math.PI * 1000 / 48000)); }
                t.write(s, 0, s.length);
            }
            t.release();
        }).start();
    }

    @Override protected void onDestroy() { sigue = false; super.onDestroy(); }
}
