# Tuning Flotante

App Android nativa (Kotlin) por LaSombraRX: ventana flotante con imagen (por enlace o galería)
que se mueve, cambia de tamaño y ajusta su opacidad encima de cualquier app.

- Paquete: `com.lasombrarx.tuningflotante`
- minSdk 26 · targetSdk 35
- Se compila con GitHub Actions (`.github/workflows/build.yml`).
  - Sin secretos: genera un APK debug (pruebas).
  - Con secretos `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`:
    genera APK release firmado + AAB (Play Store).


## Actualizaciones
Ver `PUBLICAR.md` para publicar versiones y cómo funciona el aviso de actualización.

## Versión 1.8
- Menú con 4 herramientas: Ventana flotante, Grabador de pantalla, Grabadora de voz, Configuración.
- Grabador de pantalla: MediaProjection + MediaRecorder en servicio en primer plano. Sin audio interno (solo micrófono opcional).
- Grabadora de voz: M4A/AAC, onda con el volumen real del micrófono, vista previa, nombre propio y selector de ubicación.
- Guía de compilación y publicación: `GUIA_TERMUX_1.8.md`.

## Corrección 1.8 (grabador, audio, controles, push)
- ScreenEncoder: MediaCodec + MediaMuxer, audio AAC con mezcla PCM (AudioPlaybackCapture + micrófono).
- RecOverlay: círculo de control, lápiz, paleta y anotaciones.
- FCM opcional: se activa al agregar app/google-services.json (ver GUIA_TERMUX_1.8.md, sección B).
