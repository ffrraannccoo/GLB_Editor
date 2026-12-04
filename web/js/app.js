import { Quat, Vec3, Mat4 } from "./math3d.js";
import {
  SAMPLE_MODELS,
  SKELETON_TEMPLATES,
  addChildJoint,
  applyMultiPivotShift,
  applyPivotEdit,
  centerModelOnFloor,
  clearAllWeights,
  clearNodeWeights,
  computeWorldMatrices,
  createAutoSkeleton,
  defaultChildJointName,
  deleteJoint,
  estimatedDataBytes,
  exportGlbBytes,
  generateSampleGlbBuffer,
  insertTemplateSkeleton,
  invertModelFaces,
  mirrorModelX,
  mirrorModelZ,
  paintWeightsInSphere,
  parseGlb,
  recomputeAllAutoWeights,
  rotateModel180Y,
  rotateModelX,
  rotateModelY,
  scaleModel,
  simplifyDocument
} from "./glb-engine.js";
import { Viewport3D } from "./viewport3d.js";

const state = {
  doc: null,
  selectedNodeIndex: -1,
  selectedNodeIndices: new Set(),
  multiSelectMode: false,
  editMode: "ROTATE_POSE",
  brushAction: "ADD",
  brushRadiusRatio: 0.22,
  brushStrength: 0.75,
  simplifyRatio: 0.50,
  scaleFactor: 1.00,
  maxTextureSize: 0,
  undoStack: [],
  redoStack: [],
  pendingDragSnap: null,
  unsaved: false,
  playingAnim: false,
  activeAnimIndex: 0,
  animRaf: 0,
  animTime: 0,
  deferredPrompt: null
};

const $ = (id) => document.getElementById(id);

function getBrushRadiusWorld() {
  return Math.max(0.03, (state.doc?.boundingBox?.radius || 1.0) * state.brushRadiusRatio);
}

function getEffectiveSelectedSet(doc = state.doc) {
  const s = new Set();
  if (!doc) return s;
  for (const idx of state.selectedNodeIndices) {
    if (doc.nodes[idx]) s.add(idx);
  }
  if (s.size === 0 && doc.nodes[state.selectedNodeIndex]) s.add(state.selectedNodeIndex);
  return s;
}

function getTopMostSelectedNodes(doc, selectedSet) {
  const list = [];
  for (const idx of selectedSet) {
    const n = doc.nodes[idx];
    if (n && !selectedSet.has(n.parentIndex)) list.push(idx);
  }
  return list;
}

const viewport = new Viewport3D($("glCanvas"), {
  onJointSelected: (idx, additive = false) => selectJoint(idx, additive),
  onDirectDragStart: () => {
    if (state.doc && !state.pendingDragSnap) state.pendingDragSnap = snapshotDoc(state.doc);
  },
  onDirectDragDelta: (worldDelta, dx, dy) => {
    if (!state.doc) return;
    const selected = getEffectiveSelectedSet(state.doc);
    if (selected.size === 0) return;
    const topMost = selected.size <= 1 ? [...selected] : getTopMostSelectedNodes(state.doc, selected);
    if (state.editMode === "ROTATE_POSE") {
      const dq = Quat.fromEulerDeg(dy * 0.45, dx * 0.45, 0);
      for (const tIdx of topMost) {
        const tn = state.doc.nodes[tIdx];
        tn.rotation = tn.rotation.mul(dq).normalized();
      }
    } else if (state.editMode === "MOVE_POSE") {
      const worlds = computeWorldMatrices(state.doc);
      for (const tIdx of topMost) {
        const tn = state.doc.nodes[tIdx];
        const pw = tn.parentIndex >= 0 ? worlds[tn.parentIndex] : new Mat4();
        const { r } = pw.decomposeTRS();
        tn.translation = tn.translation.add(r.conjugate().rotate(worldDelta));
      }
    } else if (state.editMode === "EDIT_PIVOT") {
      if (selected.size <= 1) {
        const idx = [...selected][0];
        const tn = state.doc.nodes[idx];
        const worlds = computeWorldMatrices(state.doc);
        const pw = tn.parentIndex >= 0 ? worlds[tn.parentIndex] : new Mat4();
        const { r } = pw.decomposeTRS();
        applyPivotEdit(state.doc, idx, tn.translation.add(r.conjugate().rotate(worldDelta)));
      } else {
        applyMultiPivotShift(state.doc, selected, worldDelta);
      }
    }
    state.unsaved = true;
    viewport.markDirty();
    refreshInspectorOnly();
  },
  onDirectDragEnd: () => commitPendingDrag(),
  onPaintStart: () => {
    if (state.doc && !state.pendingDragSnap) state.pendingDragSnap = snapshotDoc(state.doc);
  },
  onPaintAtWorld: (worldPt) => {
    if (!state.doc || state.selectedNodeIndex < 0) return;
    const count = paintWeightsInSphere(
      state.doc,
      state.selectedNodeIndex,
      worldPt,
      getBrushRadiusWorld(),
      state.brushStrength,
      state.brushAction,
      state.brushAction === "SET_FULL"
    );
    if (count > 0) {
      state.unsaved = true;
      viewport.markDirty();
      updateUndoButtons();
    }
  },
  onPaintEnd: () => commitPendingDrag()
});

function snapshotDoc(doc, includeGeometry = !!(doc.geometryModified || doc.texturesModified)) {
  return {
    nodes: doc.nodes.map(n => ({
      ...n,
      children: [...n.children],
      translation: n.translation.clone(),
      rotation: n.rotation.clone(),
      scale: n.scale.clone(),
      restTranslation: n.restTranslation.clone(),
      restRotation: n.restRotation.clone(),
      restScale: n.restScale.clone()
    })),
    skins: doc.skins.map(s => ({
      ...s,
      joints: [...s.joints],
      inverseBindMatrices: s.inverseBindMatrices.map(m => m.clone())
    })),
    sceneRoots: [...doc.sceneRoots],
    autoRigAdded: !!doc.autoRigAdded,
    weightsModified: !!doc.weightsModified,
    geometryModified: !!doc.geometryModified,
    texturesModified: !!doc.texturesModified,
    quantizeAttributes: !!doc.quantizeAttributes,
    hasGeometry: includeGeometry,
    boundingBox: doc.boundingBox ? {
      min: doc.boundingBox.min.clone(),
      max: doc.boundingBox.max.clone(),
      center: doc.boundingBox.center.clone(),
      size: doc.boundingBox.size.clone(),
      radius: doc.boundingBox.radius
    } : null,
    primWeights: doc.meshes.map(m =>
      m.primitives.map(p => ({
        vertexCount: p.vertexCount,
        joints: p.joints ? new Int32Array(p.joints) : null,
        weights: p.weights ? new Float32Array(p.weights) : null,
        positions: includeGeometry && p.positions ? new Float32Array(p.positions) : null,
        normals: includeGeometry && p.normals ? new Float32Array(p.normals) : null,
        colors: includeGeometry && p.colors ? new Float32Array(p.colors) : null,
        texCoords: includeGeometry && p.texCoords ? new Float32Array(p.texCoords) : null,
        indices: includeGeometry && p.indices ? new Int32Array(p.indices) : null
      }))
    ),
    texturesSnap: includeGeometry ? (doc.textures || []).map(t => ({
      index: t.index,
      bytes: t.bytes ? new Uint8Array(t.bytes) : new Uint8Array(0),
      mimeType: t.mimeType
    })) : null,
    animationsSnap: includeGeometry ? (doc.animations || []).map(a => ({
      name: a.name,
      duration: a.duration,
      channels: a.channels.map(ch => ({
        targetNode: ch.targetNode,
        path: ch.path,
        interpolation: ch.interpolation,
        times: new Float32Array(ch.times),
        values: new Float32Array(ch.values)
      }))
    })) : null
  };
}

