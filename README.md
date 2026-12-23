# MultiVentana

Ventanas flotantes, pantalla dividida y varias apps a la vez en Android, controladas desde un **círculo flotante** que se despliega en un panel lateral.

## Funciones

- **Burbuja flotante** pequeña y arrastrable: se pega como un imán al borde más cercano y se queda ahí hasta que la arrastras; recuerda su posición.
- **Tira de apps** (6 huecos): arriba las usadas hace poco, una línea y debajo hasta 3 favoritas (sin favoritas, las 6 son recientes). Un toque abre la app como ventana flotante, o la trae al frente si ya está abierta.
- **Rectángulo de apps**: buscador y todas las apps. El botón de abajo de la tira lo abre y lo cierra; tocar fuera de la interfaz lo cierra todo.
- **Espacios de trabajo**: guarda y abre varias apps repartidas en pantalla dividida, cuadrícula o ventanas flotantes.
- **Diagnóstico del teléfono**: dice si el sistema permite ventanas libres o si el fabricante las bloquea.
- Si la app se cierra sola, la pantalla Inicio enseña el motivo para poder copiarlo.
- **Conexión robusta**: busca el puerto de la depuración inalámbrica por varias vías y, si no lo encuentra, te deja escribirlo a mano.
- **Modo seguro**: lista permitida de comandos, confirmación antes de cambiar ajustes del sistema y botón «Deshacer cambios» que restaura los valores originales.

## Cómo obtiene los permisos

Sin instalar nada más. El asistente de la pestaña **Inicio → Configurar** guía cuatro pasos, una sola vez:

1. Notificaciones.
2. Mostrar sobre otras apps.
3. Vincular la **depuración inalámbrica** (la app incluye su propio cliente ADB; el código de vinculación se escribe desde una notificación).
4. Conectar.

Si tu teléfono tiene **root**, puedes usarlo en su lugar desde el mismo asistente. Tras reiniciar basta con tocar *Conectar* (con Wi-Fi).

## Requisitos

- Android 8.0 o superior.
- Un sistema que admita multiventana. Los equipos de memoria baja (**Android Go**) suelen desactivarlo; *Inicio → Analizar mi teléfono* lo comprueba.

## Instalación

Descarga `MultiVentana.apk` desde [Releases](../../releases) o desde *Actions → última ejecución → Artifacts*.

## Compilar

Requisitos: JDK 17 y Android SDK 34.

```
./gradlew assembleRelease   # APK en app/build/outputs/apk/release/
./gradlew test              # pruebas unitarias
```

Cada *push* genera el APK con GitHub Actions (*Actions → última ejecución → Artifacts*); un tag `v*` lo publica en *Releases*.

### Firma (opcional pero recomendada)

Sin configurar nada, el APK se firma con una clave de depuración **distinta en cada ejecución**, así que para actualizar hay que desinstalar antes. Para que las actualizaciones se instalen encima, crea un keystore una vez y guárdalo en *Settings → Secrets and variables → Actions*:

`KEYSTORE_BASE64` (el .jks en base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

### Si GitHub dice que algo no compila

Al «subir archivos» GitHub **no borra** los que ya no existen. Si tienes restos de versiones anteriores, borra la carpeta `app/src` del repositorio y vuelve a subirla entera.

## Seguridad

- Permisos mínimos: ver la lista de apps (`QUERY_ALL_PACKAGES` y, en Xiaomi, «Lista de apps instaladas»), superponerse a otras apps y notificaciones. Nada de almacenamiento ni ubicación. `INTERNET` solo se usa contra `127.0.0.1`.
- Copias de seguridad y tráfico sin cifrar desactivados (`allowBackup=false`, `usesCleartextTraffic=false`).
- Servicios y actividad del selector **no exportados**: otras apps no pueden invocarlos.
- Todos los comandos de shell se construyen con valores internos y entrecomillados (sin entradas del usuario).
- Las claves ADB viven en el almacenamiento privado de la app.
- JitPack restringido a grupos `com.github.*` para evitar dependencias suplantadas.

## Arquitectura

```
domain/   Modelos, puertos (interfaces), estrategias de layout y casos de uso (Kotlin puro)
data/     ADB integrado, root, control de ventanas, parser de dumpsys, almacenamiento
di/       Inyección de dependencias manual
ui/       Pantallas, asistente y selector de apps (vistas por código, sin AndroidX)
service/  Círculo flotante y servicio de vinculación
```

SOLID: el dominio depende solo de interfaces; cada layout es una estrategia intercambiable; el método de acceso (ADB o root) se elige en tiempo de ejecución sin tocar la lógica.

## Créditos y licencias

- Cliente ADB: [libadb-android](https://github.com/MuntashirAkon/libadb-android) (GPL-3.0-or-later o Apache-2.0).
- TLS: [Conscrypt](https://github.com/google/conscrypt) (Apache-2.0).
- Referencia de ventanas libres: [Taskbar](https://github.com/farmerbb/Taskbar) (Apache-2.0).

## Notas

- El comportamiento de las ventanas libres varía según el fabricante.
- Algunas apps (banca, DRM) bloquean ser redimensionadas.
- *Cerrar* detiene el proceso de la app; el launcher y SystemUI están protegidos.
