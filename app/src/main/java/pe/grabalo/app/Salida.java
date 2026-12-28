package pe.grabalo.app;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;

/** Un archivo que se está creando en la galería. No aparece allí hasta que se publica. */
final class Salida {
    static final String VIDEOS = "Movies/Grabalo/", SONIDOS = "Music/Grabalo/";
    final Uri uri;
    final ParcelFileDescriptor pfd;
    private final ContentResolver cr;

    Salida(Context c, String nombre, String mime) throws IOException {
        cr = c.getContentResolver();
        boolean video = mime.startsWith("video");
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, video ? VIDEOS : SONIDOS);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        uri = cr.insert(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("No se pudo crear " + nombre);
        pfd = cr.openFileDescriptor(uri, "rw");
        if (pfd == null) throw new IOException("No se pudo abrir " + nombre);
    }

    void publicar() throws IOException {
        pfd.close();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(uri, v, null, null);
    }

    void borrar() {
        try { pfd.close(); } catch (IOException ignorado) { }
        try { cr.delete(uri, null, null); } catch (RuntimeException ignorado) { }
    }

    /** Rescata los sonidos de una grabación que se cortó (batería, cierre forzado). */
    static int recuperar(Context c) {
        int n = 0;
        ContentResolver cr = c.getContentResolver();
        Uri base = MediaStore.setIncludePending(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI);
        try (Cursor q = cr.query(base, new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.MIME_TYPE},
                MediaStore.MediaColumns.IS_PENDING + "=1 AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?",
                new String[]{c.getPackageName()}, null)) {
            while (q != null && q.moveToNext()) {
                Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, q.getLong(0));
                boolean bien = true;
                String mime = q.getString(1);
                if (mime != null && mime.contains("wav")) {
                    try (ParcelFileDescriptor p = cr.openFileDescriptor(u, "rw");
                         FileInputStream e = new FileInputStream(p.getFileDescriptor());
                         FileOutputStream s = new FileOutputStream(p.getFileDescriptor())) {
                        bien = EscritorWav.reparar(e.getChannel(), s.getChannel());
                    }
                }
                if (!bien) continue;
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (cr.update(u, v, null, null) > 0) n++;
            }
        } catch (Exception e) {
            android.util.Log.w("Grabalo", "recuperar", e);
        }
        return n;
    }
}
