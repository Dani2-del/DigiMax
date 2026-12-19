@echo off
setlocal
set "SCRIPT=%~dp0Iniciar-Laboratorio-Pruebas.ps1"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT%" %*
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" (
  echo.
  echo El laboratorio no pudo iniciarse. Revisa el mensaje anterior.
  pause
)
exit /b %EXIT_CODE%
