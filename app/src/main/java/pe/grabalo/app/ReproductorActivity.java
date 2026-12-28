package pe.grabalo.app;

import android.app.Activity;
import android.os.Bundle;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

public final class ReproductorActivity extends Activity {
    private VideoView v;
    private int donde;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.reproductor);
        ((TextView) findViewById(R.id.nombre)).setText(getIntent().getStringExtra("nombre"));
        boolean video = getIntent().getBooleanExtra("video", true);
        v = findViewById(R.id.video);
        MediaController m = new MediaController(this);
        m.setAnchorView(v);
        v.setMediaController(m);
        v.setOnPreparedListener(p -> { v.seekTo(donde); v.start(); m.show(video ? 2500 : 0); });
        v.setOnCompletionListener(p -> m.show(0));
        v.setOnErrorListener((p, q, x) -> { ((TextView) findViewById(R.id.nombre)).setText("Este archivo no se puede reproducir"); return true; });
        v.setVideoURI(getIntent().getData());
        findViewById(android.R.id.content).setOnClickListener(x -> m.show(video ? 2500 : 0));
    }

    @Override protected void onPause() { super.onPause(); donde = v.getCurrentPosition(); v.pause(); }
}
