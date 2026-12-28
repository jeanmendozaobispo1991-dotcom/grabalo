package pe.grabalo.app;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;

/** Solo para pruebas: cuadrícula con coordenadas de pantalla para comprobar que el recorte es exacto. */
public final class Franjas extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(new View(this) {
            final Paint p = new Paint(); final int[] d = new int[2]; int n;
            @Override protected void onDraw(Canvas c) {
                getLocationOnScreen(d); c.translate(-d[0], -d[1]);
                p.setTextSize(28);
                for (int y = 0; y < 2400; y += 100) for (int x = 0; x < 1100; x += 100) {
                    p.setColor(((x + y) / 100 & 1) == 0 ? 0xFFFFFFFF : 0xFFB0D0FF); c.drawRect(x, y, x + 100, y + 100, p);
                    p.setColor(0xFF000000); c.drawText(x + "", x + 4, y + 34, p); c.drawText(y + "", x + 4, y + 70, p);
                }
                p.setColor(0xFFFF0000); c.drawRect(500 + n++ % 60, 900, 560 + n % 60, 920, p);
                postInvalidateDelayed(60);
            }
        });
    }
}