function restoreSnap(doc, snap) {
  doc.nodes = snap.nodes.map(n => ({
    ...n,
    children: [...n.children],
    translation: n.translation.clone(),
    rotation: n.rotation.clone(),
    scale: n.scale.clone(),
    restTranslation: n.restTranslation.clone(),
    restRotation: n.restRotation.clone(),
    restScale: n.restScale.clone()
  }));
  doc.skins = snap.skins.map(s => ({ ...s, joints: [...s.joints], inverseBindMatrices: s.inverseBindMatrices.map(m => m.clone()) }));
  doc.sceneRoots = [...snap.sceneRoots];
  doc.autoRigAdded = !!snap.autoRigAdded;
  doc.weightsModified = !!snap.weightsModified;
  doc.geometryModified = !!snap.geometryModified;
  doc.texturesModified = !!snap.texturesModified;
  doc.quantizeAttributes = !!snap.quantizeAttributes;
  let geomRestored = false;
  if (snap.primWeights) {
    doc.meshes.forEach((m, mi) => {
      const pm = snap.primWeights[mi];
      if (!pm) return;
      m.primitives.forEach((p, pi) => {
        const pw = pm[pi];
        if (!pw) return;
        p.joints = pw.joints ? new Int32Array(pw.joints) : null;
        p.weights = pw.weights ? new Float32Array(pw.weights) : null;
        if (pw.vertexCount > 0) p.vertexCount = pw.vertexCount;
        if (pw.positions) { p.positions = new Float32Array(pw.positions); geomRestored = true; }
        if (pw.normals) { p.normals = new Float32Array(pw.normals); geomRestored = true; }
        if (pw.colors) { p.colors = new Float32Array(pw.colors); geomRestored = true; }
        if (pw.texCoords) { p.texCoords = new Float32Array(pw.texCoords); geomRestored = true; }
        if (pw.indices) { p.indices = new Int32Array(pw.indices); geomRestored = true; }
      });
    });
  }
  let texRestored = false;
  if (snap.texturesSnap && Array.isArray(doc.textures)) {
    for (const ts of snap.texturesSnap) {
      const t = doc.textures[ts.index];
      if (t) {
        t.bytes = new Uint8Array(ts.bytes);
        t.mimeType = ts.mimeType;
        texRestored = true;
      }
    }
  }
  if (snap.animationsSnap) {
    doc.animations = snap.animationsSnap.map(a => ({
      name: a.name,
      duration: a.duration,
      channels: a.channels.map(ch => ({
        targetNode: ch.targetNode,
        path: ch.path,
        interpolation: ch.interpolation,
        times: new Float32Array(ch.times),
        values: new Float32Array(ch.values)
      }))
    }));
  }
  if (snap.boundingBox) {
    doc.boundingBox = {
      min: snap.boundingBox.min.clone(),
      max: snap.boundingBox.max.clone(),
      center: snap.boundingBox.center.clone(),
      size: snap.boundingBox.size.clone(),
      radius: snap.boundingBox.radius
    };
  }
  if (geomRestored) {
    doc.geometryVersion = (doc.geometryVersion || 0) + 1;
  }
  if (texRestored) {
    doc.texturesVersion = (doc.texturesVersion || 0) + 1;
  }
}

function pushUndo(includeGeometry = !!(state.doc?.geometryModified || state.doc?.texturesModified)) {
  if (!state.doc) return;
  if (state.undoStack.length >= 40) state.undoStack.shift();
  state.undoStack.push(snapshotDoc(state.doc, includeGeometry));
  state.redoStack = [];
  updateUndoButtons();
}

function commitPendingDrag() {
  if (!state.pendingDragSnap) return;
  if (state.undoStack.length >= 40) state.undoStack.shift();
  state.undoStack.push(state.pendingDragSnap);
  state.pendingDragSnap = null;
  state.redoStack = [];
  updateUndoButtons();
}

function updateUndoButtons() {
  $("btnUndo").disabled = state.undoStack.length === 0;
  $("btnRedo").disabled = state.redoStack.length === 0;
  $("unsavedDot").classList.toggle("hidden", !state.unsaved);
}

function loadDocument(doc, msg) {
  stopAnim();
  state.doc = doc;
  state.undoStack = [];
  state.redoStack = [];
  state.unsaved = false;
  state.activeAnimIndex = 0;
  state.animTime = 0;
  const firstJoint = doc.skins[0]?.joints[0] ?? doc.nodes.find(n => n.isJoint)?.index ?? doc.nodes[0]?.index ?? -1;
  state.selectedNodeIndex = firstJoint;
  state.selectedNodeIndices = firstJoint >= 0 ? new Set([firstJoint]) : new Set();
  state.multiSelectMode = false;
  viewport.setDocument(doc, true);
  viewport.setSelectedNodes(firstJoint, state.selectedNodeIndices);
  viewport.isPaintMode = state.editMode === "PAINT_WEIGHTS";
  viewport.brushRadiusWorld = getBrushRadiusWorld();
  viewport.brushHoverPoint = null;
  $("fileNameLabel").textContent = doc.sourceName;
  renderAllUI();
  if (msg) showToast(msg);
}

function loadSample(id) {
  const meta = SAMPLE_MODELS.find(s => s.id === id) || SAMPLE_MODELS[0];
  const buf = generateSampleGlbBuffer(id);
  const doc = parseGlb(buf, meta.fileName);
  loadDocument(doc, `Cargado: ${meta.name}`);
}

async function openFileObject(file) {
  showBusyOverlay("Cargando modelo GLB...", file.name || "Leyendo archivo...", 20);
  await new Promise(r => requestAnimationFrame(() => setTimeout(r, 0)));
  try {
    const buf = await file.arrayBuffer();
    $("busyBarFill").style.width = "55%";
    $("busyDetail").textContent = "Analizando malla, huesos y texturas...";
    await new Promise(r => setTimeout(r, 0));
    const doc = parseGlb(buf, file.name);
    $("busyBarFill").style.width = "85%";
    $("busyDetail").textContent = "Preparando visor 3D...";
    await new Promise(r => setTimeout(r, 0));
    loadDocument(doc, `Abierto: ${file.name}`);
  } catch (err) {
    console.error("Error al abrir GLB:", err);
    showToast(err?.message || "No se pudo leer el archivo GLB");
  } finally {
    hideBusyOverlay();
  }
}

function selectJoint(idx, additive = false) {
  if (!state.doc || !state.doc.nodes[idx]) return;
  if ((state.multiSelectMode || additive) && state.editMode !== "PAINT_WEIGHTS") {
    if (additive && !state.multiSelectMode) state.multiSelectMode = true;
    const nextSet = new Set(state.selectedNodeIndices);
    let nextPrimary = idx;
    if (nextSet.has(idx)) {
      if (nextSet.size > 1) {
        nextSet.delete(idx);
        nextPrimary = state.selectedNodeIndex === idx ? [...nextSet][0] : (nextSet.has(state.selectedNodeIndex) ? state.selectedNodeIndex : [...nextSet][0]);
      }
    } else {
      nextSet.add(idx);
      nextPrimary = idx;
    }
    state.selectedNodeIndex = nextPrimary;
    state.selectedNodeIndices = nextSet;
  } else {
    state.multiSelectMode = false;
    state.selectedNodeIndex = idx;
    state.selectedNodeIndices = new Set([idx]);
  }
  viewport.setSelectedNodes(state.selectedNodeIndex, state.selectedNodeIndices);
  renderAllUI();
}

function selectAdjacentJoint(delta) {
  if (!state.doc) return;
  const joints = state.doc.nodes.filter(n => n.isJoint);
  if (joints.length === 0) return;
  const curPos = joints.findIndex(j => j.index === state.selectedNodeIndex);
  const nextPos = curPos < 0 ? 0 : (((curPos + delta) % joints.length) + joints.length) % joints.length;
  selectJoint(joints[nextPos].index, false);
}

function handleClearSelectedNodeWeights() {
  if (!state.doc || state.selectedNodeIndex < 0 || !state.doc.skins?.length) return;
  const node = state.doc.nodes[state.selectedNodeIndex];
  if (!node) return;
  pushUndo();
  const count = clearNodeWeights(state.doc, node.index);
  if (count > 0) {
    state.unsaved = true;
    viewport.markDirty();
    updateUndoButtons();
    showToast(`Peso blanqueado en "${node.name}" (${count} vértices)`);
  } else {
    state.undoStack.pop();
    updateUndoButtons();
    showToast(`"${node.name}" no tenía peso asignado`);
  }
}

function handleClearAllSkeletonWeights() {
  if (!state.doc || !state.doc.skins?.length) return;
  pushUndo();
  const count = clearAllWeights(state.doc);
  if (count > 0) {
    state.unsaved = true;
    viewport.markDirty();
    updateUndoButtons();
    showToast("Todos los pesos eliminados (0%) • Listo para pintar desde cero");
  } else {
    state.undoStack.pop();
    updateUndoButtons();
    showToast("La malla ya está en 0% de peso");
  }
}

function toggleMultiSelectMode() {
  state.multiSelectMode = !state.multiSelectMode;
  if (state.multiSelectMode) {
    if (state.selectedNodeIndices.size === 0 && state.selectedNodeIndex >= 0) {
      state.selectedNodeIndices = new Set([state.selectedNodeIndex]);
    }
  } else {
    state.selectedNodeIndices = state.selectedNodeIndex >= 0 ? new Set([state.selectedNodeIndex]) : new Set();
  }
  viewport.setSelectedNodes(state.selectedNodeIndex, state.selectedNodeIndices);
  renderAllUI();
}

