# Grábalo

Grabador para Android (10 o más nuevo) que guarda en una sola toma lo que elijas:

| Archivo | Formato |
| --- | --- |
| Completo | MP4 (H.264 o H.265, hasta 4K y 60 fps) con sonido |
| Solo video | MP4 sin sonido |
| Solo sonido | WAV sin pérdida, 16 o 24 bits, hasta 96 kHz |
| Solo sonido | MP3 hasta 320 kbps |

Graba la **pantalla** o **solo sonido** (micrófono, sonido del celular o los dos).
Se puede grabar toda la pantalla o solo un **área**, y manejar todo desde una **burbuja flotante** sobre las demás apps.
Los archivos quedan en `Movies/Grabalo` y `Music/Grabalo`. Sin anuncios, sin marca de agua y sin permiso de internet.

El WAV y el MP3 salen del sonido original, no del comprimido del video, y empiezan en el mismo cuadro que el video.

## Límites de Android

- Las apps pueden impedir que se grabe su sonido (llamadas, algunas de música) o su imagen (bancos, películas con protección).
- Al bloquear el celular se corta la grabación de **pantalla**. La de sonido sigue.

## Compilar

Cada cambio en `main` compila la APK y la prueba en un Android virtual (`pruebas/emulador.py`).
La APK sin firmar queda en la rama `apk` y las capturas de la prueba en la rama `salida`.

El MP3 usa [LAME](https://lame.sourceforge.io) 3.99.5 (LGPL, ver `app/src/main/cpp/lame/COPYING`).
