# Respaldo y recuperación de Digitrans

## Crear un respaldo

En Windows, instala MongoDB Database Tools y ejecuta desde la raíz del proyecto:

```powershell
.\scripts\backup-digitrans.ps1
```

El script crea un archivo comprimido por base de datos en `%LOCALAPPDATA%\Digitrans\backups\<fecha>`. Lee las variables `*_MONGODB_URI` de Acceso, Transporte, Billetera, Recargas móviles, Comunicaciones y Lector. Si no están definidas, usa las bases locales que aparecen en la configuración de cada módulo. No imprime las URI ni sus credenciales. Pagos usa actualmente el proveedor simulado en memoria y no tiene una base de datos propia que respaldar.

Si usas Atlas o contenedores, define esas variables en la sesión antes de ejecutar el script. Guarda una copia del respaldo en un destino privado distinto del equipo de desarrollo y limita su acceso: los archivos contienen información de cuentas y operaciones.

## Comprobar recuperación

La comprobación debe hacerse en una instancia MongoDB aislada y vacía, nunca sobre la base activa. Por cada archivo, ejecuta `mongorestore` apuntando a esa instancia:

```powershell
mongorestore --uri="mongodb://localhost:27018" --archive="C:\ruta\al\backup\Acceso.archive.gz" --gzip
```

Después verifica que la base correspondiente contiene colecciones y documentos. Repite con cada archivo y comprueba documentos representativos y conteos. Mantén el respaldo original intacto durante el ejercicio.

Este procedimiento deja preparado el respaldo y la guía de recuperación; el ejercicio de restauración debe realizarse en un entorno aislado antes de considerar validado el plan de recuperación.