function selectWholeSkeleton() {
  if (!state.doc) return;
  const allJoints = new Set(state.doc.nodes.filter(n => n.isJoint).map(n => n.index));
  if (allJoints.size === 0) return;
  let primary = [...allJoints].find(idx => !allJoints.has(state.doc.nodes[idx].parentIndex));
  if (primary === undefined) primary = [...allJoints][0];
  state.multiSelectMode = allJoints.size > 1;
  state.selectedNodeIndex = primary;
  state.selectedNodeIndices = allJoints;
  viewport.setSelectedNodes(primary, allJoints);
  renderAllUI();
  showToast(`Esqueleto completo seleccionado (${allJoints.size} huesos)`);
}

function selectJointBranch(rootIdx = state.selectedNodeIndex) {
  if (!state.doc || !state.doc.nodes[rootIdx]) return;
  const branch = new Set();
  const dfs = (i) => {
    if (!state.doc.nodes[i] || branch.has(i)) return;
    branch.add(i);
    for (const c of state.doc.nodes[i].children) dfs(c);
  };
  dfs(rootIdx);
  state.multiSelectMode = branch.size > 1;
  state.selectedNodeIndex = rootIdx;
  state.selectedNodeIndices = branch;
  viewport.setSelectedNodes(rootIdx, branch);
  renderAllUI();
  showToast(`Rama seleccionada (${branch.size} nodos)`);
}

function clearMultiSelection() {
  state.multiSelectMode = false;
  state.selectedNodeIndices = state.selectedNodeIndex >= 0 ? new Set([state.selectedNodeIndex]) : new Set();
  viewport.setSelectedNodes(state.selectedNodeIndex, state.selectedNodeIndices);
  renderAllUI();
}

function renderAllUI() {
  renderTree();
  refreshInspectorOnly();
  renderStats();
  updateUndoButtons();
}

function renderTree() {
  const container = $("skeletonTree");
  container.innerHTML = "";
  const doc = state.doc;
  if (!doc) return;
  const jointCount = doc.skins.reduce((a, s) => a + s.joints.length, 0) || doc.nodes.filter(n => n.isJoint).length;
  $("jointCountBadge").textContent = `${jointCount} huesos`;

  const multiBtn = $("btnMultiSelect");
  if (multiBtn) {
    multiBtn.classList.toggle("active", state.multiSelectMode);
    multiBtn.textContent = state.selectedNodeIndices.size > 1 ? `Multi (${state.selectedNodeIndices.size})` : "Multi";
  }

  const visited = new Set();
  const rows = [];
  function visit(idx, depth) {
    if (visited.has(idx) || !doc.nodes[idx]) return;
    visited.add(idx);
    rows.push({ node: doc.nodes[idx], depth: Math.min(8, depth) });
    for (const c of doc.nodes[idx].children) visit(c, depth + 1);
  }
  doc.sceneRoots.forEach(r => visit(r, 0));
  doc.nodes.forEach((n, i) => { if (!visited.has(i)) visit(i, 0); });

  const frag = document.createDocumentFragment();
  for (const { node, depth } of rows) {
    const isPrimary = node.index === state.selectedNodeIndex;
    const isMulti = !isPrimary && state.selectedNodeIndices.has(node.index);
    const el = document.createElement("div");
    el.className = "tree-item" + (isPrimary ? " selected" : isMulti ? " multi-selected" : "");
    el.style.paddingLeft = `${10 + depth * 13}px`;

    const left = document.createElement("div");
    left.className = "tree-left";
    const dot = document.createElement("span");
    dot.className = "tree-dot";
    if (!node.isJoint && !isPrimary && !isMulti) dot.style.background = "#64748b";
    const name = document.createElement("span");
    name.className = "tree-name";
    name.textContent = node.name;
    left.append(dot, name);
    el.appendChild(left);

    if (node.isJoint) {
      const addBtn = document.createElement("button");
      addBtn.className = "tree-add";
      addBtn.textContent = "+";
      addBtn.title = "Añadir hueso hijo";
      addBtn.onclick = (e) => {
        e.stopPropagation();
        openAddJointModal(node.index);
      };
      el.appendChild(addBtn);
    }

    el.onclick = (e) => selectJoint(node.index, !!(e.ctrlKey || e.metaKey || e.shiftKey));
    frag.appendChild(el);
  }
  container.appendChild(frag);
}

function refreshInspectorOnly() {
  const doc = state.doc;
  if (!doc) return;
  $("noSkinCard").classList.toggle("hidden", doc.skins.length > 0);
  const node = doc.nodes[state.selectedNodeIndex];
  if (!node) {
    $("hudSelectedLabel").textContent = "Sin selección";
    $("selJointName").textContent = "—";
    $("slidersContainer").innerHTML = "";
    return;
  }

  const modeLabel =
    state.editMode === "ROTATE_POSE" ? "Rotar Pose"
    : state.editMode === "MOVE_POSE" ? "Mover Pose"
    : state.editMode === "EDIT_PIVOT" ? "Editar Pivote"
    : "Pintar Pesos";
  const multiCnt = state.selectedNodeIndices.size;
  $("hudSelectedLabel").textContent = multiCnt > 1 ? `${multiCnt} huesos • ${modeLabel}` : `${node.name} • ${modeLabel}`;
  $("selJointName").textContent = multiCnt > 1 ? `${node.name} (+${multiCnt - 1})` : node.name;
  const pName = node.parentIndex >= 0 ? doc.nodes[node.parentIndex]?.name : null;
  const slot = doc.skins[0]?.joints.indexOf(node.index) ?? -1;
  $("selJointMeta").textContent = `${pName ? `Padre: ${pName}` : "Raíz"}${slot >= 0 ? ` • #${slot}` : ""}`;
  $("btnDeleteJoint").classList.toggle("hidden", !node.isJoint);
  $("btnJointClearMulti").classList.toggle("hidden", multiCnt <= 1 && !state.multiSelectMode);
  $("btnJointWholeSkel").classList.toggle("mint", multiCnt <= 1);
  $("weightClearQuickRow").classList.toggle("hidden", doc.skins.length === 0);
  $("btnClearNodeWeightsQuick").disabled = slot < 0;
  $("pivotHint").classList.toggle("hidden", state.editMode !== "EDIT_PIVOT");
  $("hudBottomHint").textContent = state.editMode === "PAINT_WEIGHTS"
    ? "Arrastra en malla: pintar • Clic en esfera: cambiar hueso • Fuera: orbitar • Rueda: zoom"
    : "Clic izq: orbitar • Clic der / Shift: mover • Rueda: zoom • Clic en esfera: seleccionar hueso • Arrastrar esfera: editar";

  const worlds = computeWorldMatrices(doc);
  const wp = worlds[node.index].extractTranslation();
  $("worldReadout").textContent = `Mundo XYZ: (${wp.x.toFixed(3)}, ${wp.y.toFixed(3)}, ${wp.z.toFixed(3)})`;

  renderSliders(node);
}

