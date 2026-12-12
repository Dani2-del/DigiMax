# Seguridad

Módulo de protección de cuenta de DigiMAX. Se ejecuta en el puerto `8088` y usa la identidad y el JWT emitidos por Acceso.

## Iniciar localmente

Desde `Seguridad/seguridad`:

```powershell
./gradlew.bat --no-daemon bootRun
```

Abre <http://localhost:8088> después de iniciar sesión en Acceso.

## Sesiones

Seguridad coordina los cambios de contraseña y correo, genera y verifica sus códigos, y los entrega mediante Correo. Acceso conserva la identidad y aplica las mutaciones mediante endpoints internos protegidos; también mantiene las sesiones persistentes. Seguridad permite consultar y revocar sesiones, y los servicios que validan tokens con Acceso rechazan las sesiones revocadas.

El módulo también está registrado en el Orquestador, en `Iniciar-Digitrans.ps1` y en `compose.yaml`.
