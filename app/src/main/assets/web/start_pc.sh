#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"
URL="http://localhost:4173"
echo "Iniciando RigCraft 3D Web PWA en $URL ..."
if command -v open >/dev/null 2>&1; then
  (sleep 1 && open "$URL") &
elif command -v xdg-open >/dev/null 2>&1; then
  (sleep 1 && xdg-open "$URL") &
fi

if command -v node >/dev/null 2>&1; then
  node server.mjs
elif command -v python3 >/dev/null 2>&1; then
  python3 -m http.server 4173 --bind 127.0.0.1
else
  echo "Instala Node.js o Python 3 para iniciar el servidor local."
  exit 1
fi