function renderSliders(node) {
  const container = $("slidersContainer");
  container.innerHTML = "";

  if (state.editMode === "PAINT_WEIGHTS") {
    renderBrushControls(container, node);
    return;
  }

  if (state.editMode === "ROTATE_POSE") {
    const euler = node.rotation.toEulerDeg();
    const axes = [
      { key: "x", badge: "X", name: "Inclinación (Pitch)", val: euler.x, color: "#ef4444" },
      { key: "y", badge: "Y", name: "Giro (Yaw)", val: euler.y, color: "#22c55e" },
      { key: "z", badge: "Z", name: "Alabeo (Roll)", val: euler.z, color: "#3b82f6" }
    ];
    axes.forEach(ax => {
      container.appendChild(makeAxisControl(ax.badge, ax.name, ax.val, -180, 180, 1, 5, "°", ax.color, (nv) => {
        const cur = node.rotation.toEulerDeg();
        const nx = ax.key === "x" ? nv : cur.x;
        const ny = ax.key === "y" ? nv : cur.y;
        const nz = ax.key === "z" ? nv : cur.z;
        const newPrimRot = Quat.fromEulerDeg(nx, ny, nz);
        const selected = getEffectiveSelectedSet(state.doc);
        if (selected.size <= 1) {
          node.rotation = newPrimRot;
        } else {
          const worlds = computeWorldMatrices(state.doc);
          const pWorldRot = node.parentIndex >= 0 && worlds[node.parentIndex]
            ? worlds[node.parentIndex].decomposeTRS().r : new Quat(0, 0, 0, 1);
          const oldWorldRot = pWorldRot.mul(node.rotation);
          const newWorldRot = pWorldRot.mul(newPrimRot);
          const deltaWorld = newWorldRot.mul(oldWorldRot.conjugate()).normalized();
          for (const topIdx of getTopMostSelectedNodes(state.doc, selected)) {
            const top = state.doc.nodes[topIdx];
            const topParentRot = top.parentIndex >= 0 && worlds[top.parentIndex]
              ? worlds[top.parentIndex].decomposeTRS().r : new Quat(0, 0, 0, 1);
            const localDelta = topParentRot.conjugate().mul(deltaWorld).mul(topParentRot);
            top.rotation = localDelta.mul(top.rotation).normalized();
          }
        }
        state.unsaved = true;
        viewport.markDirty();
        const wp = computeWorldMatrices(state.doc)[node.index].extractTranslation();
        $("worldReadout").textContent = `Mundo XYZ: (${wp.x.toFixed(3)}, ${wp.y.toFixed(3)}, ${wp.z.toFixed(3)})`;
      }));
    });
  } else {
    const t = node.translation;
    const span = Math.max(0.8, (state.doc?.boundingBox?.radius || 1) * 1.2);
    const step = Math.max(0.01, span * 0.03);
    const axes = [
      { key: "x", badge: "X", name: state.editMode === "EDIT_PIVOT" ? "Pivote X" : "Posición X", val: t.x, color: "#ef4444" },
      { key: "y", badge: "Y", name: state.editMode === "EDIT_PIVOT" ? "Pivote Y" : "Posición Y", val: t.y, color: "#22c55e" },
      { key: "z", badge: "Z", name: state.editMode === "EDIT_PIVOT" ? "Pivote Z" : "Posición Z", val: t.z, color: "#3b82f6" }
    ];
    axes.forEach(ax => {
      const min = Math.max(-span * 3, ax.val - span);
      const max = Math.min(span * 3, ax.val + span);
      container.appendChild(makeAxisControl(ax.badge, ax.name, ax.val, min, max, 0.005, step, "m", ax.color, (nv) => {
        const cur = node.translation;
        const np = new Vec3(
          ax.key === "x" ? nv : cur.x,
          ax.key === "y" ? nv : cur.y,
          ax.key === "z" ? nv : cur.z
        );
        const selected = getEffectiveSelectedSet(state.doc);
        if (selected.size <= 1) {
          if (state.editMode === "EDIT_PIVOT") applyPivotEdit(state.doc, node.index, np);
          else node.translation = np;
        } else {
          const worlds = computeWorldMatrices(state.doc);
          const pRot = node.parentIndex >= 0 && worlds[node.parentIndex]
            ? worlds[node.parentIndex].decomposeTRS().r : new Quat(0, 0, 0, 1);
          const worldDelta = pRot.rotate(np.sub(cur));
          if (state.editMode === "EDIT_PIVOT") {
            applyMultiPivotShift(state.doc, selected, worldDelta);
          } else {
            for (const topIdx of getTopMostSelectedNodes(state.doc, selected)) {
              const top = state.doc.nodes[topIdx];
              const topParentRot = top.parentIndex >= 0 && worlds[top.parentIndex]
                ? worlds[top.parentIndex].decomposeTRS().r : new Quat(0, 0, 0, 1);
              top.translation = top.translation.add(topParentRot.conjugate().rotate(worldDelta));
            }
          }
        }
        state.unsaved = true;
        viewport.markDirty();
        const wp = computeWorldMatrices(state.doc)[node.index].extractTranslation();
        $("worldReadout").textContent = `Mundo XYZ: (${wp.x.toFixed(3)}, ${wp.y.toFixed(3)}, ${wp.z.toFixed(3)})`;
      }));
    });
  }
}

function renderBrushControls(container, node) {
  // Inline bone selector so user can switch joints without exiting weight paint mode
  const allJoints = state.doc ? state.doc.nodes.filter(n => n.isJoint) : [];
  if (allJoints.length > 0) {
    const bar = document.createElement("div");
    bar.className = "paint-joint-bar";
    const top = document.createElement("div");
    top.className = "paint-joint-top";
    const lbl = document.createElement("span");
    lbl.textContent = "Hueso a pintar (o clic en esfera 3D)";
    const cnt = document.createElement("span");
    cnt.textContent = `${allJoints.length} huesos`;
    top.append(lbl, cnt);

    const ctrls = document.createElement("div");
    ctrls.className = "paint-joint-controls";
    const prevBtn = document.createElement("button");
    prevBtn.className = "step-btn";
    prevBtn.textContent = "◀";
    prevBtn.title = "Hueso anterior";
    prevBtn.onclick = () => selectAdjacentJoint(-1);

    const sel = document.createElement("select");
    sel.className = "paint-joint-select";
    for (const j of allJoints) {
      const opt = document.createElement("option");
      opt.value = String(j.index);
      opt.textContent = j.name;
      if (j.index === node.index) opt.selected = true;
      sel.appendChild(opt);
    }
    sel.onchange = () => selectJoint(parseInt(sel.value, 10), false);

    const nextBtn = document.createElement("button");
    nextBtn.className = "step-btn";
    nextBtn.textContent = "▶";
    nextBtn.title = "Siguiente hueso";
    nextBtn.onclick = () => selectAdjacentJoint(1);

    ctrls.append(prevBtn, sel, nextBtn);
    bar.append(top, ctrls);
    container.appendChild(bar);
  }

  const hint = document.createElement("div");
  hint.className = "callout";
  hint.style.cssText = "background:rgba(248,113,113,0.10);border:1px solid rgba(248,113,113,0.35);color:var(--text);";
  hint.textContent = "Arrastra sobre la malla 3D para pintar la influencia (rojo = 100%, azul = 0%). Toca cualquier esfera para cambiar de hueso sin salir.";
  container.appendChild(hint);

  const actionsRow = document.createElement("div");
  actionsRow.className = "brush-actions";
  [
    { id: "ADD", label: "+ Pintar" },
    { id: "SUBTRACT", label: "− Borrar" },
    { id: "SET_FULL", label: "100% Fijo" }
  ].forEach(act => {
    const b = document.createElement("button");
    b.className = "brush-act-btn" + (state.brushAction === act.id ? " active" : "");
    b.textContent = act.label;
    b.onclick = () => {
      state.brushAction = act.id;
      renderSliders(node);
    };
    actionsRow.appendChild(b);
  });
  container.appendChild(actionsRow);

  // Brush radius slider
  const radCard = document.createElement("div");
  radCard.className = "axis-card";
  const radTop = document.createElement("div");
  radTop.className = "axis-top";
  const radLbl = document.createElement("span");
  radLbl.textContent = "Radio del pincel / esfera";
  radLbl.style.color = "var(--text-sec)";
  const radVal = document.createElement("span");
  radVal.className = "axis-val";
  radVal.style.color = "var(--amber)";
  radVal.textContent = `${getBrushRadiusWorld().toFixed(2)} m`;
  radTop.append(radLbl, radVal);

  const radSlider = document.createElement("input");
  radSlider.type = "range";
  radSlider.className = "axis-slider";
  radSlider.min = "0.05";
  radSlider.max = "0.70";
  radSlider.step = "0.01";
  radSlider.value = String(state.brushRadiusRatio);
  radSlider.style.accentColor = "#fb923c";
  radSlider.addEventListener("input", () => {
    state.brushRadiusRatio = parseFloat(radSlider.value);
    const rw = getBrushRadiusWorld();
    radVal.textContent = `${rw.toFixed(2)} m`;
    viewport.brushRadiusWorld = rw;
    viewport.markDirty();
  });
  radCard.append(radTop, radSlider);
  container.appendChild(radCard);

  // Brush strength slider
  const strCard = document.createElement("div");
  strCard.className = "axis-card";
  const strTop = document.createElement("div");
  strTop.className = "axis-top";
  const strLbl = document.createElement("span");
  strLbl.textContent = "Intensidad";
  strLbl.style.color = "var(--text-sec)";
  const strVal = document.createElement("span");
  strVal.className = "axis-val";
  strVal.style.color = "var(--cyan)";
  strVal.textContent = `${Math.round(state.brushStrength * 100)}%`;
  strTop.append(strLbl, strVal);

  const strSlider = document.createElement("input");
  strSlider.type = "range";
  strSlider.className = "axis-slider";
  strSlider.min = "0.10";
  strSlider.max = "1.00";
  strSlider.step = "0.02";
  strSlider.value = String(state.brushStrength);
  strSlider.style.accentColor = "#38bdf8";
  strSlider.addEventListener("input", () => {
    state.brushStrength = parseFloat(strSlider.value);
    strVal.textContent = `${Math.round(state.brushStrength * 100)}%`;
  });
  strCard.append(strTop, strSlider);
  container.appendChild(strCard);

  if (state.doc && state.doc.skins.length > 0) {
    const qRow = document.createElement("div");
    qRow.className = "brush-quick-row";

    const btnSphere = document.createElement("button");
    btnSphere.className = "btn-primary";
    btnSphere.textContent = "Aplicar al radio";
    btnSphere.title = "Pinta el volumen alrededor del pivote actual";
    btnSphere.onclick = () => {
      if (!state.doc) return;
      pushUndo();
      const worlds = computeWorldMatrices(state.doc);
      const pivotWorld = worlds[node.index].extractTranslation();
      const rigid = state.brushAction === "SET_FULL";
      const count = paintWeightsInSphere(
        state.doc,
        node.index,
        pivotWorld,
        getBrushRadiusWorld(),
        rigid ? 1.0 : state.brushStrength,
        state.brushAction,
        rigid
      );
      if (count > 0) {
        state.unsaved = true;
        viewport.markDirty();
        updateUndoButtons();
        showToast(`Pesos aplicados a ${count} vértices`);
      } else {
        state.undoStack.pop();
        updateUndoButtons();
        showToast("Sin vértices en el radio; aumenta el tamaño del pincel");
      }
    };

    const btnAuto = document.createElement("button");
    btnAuto.className = "btn-secondary";
    btnAuto.textContent = "Auto-pesar";
    btnAuto.title = "Recalcula suavemente todos los pesos según la distancia actual a los huesos";
    btnAuto.onclick = () => {
      if (!state.doc) return;
      pushUndo();
      const updated = recomputeAllAutoWeights(state.doc);
      if (updated > 0) {
        state.unsaved = true;
        viewport.markDirty();
        updateUndoButtons();
        showToast("Pesos recalculados automáticamente");
      } else {
        state.undoStack.pop();
        updateUndoButtons();
      }
    };

    qRow.append(btnSphere, btnAuto);
    container.appendChild(qRow);

    const clearRow = document.createElement("div");
    clearRow.className = "brush-quick-row";

    const btnClearNode = document.createElement("button");
    btnClearNode.className = "btn-danger-outline";
    btnClearNode.textContent = "Blanquear nodo";
    btnClearNode.title = "Poner a 0% la influencia de este hueso";
    btnClearNode.disabled = (state.doc.skins[0]?.joints.indexOf(node.index) ?? -1) < 0;
    btnClearNode.onclick = handleClearSelectedNodeWeights;

    const btnClearAll = document.createElement("button");
    btnClearAll.className = "btn-danger-outline";
    btnClearAll.textContent = "Vaciar todo (0%)";
    btnClearAll.title = "Eliminar todo el peso del esqueleto sobre la malla para empezar de cero";
    btnClearAll.onclick = handleClearAllSkeletonWeights;

    clearRow.append(btnClearNode, btnClearAll);
    container.appendChild(clearRow);
  }
}

