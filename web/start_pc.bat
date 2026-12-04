@echo off
cd /d "%~dp0"
echo Iniciando RigCraft 3D Web PWA en http://localhost:4173 ...
where node >nul 2>nul
if %errorlevel%==0 (
  start "" "http://localhost:4173"
  node server.mjs
  goto :eof
)
where python >nul 2>nul
if %errorlevel%==0 (
  start "" "http://localhost:4173"
  python -m http.server 4173 --bind 127.0.0.1
  goto :eof
)
echo Necesitas tener Node.js o Python instalado para iniciar el servidor local.
pause
