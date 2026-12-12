@echo off
setlocal
title Digitrans - Inicio de modulos
echo El arranque incluye Comunicaciones en el puerto 8089.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Iniciar-Digitrans.ps1" %*
if errorlevel 1 pause
endlocal
