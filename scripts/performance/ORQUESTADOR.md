# Laboratorio de pruebas en Orquestador

## Arranque sencillo

Ejecuta `scripts\Iniciar-Laboratorio-Pruebas.bat`. El archivo abre una sola ventana de Orquestador y el navegador. En el primer uso solicita la URI y claves que falten; la URI se cambia a la base `digitrans_acceso_loadtest` sin modificar tu variable normal. El lanzador crea `ACCOUNT_SECURITY_API_KEY` si falta. Los valores se guardan cifrados con DPAPI para el usuario actual de Windows en `%LOCALAPPDATA%\DigiMax\performance-lab.xml`, fuera del repositorio.

Si cambiaste las credenciales o la URI, cierra el Orquestador y ejecuta:

```powershell
scripts\Iniciar-Laboratorio-Pruebas.bat -Reconfigurar
```

Se requiere k6 en el `PATH` y `mailpit-windows-amd64\mailpit.exe` en la raíz del proyecto.

## Ejecutar una prueba

La vista `/pruebas.html` organiza los escenarios por mÃ³dulo, muestra dependencias y transmite logs de arranque en vivo. Desde el Orquestador principal, pulsa **Abrir laboratorio**.

Entra al Orquestador y abre **Laboratorio de pruebas**. Selecciona inicio de sesión, registro con OTP o uno de los escenarios de Transporte, define VUs e iteraciones e ingresa las credenciales necesarias. Para registro, confirma que se usarán datos persistentes en la base aislada. Para Transporte, confirma que usarás una cuenta y tarjetas de prueba.

Orquestador inicia Acceso en `127.0.0.1:8180`, Transporte en `127.0.0.1:8181` y Pagos en `127.0.0.1:8185`, con bases `digitrans_acceso_loadtest`, `digitrans_transporte_loadtest` y `digitrans_pagos_loadtest`. El proveedor de Pagos se fuerza a `simulado` y la aprobación es inmediata. No usa las instancias normales en 8080, 8081 o 8085. Debe poder derivar las URI loadtest de `ACCESO_MONGODB_URI`, `TRANSPORTE_MONGODB_URI` y `PAGOS_MONGODB_URI`; las credenciales de Mongo deben tener permiso para esas bases.

Para preparar todo sin ejecutar operaciones, pulsa **Preparar Transporte**. Para generar un grupo de cuentas, selecciona Acceso → Registro con OTP, usa la misma contraseña de prueba, configura VUs e iteraciones iguales al número de cuentas y confirma la base aislada. El resultado de k6 muestra una línea `TEST_ACCOUNT_READY email=...` por cada cuenta verificada. Conserva esas direcciones para la prueba de Transporte. Esta preparación solo crea datos en bases `loadtest`.

El escenario de navegación consulta `/menu`, `/tarjetas`, `/recarga` y `/historial`. **Simular un pasaje** descuenta una tarifa de la tarjeta de transporte por iteración. **Recargar saldo** llama a Pagos simulado y acredita pasajes por iteración en la base aislada. En Transcaribe y TransMilenio, el campo define pasajes rápidos de 1 a 10; en Transmetro define el monto COP de recarga. Primero crea una cuenta de prueba con Registro con OTP; luego inicia Transporte una vez y configura SITM y una tarjeta en `http://127.0.0.1:8181`. Ejecuta primero una recarga para dar saldo a la tarjeta y después el escenario de pasajes. Las operaciones persisten en las bases loadtest y son descartables.

En Transporte, pega una dirección distinta por VU (una por línea, separada por coma o punto y coma) y usa la contraseña común con la que registraste el grupo. El laboratorio asigna una cuenta a cada VU; el máximo es 100 y todas deben estar verificadas en Acceso loadtest. Los scripts completan la selección inicial de Transcaribe para las cuentas nuevas antes de medir las páginas. Las pruebas de navegación no necesitan tarjetas. Simular pasajes y recargar saldo sí requieren una tarjeta de prueba vinculada a cada cuenta; ejecutan una operación mutativa por iteración. Si configuras más de 5 VUs o iteraciones, confirma también la carga alta. Usa únicamente cuentas y tarjetas creadas en el entorno aislado.

Orquestador inicia Acceso en el puerto local `8180`, usando solo la URI con base de pruebas. Para registro también inicia Mailpit local y Correo con perfil `loadtest`, que liga SMTP a Mailpit. Las contraseñas del caso de prueba solo se pasan al proceso k6 durante la ejecución; no se guardan en los resultados.

Los procesos que Orquestador lanzó permanecen activos para facilitar pruebas posteriores. Usa **Detener entorno iniciado por Orquestador** para detener únicamente esos procesos. Un Mailpit o Correo que ya estuviera activo y validado no se detiene. Si el puerto de Correo está ocupado por la instancia normal, Orquestador se niega a reemplazarla; ciérrala y vuelve a ejecutar.

Los resultados se guardan en `Orquestador\logs\performance`. La sesión de Orquestador debe permanecer abierta mientras se ejecuta k6.

