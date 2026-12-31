# Digitrans

**Digitrans** es una plataforma universitaria que reúne en una sola cuenta servicios de transporte, billetera universal y recargas móviles. El proyecto está organizado como un monorepo de aplicaciones Spring Boot independientes que se comunican mediante APIs HTTP. Orquestador coordina el inicio y la supervisión local de los servicios.

## Proyecto académico

Desarrollado en la **Fundación Universitaria Tecnológico Comfenalco** por:

- Danier Alejandro Ospino Murillo
- Juan Sebastián Correa Ramos
- Andrés Sebastián Garzón Ramírez
- Elías Daniel Blanco Meza
- Andrés Felipe Pérez Ferrer

## Módulos

| Módulo | Puerto local | Responsabilidad |
| --- | ---: | --- |
| `Acceso` | 8080 | Registro, inicio de sesión, identidad central, JWT, inicio de sesión con Google y consola global con usuarios, transacciones, analítica, chats y reportes Excel. |
| `Transporte` | 8081 | Experiencia de transporte público, perfiles SITM, tarjetas de transporte, rutas y funciones administrativas. |
| `Billetera` | 8082 | Tarjeta universal, saldo compartido y cargas simuladas mediante Pagos, con movimientos y herramientas de moderación. |
| `RecargasMovil` | 8083 | Catálogos, líneas y recargas simuladas; inicia pagos en Pagos y conserva su resultado en el historial. |
| `Correo` | 8084 | API interna para el envío de correo mediante SMTP. |
| `Pagos` | 8085 | API para iniciar y consultar pagos simulados, con solicitudes y estados persistidos en MongoDB; Billetera y RecargasMovil la usan como medio de pago. |
| `Streaming` | 8091 | Catálogo de Netflix, Amazon Prime, Disney+, HBO Max, Paramount+, Crunchyroll, YouTube Premium y Spotify con planes mensuales, anuales y de estudiantes en COP; cobra mediante Pagos y envía por correo un código de activación de un solo uso. |
| `Juegos` | 8092 | Catálogo simulado de juegos digitales populares, tarjetas Steam/PlayStation/Xbox/Nintendo y monedas virtuales para Fortnite y Roblox; cobra mediante Pagos y entrega códigos ficticios. |
| `Lector` | 8086 | Registra tarjetas Digitrans RFID en inventario y consulta tarjetas vinculadas e historial de titulares. |
| `Seguridad` | 8088 | Centro de cuenta para consultar y revocar sesiones asociadas a la identidad central de Acceso. |
| `Orquestador` | 8087 | Panel local para supervisar, detener y reiniciar los demás módulos; escribe logs en `Orquestador/logs/`. |

Acceso centraliza la identidad y conserva las credenciales. Acceso firma los JWT de usuario con una clave privada RSA; cada módulo protegido valida localmente la firma, expiración y permisos con la clave pública, sin llamar a Acceso para cada petición. Redis comparte la lista de sesiones revocadas: cerrar sesión o cambiar credenciales/roles bloquea el `jti` en Redis hasta que venza el token. Si Redis no está disponible, los módulos protegidos rechazan la petición. Seguridad coordina los cambios verificados de contraseña y correo, envía los códigos mediante Correo y aplica los cambios en Acceso a través de una API interna protegida. Billetera comparte el saldo con Transporte. Billetera y RecargasMovil se comunican con Pagos por HTTP y guardan el ID y estado del pago en sus movimientos. Las cargas y recargas son **simuladas**: no se conectan a medios de pago ni a operadores móviles reales; el saldo de Billetera solo aumenta cuando Pagos informa `APROBADO`, mientras RecargasMovil no descuenta saldo de Billetera.

## Requisitos

- Windows PowerShell
- Java 17
- MongoDB local, disponible en `mongodb://localhost:27017`
- Credenciales OAuth de Google (Google OAuth está habilitado en Acceso)
- Credenciales SMTP y una clave compartida para enviar correos

Cada módulo Java incluye Gradle Wrapper 8.14.8; no es necesario instalar Gradle globalmente.

Los módulos Java están configurados con Java 17 como versión objetivo. Orquestador está configurado para iniciar los módulos de DigiMAX en Windows.

