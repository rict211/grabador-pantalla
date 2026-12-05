# Grabador de Pantalla

App para Android que graba la pantalla con audio y deja dibujar encima mientras se graba. Los trazos quedan dentro del video.

## Qué hace

- **Grabar pantalla:** iniciar, pausar y detener desde un botón flotante (o desde la notificación).
- **Audio:** micrófono, audio interno del celular, ambos mezclados, o sin audio.
- **Dibujar:** el lápiz del botón flotante activa una capa transparente. Hay 6 colores, grosor ajustable, borrador, deshacer y borrar todo.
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
3. Aparece el botón flotante:
   - ⏸ pausa / ▶ continúa
   - ⏹ detiene y guarda
   - ✏️ activa o desactiva el dibujo (aparece la barra de colores arriba)
   - Arrastra la manija superior (≡) para mover el botón.

## Notas

- El audio interno solo se graba de apps que lo permiten (por ejemplo, YouTube y la mayoría de juegos). Las llamadas y algunas apps lo bloquean por diseño de Android.
- El botón flotante y la barra de dibujo también se ven en el video.
- Los trazos se ven un poco translúcidos: Android 12+ exige que una capa sobre otras apps no sea totalmente opaca para dejar pasar los toques.
- Si giras el celular durante la grabación, el video conserva la orientación con la que empezó.

## Compilar en tu computadora

Con Android Studio: abre la carpeta del proyecto y usa **Build → Build APK(s)**.

Por línea de comandos (requiere JDK 17 y el SDK de Android):

```bash
./gradlew assembleDebug
# APK en app/build/outputs/apk/debug/app-debug.apk
```

El proyecto usa una llave de firma fija (`keystore/debug.keystore`) para que cada versión nueva se instale encima de la anterior. **Antes de vender la app en Google Play**, crea una llave de publicación propia y guárdala fuera del repositorio.
