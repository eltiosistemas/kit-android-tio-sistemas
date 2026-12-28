# CentroRed

Centro de monitoreo y firewall.

<img src="../capturas/CentroRed.jpg" width="280" alt="Pantalla de CentroRed">

## Qué hace

- Qué app habla con quién, sin mandar tus datos a ningún servidor
- Avisa cuando entra un equipo nuevo a tu red
- Botón de pánico para cortar internet

## Datos

| | |
|---|---|
| Versión | 1.2.1 |
| Android | 10 o superior |
| Internet | Sí: hace falta para vigilar el tráfico. No usa servidores propios. |
| Permisos | Avisos, una VPN local (es la forma de ver el tráfico sin root) y, si quieres, acceso al uso de apps. |
| Instalador | [CentroRed-v1.2.1.apk](../apk/CentroRed-v1.2.1.apk) |

## Ten en cuenta

Android solo deja una VPN a la vez: mientras vigila, no puedes usar otra. Con ella encendida, otras apps pueden no ver la red local.

## Compilar

Dentro de esta carpeta: `sh gradlew assembleRelease` (en Windows, `gradlew.bat assembleRelease`). Los detalles están en el [README principal](../README.md#compilar).