## Configuración local

Configura estas variables de entorno para tu usuario o para las terminales donde ejecutarás los servicios. Usa valores propios y no subas credenciales al repositorio.

| Variable | Uso |
| --- | --- |
| `APP_JWT_PRIVATE_KEY` | Clave privada RSA PEM que solo usa Acceso para firmar JWT. Los lanzadores locales la cargan desde almacenamiento DPAPI del usuario. |
| `APP_JWT_PUBLIC_KEY` | Clave pública RSA PEM compartida con los módulos que validan JWT. Debe corresponder a la clave privada. |
| `REDIS_URL` | Redis compartido para consultar revocaciones de sesiones; por defecto `redis://127.0.0.1:6379`. |
| `APP_JWT_SECRET` | Secreto heredado usado por cifrado MFA y otras configuraciones de Acceso; no firma los JWT de usuario. |
| `MAIL_SERVICE_API_KEY` | Clave compartida entre Correo, Acceso, Transporte, Billetera y Seguridad para proteger la API interna de correo. |
| `ACCOUNT_SECURITY_API_KEY` | Clave privada compartida solo entre Acceso y Seguridad para autorizar cambios de credenciales. Los lanzadores locales la generan si falta. |
| `GOOGLE_CLIENT_ID` | ID OAuth del cliente de Google usado por Acceso. |
| `GOOGLE_CLIENT_SECRET` | Secreto OAuth del cliente de Google usado por Acceso. |
| `SMTP_USERNAME` | Cuenta remitente SMTP configurada en Correo. |
| `SMTP_PASSWORD` | Contraseña o contraseña de aplicación SMTP. |
| `SMTP_FROM` | Dirección visible del remitente; por defecto usa `SMTP_USERNAME`. |
| `LECTOR_API_KEY` | Clave compartida por Lector, Billetera y Transporte para proteger las llamadas internas de RFID. |
| `PAGOS_SERVICE_API_KEY` | Clave compartida entre Pagos y sus servicios clientes. |
| `PAGOS_PROVIDER` | Proveedor de pagos. Debe configurarse explícitamente como `simulado` para desarrollo local; no hay un proveedor real implementado todavía. |
| `ORQUESTADOR_API_TOKEN` | Token requerido por la API de control de Orquestador. |

En Google Cloud Console, registra este URI de redirección para el cliente OAuth local:

```text
http://localhost:8080/login/oauth2/code/google
```

Acceso requiere `APP_JWT_SECRET` para su cifrado de MFA y requiere las claves RSA para firmar sesiones. Los lanzadores `Iniciar-Digitrans.ps1` e `Iniciar-Orquestador.ps1` crean y conservan el par RSA cifrado con DPAPI en el perfil local del usuario, y verifican que Redis responda antes de iniciar. Mantén Redis accesible en `REDIS_URL`; usa el mismo par RSA y la misma instancia Redis en Acceso y en los módulos protegidos. En Docker, inicializa el par RSA en la terminal antes de `docker compose up` y configura las variables requeridas en `.env`. Como Google OAuth está habilitado por defecto, también debes configurar `GOOGLE_CLIENT_ID` y `GOOGLE_CLIENT_SECRET`. `MAIL_SERVICE_API_KEY` debe configurarse con el mismo valor en Correo, Acceso, Transporte, Billetera y Seguridad. `ACCOUNT_SECURITY_API_KEY` debe compartirse únicamente entre Acceso y Seguridad; los lanzadores locales la generan y la guardan en las variables de usuario. Las credenciales SMTP son necesarias para entregar correos; sin ellas, la integración de correo no podrá enviar mensajes. Billetera requiere que Correo esté disponible para enviar los códigos de activación, congelación, descongelación y desactivación de tarjetas.

Para desarrollo local, `APP_COOKIE_SECURE` usa `false`. En un entorno HTTPS de producción debe configurarse como `true`. No reutilices claves locales en producción.

### Bases de datos

Cada módulo persistente usa una base MongoDB independiente:

