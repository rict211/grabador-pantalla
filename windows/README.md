# Grabador de Pantalla para Windows

Funciona en Windows 10 (versión 2004 o superior) y Windows 11, de 64 bits.

## Instalar

1. En **Releases** → **Última versión**, descarga `GrabadorPantalla-Windows-Instalador.exe`.
2. Ábrelo. Como el instalador todavía no está firmado, Windows puede avisar "Windows protegió su PC": toca **Más información** → **Ejecutar de todas formas**.
3. La app queda en el menú Inicio y en el escritorio.

## Usar

1. Elige la pantalla (si tienes más de una), el audio y la calidad, y toca **Iniciar grabación**.
2. La ventana se minimiza y aparece la bola roja con el tiempo: pausa, detener y lápiz.
3. Con el lápiz activo dibujas con el mouse, lápiz óptico o dedo. La barra tiene colores, borrador, texto, grosor, deshacer, rehacer y borrar todo.
4. Al detener, el video queda en `Videos\Grabador` y en **Mis grabaciones**.

| Atajo | Acción |
| --- | --- |
| Ctrl+F9 | Grabar o detener |
| Ctrl+F10 | Pausar o continuar |
| Ctrl+F11 | Encender o apagar el lápiz |
| Ctrl+F12 | Deshacer |

## Diferencias con Android

- La bola y la barra de dibujo **no salen en el video**. Los trazos y textos sí.
- Al apagar el lápiz se borran los trazos, igual que en Android.

## Desarrollo

```bash
npm ci
npm start           # abrir la app
npm run prueba      # prueba completa (graba la pantalla de verdad)
npm run instalador  # crear el .exe en dist/ (en Windows, o en Linux con Wine)
```
