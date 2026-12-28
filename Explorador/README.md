# Explorador

Archivos con pestañas.

<img src="../capturas/Explorador.jpg" width="280" alt="Pantalla de Explorador">

## Qué hace

- Vista previa, reproductor y editor de fotos
- ZIP, 7z y RAR
- Cifrado y mensajes ocultos en imágenes

## Datos

| | |
|---|---|
| Versión | 2.0.1 |
| Android | 8.0 o superior |
| Internet | No tiene permiso de internet. |
| Permisos | Acceso a todos los archivos. Opcional: abrir Termux e instalar APK. |
| Instalador | [Explorador-v2.0.1.apk](../apk/Explorador-v2.0.1.apk) |

## Ten en cuenta

El APK publicado es solo para móviles de 64 bits (arm64), porque lleva dentro el motor de VLC.

## Compilar

Dentro de esta carpeta: `sh gradlew assembleRelease` (en Windows, `gradlew.bat assembleRelease`). Los detalles están en el [README principal](../README.md#compilar).

## Librerías de otros

- [libVLC](https://www.videolan.org/vlc/libvlc.html) 3.7.8 (LGPL 2.1)
- [libarchive para Android](https://github.com/zhanghai/libarchive-android) 1.1.7 (Apache 2.0 / BSD)