| Módulo | Variable opcional | URI predeterminada |
| --- | --- | --- |
| `Acceso` | `ACCESO_MONGODB_URI` | `mongodb://localhost:27017/digitrans_acceso` |
| `Pagos` | `PAGOS_MONGODB_URI` | `mongodb://localhost:27017/digitrans_pagos` |
| `Transporte` | `TRANSPORTE_MONGODB_URI` | `mongodb://localhost:27017/digitrans_transporte` |
| `Billetera` | `BILLETERA_MONGODB_URI` | `mongodb://localhost:27017/digitrans_billetera` |
| `RecargasMovil` | `RECARGAS_MONGODB_URI` | `mongodb://localhost:27017/digitrans_recargas` |
| `Streaming` | `STREAMING_MONGODB_URI` | `mongodb://localhost:27017/digitrans_streaming` |
| `Juegos` | `JUEGOS_MONGODB_URI` | `mongodb://localhost:27017/digitrans_juegos` |
| `Comunicaciones` | `COMUNICACIONES_MONGODB_URI` | `mongodb://localhost:27017/digitrans_comunicaciones` |
| `Lector` | `LECTOR_MONGODB_URI` | `mongodb://localhost:27017/digitrans_lector` |

Streaming guarda planes, compras y códigos en `digitrans_streaming`. El flujo es: el usuario elige un plan (`POST /comprar`), Streaming inicia el pago en Pagos con la compra como referencia idempotente y, cuando Pagos informa `APROBADO`, genera un código `PREFIJO-XXXX-XXXX-XXXX-XXXX`, guarda solo su hash SHA-256 y lo envía por Correo al comprador. El usuario lo escribe en **Activar un código**; cada código funciona una vez y solo en la cuenta compradora, con límite de 5 intentos fallidos cada 15 minutos. Un proceso programado concilia pagos pendientes y reintenta correos fallidos; el reenvío invalida el código anterior. Los administradores pueden ajustar precios y reenviar códigos en `/admin`. La activación es **simulada**: no se vincula ninguna cuenta real de las plataformas. Los planes de estudiantes piden confirmar la verificación de la plataforma (SheerID); Digitrans no la valida. Los precios iniciales (COP, IVA incluido; mensuales o anuales) son una referencia de diciembre de 2026 y se editan desde `/admin`. Variables propias: `STREAMING_MONGODB_URI`, `STREAMING_PUBLIC_URL`.

Juegos organiza tres tipos de producto: juegos digitales populares de Steam/Epic, tarjetas de regalo y monedas virtuales (Pavos de Fortnite y Robux de Roblox). El catálogo incluye búsqueda, orden por precio y filtros de categoría/plataforma. Los moderadores (`ROLE_MODERATOR`) pueden agregar juegos con portada subida, categoría y plataforma, y descargar reportes Excel filtrados por plataforma, juego y categoría desde `/moderador`; los administradores también pueden usar ese panel y ajustar precio/disponibilidad en `/admin`. El usuario consulta las compras en su historial; al aprobarse aparece un código ficticio. No se venden claves comerciales ni se acredita moneda real. Los precios y códigos son de demostración en COP. Variable propia: `JUEGOS_MONGODB_URI`.

Pagos persiste las referencias de idempotencia y los estados en `digitrans_pagos`. El proveedor sigue simulado, pero reiniciar el servicio ya no borra las solicitudes. En el perfil Atlas, `PAGOS_MONGODB_URI` puede derivarse de `ACCESO_MONGODB_URI` con el nombre de base `digitrans_pagos`.

MongoDB crea cada base cuando el módulo realiza su primera escritura. `Correo` no necesita base de datos. La base antigua `Digitrans_Max` no se modifica ni migra automáticamente.

Para alternar las siete bases MongoDB al iniciar toda la plataforma, usa uno de estos comandos desde la raíz:

```powershell
.\scripts\Iniciar-Digitrans.bat local
.\scripts\Iniciar-Digitrans.bat atlas
```

`local` conecta todos los módulos persistentes a `localhost:27017`, aunque las variables Atlas estén configuradas en Windows. `atlas` requiere las URI de Acceso, Pagos, Transporte, Billetera y Recargas; Comunicaciones y Lector pueden derivarse de la URI de Acceso si no están configuradas. El script de configuración `scripts/configurar_mongodb_atlas.py` guarda las URI principales. El lanzador valida la configuración antes de reiniciar los servicios y les aplica el mismo perfil; no copia ni sincroniza datos entre bases.

