# Tuning Flotante 1.8 (corrección): guía de comandos (Termux)

**Nunca pegues en el chat tu token de GitHub, la clave del keystore ni el archivo de cuenta de servicio de Firebase.**

## A. Instalar esta corrección (obligatorio)
El nombre visible sigue siendo **1.8**. Android exige un `versionCode` mayor para actualizar encima, y ya sube solo
(es el número de ejecución de GitHub). Por eso NO hace falta cambiarlo a mano. Lo único distinto es la etiqueta:
como `v1.8` ya existe, usa `v1.8-r2` (lo que va después del guion se ignora y la app sigue diciendo 1.8).

```
ZIP=$(find /sdcard/Download -name "TUNING_FLOTANTE_1.8_COMPLETO.zip" 2>/dev/null | head -n 1)
echo "Usando: $ZIP"
```
```
rm -rf ~/tf18 && mkdir ~/tf18 && unzip -q "$ZIP" -d ~/tf18 && cd ~/TuningFlotante && cp -r ~/tf18/TuningFlotante/. ~/TuningFlotante/ && git status --short
```
Si aparece `sesion_removida` o un `.jks`, NO sigas.
```
cd ~/TuningFlotante && git add -A && git commit -m "Version 1.8: grabador corregido, audio, controles, avisos" && git push
```
```
cd ~/TuningFlotante && git tag v1.8-r2 && git push origin v1.8-r2
```
Revisa el avance (espera `completed success`) y baja la APK:
```
gh run list --repo pinguiIA/tuning-flotante --limit 3
```
```
gh release download v1.8-r2 --repo pinguiIA/tuning-flotante --pattern "TuningFlotante.apk" --dir /sdcard/Download --clobber
```
Si la etiqueta ya existe, usa `v1.8-r3`, `v1.8-r4`…

## B. Activar el aviso instantáneo (FCM): pasos del dueño
Sin esto la app NO recibe push (sigue la revisión cada 25 min, que Android puede retrasar). El código ya está; faltan 3 cosas tuyas:

1. En https://console.firebase.google.com crea un proyecto y agrega una app **Android** con el nombre de paquete
   `com.lasombrarx.tuningflotante`. Descarga **google-services.json**.
2. Copia ese archivo a `~/TuningFlotante/app/google-services.json` (y súbelo con git: no contiene claves privadas).
   Con ese archivo presente, la compilación activa Firebase sola.
3. En Firebase → Configuración del proyecto → Cuentas de servicio → "Generar nueva clave privada".
   Guarda el JSON como secreto de GitHub llamado **FCM_SERVICE_ACCOUNT_JSON** (Settings → Secrets → Actions).
   Este archivo NUNCA va en la app ni en el repositorio.

Desde ese momento, cada etiqueta `v…` publica la Release y manda UN aviso al tema `tf-updates`
(`.github/scripts/send_fcm.py`). Cada teléfono se suscribe al abrir la app. Para que un teléfono quede
suscrito, debe instalar una versión que ya incluya Firebase y abrirla una vez.
No está probado de extremo a extremo: prueba publicando una etiqueta nueva y mirando `gh run view --log`.

## C. Mostrar pulsaciones en otras apps (opcional)
Android exige un permiso que solo se concede con ADB, una vez. En Termux:
```
pkg install -y android-tools
```
Ajustes → Opciones de desarrollador → **Depuración inalámbrica** → "Vincular dispositivo con código". Luego:
```
adb pair IP:PUERTO_DE_VINCULACION
adb connect IP:PUERTO
adb shell pm grant com.lasombrarx.tuningflotante android.permission.WRITE_SECURE_SETTINGS
```
Sin esto, las pulsaciones solo se ven al dibujar con el lápiz (o activando "Mostrar toques" a mano en Opciones de desarrollador).

## Límites honestos
- El círculo y el panel de control SÍ pueden verse en el video: Android no permite excluirlos en grabación de pantalla completa. Usa 👁 para ocultarlos.
- El video mantiene la orientación del inicio; si graba un juego horizontal, elige "Horizontal".
- El audio interno depende de que la app de origen lo permita (Android 10+).
