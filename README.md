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
