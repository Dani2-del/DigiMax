# Prueba de carga de registro

La prueba crea cuentas unicas, recibe el codigo en Mailpit y envia ese codigo al flujo real de verificacion. No desactiva OTP.
Usala solo con Acceso conectado a una base de datos aislada de pruebas y Correo ejecutado con el perfil `loadtest`.

## Recomendado: desde Orquestador

Ejecuta `scripts\Iniciar-Laboratorio-Pruebas.bat`. En la primera ejecucion te guiara para configurar el entorno local; luego inicia sesion en Orquestador, selecciona **Registro con OTP** y pulsa **Ejecutar escenario**. Orquestador inicia los servicios locales que falten. Consulta [ORQUESTADOR.md](ORQUESTADOR.md) para la configuracion cifrada, limites y cierre del entorno.

Las instrucciones manuales de abajo sirven para depurar cada servicio por separado.

## Ejecutar Mailpit en Windows, sin Docker

El ejecutable descargado debe estar en la carpeta `mailpit-windows-amd64` de la raiz del proyecto. Desde la raiz de DigiMax, ejecutalo ligado solo a la interfaz local:

```powershell
.\mailpit-windows-amd64\mailpit.exe --listen 127.0.0.1:8025 --smtp 127.0.0.1:1025
```

Deja esa ventana abierta. La interfaz queda en `http://localhost:8025` y SMTP escucha en `127.0.0.1:1025`.

## Arrancar Correo en modo de pruebas

Desde `Correo`, inicia la aplicacion con el perfil `loadtest`. Quita variables SMTP previas para que no reemplacen la configuracion local de Mailpit:

```powershell
$smtpVariables = @('SMTP_HOST','SMTP_PORT','SMTP_USERNAME','SMTP_PASSWORD','SMTP_FROM',
  'SPRING_MAIL_HOST','SPRING_MAIL_PORT','SPRING_MAIL_USERNAME','SPRING_MAIL_PASSWORD')
foreach ($variable in $smtpVariables) {
  Remove-Item "Env:$variable" -ErrorAction SilentlyContinue
}
.\gradlew.bat bootRun --args="--spring.profiles.active=loadtest"
```

Mantén disponible `MAIL_SERVICE_API_KEY` para que Acceso pueda llamar a Correo. El perfil `loadtest` envia mensajes solo al Mailpit local.

## Ejecutar una prueba pequena

Antes de correrla, confirma que Acceso apunta a una base de datos MongoDB separada para pruebas. El script crea cuentas y no las borra.

En otra PowerShell, desde la raiz de DigiMax:

```powershell
$env:BASE_URL = 'http://localhost:8080'
$env:MAILPIT_URL = 'http://localhost:8025'
$env:REGISTRATION_PASSWORD = 'ClaveTemporalDePrueba123!'
$env:ALLOW_REGISTRATION_TEST_DATA = 'true'
$env:VUS = '2'
$env:ITERATIONS = '2'
k6 run .\scripts\performance\registration.js
```

Confirma que ambas cuentas aparecen verificadas en MongoDB y que los mensajes estan en Mailpit. Solo despues sube la carga:

```powershell
$env:VUS = '10'
$env:ITERATIONS = '10'
$env:ALLOW_HIGH_VOLUME = 'true'
k6 run .\scripts\performance\registration.js
```

El script usa `example.test`, un dominio reservado para pruebas, limita Acceso y Mailpit a `localhost` y genera correos distintos en cada ejecucion.
Las metricas `registration_submit_duration`, `verification_email_wait_duration` y `verification_submit_duration` separan cada etapa. `registration_flow_duration` mide el flujo completo, incluido correo y OTP.
