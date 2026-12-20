# Cómo publicar una versión nueva (desde Termux)

La app busca avisos en:
`https://github.com/pinguiIA/tuning-flotante/releases/latest/download/version.json`

> IMPORTANTE: esa dirección solo funciona si el repositorio es **público**
> (o si los archivos de la Release están en un repositorio público).
> En un repositorio privado la app no puede descargar `version.json` ni el APK.

## Pasos

1. Escribe las novedades (una por línea) en `release-notes.txt`.
   Si la actualización es obligatoria, pon `[obligatoria]` en la primera línea.
2. Guarda y sube los cambios:

   ```
   cd ~/TuningFlotante
   git add . && git commit -m "Version 1.1.0" && git push
   ```
3. Crea la etiqueta de la versión y súbela:

   ```
   git tag v1.1.0 && git push origin v1.1.0
   ```
4. GitHub Actions compila el APK **firmado con tu llave**, calcula el SHA-256,
   crea `version.json` y publica ambos en Releases. Tarda unos minutos.
5. Los usuarios reciben el aviso la próxima vez que abran la app.

## Reglas que el sistema ya cumple solo

- `versionCode` sube solo en cada compilación (número de ejecución de GitHub).
- `versionName` sale de la etiqueta (`v1.1.0` → `1.1.0`).
- Si faltan los secretos de firma, la publicación se detiene (no sale un APK sin firmar).
- Mismo `applicationId` (`com.lasombrarx.tuningflotante`) y misma llave siempre.
- No cambies ni borres los secretos `KEYSTORE_*`, ni pierdas `~/tuningflotante.jks`.
- No vuelvas a usar una etiqueta ya publicada: crea una nueva (v1.1.1…).
