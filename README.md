# MultiVentana

Abre apps en ventana flotante, pantalla completa o dividida desde una burbuja flotante.
**Sin ADB, sin root, sin Shizuku y sin Wi-Fi.**

## Cómo funciona

- Un **servicio de accesibilidad** dibuja la burbuja y abre las apps (no necesita «Mostrar sobre otras apps»).
- Las ventanas flotantes son las **ventanas libres** de Android, activadas en Opciones de desarrollador.
- La pantalla dividida usa la acción del sistema de accesibilidad.

## Botones de ventana

Mantén pulsada la burbuja: pantalla completa, mitad de arriba, mitad de abajo, flotante y cerrar (abre Recientes).

## Configuración (una vez)

1. Activar MultiVentana en Accesibilidad. Si sale «Ajuste restringido»: Información de la app → ⋮ → Permitir ajustes restringidos.
2. Opciones de desarrollador → «Ventanas de formato libre» y «Forzar actividades a cambiar de tamaño» → reiniciar.
3. Inicio → «Probar ahora»: mide si la ventana quedó flotante de verdad.

## Límites

- Si el fabricante bloquea las ventanas libres, una app normal no puede forzarlas.
- Una app ya abierta a pantalla completa puede seguir así hasta cerrarla desde Recientes.
- No se pueden cerrar ni redimensionar por código las ventanas ya abiertas.

## Compilar

GitHub Actions (`.github/workflows/build.yml`) genera el APK en cada subida.
