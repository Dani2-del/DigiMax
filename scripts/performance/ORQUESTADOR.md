# Laboratorio de pruebas en Orquestador

El panel solo permite los scripts fijos `login.js` y `registration.js`. No acepta comandos ni rutas desde el navegador. Orquestador debe ejecutarse localmente y requiere iniciar sesion.

## Habilitar el panel

La funcion viene deshabilitada por defecto. Antes de iniciar Orquestador, configura en su proceso:

```powershell
$env:ORQUESTADOR_TESTS_ENABLED = 'true'
$env:K6_EXECUTABLE = 'k6'
$env:ACCESO_MONGODB_URI = 'mongodb+srv://<usuario>:<clave>@<cluster>/digitrans_acceso_loadtest?<opciones>'
```

Usa la misma `ACCESO_MONGODB_URI` al iniciar Acceso, apuntando a una base de pruebas con nombre que incluya `test`, `prueba` o `loadtest`. Conserva la URI y sus credenciales localmente; no las guardes en archivos del repositorio ni las pegues en el panel.

Tambien deben estar definidos `ORQUESTADOR_USERNAME` y `ORQUESTADOR_PASSWORD`. Inicia Correo con el perfil `loadtest` y deja Mailpit disponible en `127.0.0.1:1025` (SMTP) y `127.0.0.1:8025` (API/UI).

## Ejecutar desde el panel

Abre Orquestador, inicia sesion y ve a **Laboratorio de pruebas**. Comprueba que k6, Acceso, Correo, Mailpit y la base de pruebas aparezcan disponibles.

- **Inicio de sesion:** requiere una cuenta de pruebas activa, correo y contrasena. Por encima de 5 VUs o iteraciones requiere marcar la confirmacion de carga.
- **Registro con OTP:** requiere Correo, Mailpit, una base detectada como base de pruebas y marcar la confirmacion de datos. Crea cuentas persistentes con correos `example.test`.

Se permite un solo trabajo a la vez, con maximo 100 VUs y 100 iteraciones. Los resultados se escriben en `Orquestador/logs/performance`; las contrasenas se entregan solo al proceso k6 durante la ejecucion y no forman parte de la respuesta ni de los logs.

Las pruebas solo aceptan servicios en `localhost` / `127.0.0.1`. Orquestador valida que su propia `ACCESO_MONGODB_URI` apunte a una base marcada como pruebas. Esa validacion no puede comprobar la configuracion interna de un proceso Acceso que ya este corriendo: inicia Acceso y Orquestador con exactamente la misma URI de pruebas.
