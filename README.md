# Grabador de Pantalla

App para Android y Windows que graba la pantalla con audio y deja dibujar encima mientras se graba. Los trazos quedan dentro del video.

## Windows

La versión para computadora está en [`windows/`](windows/README.md).

## Qué hace (Android)

- **Grabar pantalla:** iniciar, pausar y detener desde una bola flotante (o desde la notificación).
- **Tiempo de grabación:** se ve en la bola flotante, en la notificación y en la pantalla principal.
- **Audio:** micrófono, audio interno del celular, ambos mezclados, o sin audio.
- **Dibujar:** el lápiz del botón flotante activa una capa transparente. Hay 6 colores, grosor ajustable, borrador, texto, deshacer, rehacer y borrar todo.
- **Mis grabaciones:** galería dentro de la app para reproducir, compartir o eliminar.
- **Calidad:** 720p o 1080p. Los videos se guardan como MP4 en `Películas/Grabador`, así que también aparecen en la galería del teléfono.

Requiere Android 10 o superior.

## Descargar el APK

Cada vez que se sube un cambio a `main`, GitHub compila la app sola:

1. Abre la pestaña **Releases** del repositorio y entra a **Última versión**.
2. Descarga `GrabadorPantalla.apk` desde el celular.
3. Ábrelo. Si Android lo pide, permite "instalar apps de origen desconocido" para el navegador o el gestor de archivos.

También está en **Actions** → la última ejecución → *Artifacts*.

## Primer uso

1. Elige el audio y la calidad, y toca **Iniciar grabación**.
2. Acepta "Mostrar sobre otras apps", el micrófono (si grabas voz) y la captura de pantalla.
3. Aparece una bola roja flotante con el tiempo de grabación:
   - El menú empieza abierto. Toca la bola para cerrarlo o abrirlo: ⏸ pausa / ▶ continúa, ⏹ detiene y guarda, ✏️ dibujar.
   - Arrástrala para moverla; al soltarla se pega al borde de la pantalla.
   - En pausa la bola se pone gris y el tiempo parpadea.
4. Con el lápiz activo aparece la barra de dibujo arriba:
   - **T** agrega un texto: escríbelo, toca *Agregar* y arrástralo con el dedo a donde quieras.
   - ↶ deshace el último trazo o texto, ↷ lo rehace, y la papelera borra todo.

## Notas

- El audio interno solo se graba de apps que lo permiten (por ejemplo, YouTube y la mayoría de juegos). Las llamadas y algunas apps lo bloquean por diseño de Android.
- La bola flotante y la barra de dibujo también se ven en el video.
- Al apagar el lápiz se borran los trazos. Así la app que estás grabando recibe los toques con normalidad (menús, listas y botones).
- Si giras el celular durante la grabación, el video conserva la orientación con la que empezó.

## Compilar en tu computadora

Con Android Studio: abre la carpeta del proyecto y usa **Build → Build APK(s)**.

Por línea de comandos (requiere JDK 17 y el SDK de Android):

```bash
./gradlew assembleDebug
# APK en app/build/outputs/apk/debug/app-debug.apk
```

Sin llave, `assembleDebug` genera una versión de prueba.

## Llave de firma (publicación)

La llave de publicación **no está en el repositorio**. GitHub la guarda como secreto y la usa solo mientras compila:

- `KEYSTORE_BASE64`: el archivo de la llave en texto (base64).
- `KEYSTORE_PASSWORD`: su contraseña (alias `grabador`).

Con esos secretos, cada compilación genera `GrabadorPantalla.apk` (para instalar) y `GrabadorPantalla-GooglePlay.aab` (para subir a Google Play), firmados con la llave. Guarda una copia de la llave y la contraseña en un lugar seguro: sin ellas no se pueden publicar actualizaciones con la misma firma.
