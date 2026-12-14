@echo off
setlocal
cd /d "%~dp0"
title Digitrans - Orquestador
echo Iniciando solamente el Orquestador en http://localhost:8087
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Iniciar-Orquestador.ps1" -SoloOrquestador
if errorlevel 1 pause
endlocal
