@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Credenciales-Orquestador.ps1"
if errorlevel 1 echo No se pudo generar o consultar la contrasena.
pause