Las direcciones de los servicios pueden personalizarse con `ACCESO_BASE_URL`, `BILLETERA_BASE_URL`, `PAGOS_BASE_URL`, `TRANSPORTE_URL`, `RECARGAS_URL`, `MAIL_SERVICE_URL` y `SEGURIDAD_URL`; sus valores locales predeterminados apuntan a los puertos indicados arriba.

`APP_PUBLIC_URL` define el destino del boton **Abrir Digitrans** incluido en los correos de mensajes administrativos. Para desarrollo local usa `http://localhost:8080`; en produccion configuralo con el dominio publico de la aplicacion.

La consola global de Acceso consulta las bases de Transporte, Billetera y Recargas para consolidar transacciones. Usa las URI de MongoDB de cada módulo indicadas en la tabla; si personalizas una base, configura la misma URI en la variable correspondiente para que la consola pueda leer sus datos. El total global consolida operaciones por ID cuando los módulos comparten la misma referencia. Los reportes Excel permiten escoger conjuntos de datos, servicios y fechas.

## Orquestador local

Orquestador usa el puerto `8087` y administra los ocho módulos de aplicación. Al abrirlo solo inicia el panel; los otros servicios permanecen detenidos hasta que pulses **Iniciar todos**. El panel permite iniciar todos los servicios en orden, finalizar los servicios sin apagar Orquestador y controlar módulos uno por uno con **Reiniciar** y **Parar**. También permite abrir los logs recientes de cada módulo y seguir las líneas nuevas en tiempo real. Después de iniciarlos, Orquestador consulta su estado y reinicia automáticamente los que fallen. Los registros se guardan por módulo en `Orquestador/logs/`.

Para iniciar Orquestador con las bases de datos de MongoDB Atlas, configura las variables de entorno del proyecto y ejecuta desde la raíz:

```powershell
.\scripts\Iniciar-Orquestador.ps1
```

El script comprueba las claves requeridas y las URI Atlas, activa el perfil `db-atlas` y ejecuta Orquestador. Requiere `APP_JWT_SECRET`, `MAIL_SERVICE_API_KEY`, `LECTOR_API_KEY` y las URI `ACCESO_MONGODB_URI`, `PAGOS_MONGODB_URI`, `TRANSPORTE_MONGODB_URI`, `BILLETERA_MONGODB_URI` y `RECARGAS_MONGODB_URI`. También configura `LECTOR_MONGODB_URI` y `COMUNICACIONES_MONGODB_URI` para sus bases si no están definidas. Las credenciales SMTP y OAuth de Google deben estar configuradas para las funciones que las utilizan.

El panel está en <http://localhost:8087>. La API de estado es `GET /api/estado`. La API de control también ofrece `POST /api/modulos/{nombre}/iniciar`, `/detener` y `/reiniciar`; estas rutas requieren el encabezado `X-Orquestador-Token` con el valor de `ORQUESTADOR_API_TOKEN`. El panel local usa una ruta protegida para sus acciones.

Para detener procesos que hayan quedado ocupando los puertos del proyecto, ejecuta desde la raíz:

```powershell
.\scripts\Limpiar-Puertos.ps1
```

El script muestra los procesos que escuchan en `8080`–`8088`, pide confirmación y verifica si quedaron puertos ocupados. Si detiene el puerto `8087`, también detiene Orquestador.

Como alternativa al panel de Orquestador, puedes iniciar todos los módulos en terminales separadas con el lanzador existente:

Desde la raíz del repositorio:

```powershell
.\scripts\Iniciar-Digitrans.bat
```

El script comprueba las claves JWT y de correo, revisa los puertos y abre una terminal por servicio. Si un puerto está ocupado por un proceso ajeno a DigiMAX, el script se detiene sin cerrarlo.

Para iniciar un módulo individual, entra en su carpeta y ejecuta el wrapper correspondiente:

```powershell
Set-Location .\Acceso
.\gradlew.bat bootRun
```

Para iniciar Juegos individualmente:

```powershell
Set-Location .\Juegos\Juegos
.\gradlew.bat bootRun
```

