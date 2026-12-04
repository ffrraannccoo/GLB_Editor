import { Mat4, Quat, Vec3, projectToScreen, rayTriangleIntersect, unprojectScreenRay } from "./math3d.js";
import { computeWorldMatrices } from "./glb-engine.js";

const LIT_VS = `
  uniform mat4 uMvp;
  uniform mat4 uModel;
  attribute vec3 aPos;
  attribute vec3 aNrm;
  attribute vec3 aCol;
  attribute vec2 aUv;
  varying vec3 vNrm;
  varying vec3 vCol;
  varying vec2 vUv;
  void main() {
    vNrm = normalize(mat3(uModel) * aNrm);
    vCol = aCol;
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
  }
`;

const LIT_FS = `
  precision mediump float;
  uniform vec3 uLightDir;
  uniform float uAmbient;
  uniform int uUnlit;
  uniform int uHasTex;
  uniform sampler2D uTex;
  uniform float uAlpha;
  varying vec3 vNrm;
  varying vec3 vCol;
  varying vec2 vUv;
  void main() {
    vec3 baseCol = vCol;
    if (uHasTex == 1) {
      vec4 texel = texture2D(uTex, vUv);
      baseCol *= texel.rgb;
    }
    if (uUnlit == 1) {
      gl_FragColor = vec4(baseCol, uAlpha);
      return;
    }
    vec3 n = normalize(vNrm);
    vec3 l1 = normalize(uLightDir);
    vec3 l2 = normalize(vec3(-0.6, 0.3, -0.7));
    float d1 = max(dot(n, l1), 0.0);
    float d2 = max(dot(n, l2), 0.0) * 0.35;
    float hemi = 0.5 + 0.5 * n.y;
    vec3 lit = baseCol * (uAmbient * (0.7 + 0.3 * hemi) + d1 * 0.72 + d2);
    gl_FragColor = vec4(clamp(lit, 0.0, 1.0), uAlpha);
  }
`;

const LINE_VS = `
  uniform mat4 uMvp;
  attribute vec3 aPos;
  attribute vec4 aCol;
  varying vec4 vCol;
  void main() {
    vCol = aCol;
    gl_Position = uMvp * vec4(aPos, 1.0);
  }
`;

const LINE_FS = `
  precision mediump float;
  varying vec4 vCol;
  void main() {
    gl_FragColor = vCol;
  }
`;

export class Viewport3D {
  constructor(canvas, callbacks) {
    this.canvas = canvas;
    this.callbacks = callbacks;
    this.gl = canvas.getContext("webgl", { antialias: true, alpha: false });
    if (!this.gl) throw new Error("WebGL no está disponible en este navegador.");

    this.doc = null;
    this.selectedNodeIndex = -1;
    this.selectedNodeIndices = new Set();
    this.config = {
      showMesh: true,
      showSkeleton: true,
      xRaySkeleton: true,
      wireframe: false,
      weightHeatmap: false,
      showGrid: true,
      jointScale: 0.58,
      jointAlpha: 0.58
    };
    this.dirty = true;
    this.camYaw = 28;
    this.camPitch = 16;
    this.camDist = 3.2;
    this.camTarget = new Vec3(0, 0.9, 0);
    this.modelRadius = 1.0;
    this.lastViewProj = new Mat4();
    this.lastWorlds = [];
    this.primCache = new Map();
    this.textureCache = new Map();
    this.cachedDocRef = null;
    this.cachedGeomVersion = -1;
    this.cachedTexVersion = -1;
    this.isPaintMode = false;
    this.brushRadiusWorld = 0.25;
    this.brushHoverPoint = null;
    this._lastHoverTime = 0;
    this._lastRenderErr = "";

    this.initGL();
    this.attachInput();
    this.resize();
    window.addEventListener("resize", () => this.resize());
    this.loop();
  }

  initGL() {
    const gl = this.gl;
    gl.clearColor(0.043, 0.059, 0.090, 1.0);
    gl.enable(gl.DEPTH_TEST);
    gl.depthFunc(gl.LEQUAL);
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
    this.uintExt = gl.getExtension("OES_element_index_uint");

    this.litProg = this.createProgram(LIT_VS, LIT_FS);
    this.locLit = {
      aPos: gl.getAttribLocation(this.litProg, "aPos"),
      aNrm: gl.getAttribLocation(this.litProg, "aNrm"),
      aCol: gl.getAttribLocation(this.litProg, "aCol"),
      aUv: gl.getAttribLocation(this.litProg, "aUv"),
      uMvp: gl.getUniformLocation(this.litProg, "uMvp"),
      uModel: gl.getUniformLocation(this.litProg, "uModel"),
      uLightDir: gl.getUniformLocation(this.litProg, "uLightDir"),
      uAmbient: gl.getUniformLocation(this.litProg, "uAmbient"),
      uUnlit: gl.getUniformLocation(this.litProg, "uUnlit"),
      uHasTex: gl.getUniformLocation(this.litProg, "uHasTex"),
      uTex: gl.getUniformLocation(this.litProg, "uTex"),
      uAlpha: gl.getUniformLocation(this.litProg, "uAlpha")
    };

    this.lineProg = this.createProgram(LINE_VS, LINE_FS);
    this.locLine = {
      aPos: gl.getAttribLocation(this.lineProg, "aPos"),
      aCol: gl.getAttribLocation(this.lineProg, "aCol"),
      uMvp: gl.getUniformLocation(this.lineProg, "uMvp")
    };

    this.sphereGeom = this.buildSphereGeometry();
    this.boneGeom = this.buildBoneGeometry();
    this.axisVbo = gl.createBuffer();
    this.brushVbo = gl.createBuffer();
    this.gridVbo = gl.createBuffer();
    this.gridExtent = -1;
    this.gridY = NaN;
    this.gridCount = 0;
  }

  createProgram(vsSrc, fsSrc) {
    const gl = this.gl;
    const vs = gl.createShader(gl.VERTEX_SHADER);
    gl.shaderSource(vs, vsSrc); gl.compileShader(vs);
    const fs = gl.createShader(gl.FRAGMENT_SHADER);
    gl.shaderSource(fs, fsSrc); gl.compileShader(fs);
    const p = gl.createProgram();
    gl.attachShader(p, vs); gl.attachShader(p, fs); gl.linkProgram(p);
    return p;
  }

