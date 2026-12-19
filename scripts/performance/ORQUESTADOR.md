# Laboratorio de pruebas en Orquestador

## Arranque sencillo

Ejecuta `scripts\Iniciar-Laboratorio-Pruebas.bat`. El archivo abre una sola ventana de Orquestador y el navegador. En el primer uso solicita la URI y claves que falten; la URI se cambia a la base `digitrans_acceso_loadtest` sin modificar tu variable normal. Los valores se guardan cifrados con DPAPI para el usuario actual de Windows en `%LOCALAPPDATA%\DigiMax\performance-lab.xml`, fuera del repositorio.

Si cambiaste las credenciales o la URI, cierra el Orquestador y ejecuta:

```powershell
scripts\Iniciar-Laboratorio-Pruebas.bat -Reconfigurar
```

Se requiere k6 en el `PATH` y `mailpit-windows-amd64\mailpit.exe` en la raíz del proyecto.

## Ejecutar una prueba

Entra al Orquestador y abre **Laboratorio de pruebas**. Selecciona inicio de sesión o registro con OTP, define VUs e iteraciones e ingresa las credenciales temporales necesarias. Para registro, confirma que se usarán datos persistentes en la base aislada. El botón **Ejecutar escenario** prepara los componentes que falten y lanza el script k6 permitido.

Orquestador inicia Acceso en el puerto local `8180`, usando solo la URI con base de pruebas. Para registro también inicia Mailpit local y Correo con perfil `loadtest`, que liga SMTP a Mailpit. Las contraseñas del caso de prueba solo se pasan al proceso k6 durante la ejecución; no se guardan en los resultados.

Los procesos que Orquestador lanzó permanecen activos para facilitar pruebas posteriores. Usa **Detener entorno iniciado por Orquestador** para detener únicamente esos procesos. Un Mailpit o Correo que ya estuviera activo y validado no se detiene. Si el puerto de Correo está ocupado por la instancia normal, Orquestador se niega a reemplazarla; ciérrala y vuelve a ejecutar.

Los resultados se guardan en `Orquestador\logs\performance`. La sesión de Orquestador debe permanecer abierta mientras se ejecuta k6.

## Protecciones

- Solo se ejecutan `login.js` y `registration.js`; el navegador no puede enviar comandos ni rutas de archivo.
- Los destinos se limitan a `localhost` o `127.0.0.1`.
- Registro se bloquea si Orquestador no detecta un nombre de base que incluya `test`, `prueba` o `loadtest` y exige confirmación.
- Las cargas mayores a cinco operaciones exigen confirmación; el máximo es 100 VUs y 100 iteraciones.
- El acceso requiere sesión autenticada en Orquestador. Los servicios auxiliares se enlazan a loopback y las instancias ajenas a Orquestador no se detienen.
