# RigCraft 3D — Sitio Web PWA para PC

Versión web completa (WebGL + PWA instalable con ícono y favicon) para abrir, editar esqueletos, mover pivotes y exportar archivos `.glb` directamente desde tu PC.

## Cómo ejecutarlo en tu PC

1. Descarga o extrae la carpeta `web/`.
2. **En Windows:** haz doble clic en `start_pc.bat`.
   **En macOS / Linux:** ejecuta `chmod +x start_pc.sh && ./start_pc.sh` (o `python3 -m http.server 4173` / `node server.mjs`).
3. Se abrirá `http://localhost:4173` en Chrome, Edge o tu navegador favorito.
4. Para instalarla como app de escritorio (PWA), haz clic en **Instalar App** en la barra superior o en el ícono de instalación de tu navegador.

## Controles en PC

- **Clic izquierdo + arrastrar:** Orbitar cámara.
- **Clic derecho (o Shift + arrastrar):** Mover cámara (Pan).
- **Rueda del ratón:** Zoom.
- **Clic sobre una esfera:** Seleccionar articulación.
- **Arrastrar sobre la esfera seleccionada:** Rotar o mover/editar pivote directo en 3D.
- **Arrastrar y soltar `.glb`:** Abre cualquier modelo `.glb` soltándolo sobre el visor.
- **Atajos:** `Ctrl+Z` Deshacer, `Ctrl+Y` Rehacer, `X` Rayos X, `W` Malla, `H` Mapa de pesos, `F` Centrar cámara.
