# Tarjetas para pruebas de carga de Transporte

`seed-transport-loadtest-cards.py` prepara una tarjeta por correo, en el mismo orden que la lista:

- Cuenta 1 → `0000000001`
- Cuenta 2 → `0000000002`
- …
- Cuenta 100 → `0000000100`

Cada tarjeta queda con saldo inicial de COP 1.000.000 para que el escenario de pasajes pueda ejecutarse sin agotar saldo durante una corrida. Si la misma cuenta ya tiene asignada esa tarjeta Transcaribe, el script ajusta su saldo al valor inicial; conserva las demás tarjetas de la cuenta.

Desde la raíz del proyecto, ejecuta:

```powershell
python .\Transporte\scripts\seed-transport-loadtest-cards.py
```

El script usa por defecto `Orquestador\logs\performance\transport-test-accounts-emails.txt`. También acepta otra lista como primer argumento. Pide, sin mostrarlas, las URI de Acceso loadtest y Transporte loadtest. Solo acepta exactamente `digitrans_acceso_loadtest` para leer el ID de cada correo y `digitrans_transporte_loadtest` para escribir el perfil. Antes de escribir, muestra el rango de tarjetas y exige escribir `PREPARAR PRUEBAS`.

Las cuentas deben existir en Acceso loadtest. El script usa sus IDs para crear o actualizar los documentos de `perfiles_transporte` en Transporte loadtest; no necesita un inicio de sesión previo en Transporte. No acredita una recarga mediante Pagos. Para medir el flujo de recarga, usa el escenario separado **Transporte: recargar saldo con Pagos simulado**.

Se requiere `pymongo` y `dnspython` (`pip install -r .\Transporte\scripts\requirements-seed.txt`).