function makeAxisControl(badge, title, value, min, max, sliderStep, btnStep, suffix, color, onChange) {
  const card = document.createElement("div");
  card.className = "axis-card";

  const top = document.createElement("div");
  top.className = "axis-top";
  const left = document.createElement("div");
  left.className = "axis-left";
  const b = document.createElement("span");
  b.className = "axis-badge";
  b.textContent = badge;
  b.style.background = `${color}33`;
  b.style.color = color;
  const lbl = document.createElement("span");
  lbl.textContent = title;
  left.append(b, lbl);

  const valSpan = document.createElement("span");
  valSpan.className = "axis-val";
  const fmt = (v) => suffix === "°" ? `${v >= 0 ? "+" : ""}${v.toFixed(1)}°` : `${v >= 0 ? "+" : ""}${v.toFixed(3)} m`;
  valSpan.textContent = fmt(value);
  top.append(left, valSpan);

  const ctrl = document.createElement("div");
  ctrl.className = "axis-controls";
  const minus = document.createElement("button");
  minus.className = "step-btn";
  minus.textContent = "−";
  const slider = document.createElement("input");
  slider.type = "range";
  slider.className = "axis-slider";
  slider.min = min; slider.max = max; slider.step = sliderStep;
  slider.value = Math.max(min, Math.min(max, value));
  slider.style.accentColor = color;
  const plus = document.createElement("button");
  plus.className = "step-btn";
  plus.textContent = "+";

  slider.addEventListener("pointerdown", () => {
    if (state.doc && !state.pendingDragSnap) state.pendingDragSnap = snapshotDoc(state.doc);
  });
  slider.addEventListener("input", () => {
    const nv = parseFloat(slider.value);
    valSpan.textContent = fmt(nv);
    onChange(nv);
    updateUndoButtons();
  });
  slider.addEventListener("change", () => commitPendingDrag());

  minus.onclick = () => {
    pushUndo();
    const nv = Math.max(min, parseFloat(slider.value) - btnStep);
    slider.value = nv;
    valSpan.textContent = fmt(nv);
    onChange(nv);
    updateUndoButtons();
  };
  plus.onclick = () => {
    pushUndo();
    const nv = Math.min(max, parseFloat(slider.value) + btnStep);
    slider.value = nv;
    valSpan.textContent = fmt(nv);
    onChange(nv);
    updateUndoButtons();
  };

  ctrl.append(minus, slider, plus);
  card.append(top, ctrl);
  return card;
}

function formatCompactBytes(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function updateSimplifyPreview() {
  const doc = state.doc;
  const pct = Math.round(state.simplifyRatio * 100);
  $("simplifyPctLabel").textContent = pct >= 100 ? "100% (compactar)" : `${pct}% detalle`;
  const verts = doc ? doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + p.vertexCount, 0), 0) : 0;
  const tris = doc ? doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + Math.floor(p.indices.length / 3), 0), 0) : 0;
  const estTris = tris > 0 ? Math.max(4, Math.round(tris * state.simplifyRatio)) : 0;
  const estVerts = verts > 0 ? Math.max(4, Math.round(verts * state.simplifyRatio)) : 0;
  $("simplifyEstimate").textContent = state.simplifyRatio >= 0.995
    ? "Sin diezmado: solo optimización de vértices/atributos/texturas"
    : `Meta estimada: ~${estTris} triángulos • ~${estVerts} vértices`;
  $("btnSimplifyModel").textContent = state.simplifyRatio >= 0.995 ? "Optimizar Tamaño GLB" : "Simplificar Modelo";
  document.querySelectorAll("[data-simplify-ratio]").forEach(btn => {
    const r = parseFloat(btn.dataset.simplifyRatio);
    btn.classList.toggle("active", Math.abs(r - state.simplifyRatio) < 0.03);
  });
}

function renderStats() {
  const doc = state.doc;
  if (!doc) return;
  const verts = doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + p.vertexCount, 0), 0);
  const tris = doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + Math.floor(p.indices.length / 3), 0), 0);
  const joints = doc.skins.reduce((a, s) => a + s.joints.length, 0) || doc.nodes.filter(n => n.isJoint).length;
  $("statVerts").textContent = verts;
  $("statTris").textContent = tris;
  $("statJoints").textContent = joints;
  $("statMeshes").textContent = doc.meshes.length;
  const texCount = doc.textures?.length ?? 0;
  $("statTextures").textContent = texCount;
  $("statSize").textContent = formatCompactBytes(estimatedDataBytes(doc));
  const sz = doc.boundingBox?.size || { x: 0, y: 0, z: 0 };
  if ($("statDims")) {
    $("statDims").textContent = `Dimensiones: ${sz.x.toFixed(2)} × ${sz.y.toFixed(2)} × ${sz.z.toFixed(2)} m (An × Al × Pr)`;
  }
  if ($("targetHeightInput") && document.activeElement !== $("targetHeightInput") && sz.y > 0.001) {
    $("targetHeightInput").value = sz.y.toFixed(2);
  }
  updateScalePreview();
  $("texResizeGroup").classList.toggle("hidden", texCount === 0);
  $("optJpegTexWrap").classList.toggle("hidden", texCount === 0);
  $("optStripColorWrap").classList.toggle("hidden", texCount === 0);
  updateSimplifyPreview();

  const anims = doc.animations || [];
  const hasAnim = anims.length > 0;
  $("animCard").classList.toggle("hidden", !hasAnim);
  if (hasAnim) {
    const safeIdx = Math.max(0, Math.min(anims.length - 1, state.activeAnimIndex || 0));
    state.activeAnimIndex = safeIdx;
    const activeAnim = anims[safeIdx];
    $("animCountBadge").textContent = `${anims.length} ${anims.length === 1 ? "clip" : "clips"}`;
    $("animName").textContent = activeAnim.name;
    $("animDuration").textContent = `Duración: ${activeAnim.duration.toFixed(2)} s`;
    $("btnToggleAnim").textContent = state.playingAnim ? "Pausar" : "Reproducir";
    const grid = $("animClipsGrid");
    grid.innerHTML = "";
    anims.forEach((a, idx) => {
      const btn = document.createElement("button");
      btn.className = `anim-clip-btn${idx === safeIdx ? " active" : ""}`;
      btn.textContent = a.name;
      btn.title = `${a.name} (${a.duration.toFixed(2)} s)`;
      btn.onclick = () => {
        if (idx === state.activeAnimIndex && state.playingAnim) {
          stopAnim();
        } else {
          selectAnimation(idx, true);
        }
      };
      grid.appendChild(btn);
    });
  }
}

