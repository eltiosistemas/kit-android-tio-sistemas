# EscanearRed

Escáner de red tipo nmap.

<img src="../capturas/EscanearRed.jpg" width="280" alt="Pantalla de EscanearRed">

## Qué hace

- Equipos conectados y sus puertos abiertos
- Modo en vivo: quién entra y quién sale
- Solo en tu red, o con permiso

## Datos

| | |
|---|---|
| Versión | 1.0 |
| Android | 8.0 o superior |
| Internet | Sí: para escanear la red local. |
| Permisos | Ninguno que tengas que aceptar. |
| Instalador | [EscanearRed-v1.0.apk](../apk/EscanearRed-v1.0.apk) |

## Ten en cuenta

Android no deja a las apps leer la MAC de los demás equipos, así que el fabricante solo sale cuando el propio equipo lo anuncia. Si hay una VPN encendida, puede tapar la red local.

## Compilar

Dentro de esta carpeta: `sh gradlew assembleRelease` (en Windows, `gradlew.bat assembleRelease`). Los detalles están en el [README principal](../README.md#compilar).
