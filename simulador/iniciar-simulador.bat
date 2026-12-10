@echo off
setlocal
cd /d "%~dp0"
title Gemelo digital ESP32 - VentiIoT

where node >nul 2>&1
if errorlevel 1 (
  echo No se encontro Node.js. Instalelo desde https://nodejs.org y vuelva a ejecutar.
  pause
  exit /b 1
)

if not exist "config.json" (
  copy /y "config.example.json" "config.json" >nul
  echo Se creo config.json a partir de config.example.json.
)

if not exist "node_modules\mqtt" (
  echo Instalando dependencias...
  call npm install --no-audit --no-fund
  if errorlevel 1 (
    echo Fallo la instalacion de dependencias.
    pause
    exit /b 1
  )
)

node server.js --abrir
echo.
echo El simulador se detuvo.
pause