function exportCurrentGlb() {
  if (!state.doc) return;
  const bytes = exportGlbBytes(state.doc);
  const blob = new Blob([bytes], { type: "model/gltf-binary" });
  const url = URL.createObjectURL(blob);
  const base = state.doc.sourceName.replace(/\.(glb|gltf)$/i, "") || "modelo";
  const a = document.createElement("a");
  a.href = url;
  a.download = `${base}_editado.glb`;
  a.click();
  URL.revokeObjectURL(url);
  state.unsaved = false;
  updateUndoButtons();
  showToast(`GLB exportado (${(bytes.length / 1024).toFixed(1)} KB)`);
}

function openModal(title, contentEl, buttons) {
  $("modalTitle").textContent = title;
  const c = $("modalContent"); c.innerHTML = ""; c.appendChild(contentEl);
  const a = $("modalActions"); a.innerHTML = "";
  buttons.forEach(b => {
    const btn = document.createElement("button");
    btn.className = b.primary ? "btn-primary" : "btn-secondary";
    btn.textContent = b.label;
    btn.onclick = () => { if (b.onClick) b.onClick(); closeModal(); };
    a.appendChild(btn);
  });
  $("modalBackdrop").classList.remove("hidden");
}
function closeModal() { $("modalBackdrop").classList.add("hidden"); }

function openSamplesModal() {
  const wrap = document.createElement("div");
  const p = document.createElement("p");
  p.style.cssText = "margin:0 0 8px 0;color:#94a3b8;font-size:13px;";
  p.textContent = "Elige un modelo articulado de prueba o abre un archivo .glb desde tu PC:";
  wrap.appendChild(p);
  for (const s of SAMPLE_MODELS) {
    const b = document.createElement("button");
    b.className = "sample-item";
    b.innerHTML = `<strong>${s.name}</strong><div style="font-size:12px;color:#94a3b8;margin-top:3px">${s.subtitle}</div>`;
    b.onclick = () => { loadSample(s.id); closeModal(); };
    wrap.appendChild(b);
  }
  openModal("Modelos 3D (.GLB)", wrap, [{ label: "Cerrar" }]);
}

function openSkeletonTemplateModal() {
  if (!state.doc) return;
  const wrap = document.createElement("div");
  const p = document.createElement("p");
  p.style.cssText = "margin:0 0 8px 0;color:#94a3b8;font-size:13px;";
  p.textContent = "Se ajustará automáticamente a las dimensiones y proporción de tu modelo, calculando pesos suaves iniciales:";
  wrap.appendChild(p);

  if (state.doc.skins && state.doc.skins.length > 0) {
    const warn = document.createElement("div");
    warn.className = "callout callout-amber";
    warn.style.marginBottom = "8px";
    warn.textContent = "El modelo actual ya tiene esqueleto: al aplicar una plantilla se reemplazará el rig anterior (puedes revertir con Deshacer).";
    wrap.appendChild(warn);
  }

  for (const tpl of SKELETON_TEMPLATES) {
    const b = document.createElement("button");
    b.className = "sample-item";
    b.innerHTML = `<strong style="color:var(--cyan)">${tpl.name}</strong><div style="font-size:12px;color:#94a3b8;margin-top:3px">${tpl.subtitle}</div>`;
    b.onclick = () => {
      stopAnim();
      pushUndo(true);
      const first = insertTemplateSkeleton(state.doc, tpl.id);
      if (first >= 0) {
        state.unsaved = true;
        state.activeAnimIndex = 0;
        state.animTime = 0;
        state.multiSelectMode = false;
        state.selectedNodeIndex = first;
        state.selectedNodeIndices = new Set([first]);
        viewport.setSelectedNodes(first, state.selectedNodeIndices);
        viewport.markDirty();
        renderAllUI();
        const animCount = state.doc.animations?.length || 0;
        showToast(`Plantilla "${tpl.name}" (${state.doc.skins[0]?.joints.length || 0} huesos • ${animCount} anims) ajustada al modelo`);
      } else {
        state.undoStack.pop();
        updateUndoButtons();
        showToast("El modelo no tiene mallas para asociar el esqueleto.");
      }
      closeModal();
    };
    wrap.appendChild(b);
  }
  openModal("Insertar esqueleto de plantilla", wrap, [{ label: "Cerrar" }]);
}

function openRenameModal() {
  const node = state.doc?.nodes[state.selectedNodeIndex];
  if (!node) return;
  const inp = document.createElement("input");
  inp.className = "modal-input";
  inp.value = node.name;
  openModal("Renombrar articulación", inp, [
    { label: "Cancelar" },
    {
      label: "Guardar",
      primary: true,
      onClick: () => {
        const clean = inp.value.trim();
        if (clean) {
          pushUndo();
          node.name = clean;
          state.unsaved = true;
          renderAllUI();
        }
      }
    }
  ]);
  setTimeout(() => inp.focus(), 50);
}

function openAddJointModal(parentIdx) {
  const parent = state.doc?.nodes[parentIdx];
  if (!parent) return;
  const inp = document.createElement("input");
  inp.className = "modal-input";
  inp.value = defaultChildJointName(state.doc, parentIdx);
  openModal(`Añadir hijo a "${parent.name}"`, inp, [
    { label: "Cancelar" },
    {
      label: "Crear hueso",
      primary: true,
      onClick: () => {
        pushUndo();
        const newIdx = addChildJoint(state.doc, parentIdx, inp.value);
        if (newIdx >= 0) {
          state.unsaved = true;
          state.multiSelectMode = false;
          state.selectedNodeIndex = newIdx;
          state.selectedNodeIndices = new Set([newIdx]);
          viewport.setSelectedNodes(newIdx, state.selectedNodeIndices);
          viewport.markDirty();
          renderAllUI();
        }
      }
    }
  ]);
  setTimeout(() => { inp.focus(); inp.select(); }, 50);
}

function stopAnim() {
  state.playingAnim = false;
  cancelAnimationFrame(state.animRaf);
  $("btnToggleAnim").textContent = "Reproducir";
}

function selectAnimation(idx, autoPlay = true) {
  if (!state.doc?.animations?.length) return;
  stopAnim();
  const safeIdx = Math.max(0, Math.min(state.doc.animations.length - 1, idx));
  state.activeAnimIndex = safeIdx;
  state.animTime = 0;
  state.doc.nodes.forEach(n => {
    n.translation = n.restTranslation.clone();
    n.rotation = n.restRotation.clone();
    n.scale = n.restScale.clone();
  });
  viewport.markDirty();
  renderAllUI();
  if (autoPlay) toggleAnim();
}

function toggleAnim() {
  if (state.playingAnim) { stopAnim(); return; }
  const anims = state.doc?.animations;
  if (!anims || anims.length === 0) return;
  const safeIdx = Math.max(0, Math.min(anims.length - 1, state.activeAnimIndex || 0));
  state.activeAnimIndex = safeIdx;
  const anim = anims[safeIdx];
  if (!anim) return;
  state.playingAnim = true;
  $("btnToggleAnim").textContent = "Pausar";
  let last = performance.now();
  const step = (now) => {
    if (!state.playingAnim || !state.doc) return;
    const dt = Math.min(0.05, (now - last) / 1000);
    last = now;
    state.animTime = (state.animTime + dt) % Math.max(0.1, anim.duration);
    for (const ch of anim.channels) {
      const n = state.doc.nodes[ch.targetNode];
      if (!n || !ch.times || ch.times.length === 0) continue;
      let i0 = 0;
      for (let i = 0; i < ch.times.length - 1; i++) if (state.animTime >= ch.times[i]) i0 = i;
      const i1 = Math.min(ch.times.length - 1, i0 + 1);
      const t0 = ch.times[i0], t1 = ch.times[i1];
      const a = t1 > t0 ? Math.max(0, Math.min(1, (state.animTime - t0) / (t1 - t0))) : 0;
      if (ch.path === "translation") {
        n.translation = new Vec3(ch.values[i0*3], ch.values[i0*3+1], ch.values[i0*3+2])
          .lerp(new Vec3(ch.values[i1*3], ch.values[i1*3+1], ch.values[i1*3+2]), a);
      } else if (ch.path === "rotation") {
        n.rotation = new Quat(ch.values[i0*4], ch.values[i0*4+1], ch.values[i0*4+2], ch.values[i0*4+3])
          .slerp(new Quat(ch.values[i1*4], ch.values[i1*4+1], ch.values[i1*4+2], ch.values[i1*4+3]), a);
      } else if (ch.path === "scale") {
        n.scale = new Vec3(ch.values[i0*3], ch.values[i0*3+1], ch.values[i0*3+2])
          .lerp(new Vec3(ch.values[i1*3], ch.values[i1*3+1], ch.values[i1*3+2]), a);
      }
    }
    viewport.markDirty();
    refreshInspectorOnly();
    state.animRaf = requestAnimationFrame(step);
  };
  state.animRaf = requestAnimationFrame(step);
}

