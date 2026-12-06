# Seguridad

Módulo de protección de cuenta de DigiMAX. Se ejecuta en el puerto `8088` y usa la identidad y el JWT emitidos por Acceso.

## Iniciar localmente

Desde `Seguridad/seguridad`:

```powershell
./gradlew.bat --no-daemon bootRun
```

Abre <http://localhost:8088> después de iniciar sesión en Acceso.

## Sesiones

Acceso crea y valida las sesiones persistentes. Seguridad consulta la API de sesiones de Acceso y permite al titular cerrar una sesión, las sesiones de otros dispositivos o todas las sesiones. Los servicios que validan tokens con Acceso rechazan las sesiones revocadas.

El módulo también está registrado en el Orquestador, en `Iniciar-Digitrans.ps1` y en `compose.yaml`.