Otros ejemplos: ejecuta `.\gradlew.bat bootRun` desde `Billetera`, `RecargasMovil` o `Correo`; para Transporte, ejecuta `.\gradlew.bat bootRun` desde `Transporte`; para Pagos, ejecuta `.\Pagos\gradlew.bat -p Pagos bootRun` desde la raíz.

RecargasMovil inicia un pago en Pagos y deja la recarga en `PAGO_PENDIENTE`. Por ahora, Pagos aprueba automáticamente los pagos simulados después de 10 segundos; luego usa **Revisar pago** en RecargasMovil. Para probar otros resultados, puedes usar `POST http://localhost:8085/api/pagos/{idProveedor}/rechazar` o `/cancelar` antes de la aprobación automática. Solo cuando Pagos responde `APROBADO` la recarga pasa a `SIMULADA`; un pago rechazado o cancelado deja la recarga en `RECHAZADA`. Este flujo no descuenta de Billetera ni envía saldo al operador.

La carga de Billetera permite seleccionar PSE con correo y contraseña ficticios, o tarjeta de débito con número ficticio. Billetera revisa automáticamente las cargas pendientes vencidas sin depender de que el usuario deje la página abierta. Esos campos solo se validan en el navegador y no se envían ni almacenan; el sistema conserva únicamente el método elegido. Las cargas quedan pendientes hasta que Pagos las apruebe automáticamente después de 10 segundos. Luego pulsa **Revisar pago** en Billetera. Para probar otros resultados, puedes llamar a `POST http://localhost:8085/api/pagos/{idProveedor}/rechazar` o `/cancelar` antes de la aprobación automática. El saldo se acredita de forma atómica una sola vez cuando el pago queda `APROBADO`; el historial conserva método, ID y resultado. No ingreses contraseñas PSE ni datos de tarjeta. Reintentar una misma carga usa la referencia original y no crea un segundo pago.

Pagos también expone `POST http://localhost:8085/api/pagos` para iniciar pagos y `GET http://localhost:8085/api/pagos/{idProveedor}` para consultar su estado. Reutilizar la misma referencia con los mismos datos devuelve el pago original; usarla con datos distintos responde `409`. El proveedor simulado y sus acciones de aprobar, rechazar y cancelar solo se habilitan si se configura explícitamente `PAGOS_PROVIDER=simulado`; los lanzadores locales lo activan para desarrollo. Compose exige que se defina esa variable. No uses el simulador para procesar pagos reales ni en producción: todavía no hay un proveedor real integrado y la aplicación falla al iniciar si no se selecciona uno disponible. Los pagos y su historial se guardan en `digitrans_pagos`.

Con todos los módulos activos, la página principal está en <http://localhost:8080>.

## Ejecutar con Docker

Compose incluye Juegos en el puerto `8092`; configura `DOCKER_JUEGOS_MONGODB_URI` si quieres conectarlo a una base externa.

La configuración de Docker ejecuta Acceso, Transporte, Billetera, RecargasMovil, Streaming, Juegos, Correo, Pagos, Lector, Seguridad y una instancia propia de MongoDB. Orquestador queda fuera de Compose porque su implementación actual inicia y detiene procesos mediante comandos de Windows; los servicios de la plataforma se administran con Docker Compose.

Necesitas Docker Desktop con Docker Compose v2. Desde PowerShell, en la raíz del repositorio:

```powershell
Copy-Item .env.example .env
```

Edita `.env` y reemplaza las claves de ejemplo. `APP_JWT_SECRET` debe tener al menos 32 caracteres. Antes de iniciar Compose, abre PowerShell en la raíz del proyecto y carga/genera el par RSA para esta sesión:

```powershell
. .\scripts\security\Initialize-JwtRuntime.ps1
Initialize-JwtRuntime -ProjectScriptsRoot (Join-Path (Get-Location) 'scripts') -SkipRedisCheck
```