let toastTimer = 0;
function showToast(msg) {
  const t = $("toast");
  t.textContent = msg;
  t.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.add("hidden"), 2800);
}

// Wire buttons
$("btnSamples").onclick = openSamplesModal;
$("btnOpenFile").onclick = () => $("fileInput").click();
$("fileInput").onchange = (e) => { if (e.target.files?.[0]) openFileObject(e.target.files[0]); e.target.value = ""; };
$("btnExportGlb").onclick = exportCurrentGlb;
$("btnPanelExport").onclick = exportCurrentGlb;

$("btnUndo").onclick = () => {
  if (!state.doc || state.undoStack.length === 0) return;
  const prev = state.undoStack.pop();
  state.redoStack.push(snapshotDoc(state.doc, !!(prev.hasGeometry || state.doc.geometryModified || state.doc.texturesModified)));
  restoreSnap(state.doc, prev);
  state.unsaved = true;
  viewport.markDirty();
  renderAllUI();
};
$("btnRedo").onclick = () => {
  if (!state.doc || state.redoStack.length === 0) return;
  const next = state.redoStack.pop();
  state.undoStack.push(snapshotDoc(state.doc, !!(next.hasGeometry || state.doc.geometryModified || state.doc.texturesModified)));
  restoreSnap(state.doc, next);
  state.unsaved = true;
  viewport.markDirty();
  renderAllUI();
};

$("tabBtnJoint").onclick = () => {
  $("tabBtnJoint").classList.add("active"); $("tabBtnModel").classList.remove("active");
  $("tabJoint").classList.remove("hidden"); $("tabModel").classList.add("hidden");
};
$("tabBtnModel").onclick = () => {
  $("tabBtnModel").classList.add("active"); $("tabBtnJoint").classList.remove("active");
  $("tabModel").classList.remove("hidden"); $("tabJoint").classList.add("hidden");
};

document.querySelectorAll(".mode-btn").forEach(btn => {
  btn.onclick = () => {
    state.editMode = btn.dataset.mode;
    document.querySelectorAll(".mode-btn").forEach(b => b.classList.toggle("active", b === btn));
    const paintMode = state.editMode === "PAINT_WEIGHTS";
    viewport.isPaintMode = paintMode;
    viewport.brushRadiusWorld = getBrushRadiusWorld();
    viewport.brushHoverPoint = null;
    if (paintMode) {
      viewport.config.weightHeatmap = true;
      $("togWeights").classList.add("active");
    }
    viewport.markDirty();
    refreshInspectorOnly();
  };
});

$("btnMultiSelect").onclick = toggleMultiSelectMode;
$("btnSelectAllJoints").onclick = selectWholeSkeleton;
$("btnSelectBranch").onclick = () => selectJointBranch();
$("btnJointWholeSkel").onclick = selectWholeSkeleton;
$("btnJointBranch").onclick = () => selectJointBranch();
$("btnJointClearMulti").onclick = clearMultiSelection;
$("btnClearNodeWeightsQuick").onclick = handleClearSelectedNodeWeights;
$("btnClearAllWeightsQuick").onclick = handleClearAllSkeletonWeights;

$("btnRenameJoint").onclick = openRenameModal;
$("btnAddChild").onclick = () => { if (state.selectedNodeIndex >= 0) openAddJointModal(state.selectedNodeIndex); };
$("btnResetJoint").onclick = () => {
  const targets = getEffectiveSelectedSet(state.doc);
  if (!state.doc || targets.size === 0) return;
  pushUndo();
  for (const idx of targets) {
    const n = state.doc.nodes[idx];
    if (!n) continue;
    n.translation = n.restTranslation.clone();
    n.rotation = n.restRotation.clone();
    n.scale = n.restScale.clone();
  }
  state.unsaved = true;
  viewport.markDirty();
  renderAllUI();
  showToast(targets.size > 1 ? `${targets.size} articulaciones restauradas` : "Articulación restaurada");
};
$("btnDeleteJoint").onclick = () => {
  if (!state.doc || state.selectedNodeIndex < 0) return;
  pushUndo();
  const next = deleteJoint(state.doc, state.selectedNodeIndex);
  if (next === -2) {
    state.undoStack.pop();
    showToast("Debe permanecer al menos una articulación.");
    return;
  }
  state.unsaved = true;
  state.multiSelectMode = false;
  state.selectedNodeIndex = next;
  state.selectedNodeIndices = next >= 0 ? new Set([next]) : new Set();
  viewport.setSelectedNodes(next, state.selectedNodeIndices);
  viewport.markDirty();
  renderAllUI();
};
$("btnAutoRig").onclick = openSkeletonTemplateModal;
$("btnSkeletonTemplateTree").onclick = openSkeletonTemplateModal;
$("btnModelInsertTemplate").onclick = openSkeletonTemplateModal;
function applyModelEdit(label, fn) {
  if (!state.doc) return;
  stopAnim();
  pushUndo(true);
  fn(state.doc);
  state.unsaved = true;
  viewport.markDirty();
  renderAllUI();
  showToast(label);
}

$("btnModelFlip180").onclick = () => applyModelEdit("Modelo girado 180° (frente ↔ dorso)", rotateModel180Y);
$("btnModelRotM90Y").onclick = () => applyModelEdit("Modelo rotado −90° en Y", (d) => rotateModelY(d, -90));
$("btnModelRotP90Y").onclick = () => applyModelEdit("Modelo rotado +90° en Y", (d) => rotateModelY(d, 90));
$("btnModelRotM90X").onclick = () => applyModelEdit("Modelo inclinado −90° en X", (d) => rotateModelX(d, -90));
$("btnModelRotP90X").onclick = () => applyModelEdit("Modelo inclinado +90° en X", (d) => rotateModelX(d, 90));
$("btnModelMirrorZ").onclick = () => applyModelEdit("Modelo reflejado frente ↔ dorso (Z)", mirrorModelZ);
$("btnModelMirrorX").onclick = () => applyModelEdit("Modelo reflejado izquierda ↔ derecha (X)", mirrorModelX);
$("btnModelInvertFaces").onclick = () => applyModelEdit("Caras y normales invertidas", invertModelFaces);
$("btnModelCenterFloor").onclick = () => applyModelEdit("Modelo centrado en el suelo (Y=0)", centerModelOnFloor);

function updateScalePreview() {
  const f = state.scaleFactor || 1.0;
  const sz = state.doc?.boundingBox?.size || { x: 0, y: 0, z: 0 };
  if ($("scaleFactorLabel")) $("scaleFactorLabel").textContent = `×${f.toFixed(2)}`;
  if ($("scalePreview")) {
    $("scalePreview").textContent = `Nuevo tamaño: ${(sz.x * f).toFixed(2)} × ${(sz.y * f).toFixed(2)} × ${(sz.z * f).toFixed(2)} m`;
  }
  if ($("btnApplyScale")) {
    $("btnApplyScale").textContent = `Aplicar Escala (×${f.toFixed(2)})`;
    $("btnApplyScale").disabled = !state.doc || Math.abs(f - 1.0) < 0.01;
  }
  document.querySelectorAll("[data-scale-preset]").forEach(btn => {
    const p = parseFloat(btn.dataset.scalePreset);
    btn.classList.toggle("active", Math.abs(p - f) < 0.03);
  });
}

function applyScaleFactor(rawFactor) {
  if (!state.doc || !Number.isFinite(rawFactor) || rawFactor <= 0) return;
  const s = Math.max(0.01, Math.min(100, rawFactor));
  if (Math.abs(s - 1.0) < 1e-4) return;
  state.scaleFactor = 1.0;
  if ($("scaleSlider")) $("scaleSlider").value = "1.00";
  applyModelEdit(`Modelo escalado ×${s.toFixed(2)}`, (d) => scaleModel(d, s));
  if (s <= 0.35 || s >= 3.0) viewport.resetCamera();
  viewport.markDirty();
}

