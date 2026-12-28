package pe.grabalo.app;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

/** Sabe si alguna pantalla propia está a la vista, para no tapar sus botones con la burbuja. */
public final class App extends Application {
    private static int visibles;

    static boolean enPantalla() { return visibles > 0; }

    private static boolean cuenta(Activity a) {
        return a instanceof MainActivity || a instanceof GrabacionesActivity || a instanceof AjustesActivity || a instanceof ReproductorActivity;
    }

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) { if (cuenta(a)) visibles++; }
            @Override public void onActivityStopped(Activity a) { if (cuenta(a)) visibles--; }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }
}
