# Tuning Flotante 1.8: guía de comandos (Termux)

Todo se hace desde tu teléfono. Copia y pega cada bloque.
**Nunca pegues en el chat tu token de GitHub ni la clave del keystore.**

## Qué necesitas
- Termux con `git` y `gh` (GitHub CLI) ya instalados y con sesión iniciada (`gh auth status`).
- El repositorio `pinguiIA/tuning-flotante` (público) con los secretos de firma ya cargados
  (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`, `KEY_ALIAS`). No se tocan.
- Esta app se compila en GitHub Actions (el flujo que ya usas). En el teléfono NO se compila con Gradle.

## 1. Preparar Termux (solo si falta algo)
```
pkg update -y && pkg install -y git gh unzip
termux-setup-storage
gh auth status
```

## 2. Buscar y extraer el ZIP
Cambia la ruta si lo guardaste en otra carpeta:
```
ZIP=$(find /sdcard/Download -name "TUNING_FLOTANTE_1.8_COMPLETO.zip" 2>/dev/null | head -n 1)
echo "Usando: $ZIP"
```
Si sale vacío, mira dónde está el archivo con `ls /sdcard/Download` y pon la ruta a mano en `ZIP=`.

```
rm -rf ~/tf18 && mkdir ~/tf18 && unzip -q "$ZIP" -d ~/tf18 && ls ~/tf18
```

## 3. Copiar los archivos nuevos sobre tu proyecto
```
cd ~/TuningFlotante && cp -r ~/tf18/TuningFlotante/. ~/TuningFlotante/ && git status --short
```
Debes ver archivos como `RecMath.kt`, `ScreenRecordService.kt`, `VoiceRecordService.kt`, `MainActivity.kt`, `AndroidManifest.xml`.
Si aparece algo raro como `sesion_removida` o un `.jks`, NO sigas y avísame.

## 4. Subir a GitHub
```
cd ~/TuningFlotante && git add -A && git status --short && git commit -m "Version 1.8: grabador de pantalla, grabadora de voz, menu y rediseno" && git push
```

## 5. Publicar la versión 1.8 (compila el APK firmado)
```
cd ~/TuningFlotante && git tag v1.8 && git push origin v1.8
```
Si dice que la etiqueta ya existe, usa `v1.8.1`.
Espera unos minutos y mira el avance:
```
gh run list --repo pinguiIA/tuning-flotante --limit 3
```
Cuando diga `completed  success`, la Release `v1.8` queda publicada con el APK.

## 6. Dónde está la APK y cómo bajarla al teléfono
La APK firmada queda en la Release de GitHub:
`https://github.com/pinguiIA/tuning-flotante/releases/latest` → archivo `TuningFlotante.apk`.

Para bajarla desde Termux a Descargas:
```
cd ~ && gh release download v1.8 --repo pinguiIA/tuning-flotante --pattern "TuningFlotante.apk" --dir /sdcard/Download --clobber && ls -l /sdcard/Download/TuningFlotante.apk
```
Luego abre el archivo desde "Archivos" y toca Instalar. Como tiene la misma llave y el mismo
`applicationId`, se instala encima de tu versión anterior sin borrar nada.
(Las personas que ya la tienen recibirán el aviso de actualización dentro de la app.)

## Permisos nuevos que pedirá la 1.8
- Micrófono (solo si usas la grabadora de voz o activas "Grabar mi voz").
- Captura de pantalla: Android lo pregunta cada vez que empiezas a grabar.
- Notificaciones (ya la pedía): se usan para pausar/detener las grabaciones.

## Dónde se guardan las grabaciones
- Videos: carpeta `Movies/TuningFlotante`. Nombre: `TuningFlotante_2026-12-30_18-45-20.mp4`.
- Audios: carpeta `Music/TuningFlotante` (o la ubicación que elijas con "Elegir dónde guardar").
