@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Credenciales-Orquestador.ps1" -Restablecer
if errorlevel 1 echo No se pudo restablecer la contrasena.
pause