La función guarda el par cifrado con DPAPI y expone `APP_JWT_PRIVATE_KEY`, `APP_JWT_PUBLIC_KEY` y `REDIS_URL` al proceso actual. Compose inicia su Redis local. Usa la misma `MAIL_SERVICE_API_KEY` en los servicios, la misma `ACCOUNT_SECURITY_API_KEY` en Acceso y Seguridad, y la misma `LECTOR_API_KEY` en Transporte, Billetera y Lector. Completa las credenciales SMTP si vas a usar el envío de correo. Para usar Google OAuth, completa `GOOGLE_CLIENT_ID` y `GOOGLE_CLIENT_SECRET`, y cambia `APP_OAUTH_GOOGLE_ENABLED` a `true`. No subas `.env` a Git.

Luego construye e inicia los servicios:

```powershell
docker compose up --build
```

Abre Acceso en <http://localhost:8080>. Seguridad queda disponible en <http://localhost:8088>; Juegos está en `8092` y los demás módulos están en los puertos `8081` a `8086` y `8091`. Para detenerlos, usa `Ctrl+C`; para iniciarlos después en segundo plano, agrega `-d` al comando. `docker compose down` detiene y elimina los contenedores, pero conserva los datos de MongoDB en el volumen `mongodb-data`. Para borrar también esos datos, Docker requiere `docker compose down -v`.

MongoDB queda disponible en `localhost:27018` para herramientas locales, evitando el puerto `27017` de una instalación MongoDB que ya tengas. Puedes cambiarlo con `MONGO_PORT` en `.env`. La primera ejecución puede tardar mientras Docker descarga imágenes y compila las aplicaciones.

Por defecto, los servicios usan el MongoDB local del Compose, incluso si tienes URI de Atlas configuradas para el arranque tradicional de DigiMAX. Si quieres que la versión Docker use Atlas, configura las variables `DOCKER_ACCESO_MONGODB_URI`, `DOCKER_PAGOS_MONGODB_URI`, `DOCKER_TRANSPORTE_MONGODB_URI`, `DOCKER_BILLETERA_MONGODB_URI`, `DOCKER_RECARGAS_MONGODB_URI`, `DOCKER_STREAMING_MONGODB_URI`, `DOCKER_JUEGOS_MONGODB_URI` y `DOCKER_LECTOR_MONGODB_URI` en `.env`; al hacerlo, los servicios escribirán en esas bases externas y la instancia Mongo local quedará sin uso.

Las direcciones internas usan nombres de servicio de Compose; los enlaces abiertos por el navegador continúan usando `localhost`. El inicio de sesión de Google debe tener registrado el callback local `http://localhost:8080/login/oauth2/code/google`. Esta configuración está pensada para desarrollo local; no publiques sus puertos en Internet.

## Pruebas

Ejecuta las pruebas desde la raíz del repositorio con PowerShell:

```powershell
.\Acceso\gradlew.bat -p Acceso test
.\Billetera\gradlew.bat -p Billetera test
.\RecargasMovil\gradlew.bat -p RecargasMovil test
.\Correo\gradlew.bat -p Correo test
.\Lector\gradlew.bat -p Lector test
.\Orquestador\gradlew.bat -p Orquestador test
.\Transporte\gradlew.bat -p Transporte test
.\Pagos\gradlew.bat -p Pagos test
```

Para correr una clase específica en Gradle, añade `--tests nombre.completo.DeLaPrueba` antes de `test`, por ejemplo:

```powershell
.\Billetera\gradlew.bat -p Billetera test --tests com.Servicio.Billetera.service.BilleteraServiceTest
```

## OperaciÃ³n

- Crear respaldos MongoDB y consultar el procedimiento de recuperaciÃ³n: [guÃ­a de respaldo](docs/operacion/respaldo-y-recuperacion.md).
- Las solicitudes exponen `X-Correlation-ID`; el identificador se propaga por los flujos conectados de pago y aparece en los logs.

## Estructura

```text
.
|-- Acceso/
|-- Billetera/
|-- Correo/
|-- Lector/
|-- Orquestador/
|-- Pagos/
|-- RecargasMovil/
|-- Streaming/
|-- Transporte/
|-- scripts/
    |-- Iniciar-Digitrans.bat
    |-- Iniciar-Digitrans.ps1
    |-- Iniciar-Orquestador.ps1
    |-- Limpiar-Puertos.ps1
```
Los secretos y configuraciones locales deben mantenerse fuera del control de versiones. El archivo `.gitignore` excluye archivos `.env`, configuraciones locales y artefactos de compilación.
