# Prueba de carga de Seguridad

El escenario `security-dashboard` inicia sesion una vez en Acceso loadtest y carga el panel de Seguridad con una cookie JWT. Cada iteracion consulta `GET /` en Seguridad; esa pagina consulta sesiones activas, estado MFA e historial de actividad en Acceso. El setup crea una sesion y un evento de inicio de sesion por corrida; las iteraciones no cambian contrasenas, correos, MFA ni revocan sesiones.

Usa una cuenta activa y verificada de `digitrans_acceso_loadtest` sin MFA, porque el setup de k6 necesita completar un inicio de sesion normal. Seguridad se inicia localmente en `127.0.0.1:8188` y apunta a Acceso loadtest en `127.0.0.1:8180`.

El laboratorio requiere Redis, las claves JWT, `ACCOUNT_SECURITY_API_KEY`, `MAIL_SERVICE_API_KEY` y k6. El servicio necesita ambas claves para arrancar, aunque este escenario no envia correos.

Empieza con 1 VU. Las pruebas de mas de 5 VUs o iteraciones requieren marcar la confirmacion de carga alta. La prueba no usa las rutas mutativas para cerrar sesiones, cambiar credenciales o administrar MFA.
