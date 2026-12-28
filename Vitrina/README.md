# Vitrina

Comparte archivos por wifi.

<img src="../capturas/Vitrina.jpg" width="280" alt="Pantalla de Vitrina">

## Qué hace

- Se abre en cualquier navegador
- También funciona como servidor FTP
- Con clave, y tú eliges qué se comparte

## Datos

| | |
|---|---|
| Versión | 1.0.1 |
| Android | 10 o superior |
| Internet | Sí: para compartir por la Wi-Fi. |
| Permisos | Acceso a los archivos y avisos. |
| Instalador | [Vitrina-v1.0.1.apk](../apk/Vitrina-v1.0.1.apk) |

## Ten en cuenta

La web y el FTP van sin cifrar: úsala solo en una Wi-Fi de confianza y apágala al terminar.

## Compilar

Dentro de esta carpeta: `sh gradlew assembleRelease` (en Windows, `gradlew.bat assembleRelease`). Los detalles están en el [README principal](../README.md#compilar).

## Librerías de otros

- [ZXing](https://github.com/zxing/zxing) 3.5.3 (Apache 2.0), para dibujar el código QR