El panel de logs permite ver **Servicios de esta prueba** o seleccionar un servicio individual. La vista conjunta reúne la salida de cada proceso administrado por Orquestador en secciones separadas; por ejemplo, Seguridad incluye Seguridad y Acceso, y Lector incluye Lector, Billetera y Acceso. Seguridad propaga `X-Correlation-ID` a Acceso: busca el mismo ID en `seguridad-loadtest.log` y `acceso-test.log` para relacionar la llamada, el estado y la duración. Los servicios iniciados fuera de Orquestador no tienen su consola capturada por el laboratorio.

Al iniciar k6, Orquestador guarda el punto de inicio de cada log dependiente. Al terminar, espera hasta 10 segundos para capturar respuestas tardías y archiva las líneas nuevas en `Orquestador\logs\performance\runs\<id-de-ejecución>\<servicio>.log`. La sección **Servicios de esta prueba** consulta ese archivo completo; conserva hasta 8 MiB por servicio y muestra una nota si se supera ese límite.

## Protecciones

- Solo se ejecuta la lista permitida de escenarios de Acceso y Transporte; el navegador no puede enviar comandos ni rutas de archivo.
- Los destinos se limitan a `localhost` o `127.0.0.1`.
- Registro se bloquea si Orquestador no detecta un nombre de base que incluya `test`, `prueba` o `loadtest` y exige confirmación.
- Las cargas mayores a cinco operaciones exigen confirmación; el máximo es 100 VUs y 100 iteraciones.
- El acceso requiere sesión autenticada en Orquestador. Los servicios auxiliares se enlazan a loopback y las instancias ajenas a Orquestador no se detienen.

## Scenarios de Pagos y Correo

Selecciona **Pagos** para ejecutar solicitudes al proveedor simulado local en `127.0.0.1:8185`. Cada iteracion crea un pago con referencia unica, consulta su estado y repite la misma referencia para comprobar idempotencia. Se requiere `PAGOS_MONGODB_URI` apuntando a `digitrans_pagos_loadtest` y `PAGOS_SERVICE_API_KEY`. El panel no pide credenciales de una cuenta: solo el monto COP y la confirmacion de que las operaciones persistiran en la base aislada.

Selecciona **Correo** para enviar mensajes de prueba a direcciones generadas bajo `example.test`. Correo se inicia con el perfil `loadtest`, que fija SMTP a Mailpit local; k6 confirma cada entrega consultando la API local de Mailpit. No se usa una cuenta SMTP real ni se envian mensajes a destinatarios externos.

En ambos modulos se puede configurar hasta 100 VUs e iteraciones, con confirmacion de carga alta por encima de cinco. Los resultados y latencias quedan en `Orquestador\logs\performance`; las claves de servicio no se muestran en el panel ni se imprimen en los logs de k6.

## Seguridad

Selecciona **Seguridad** para medir el panel de sesiones, protecciones y actividad de cuenta. El escenario inicia sesion una vez en Acceso loadtest y consulta Seguridad en `127.0.0.1:8188`, enlazado a Acceso loadtest en `127.0.0.1:8180`. Cada corrida crea una sesion y un evento de inicio de sesion; no cambia credenciales, MFA ni revoca sesiones. Requiere una cuenta activa y verificada sin MFA, Redis, claves JWT, `ACCOUNT_SECURITY_API_KEY` y `MAIL_SERVICE_API_KEY`. Consulta `scripts/performance/SECURITY.md` para el detalle del flujo.

## Comunicaciones

Selecciona **Comunicaciones** para consultar la bandeja, el contador de mensajes no leídos y las preferencias de alertas. Orquestador inicia Acceso loadtest en `8180` y Comunicaciones en `8189`, conectado a Redis y a `digitrans_comunicaciones_loadtest`. Cada VU reutiliza el JWT de una cuenta de Acceso aislada; las iteraciones solo hacen GET y no crean, leen, archivan ni cambian mensajes. Requiere una cuenta activa y verificada, claves JWT, Redis y una URI Mongo que apunte exactamente a la base aislada. El lanzador local guarda esa URI cifrada junto con las demás configuraciones del laboratorio.

## Billetera

Selecciona **Billetera** y prepara el modulo. Orquestador inicia Acceso de pruebas en `8180` y Billetera aislada en `8199`; Billetera usa `digitrans_billetera_loadtest`. El escenario consulta `GET /api/wallet/me` y `GET /api/wallet/me/movements`; no hace abonos ni debitos. Usa una cuenta distinta por VU y la contrasena compartida de las cuentas de Acceso loadtest.

Antes de correrlo, prepara los datos con `python .\Billetera\scripts\seed-wallet-loadtest.py`. El script lee la lista `Orquestador\logs\performance\transport-test-accounts-emails.txt`, pide ocultas las URI de Acceso y Billetera, valida que sus bases sean exactamente `digitrans_acceso_loadtest` y `digitrans_billetera_loadtest`, y crea o restablece en la base de Billetera una tarjeta activa de prueba con COP 1.000.000 para cada cuenta. La accion reinicia el saldo y el historial de esos registros de prueba, por eso solo debe apuntar a las bases loadtest. Escribe `PREPARAR PRUEBAS` para confirmar.

El lanzador del Orquestador deriva y cifra `BILLETERA_MONGODB_URI` igual que las demas URI loadtest; si usas una configuracion guardada anterior, vuelve a abrir el lanzador para que se migre. Los resultados aparecen en `Orquestador\logs\performance` y el log de arranque de Billetera se puede copiar desde el panel.
