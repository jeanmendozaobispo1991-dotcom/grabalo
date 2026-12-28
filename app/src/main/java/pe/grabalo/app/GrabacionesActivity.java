package pe.grabalo.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class GrabacionesActivity extends Activity {
    private static final class Fila { Uri uri; String nombre, mime; long bytes, ms, fecha; boolean video; }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService fondo = Executors.newSingleThreadExecutor();
    private final LruCache<Uri, Bitmap> minis = new LruCache<>(60);
    private List<Fila> filas = new ArrayList<>();
    private boolean sacando;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.pagina);
        ((TextView) findViewById(R.id.titulo)).setText("Grabaciones");
        findViewById(R.id.atras).setOnClickListener(v -> finish());
        ListView l = findViewById(R.id.filas);
        l.setAdapter(lista);
        l.setOnItemClickListener((p, v, k, id) -> {
            Fila f = filas.get(k);
            startActivity(new Intent(this, ReproductorActivity.class).setData(f.uri).putExtra("nombre", f.nombre).putExtra("video", f.video));
        });
    }

    @Override protected void onStart() { super.onStart(); cargar(); }
    @Override protected void onDestroy() { fondo.shutdown(); super.onDestroy(); }

    private void cargar() {
        fondo.execute(() -> {
            List<Fila> n = new ArrayList<>();
            leer(n, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Salida.VIDEOS, true);
            leer(n, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Salida.SONIDOS, false);
            n.sort((x, y) -> y.fecha != x.fecha ? Long.compare(y.fecha, x.fecha) : x.nombre.compareTo(y.nombre));
            h.post(() -> {
                filas = n;
                lista.notifyDataSetChanged();
                TextView v = findViewById(R.id.vacio);
                v.setText("Aquí van a aparecer tus grabaciones.\nTambién quedan en la galería, en la carpeta Grabalo.");
                v.setVisibility(n.isEmpty() ? View.VISIBLE : View.GONE);
                findViewById(R.id.filas).setVisibility(n.isEmpty() ? View.GONE : View.VISIBLE);
            });
        });
    }

    private void leer(List<Fila> n, Uri base, String carpeta, boolean video) {
        String[] col = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE};
        try (Cursor q = getContentResolver().query(base, col, MediaStore.MediaColumns.RELATIVE_PATH + "=?", new String[]{carpeta}, null)) {
            while (q != null && q.moveToNext()) {
                Fila f = new Fila();
                f.uri = ContentUris.withAppendedId(base, q.getLong(0));
                f.nombre = q.getString(1); f.bytes = q.getLong(2); f.ms = q.getLong(3); f.fecha = q.getLong(4); f.mime = q.getString(5);
                f.video = video;
                n.add(f);
            }
        }
    }

    private final BaseAdapter lista = new BaseAdapter() {
        @Override public int getCount() { return filas.size(); }
        @Override public Object getItem(int k) { return filas.get(k); }
        @Override public long getItemId(int k) { return k; }

        @Override public View getView(int k, View v, ViewGroup p) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.fila, p, false);
            Fila f = filas.get(k);
            ((TextView) v.findViewById(R.id.nombre)).setText(f.nombre);
            ((TextView) v.findViewById(R.id.datos)).setText(MainActivity.reloj(f.ms) + "  ·  " + Formatter.formatShortFileSize(GrabacionesActivity.this, f.bytes));
            v.findViewById(R.id.mas).setOnClickListener(b -> menu(b, f));
            ImageView i = v.findViewById(R.id.mini);
            i.setTag(f.uri);
            if (!f.video) { i.setScaleType(ImageView.ScaleType.CENTER); i.setImageResource(R.drawable.i_onda); }
            else {
                i.setScaleType(ImageView.ScaleType.CENTER_CROP);
                Bitmap m = minis.get(f.uri);
                i.setImageBitmap(m);
                if (m == null) fondo.execute(() -> {
                    try {
                        Bitmap n = getContentResolver().loadThumbnail(f.uri, new Size(256, 192), null);
                        h.post(() -> { minis.put(f.uri, n); if (f.uri.equals(i.getTag())) i.setImageBitmap(n); });
                    } catch (IOException | RuntimeException ignorado) { }
                });
            }
            return v;
        }
    };

    private void menu(View ancla, Fila f) {
        PopupMenu m = new PopupMenu(this, ancla);
        m.getMenu().add(0, 1, 0, "Compartir");
        m.getMenu().add(0, 2, 0, "Cambiar nombre");
        if (f.video && !f.nombre.contains("solo video")) {
            m.getMenu().add(0, 3, 0, "Sacar solo video");
            m.getMenu().add(0, 4, 0, "Sacar solo sonido (WAV)");
            m.getMenu().add(0, 5, 0, "Sacar solo sonido (MP3)");
        }
        m.getMenu().add(0, 6, 0, "Borrar");
        m.setOnMenuItemClickListener(i -> {
            switch (i.getItemId()) {
                case 1: {
                    Intent s = new Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, f.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    s.setClipData(ClipData.newRawUri(null, f.uri));
                    startActivity(Intent.createChooser(s, null));
                    break;
                }
                case 2: nombrar(f); break;
                case 3: sacar(f, Extractor.VIDEO); break;
                case 4: sacar(f, Extractor.WAV); break;
                case 5: sacar(f, Extractor.MP3); break;
                default:
                    new AlertDialog.Builder(this).setTitle("¿Borrar esta grabación?").setMessage(f.nombre + "\nNo se puede recuperar.")
                            .setNegativeButton("Cancelar", null).setPositiveButton("Borrar", (d, w) -> cambiar(f, null)).show();
            }
            return true;
        });
        m.show();
    }

    private void nombrar(Fila f) {
        int punto = f.nombre.lastIndexOf('.');
        String ext = punto < 0 ? "" : f.nombre.substring(punto);
        EditText e = new EditText(this);
        e.setSingleLine();
        e.setText(punto < 0 ? f.nombre : f.nombre.substring(0, punto));
        e.selectAll();
        FrameLayout m = new FrameLayout(this);
        int d = (int) (20 * getResources().getDisplayMetrics().density);
        m.setPadding(d, d / 2, d, 0);
        m.addView(e);
        new AlertDialog.Builder(this).setTitle("Cambiar nombre").setView(m).setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", (x, w) -> {
                    String n = e.getText().toString().replaceAll("[\\\\/:*?\"<>|\\n]", " ").trim();
                    if (!n.isEmpty()) cambiar(f, n + ext);
                }).show();
    }

    /** Con nombre lo renombra; sin nombre lo borra. */
    private void cambiar(Fila f, String nombre) {
        fondo.execute(() -> {
            String error = null;
            try {
                if (nombre == null) getContentResolver().delete(f.uri, null, null);
                else {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre);
                    getContentResolver().update(f.uri, v, null, null);
                }
            } catch (RuntimeException e) {
                // Pasa con archivos de una instalación anterior de la app.
                error = "Android no deja cambiar este archivo desde aquí. Hazlo desde la galería.";
            }
            String e = error;
            h.post(() -> { if (e != null) Toast.makeText(this, e, Toast.LENGTH_LONG).show(); if (!isDestroyed()) cargar(); });
        });
    }

    private void sacar(Fila f, int que) {
        if (sacando) { Toast.makeText(this, "Espera a que termine el anterior", Toast.LENGTH_SHORT).show(); return; }
        sacando = true;
        Toast.makeText(this, "Creando el archivo…", Toast.LENGTH_SHORT).show();
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String r;
            try { Extractor.sacar(app, f.uri, f.nombre, que); r = "Listo, ya está en la lista"; }
            catch (IOException e) { android.util.Log.w("Grabalo", "sacar", e); r = e.getMessage(); }
            String t = r;
            h.post(() -> { sacando = false; Toast.makeText(app, t, Toast.LENGTH_LONG).show(); if (!isDestroyed()) cargar(); });
        }).start();
    }
}