  resize() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const rect = this.canvas.getBoundingClientRect();
    const w = Math.max(1, Math.floor(rect.width * dpr));
    const h = Math.max(1, Math.floor(rect.height * dpr));
    if (this.canvas.width !== w || this.canvas.height !== h) {
      this.canvas.width = w;
      this.canvas.height = h;
      this.gl.viewport(0, 0, w, h);
    }
    this.cssWidth = Math.max(1, rect.width);
    this.cssHeight = Math.max(1, rect.height);
  }

  clearPrimBuffers() {
    const gl = this.gl;
    for (const entry of this.primCache.values()) {
      gl.deleteBuffer(entry.vbo);
      gl.deleteBuffer(entry.ibo);
      if (entry.wireIbo) gl.deleteBuffer(entry.wireIbo);
    }
    this.primCache.clear();
  }

  clearTextures() {
    const gl = this.gl;
    for (const entry of this.textureCache.values()) {
      if (entry.glTex) gl.deleteTexture(entry.glTex);
    }
    this.textureCache.clear();
  }

  setDocument(doc, resetCam = true) {
    this.doc = doc;
    this.clearPrimBuffers();
    this.clearTextures();
    this.cachedDocRef = doc;
    this.cachedGeomVersion = doc?.geometryVersion ?? -1;
    this.cachedTexVersion = doc?.texturesVersion ?? -1;
    this.dirty = true;
    if (doc) {
      this.modelRadius = Math.max(0.25, doc.boundingBox.radius);
      if (resetCam) this.resetCamera();
    }
  }

  setSelectedNode(idx) {
    this.setSelectedNodes(idx, idx >= 0 ? new Set([idx]) : new Set());
  }

  setSelectedNodes(primary, indicesSet) {
    this.selectedNodeIndex = primary;
    this.selectedNodeIndices = indicesSet instanceof Set ? new Set(indicesSet) : new Set(indicesSet || []);
    this.dirty = true;
  }

  markDirty() { this.dirty = true; }

  resetCamera() {
    const box = this.doc?.boundingBox || { center: new Vec3(0, 0.9, 0), radius: 1 };
    this.modelRadius = Math.max(0.25, box.radius);
    this.camTarget = box.center.clone();
    this.camDist = Math.max(this.modelRadius * 2.55, 0.8);
    this.camYaw = 28;
    this.camPitch = 16;
  }

  cameraBasis() {
    const yaw = this.camYaw * Math.PI / 180;
    const pitch = this.camPitch * Math.PI / 180;
    const toCam = new Vec3(Math.cos(pitch) * Math.sin(yaw), Math.sin(pitch), Math.cos(pitch) * Math.cos(yaw)).normalized();
    const fwd = toCam.neg();
    const right = fwd.cross(new Vec3(0, 1, 0)).normalized();
    const up = right.cross(fwd).normalized();
    return { right, up, fwd };
  }

  pickJointAt(cssX, cssY, maxDist = 28) {
    if (!this.doc || this.lastWorlds.length !== this.doc.nodes.length) return -1;
    let best = -1, bestD = maxDist;
    for (const n of this.doc.nodes) {
      if (!n.isJoint) continue;
      const p = projectToScreen(this.lastWorlds[n.index].extractTranslation(), this.lastViewProj, this.cssWidth, this.cssHeight);
      if (!p) continue;
      const d = Math.hypot(p.x - cssX, p.y - cssY);
      if (d < bestD) { bestD = d; best = n.index; }
    }
    return best;
  }

  isNearSelected(cssX, cssY, maxDist = 26) {
    if (!this.doc) return false;
    const candidates = this.selectedNodeIndices.size > 0 ? this.selectedNodeIndices : [this.selectedNodeIndex];
    for (const idx of candidates) {
      if (idx < 0 || !this.lastWorlds[idx]) continue;
      const p = projectToScreen(this.lastWorlds[idx].extractTranslation(), this.lastViewProj, this.cssWidth, this.cssHeight);
      if (p && Math.hypot(p.x - cssX, p.y - cssY) <= maxDist) return true;
    }
    return false;
  }

  hitTestMesh(cssX, cssY) {
    if (this.primCache.size === 0) return null;
    const ray = unprojectScreenRay(cssX, cssY, this.cssWidth, this.cssHeight, this.lastViewProj);
    const ox = ray.origin.x, oy = ray.origin.y, oz = ray.origin.z;
    const dx = ray.direction.x, dy = ray.direction.y, dz = ray.direction.z;
    const invDx = Math.abs(dx) > 1e-12 ? 1 / dx : 1e12;
    const invDy = Math.abs(dy) > 1e-12 ? 1 / dy : 1e12;
    const invDz = Math.abs(dz) > 1e-12 ? 1 / dz : 1e12;
    const eps = 1e-6;
    let bestT = Infinity;

    for (const entry of this.primCache.values()) {
      const f = entry.data;
      const idxs = entry.rawIndices;
      if (!f || !idxs) continue;
      const bnd = entry.bounds;
      if (bnd) {
        let t1 = (bnd[0] - ox) * invDx, t2 = (bnd[3] - ox) * invDx;
        let tmin = Math.min(t1, t2), tmax = Math.max(t1, t2);
        t1 = (bnd[1] - oy) * invDy; t2 = (bnd[4] - oy) * invDy;
        tmin = Math.max(tmin, Math.min(t1, t2)); tmax = Math.min(tmax, Math.max(t1, t2));
        t1 = (bnd[2] - oz) * invDz; t2 = (bnd[5] - oz) * invDz;
        tmin = Math.max(tmin, Math.min(t1, t2)); tmax = Math.min(tmax, Math.max(t1, t2));
        if (tmax < 0 || tmin > tmax || tmin > bestT) continue;
      }

      for (let i = 0; i + 2 < idxs.length; i += 3) {
        const a = idxs[i] * 11, b = idxs[i + 1] * 11, c = idxs[i + 2] * 11;
        if (a < 0 || b < 0 || c < 0 || a + 2 >= f.length || b + 2 >= f.length || c + 2 >= f.length) continue;
        const v0x = f[a], v0y = f[a + 1], v0z = f[a + 2];
        const e1x = f[b] - v0x, e1y = f[b + 1] - v0y, e1z = f[b + 2] - v0z;
        const e2x = f[c] - v0x, e2y = f[c + 1] - v0y, e2z = f[c + 2] - v0z;
        const hx = dy * e2z - dz * e2y;
        const hy = dz * e2x - dx * e2z;
        const hz = dx * e2y - dy * e2x;
        const det = e1x * hx + e1y * hy + e1z * hz;
        if (det > -eps && det < eps) continue;
        const invDet = 1 / det;
        const sx = ox - v0x, sy = oy - v0y, sz = oz - v0z;
        const u = invDet * (sx * hx + sy * hy + sz * hz);
        if (u < 0 || u > 1) continue;
        const qx = sy * e1z - sz * e1y;
        const qy = sz * e1x - sx * e1z;
        const qz = sx * e1y - sy * e1x;
        const v = invDet * (dx * qx + dy * qy + dz * qz);
        if (v < 0 || u + v > 1) continue;
        const t = invDet * (e2x * qx + e2y * qy + e2z * qz);
        if (t > eps && t < bestT) bestT = t;
      }
    }
    return bestT < Infinity ? ray.origin.add(ray.direction.scale(bestT)) : null;
  }

  attachInput() {
    let downX = 0, downY = 0, lastX = 0, lastY = 0;
    let dragging = false, moved = false, dragMode = "orbit";
    let pendingJointPick = -1;
    let pinchDist = 0;

    this.canvas.addEventListener("contextmenu", e => e.preventDefault());

    this.canvas.addEventListener("mousedown", e => {
      const rect = this.canvas.getBoundingClientRect();
      const x = e.clientX - rect.left, y = e.clientY - rect.top;
      downX = lastX = x; downY = lastY = y;
      dragging = true; moved = false; pendingJointPick = -1;
      if (e.button === 2 || e.shiftKey || e.button === 1) {
        dragMode = "pan";
      } else if (e.button === 0 && this.isPaintMode) {
        const picked = this.pickJointAt(x, y, 22);
        if (picked >= 0) {
          dragMode = "paint-or-pick";
          pendingJointPick = picked;
        } else {
          const hit = this.hitTestMesh(x, y);
          if (hit) {
            dragMode = "paint";
            this.brushHoverPoint = hit;
            this.callbacks.onPaintStart();
            this.callbacks.onPaintAtWorld(hit);
          } else {
            dragMode = "orbit";
          }
        }
      } else if (e.button === 0 && this.isNearSelected(x, y)) {
        dragMode = "joint";
        this.callbacks.onDirectDragStart();
      } else {
        dragMode = "orbit";
      }
    });

    window.addEventListener("mousemove", e => {
      const rect = this.canvas.getBoundingClientRect();
      const x = e.clientX - rect.left, y = e.clientY - rect.top;
      if (!dragging) {
        if (this.isPaintMode && x >= 0 && y >= 0 && x <= rect.width && y <= rect.height) {
          const now = performance.now();
          if (now - this._lastHoverTime >= 40) {
            this._lastHoverTime = now;
            this.brushHoverPoint = this.hitTestMesh(x, y);
          }
        } else if (this.brushHoverPoint) {
          this.brushHoverPoint = null;
        }
        return;
      }
      const dx = x - lastX, dy = y - lastY;
      if (Math.hypot(x - downX, y - downY) > 4) moved = true;
      if (dragMode === "paint-or-pick" && moved) {
        pendingJointPick = -1;
        const hit = this.hitTestMesh(x, y);
        if (hit) {
          dragMode = "paint";
          this.brushHoverPoint = hit;
          this.callbacks.onPaintStart();
          this.callbacks.onPaintAtWorld(hit);
        } else {
          dragMode = "orbit";
        }
      }
      if (dragMode === "paint") {
        const hit = this.hitTestMesh(x, y);
        if (hit) {
          this.brushHoverPoint = hit;
          this.callbacks.onPaintAtWorld(hit);
        }
      } else if (moved) {
        if (dragMode === "pan") {
          const { right, up } = this.cameraBasis();
          const s = this.camDist * 0.0014;
          this.camTarget = this.camTarget.sub(right.scale(dx * s)).add(up.scale(dy * s));
        } else if (dragMode === "joint") {
          const { right, up } = this.cameraBasis();
          const f = (this.camDist / Math.max(this.cssHeight, 400)) * 1.15;
          const worldDelta = right.scale(dx * f).sub(up.scale(dy * f));
          this.callbacks.onDirectDragDelta(worldDelta, dx, dy);
        } else {
          this.camYaw = (this.camYaw - dx * 0.38) % 360;
          this.camPitch = Math.max(-82, Math.min(82, this.camPitch + dy * 0.35));
        }
      }
      lastX = x; lastY = y;
    });

    window.addEventListener("mouseup", e => {
      if (!dragging) return;
      dragging = false;
      if (dragMode === "paint-or-pick" && !moved && pendingJointPick >= 0) {
        const picked = pendingJointPick;
        pendingJointPick = -1;
        this.callbacks.onJointSelected(picked, false);
        return;
      }
      pendingJointPick = -1;
      if (dragMode === "joint") this.callbacks.onDirectDragEnd();
      if (dragMode === "paint") {
        this.callbacks.onPaintEnd();
        return;
      }
      if (!moved && e.button === 0) {
        const rect = this.canvas.getBoundingClientRect();
        const picked = this.pickJointAt(e.clientX - rect.left, e.clientY - rect.top);
        if (picked >= 0) this.callbacks.onJointSelected(picked, !!(e.ctrlKey || e.metaKey || e.shiftKey));
      }
    });

    this.canvas.addEventListener("wheel", e => {
      e.preventDefault();
      const factor = e.deltaY < 0 ? 1.12 : 0.89;
      this.camDist = Math.max(this.modelRadius * 0.45, Math.min(this.modelRadius * 12, this.camDist / factor));
    }, { passive: false });

    // Touch support
    this.canvas.addEventListener("touchstart", e => {
      if (e.touches.length === 1) {
        const rect = this.canvas.getBoundingClientRect();
        const x = e.touches[0].clientX - rect.left, y = e.touches[0].clientY - rect.top;
        downX = lastX = x; downY = lastY = y;
        moved = false; dragging = true; pendingJointPick = -1;
        if (this.isPaintMode) {
          const picked = this.pickJointAt(x, y, 32);
          if (picked >= 0) {
            dragMode = "paint-or-pick";
            pendingJointPick = picked;
            return;
          }
          const hit = this.hitTestMesh(x, y);
          if (hit) {
            dragMode = "paint";
            this.brushHoverPoint = hit;
            this.callbacks.onPaintStart();
            this.callbacks.onPaintAtWorld(hit);
            return;
          }
        }
        if (this.isNearSelected(x, y, 34)) {
          dragMode = "joint"; this.callbacks.onDirectDragStart();
        } else dragMode = "orbit";
      } else if (e.touches.length === 2) {
        pendingJointPick = -1;
        if (dragMode === "joint") this.callbacks.onDirectDragEnd();
        if (dragMode === "paint") { this.brushHoverPoint = null; this.callbacks.onPaintEnd(); }
        dragMode = "pinch";
        pinchDist = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
      }
    }, { passive: true });

    this.canvas.addEventListener("touchmove", e => {
      if (e.touches.length === 2) {
        e.preventDefault();
        const d = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
        if (pinchDist > 10 && d > 10) {
          this.camDist = Math.max(this.modelRadius * 0.45, Math.min(this.modelRadius * 12, this.camDist / (d / pinchDist)));
        }
        pinchDist = d;
      } else if (e.touches.length === 1 && dragging && dragMode !== "pinch") {
        e.preventDefault();
        const rect = this.canvas.getBoundingClientRect();
        const x = e.touches[0].clientX - rect.left, y = e.touches[0].clientY - rect.top;
        const dx = x - lastX, dy = y - lastY;
        if (Math.hypot(x - downX, y - downY) > 8) moved = true;
        if (dragMode === "paint-or-pick" && moved) {
          pendingJointPick = -1;
          const hit = this.hitTestMesh(x, y);
          if (hit) {
            dragMode = "paint";
            this.brushHoverPoint = hit;
            this.callbacks.onPaintStart();
            this.callbacks.onPaintAtWorld(hit);
          } else {
            dragMode = "orbit";
          }
        }
        if (dragMode === "paint") {
          const hit = this.hitTestMesh(x, y);
          if (hit) {
            this.brushHoverPoint = hit;
            this.callbacks.onPaintAtWorld(hit);
          }
        } else if (moved) {
          if (dragMode === "joint") {
            const { right, up } = this.cameraBasis();
            const f = (this.camDist / Math.max(this.cssHeight, 400)) * 1.15;
            this.callbacks.onDirectDragDelta(right.scale(dx * f).sub(up.scale(dy * f)), dx, dy);
          } else {
            this.camYaw = (this.camYaw - dx * 0.38) % 360;
            this.camPitch = Math.max(-82, Math.min(82, this.camPitch + dy * 0.35));
          }
        }
        lastX = x; lastY = y;
      }
    }, { passive: false });

    this.canvas.addEventListener("touchend", e => {
      if (dragMode === "paint-or-pick" && dragging && !moved && pendingJointPick >= 0) {
        const picked = pendingJointPick;
        pendingJointPick = -1;
        dragging = false;
        this.callbacks.onJointSelected(picked, false);
        return;
      }
      pendingJointPick = -1;
      if (dragMode === "joint") this.callbacks.onDirectDragEnd();
      if (dragMode === "paint") {
        this.brushHoverPoint = null;
        this.callbacks.onPaintEnd();
        dragging = false;
        return;
      }
      if (dragging && !moved && dragMode !== "pinch") {
        const picked = this.pickJointAt(downX, downY, 34);
        if (picked >= 0) this.callbacks.onJointSelected(picked);
      }
      dragging = false;
    });
  }

  loop() {
    try {
      this.render();
      this._lastRenderErr = "";
    } catch (err) {
      const msg = err?.message || String(err);
      if (msg !== this._lastRenderErr) {
        this._lastRenderErr = msg;
        console.error("Viewport3D render error:", err);
      }
    }
    requestAnimationFrame(() => this.loop());
  }

  render() {
    const gl = this.gl;
    this.resize();
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);

    const safeRadius = Number.isFinite(this.modelRadius) && this.modelRadius > 0.01 ? this.modelRadius : 1.0;
    const safeDist = Number.isFinite(this.camDist) && this.camDist > 0.01 ? this.camDist : safeRadius * 2.55;
    const aspect = this.canvas.width / Math.max(1, this.canvas.height);
    const near = Math.max(0.02, safeRadius * 0.03);
    const far = Math.max(100, safeRadius * 40);
    const proj = Mat4.perspective(44, aspect, near, far);

    const yaw = this.camYaw * Math.PI / 180;
    const pitch = this.camPitch * Math.PI / 180;
    const eye = this.camTarget.add(new Vec3(
      Math.cos(pitch) * Math.sin(yaw),
      Math.sin(pitch),
      Math.cos(pitch) * Math.cos(yaw)
    ).scale(safeDist));
    const view = Mat4.lookAt(eye, this.camTarget, new Vec3(0, 1, 0));
    const viewProj = proj.mul(view);
    this.lastViewProj = viewProj;

    if (this.config.showGrid) this.drawGrid(viewProj);
    if (!this.doc) return;

    if (this.doc !== this.cachedDocRef) {
      this.clearPrimBuffers();
      this.clearTextures();
      this.cachedDocRef = this.doc;
      this.cachedGeomVersion = this.doc.geometryVersion ?? 0;
      this.cachedTexVersion = this.doc.texturesVersion ?? 0;
      this.dirty = true;
    } else {
      if ((this.doc.geometryVersion ?? 0) !== this.cachedGeomVersion) {
        this.clearPrimBuffers();
        this.cachedGeomVersion = this.doc.geometryVersion ?? 0;
        this.modelRadius = Math.max(0.25, this.doc.boundingBox?.radius || 1.0);
        this.dirty = true;
      }
      if ((this.doc.texturesVersion ?? 0) !== this.cachedTexVersion) {
        this.clearTextures();
        this.cachedTexVersion = this.doc.texturesVersion ?? 0;
        this.dirty = true;
      }
    }

    const worlds = (this.dirty || this.lastWorlds.length !== this.doc.nodes.length)
      ? computeWorldMatrices(this.doc)
      : this.lastWorlds;
    this.lastWorlds = worlds;

    if (this.config.showMesh) this.renderMeshes(this.doc, worlds, viewProj);
    if (this.config.showSkeleton) {
      if (this.config.xRaySkeleton) gl.clear(gl.DEPTH_BUFFER_BIT);
      this.renderSkeleton(this.doc, worlds, viewProj, eye);
    }
    if (this.isPaintMode) {
      const center = this.brushHoverPoint || (this.selectedNodeIndex >= 0 && worlds[this.selectedNodeIndex]
        ? worlds[this.selectedNodeIndex].extractTranslation() : null);
      if (center) this.renderBrushPreview(center, this.brushRadiusWorld, viewProj);
    }
    this.dirty = false;
  }

  renderBrushPreview(center, radius, viewProj) {
    const gl = this.gl;
    const r = Math.max(0.02, radius);
    const segs = 32;
    const verts = [];
    for (let plane = 0; plane < 3; plane++) {
      for (let i = 0; i < segs; i++) {
        const a0 = (2 * Math.PI * i) / segs;
        const a1 = (2 * Math.PI * ((i + 1) % segs)) / segs;
        const p0 = plane === 0 ? new Vec3(Math.cos(a0) * r, Math.sin(a0) * r, 0)
          : plane === 1 ? new Vec3(Math.cos(a0) * r, 0, Math.sin(a0) * r)
          : new Vec3(0, Math.cos(a0) * r, Math.sin(a0) * r);
        const p1 = plane === 0 ? new Vec3(Math.cos(a1) * r, Math.sin(a1) * r, 0)
          : plane === 1 ? new Vec3(Math.cos(a1) * r, 0, Math.sin(a1) * r)
          : new Vec3(0, Math.cos(a1) * r, Math.sin(a1) * r);
        const q0 = center.add(p0), q1 = center.add(p1);
        verts.push(q0.x, q0.y, q0.z, 0.98, 0.58, 0.24, 0.92, q1.x, q1.y, q1.z, 0.98, 0.58, 0.24, 0.92);
      }
    }
    gl.useProgram(this.lineProg);
    gl.uniformMatrix4fv(this.locLine.uMvp, false, viewProj.m);
    gl.lineWidth(2);
    gl.bindBuffer(gl.ARRAY_BUFFER, this.brushVbo);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(verts), gl.DYNAMIC_DRAW);
    gl.enableVertexAttribArray(this.locLine.aPos);
    gl.vertexAttribPointer(this.locLine.aPos, 3, gl.FLOAT, false, 28, 0);
    gl.enableVertexAttribArray(this.locLine.aCol);
    gl.vertexAttribPointer(this.locLine.aCol, 4, gl.FLOAT, false, 28, 12);
    gl.drawArrays(gl.LINES, 0, verts.length / 7);
  }

  renderMeshes(doc, worlds, viewProj) {
    const gl = this.gl;
    gl.useProgram(this.litProg);
    gl.uniform3f(this.locLit.uLightDir, 0.55, 0.85, 0.65);
    gl.uniform1f(this.locLit.uAmbient, 0.34);
    gl.uniform1i(this.locLit.uUnlit, this.config.weightHeatmap ? 1 : 0);
    gl.uniform1f(this.locLit.uAlpha, 1.0);

    for (const node of doc.nodes) {
      if (node.meshIndex < 0 || !doc.meshes[node.meshIndex]) continue;
      const mesh = doc.meshes[node.meshIndex];
      const skin = node.skinIndex >= 0 ? doc.skins[node.skinIndex] : null;
      const needsSkinEval = this.dirty || mesh.primitives.some(
        p => !this.primCache.has(`${node.index}_${p.meshIndex}_${p.primitiveIndex}`)
      );
      const jointMats = skin && skin.joints.length > 0 && needsSkinEval
        ? skin.joints.map((jNode, j) => (worlds[jNode] || new Mat4()).mul(skin.inverseBindMatrices[j] || new Mat4()))
        : null;
      const selSlot = skin ? skin.joints.indexOf(this.selectedNodeIndex) : -1;
      const model = (skin && skin.joints.length > 0) ? new Mat4() : worlds[node.index];
      const mvp = viewProj.mul(model);

      gl.uniformMatrix4fv(this.locLit.uMvp, false, mvp.m);
      gl.uniformMatrix4fv(this.locLit.uModel, false, model.m);

      for (const prim of mesh.primitives) {
        const key = `${node.index}_${prim.meshIndex}_${prim.primitiveIndex}`;
        const buf = this.getOrUpdatePrim(key, prim, jointMats, selSlot);

        const hasUv = !!(prim.texCoords && prim.baseColorTextureIndex >= 0 && doc.textures?.[prim.baseColorTextureIndex]);
        const glTex = (hasUv && !this.config.weightHeatmap)
          ? this.getOrUploadTexture(doc.textures[prim.baseColorTextureIndex])
          : null;
        if (glTex) {
          gl.activeTexture(gl.TEXTURE0);
          gl.bindTexture(gl.TEXTURE_2D, glTex);
          gl.uniform1i(this.locLit.uTex, 0);
          gl.uniform1i(this.locLit.uHasTex, 1);
        } else {
          gl.uniform1i(this.locLit.uHasTex, 0);
        }

        gl.bindBuffer(gl.ARRAY_BUFFER, buf.vbo);
        const stride = 11 * 4;
        gl.enableVertexAttribArray(this.locLit.aPos);
        gl.vertexAttribPointer(this.locLit.aPos, 3, gl.FLOAT, false, stride, 0);
        gl.enableVertexAttribArray(this.locLit.aNrm);
        gl.vertexAttribPointer(this.locLit.aNrm, 3, gl.FLOAT, false, stride, 12);
        gl.enableVertexAttribArray(this.locLit.aCol);
        gl.vertexAttribPointer(this.locLit.aCol, 3, gl.FLOAT, false, stride, 24);
        if (this.locLit.aUv >= 0) {
          gl.enableVertexAttribArray(this.locLit.aUv);
          gl.vertexAttribPointer(this.locLit.aUv, 2, gl.FLOAT, false, stride, 36);
        }

        gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, buf.ibo);
        if (this.config.wireframe) {
          this.ensureWireIbo(buf);
          gl.enable(gl.POLYGON_OFFSET_FILL);
          gl.polygonOffset(1, 1);
          gl.drawElements(gl.TRIANGLES, buf.idxCount, buf.idxType, 0);
          gl.disable(gl.POLYGON_OFFSET_FILL);

          gl.useProgram(this.lineProg);
          gl.uniformMatrix4fv(this.locLine.uMvp, false, mvp.m);
          gl.enableVertexAttribArray(this.locLine.aPos);
          gl.vertexAttribPointer(this.locLine.aPos, 3, gl.FLOAT, false, stride, 0);
          gl.disableVertexAttribArray(this.locLine.aCol);
          gl.vertexAttrib4f(this.locLine.aCol, 0.22, 0.74, 0.97, 0.65);
          gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, buf.wireIbo);
          gl.drawElements(gl.LINES, buf.wireCount, buf.idxType, 0);
          gl.useProgram(this.litProg);
        } else {
          gl.drawElements(gl.TRIANGLES, buf.idxCount, buf.idxType, 0);
        }
      }
    }
  }

  getOrUploadTexture(tex) {
    const cached = this.textureCache.get(tex.index);
    if (cached) return cached.status === "ready" ? cached.glTex : null;
    if (!tex.bytes || tex.bytes.length === 0) {
      this.textureCache.set(tex.index, { glTex: null, status: "failed" });
      return null;
    }
    const entry = { glTex: null, status: "loading" };
    this.textureCache.set(tex.index, entry);

    const blob = new Blob([tex.bytes], { type: tex.mimeType || "image/png" });
    const url = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      if (this.doc?.textures?.[tex.index] !== tex) return;
      const gl = this.gl;
      const glTex = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, glTex);
      gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
      const isPot = isPowerOfTwo(img.width) && isPowerOfTwo(img.height);
      const wrapMode = (m) => m === 33071 ? gl.CLAMP_TO_EDGE : m === 33648 ? gl.MIRRORED_REPEAT : gl.REPEAT;
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, isPot ? wrapMode(tex.wrapS) : gl.CLAMP_TO_EDGE);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, isPot ? wrapMode(tex.wrapT) : gl.CLAMP_TO_EDGE);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, isPot ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img);
      if (isPot) gl.generateMipmap(gl.TEXTURE_2D);
      entry.glTex = glTex;
      entry.status = "ready";
      this.markDirty();
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      entry.status = "failed";
    };
    img.src = url;
    return null;
  }

  ensureWireIbo(entry) {
    if (entry.wireIbo) return;
    const gl = this.gl;
    const idxs = entry.rawIndices;
    const triCount = Math.floor(entry.idxCount / 3);
    const wireCount = triCount * 6;
    const useUint = entry.idxType === gl.UNSIGNED_INT;
    const wireTyped = useUint ? new Uint32Array(wireCount) : new Uint16Array(wireCount);
    for (let t = 0; t < triCount; t++) {
      const a = useUint ? idxs[t * 3] : Math.min(65535, Math.max(0, idxs[t * 3]));
      const b = useUint ? idxs[t * 3 + 1] : Math.min(65535, Math.max(0, idxs[t * 3 + 1]));
      const c = useUint ? idxs[t * 3 + 2] : Math.min(65535, Math.max(0, idxs[t * 3 + 2]));
      wireTyped[t * 6] = a; wireTyped[t * 6 + 1] = b;
      wireTyped[t * 6 + 2] = b; wireTyped[t * 6 + 3] = c;
      wireTyped[t * 6 + 4] = c; wireTyped[t * 6 + 5] = a;
    }
    const wireIbo = gl.createBuffer();
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, wireIbo);
    gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, wireTyped, gl.STATIC_DRAW);
    entry.wireIbo = wireIbo;
    entry.wireCount = wireCount;
  }

  getOrUpdatePrim(key, prim, jointMats, selSlot) {
    const gl = this.gl;
    let entry = this.primCache.get(key);
    const vc = prim.vertexCount;
    if (!entry) {
      const vbo = gl.createBuffer();
      const ibo = gl.createBuffer();
      let maxIdx = 0;
      for (let i = 0; i < prim.indices.length; i++) if (prim.indices[i] > maxIdx) maxIdx = prim.indices[i];
      const useUint = maxIdx > 65535 && !!this.uintExt;
      const idxCount = prim.indices.length;
      const idxType = useUint ? gl.UNSIGNED_INT : gl.UNSIGNED_SHORT;

      const idxTyped = useUint ? new Uint32Array(idxCount) : new Uint16Array(idxCount);
      for (let i = 0; i < idxCount; i++) idxTyped[i] = useUint ? prim.indices[i] : Math.min(65535, Math.max(0, prim.indices[i]));
      gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ibo);
      gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, idxTyped, gl.STATIC_DRAW);

      entry = {
        vbo,
        ibo,
        wireIbo: null,
        idxCount,
        wireCount: Math.floor(idxCount / 3) * 6,
        idxType,
        data: new Float32Array(vc * 11),
        rawIndices: prim.indices,
        bounds: null
      };
      this.primCache.set(key, entry);
      this.dirty = true;
    }

    if (!this.dirty) return entry;

    const out = entry.data;
    const { positions: pos, normals: nrm, colors: col, texCoords: uv, joints: jts, weights: wts, baseColor: base } = prim;
    const heatmap = this.config.weightHeatmap;
    let minX = Infinity, minY = Infinity, minZ = Infinity;
    let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;

    for (let v = 0; v < vc; v++) {
      const p3 = v * 3;
      const p2 = v * 2;
      const px = pos[p3], py = pos[p3 + 1], pz = pos[p3 + 2];
      const nx = nrm[p3] ?? 0, ny = nrm[p3 + 1] ?? 1, nz = nrm[p3 + 2] ?? 0;
      let ox = px, oy = py, oz = pz, onx = nx, ony = ny, onz = nz;

      if (jointMats && jts && wts) {
        const j4 = v * 4;
        let sx = 0, sy = 0, sz = 0, snx = 0, sny = 0, snz = 0, tw = 0;
        for (let k = 0; k < 4; k++) {
          const w = wts[j4 + k];
          if (w <= 1e-5) continue;
          const mat = jointMats[jts[j4 + k]];
          if (!mat) continue;
          const m = mat.m;
          sx += (m[0] * px + m[4] * py + m[8] * pz + m[12]) * w;
          sy += (m[1] * px + m[5] * py + m[9] * pz + m[13]) * w;
          sz += (m[2] * px + m[6] * py + m[10] * pz + m[14]) * w;
          snx += (m[0] * nx + m[4] * ny + m[8] * nz) * w;
          sny += (m[1] * nx + m[5] * ny + m[9] * nz) * w;
          snz += (m[2] * nx + m[6] * ny + m[10] * nz) * w;
          tw += w;
        }
        if (tw > 1e-4) {
          const unalloc = Math.max(0, 1 - tw);
          ox = sx + px * unalloc; oy = sy + py * unalloc; oz = sz + pz * unalloc;
          snx += nx * unalloc; sny += ny * unalloc; snz += nz * unalloc;
          const nl = Math.hypot(snx, sny, snz);
          if (nl > 1e-5) { onx = snx / nl; ony = sny / nl; onz = snz / nl; }
        }
      }

      if (Number.isFinite(ox) && Number.isFinite(oy) && Number.isFinite(oz)) {
        if (ox < minX) minX = ox; if (ox > maxX) maxX = ox;
        if (oy < minY) minY = oy; if (oy > maxY) maxY = oy;
        if (oz < minZ) minZ = oz; if (oz > maxZ) maxZ = oz;
      }

      let r = (col ? col[p3] : 1) * base[0];
      let g = (col ? col[p3 + 1] : 1) * base[1];
      let b = (col ? col[p3 + 2] : 1) * base[2];

      if (heatmap && selSlot >= 0 && jts && wts) {
        const j4 = v * 4;
        let tw = 0;
        for (let k = 0; k < 4; k++) if (jts[j4 + k] === selSlot) tw += wts[j4 + k];
        const h = heatColor(Math.max(0, Math.min(1, tw)));
        const l = Math.max(0.45, Math.min(1.05, ony * 0.25 + 0.75));
        r = h[0] * l; g = h[1] * l; b = h[2] * l;
      }

      const o = v * 11;
      out[o] = ox; out[o + 1] = oy; out[o + 2] = oz;
      out[o + 3] = onx; out[o + 4] = ony; out[o + 5] = onz;
      out[o + 6] = r; out[o + 7] = g; out[o + 8] = b;
      out[o + 9] = uv ? (uv[p2] ?? 0) : 0;
      out[o + 10] = uv ? (uv[p2 + 1] ?? 0) : 0;
    }

    entry.bounds = Number.isFinite(minX) ? [minX, minY, minZ, maxX, maxY, maxZ] : null;
    gl.bindBuffer(gl.ARRAY_BUFFER, entry.vbo);
    gl.bufferData(gl.ARRAY_BUFFER, out, gl.DYNAMIC_DRAW);
    return entry;
  }

  renderSkeleton(doc, worlds, viewProj, cameraEye) {
    const gl = this.gl;
    const jScale = Math.max(0.20, Math.min(1.80, this.config.jointScale ?? 0.58));
    const jAlpha = Math.max(0.10, Math.min(1.0, this.config.jointAlpha ?? 0.58));
    const bAlpha = Math.max(0.10, Math.min(1.0, jAlpha * 0.92));
    const jRad = Math.max(0.004, Math.min(0.28, this.modelRadius * 0.024 * jScale));

    gl.useProgram(this.litProg);
    gl.uniform3f(this.locLit.uLightDir, 0.4, 0.9, 0.5);
    gl.uniform1f(this.locLit.uAmbient, 0.55);
    gl.uniform1i(this.locLit.uUnlit, 0);
    gl.uniform1i(this.locLit.uHasTex, 0);
    if (this.locLit.aUv >= 0) {
      gl.disableVertexAttribArray(this.locLit.aUv);
      gl.vertexAttrib2f(this.locLit.aUv, 0, 0);
    }

    const transparentPass = jAlpha < 0.99;
    if (transparentPass) gl.depthMask(false);
    gl.uniform1f(this.locLit.uAlpha, bAlpha);

    for (const node of doc.nodes) {
      if (!node.isJoint) continue;
      const pIdx = node.parentIndex;
      if (pIdx < 0 || !doc.nodes[pIdx]?.isJoint) continue;
      const start = worlds[pIdx].extractTranslation();
      const end = worlds[node.index].extractTranslation();
      const diff = end.sub(start);
      const len = diff.length();
      if (len < 1e-4) continue;
      const dir = diff.scale(1 / len);
      const up = new Vec3(0, 1, 0);
      const dot = Math.max(-1, Math.min(1, up.dot(dir)));
      const rot = dot > 0.9999 ? new Quat() : dot < -0.9999 ? Quat.fromAxisAngle(new Vec3(1, 0, 0), 180)
        : Quat.fromAxisAngle(up.cross(dir).normalized(), Math.acos(dot) * 180 / Math.PI);
      const bw = Math.max(jRad * 0.45, Math.min(jRad * 1.4, len * 0.13));
      const model = Mat4.trs(start, rot, new Vec3(bw, len, bw));
      const mvp = viewProj.mul(model);
      gl.uniformMatrix4fv(this.locLit.uMvp, false, mvp.m);
      gl.uniformMatrix4fv(this.locLit.uModel, false, model.m);
      const isPrimaryBone = node.index === this.selectedNodeIndex || pIdx === this.selectedNodeIndex;
      const isMultiBone = this.selectedNodeIndices.has(node.index) || this.selectedNodeIndices.has(pIdx);
      const boneColor = isPrimaryBone ? [0.98, 0.58, 0.24] : isMultiBone ? [0.20, 0.92, 0.68] : [0.22, 0.74, 0.97];
      this.drawGeom(this.boneGeom, boneColor);
    }

    gl.uniform1f(this.locLit.uAlpha, jAlpha);
    const jointsToDraw = doc.nodes.filter(n => n.isJoint);
    if (transparentPass && cameraEye) {
      jointsToDraw.sort((a, b) => {
        const da = worlds[a.index].extractTranslation().sub(cameraEye).lengthSq();
        const db = worlds[b.index].extractTranslation().sub(cameraEye).lengthSq();
        return db - da;
      });
    }

    for (const node of jointsToDraw) {
      const pos = worlds[node.index].extractTranslation();
      const isPrimary = node.index === this.selectedNodeIndex;
      const isMulti = !isPrimary && this.selectedNodeIndices.has(node.index);
      const r = isPrimary ? jRad * 1.45 : isMulti ? jRad * 1.30 : jRad;
      const model = Mat4.trs(pos, new Quat(), new Vec3(r, r, r));
      const mvp = viewProj.mul(model);
      gl.uniformMatrix4fv(this.locLit.uMvp, false, mvp.m);
      gl.uniformMatrix4fv(this.locLit.uModel, false, model.m);
      const col = isPrimary ? [1.0, 0.60, 0.20] : isMulti ? [0.20, 0.92, 0.68] : [0.73, 0.90, 0.99];
      this.drawGeom(this.sphereGeom, col);
    }

    if (transparentPass) gl.depthMask(true);
    gl.uniform1f(this.locLit.uAlpha, 1.0);

    if (this.selectedNodeIndex >= 0 && worlds[this.selectedNodeIndex]) {
      const w = worlds[this.selectedNodeIndex];
      const o = w.extractTranslation();
      const { r } = w.decomposeTRS();
      const al = Math.max(jRad * 5.2, this.modelRadius * 0.08);
      const xe = o.add(r.rotate(new Vec3(al, 0, 0)));
      const ye = o.add(r.rotate(new Vec3(0, al, 0)));
      const ze = o.add(r.rotate(new Vec3(0, 0, al)));
      const verts = new Float32Array([
        o.x, o.y, o.z, 0.96, 0.26, 0.26, 1, xe.x, xe.y, xe.z, 0.96, 0.26, 0.26, 1,
        o.x, o.y, o.z, 0.22, 0.85, 0.42, 1, ye.x, ye.y, ye.z, 0.22, 0.85, 0.42, 1,
        o.x, o.y, o.z, 0.28, 0.56, 0.98, 1, ze.x, ze.y, ze.z, 0.28, 0.56, 0.98, 1
      ]);
      gl.useProgram(this.lineProg);
      gl.uniformMatrix4fv(this.locLine.uMvp, false, viewProj.m);
      gl.lineWidth(3);
      gl.bindBuffer(gl.ARRAY_BUFFER, this.axisVbo);
      gl.bufferData(gl.ARRAY_BUFFER, verts, gl.DYNAMIC_DRAW);
      gl.enableVertexAttribArray(this.locLine.aPos);
      gl.vertexAttribPointer(this.locLine.aPos, 3, gl.FLOAT, false, 28, 0);
      gl.enableVertexAttribArray(this.locLine.aCol);
      gl.vertexAttribPointer(this.locLine.aCol, 4, gl.FLOAT, false, 28, 12);
      gl.drawArrays(gl.LINES, 0, 6);
    }
  }

  drawGeom(geom, rgb) {
    const gl = this.gl;
    gl.bindBuffer(gl.ARRAY_BUFFER, geom.vbo);
    gl.enableVertexAttribArray(this.locLit.aPos);
    gl.vertexAttribPointer(this.locLit.aPos, 3, gl.FLOAT, false, 24, 0);
    gl.enableVertexAttribArray(this.locLit.aNrm);
    gl.vertexAttribPointer(this.locLit.aNrm, 3, gl.FLOAT, false, 24, 12);
    gl.disableVertexAttribArray(this.locLit.aCol);
    gl.vertexAttrib3f(this.locLit.aCol, rgb[0], rgb[1], rgb[2]);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, geom.ibo);
    gl.drawElements(gl.TRIANGLES, geom.count, gl.UNSIGNED_SHORT, 0);
  }

  drawGrid(viewProj) {
    const gl = this.gl;
    const ext = Math.max(1.5, Math.min(40, this.modelRadius * 2.2));
    const y = (this.doc?.boundingBox?.min?.y ?? 0) - 0.005;
    if (Math.abs(ext - this.gridExtent) > 0.2 || Number.isNaN(this.gridY) || Math.abs(y - this.gridY) > 0.002) {
      this.gridExtent = ext;
      this.gridY = y;
      const step = ext / 6;
      const lines = [];
      const push = (x, py, z, r, g, b, a) => lines.push(x, py, z, r, g, b, a);
      for (let i = -6; i <= 6; i++) {
        const c = i * step;
        if (i === 0) {
          push(-ext, y, 0, 0.85, 0.28, 0.28, 0.55); push(ext, y, 0, 0.85, 0.28, 0.28, 0.55);
          push(0, y, -ext, 0.24, 0.42, 0.72, 0.40); push(0, y, ext, 0.22, 0.74, 0.98, 0.90);
        } else {
          push(-ext, y, c, 0.28, 0.35, 0.46, 0.35); push(ext, y, c, 0.28, 0.35, 0.46, 0.35);
          push(c, y, -ext, 0.28, 0.35, 0.46, 0.35); push(c, y, ext, 0.28, 0.35, 0.46, 0.35);
        }
      }
      // Bright cyan/blue "+Z Frente" chevron arrow at +Z edge (Three.js / glTF forward)
      const tipZ = ext + step * 0.55;
      const wingZ = ext - step * 0.35;
      const wingX = step * 0.50;
      push(0, y, ext, 0.22, 0.82, 1.0, 0.98); push(0, y, tipZ, 0.22, 0.82, 1.0, 0.98);
      push(0, y, tipZ, 0.22, 0.82, 1.0, 0.98); push(-wingX, y, wingZ, 0.22, 0.82, 1.0, 0.98);
      push(0, y, tipZ, 0.22, 0.82, 1.0, 0.98); push(wingX, y, wingZ, 0.22, 0.82, 1.0, 0.98);

      this.gridCount = lines.length / 7;
      gl.bindBuffer(gl.ARRAY_BUFFER, this.gridVbo);
      gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(lines), gl.STATIC_DRAW);
    }
    gl.useProgram(this.lineProg);
    gl.uniformMatrix4fv(this.locLine.uMvp, false, viewProj.m);
    gl.lineWidth(1);
    gl.bindBuffer(gl.ARRAY_BUFFER, this.gridVbo);
    gl.enableVertexAttribArray(this.locLine.aPos);
    gl.vertexAttribPointer(this.locLine.aPos, 3, gl.FLOAT, false, 28, 0);
    gl.enableVertexAttribArray(this.locLine.aCol);
    gl.vertexAttribPointer(this.locLine.aCol, 4, gl.FLOAT, false, 28, 12);
    gl.drawArrays(gl.LINES, 0, this.gridCount);
  }

  buildSphereGeometry() {
    const gl = this.gl, stacks = 10, slices = 14, verts = [], idx = [];
    for (let i = 0; i <= stacks; i++) {
      const phi = (i / stacks) * Math.PI;
      for (let j = 0; j <= slices; j++) {
        const th = (j / slices) * 2 * Math.PI;
        const x = Math.cos(th) * Math.sin(phi), y = Math.cos(phi), z = Math.sin(th) * Math.sin(phi);
        verts.push(x, y, z, x, y, z);
      }
    }
    const ring = slices + 1;
    for (let i = 0; i < stacks; i++) {
      for (let j = 0; j < slices; j++) {
        const a = i * ring + j, b = (i + 1) * ring + j, c = b + 1, d = a + 1;
        idx.push(a, b, d, d, b, c);
      }
    }
    const vbo = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, vbo); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(verts), gl.STATIC_DRAW);
    const ibo = gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ibo); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(idx), gl.STATIC_DRAW);
    return { vbo, ibo, count: idx.length };
  }

  buildBoneGeometry() {
    const gl = this.gl, my = 0.22;
    const pts = [new Vec3(0,0,0), new Vec3(0.5,my,0.5), new Vec3(-0.5,my,0.5), new Vec3(-0.5,my,-0.5), new Vec3(0.5,my,-0.5), new Vec3(0,1,0)];
    const tris = [[0,2,1],[0,3,2],[0,4,3],[0,1,4],[5,1,2],[5,2,3],[5,3,4],[5,4,1]];
    const verts = [], idx = [];
    let c = 0;
    for (const [i0, i1, i2] of tris) {
      const p0 = pts[i0], p1 = pts[i1], p2 = pts[i2];
      const n = p1.sub(p0).cross(p2.sub(p0)).normalized();
      for (const p of [p0, p1, p2]) { verts.push(p.x, p.y, p.z, n.x, n.y, n.z); idx.push(c++); }
    }
    const vbo = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, vbo); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(verts), gl.STATIC_DRAW);
    const ibo = gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ibo); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(idx), gl.STATIC_DRAW);
    return { vbo, ibo, count: idx.length };
  }
}

function heatColor(w) {
  if (w <= 0.001) return [0.16, 0.21, 0.30];
  if (w < 0.25) { const t = w / 0.25; return [0.16 + 0.06 * t, 0.21 + 0.45 * t, 0.30 + 0.65 * t]; }
  if (w < 0.5) { const t = (w - 0.25) / 0.25; return [0.22 * (1 - t) + 0.20 * t, 0.66 + 0.20 * t, 0.95 * (1 - t) + 0.50 * t]; }
  if (w < 0.75) { const t = (w - 0.5) / 0.25; return [0.20 + 0.76 * t, 0.86 - 0.20 * t, 0.50 * (1 - t) + 0.12 * t]; }
  const t = (w - 0.75) / 0.25; return [0.96, 0.66 * (1 - t) + 0.22 * t, 0.12 + 0.10 * t];
}

function isPowerOfTwo(v) {
  return v > 0 && (v & (v - 1)) === 0;
}