$("scaleSlider")?.addEventListener("input", () => {
  state.scaleFactor = parseFloat($("scaleSlider").value) || 1.0;
  updateScalePreview();
});
document.querySelectorAll("[data-scale-preset]").forEach(btn => {
  btn.onclick = () => {
    state.scaleFactor = parseFloat(btn.dataset.scalePreset) || 1.0;
    if ($("scaleSlider")) $("scaleSlider").value = String(state.scaleFactor);
    updateScalePreview();
  };
});
$("btnApplyScale")?.addEventListener("click", () => applyScaleFactor(state.scaleFactor));
$("btnApplyTargetHeight")?.addEventListener("click", () => {
  if (!state.doc) return;
  const curH = Math.max(0.001, state.doc.boundingBox?.size?.y || 1);
  const val = parseFloat(String($("targetHeightInput")?.value || "").replace(",", "."));
  if (!Number.isFinite(val) || val < 0.05 || val > 500) {
    showToast("Ingresa una altura válida entre 0.05 y 500 m.");
    return;
  }
  applyScaleFactor(val / curH);
});

$("simplifySlider").addEventListener("input", () => {
  state.simplifyRatio = parseFloat($("simplifySlider").value);
  updateSimplifyPreview();
});
document.querySelectorAll("[data-simplify-ratio]").forEach(btn => {
  btn.onclick = () => {
    state.simplifyRatio = parseFloat(btn.dataset.simplifyRatio);
    $("simplifySlider").value = String(state.simplifyRatio);
    updateSimplifyPreview();
  };
});
document.querySelectorAll("[data-tex-size]").forEach(btn => {
  btn.onclick = () => {
    state.maxTextureSize = parseInt(btn.dataset.texSize, 10) || 0;
    document.querySelectorAll("[data-tex-size]").forEach(b => b.classList.toggle("active", b === btn));
  };
});
function showBusyOverlay(title, detail = "Preparando...", pct = 5) {
  $("busyTitle").textContent = title;
  $("busyDetail").textContent = detail;
  $("busyBarFill").style.width = `${Math.max(4, Math.min(100, pct))}%`;
  $("busyOverlay").classList.remove("hidden");
}

function hideBusyOverlay() {
  $("busyOverlay").classList.add("hidden");
}

$("btnSimplifyModel").onclick = async () => {
  if (!state.doc) return;
  stopAnim();
  const snap = snapshotDoc(state.doc, true);
  $("btnSimplifyModel").disabled = true;
  showBusyOverlay(
    state.simplifyRatio >= 0.995 ? "Compactando archivo GLB..." : "Simplificando modelo 3D...",
    "Iniciando análisis de malla...",
    6
  );
  // Allow browser to paint the busy modal before heavy math begins
  await new Promise(r => requestAnimationFrame(() => setTimeout(r, 0)));

  try {
    const hasTex = (state.doc.textures?.length ?? 0) > 0;
    const res = await simplifyDocument(state.doc, state.simplifyRatio, state.maxTextureSize, {
      deduplicateVertices: !!$("optDedup")?.checked,
      quantizeAttributes: !!$("optQuantize")?.checked,
      convertOpaqueToJpeg: hasTex && !!$("optJpegTex")?.checked,
      stripRedundantColors: hasTex && !!$("optStripColor")?.checked,
      onProgress: (pct, msg) => {
        $("busyBarFill").style.width = `${Math.max(5, Math.min(100, pct))}%`;
        if (msg) $("busyDetail").textContent = msg;
      }
    });
    const changed = res.afterTriangles < res.beforeTriangles ||
      res.afterVertices < res.beforeVertices ||
      res.texturesResized > 0 ||
      res.colorsStripped > 0 ||
      res.quantizedApplied;
    if (changed) {
      if (state.undoStack.length >= 40) state.undoStack.shift();
      state.undoStack.push(snap);
      state.redoStack = [];
      state.unsaved = true;
      viewport.markDirty();
      renderAllUI();
      const pct = res.beforeTriangles > 0 ? Math.max(0, Math.min(99, Math.round((1 - res.afterTriangles / res.beforeTriangles) * 100))) : 0;
      const extras = [];
      if (res.texturesResized > 0) extras.push(`${res.texturesResized} tex`);
      if (res.quantizedApplied) extras.push("cuantizado 8/16b");
      if (res.colorsStripped > 0) extras.push("sin COLOR_0");
      const extraSuffix = extras.length ? ` • ${extras.join(" • ")}` : "";
      showToast(pct > 0
        ? `Simplificado (−${pct}%): ${res.beforeTriangles} → ${res.afterTriangles} triángulos${extraSuffix}`
        : `GLB optimizado: ${res.beforeVertices} → ${res.afterVertices} vértices${extraSuffix}`);
    } else {
      showToast("El modelo ya está en ese nivel de optimización.");
    }
  } finally {
    hideBusyOverlay();
    $("btnSimplifyModel").disabled = false;
  }
};

$("btnResetAllPose").onclick = () => {
  if (!state.doc) return;
  stopAnim();
  pushUndo();
  state.doc.nodes.forEach(n => {
    n.translation = n.restTranslation.clone();
    n.rotation = n.restRotation.clone();
    n.scale = n.restScale.clone();
  });
  state.unsaved = true;
  viewport.markDirty();
  renderAllUI();
  showToast("Pose completa restaurada");
};
$("btnToggleAnim").onclick = toggleAnim;
$("btnAnimResetPose").onclick = () => $("btnResetAllPose").click();

// Viewport toggles
const toggleMap = [
  ["togSkeleton", "showSkeleton"],
  ["togXRay", "xRaySkeleton"],
  ["togWireframe", "wireframe"],
  ["togWeights", "weightHeatmap"],
  ["togGrid", "showGrid"]
];
toggleMap.forEach(([id, key]) => {
  $(id).onclick = () => {
    viewport.config[key] = !viewport.config[key];
    $(id).classList.toggle("active", viewport.config[key]);
    viewport.markDirty();
  };
});
$("btnResetCam").onclick = () => viewport.resetCamera();

$("togSpheresMenu").onclick = () => {
  const open = $("spheresPopover").classList.toggle("hidden");
  $("togSpheresMenu").classList.toggle("active", !open);
};
$("btnCloseSpheres").onclick = () => {
  $("spheresPopover").classList.add("hidden");
  $("togSpheresMenu").classList.remove("active");
};
$("sphereScaleSlider").addEventListener("input", () => {
  const val = parseFloat($("sphereScaleSlider").value);
  viewport.config.jointScale = val;
  $("sphereScaleVal").textContent = `${Math.round(val * 100)}%`;
  viewport.markDirty();
});
$("sphereAlphaSlider").addEventListener("input", () => {
  const val = parseFloat($("sphereAlphaSlider").value);
  viewport.config.jointAlpha = val;
  $("sphereAlphaVal").textContent = `${Math.round(val * 100)}%`;
  viewport.markDirty();
});

// Drag and drop GLB onto canvas
const dz = $("dropZone");
dz.addEventListener("dragover", (e) => { e.preventDefault(); $("dropOverlay").classList.remove("hidden"); });
dz.addEventListener("dragleave", () => $("dropOverlay").classList.add("hidden"));
dz.addEventListener("drop", (e) => {
  e.preventDefault();
  $("dropOverlay").classList.add("hidden");
  if (e.dataTransfer?.files?.[0]) openFileObject(e.dataTransfer.files[0]);
});

// Keyboard shortcuts
window.addEventListener("keydown", (e) => {
  if (e.target.tagName === "INPUT" || e.target.tagName === "SELECT") return;
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "z") { e.preventDefault(); $("btnUndo").click(); }
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "y") { e.preventDefault(); $("btnRedo").click(); }
  else if (e.key.toLowerCase() === "x") $("togXRay").click();
  else if (e.key.toLowerCase() === "w") $("togWireframe").click();
  else if (e.key.toLowerCase() === "h") $("togWeights").click();
  else if (e.key.toLowerCase() === "f") $("btnResetCam").click();
});

// PWA Service Worker & Install Prompt
if ("serviceWorker" in navigator) {
  navigator.serviceWorker.register("./sw.js").catch(() => {});
}
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  state.deferredPrompt = e;
  $("btnInstallPwa").classList.remove("hidden");
});
$("btnInstallPwa").onclick = async () => {
  if (!state.deferredPrompt) return;
  state.deferredPrompt.prompt();
  await state.deferredPrompt.userChoice;
  state.deferredPrompt = null;
  $("btnInstallPwa").classList.add("hidden");
};

// PWA File Handling API
if ("launchQueue" in window) {
  window.launchQueue.setConsumer(async (launchParams) => {
    if (launchParams.files?.length > 0) {
      const file = await launchParams.files[0].getFile();
      openFileObject(file);
    }
  });
}

// Start with Humanoid sample
loadSample("HUMANOID");
