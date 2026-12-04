import { Mat4, Quat, Vec3 } from "./math3d.js";

const GLB_MAGIC = 0x46546C67;
const CHUNK_JSON = 0x4E4F534A;
const CHUNK_BIN = 0x004E4942;

export const SAMPLE_MODELS = [
  { id: "HUMANOID", name: "Humanoide Articulado", fileName: "humanoide_rig.glb", subtitle: "15 articulaciones • Rig bípedo" },
  { id: "ROBOT_ARM", name: "Brazo Robótico 6-DOF", fileName: "brazo_mecanico.glb", subtitle: "7 articulaciones • Pivotes industriales" }
];

export function parseGlb(arrayBuffer, sourceName = "modelo.glb") {
  const bytes = new Uint8Array(arrayBuffer);
  if (bytes.length < 12) throw new Error("Archivo demasiado pequeño para ser un GLB válido.");
  const view = new DataView(arrayBuffer);
  const magic = view.getUint32(0, true);

  let jsonText = "";
  let binBytes = new Uint8Array(0);

  if (magic === GLB_MAGIC) {
    const version = view.getUint32(4, true);
    if (version !== 2) throw new Error(`Solo se admite glTF v2 (detectada v${version}).`);
    const totalLen = view.getUint32(8, true);
    let offset = 12;
    while (offset + 8 <= totalLen && offset + 8 <= bytes.length) {
      const chunkLen = view.getUint32(offset, true);
      const chunkType = view.getUint32(offset + 4, true);
      offset += 8;
      if (offset + chunkLen > bytes.length) throw new Error("Bloque GLB truncado.");
      const slice = bytes.subarray(offset, offset + chunkLen);
      if (chunkType === CHUNK_JSON) {
        jsonText = new TextDecoder("utf-8").decode(slice).replace(/[\u0000 ]+$/, "");
      } else if (chunkType === CHUNK_BIN) {
        binBytes = new Uint8Array(slice);
      }
      offset += chunkLen;
    }
    if (!jsonText) throw new Error("El archivo GLB no contiene bloque JSON.");
  } else {
    const text = new TextDecoder("utf-8").decode(bytes).trim();
    if (!text.startsWith("{")) throw new Error("El archivo no es un GLB/glTF 2.0 válido.");
    jsonText = text;
  }

  const root = JSON.parse(jsonText);
  if (binBytes.length === 0 && root.buffers?.[0]?.uri?.startsWith("data:")) {
    const b64 = root.buffers[0].uri.split(";base64,")[1] || "";
    const binStr = atob(b64);
    binBytes = new Uint8Array(binStr.length);
    for (let i = 0; i < binStr.length; i++) binBytes[i] = binStr.charCodeAt(i);
  }

  const nodes = (root.nodes || []).map((obj, idx) => {
    let t = new Vec3(0, 0, 0), r = new Quat(0, 0, 0, 1), s = new Vec3(1, 1, 1);
    if (Array.isArray(obj.matrix) && obj.matrix.length === 16) {
      const dec = new Mat4(obj.matrix).decomposeTRS();
      t = dec.t; r = dec.r; s = dec.s;
    } else {
      if (Array.isArray(obj.translation)) t = new Vec3(obj.translation[0], obj.translation[1], obj.translation[2]);
      if (Array.isArray(obj.rotation)) r = new Quat(obj.rotation[0], obj.rotation[1], obj.rotation[2], obj.rotation[3]).normalized();
      if (Array.isArray(obj.scale)) s = new Vec3(obj.scale[0], obj.scale[1], obj.scale[2]);
    }
    return {
      index: idx,
      name: (obj.name || "").trim() || `Nodo_${idx}`,
      children: Array.isArray(obj.children) ? [...obj.children] : [],
      parentIndex: -1,
      translation: t,
      rotation: r,
      scale: s,
      meshIndex: typeof obj.mesh === "number" ? obj.mesh : -1,
      skinIndex: typeof obj.skin === "number" ? obj.skin : -1,
      isJoint: false,
      restTranslation: t.clone(),
      restRotation: r.clone(),
      restScale: s.clone()
    };
  });

  for (const n of nodes) {
    for (const c of n.children) {
      if (nodes[c]) nodes[c].parentIndex = n.index;
    }
  }

  const sceneIdx = root.scene ?? 0;
  const sceneRoots = [];
  const rawRoots = root.scenes?.[sceneIdx]?.nodes;
  if (Array.isArray(rawRoots)) {
    for (const r of rawRoots) if (nodes[r]) sceneRoots.push(r);
  }
  if (sceneRoots.length === 0) {
    nodes.filter(n => n.parentIndex === -1).forEach(n => sceneRoots.push(n.index));
  }

  const skins = (root.skins || []).map((obj, idx) => {
    const joints = Array.isArray(obj.joints) ? [...obj.joints] : [];
    for (const j of joints) if (nodes[j]) nodes[j].isJoint = true;
    const skeletonNodeIndex = typeof obj.skeleton === "number" ? obj.skeleton : -1;
    if (nodes[skeletonNodeIndex]) nodes[skeletonNodeIndex].isJoint = true;

    const ibms = [];
    if (typeof obj.inverseBindMatrices === "number") {
      const raw = readAccessorFloats(root, binBytes, obj.inverseBindMatrices);
      const cnt = Math.floor(raw.length / 16);
      for (let m = 0; m < cnt; m++) {
        ibms.push(new Mat4(raw.subarray(m * 16, m * 16 + 16)));
      }
    }
    while (ibms.length < joints.length) ibms.push(new Mat4());
    return {
      index: idx,
      name: (obj.name || "").trim() || `Esqueleto_${idx}`,
      skeletonNodeIndex,
      joints,
      inverseBindMatrices: ibms
    };
  });

  const textures = parseTextures(root, binBytes);

  const materials = (root.materials || []).map(obj => {
    const pbr = obj.pbrMetallicRoughness || {};
    const specGloss = obj.extensions?.KHR_materials_pbrSpecularGlossiness;
    const baseTexInfo = pbr.baseColorTexture || specGloss?.diffuseTexture || null;
    const baseTexIdx = typeof baseTexInfo?.index === "number" ? baseTexInfo.index : -1;
    const rawColor = Array.isArray(pbr.baseColorFactor)
      ? pbr.baseColorFactor
      : Array.isArray(specGloss?.diffuseFactor)
        ? specGloss.diffuseFactor
        : (baseTexIdx >= 0 ? [1, 1, 1, 1] : [0.76, 0.81, 0.88, 1]);
    return {
      baseColor: [rawColor[0] ?? 1, rawColor[1] ?? 1, rawColor[2] ?? 1, rawColor[3] ?? 1],
      baseColorTextureIndex: baseTexIdx,
      baseColorTexCoord: baseTexInfo?.texCoord ?? 0,
      doubleSided: !!obj.doubleSided,
      metallic: pbr.metallicFactor ?? 0.25,
      roughness: pbr.roughnessFactor ?? 0.6
    };
  });

  const meshes = (root.meshes || []).map((meshObj, mIdx) => {
    const prims = [];
    (meshObj.primitives || []).forEach((pObj, pIdx) => {
      if ((pObj.mode ?? 4) !== 4) return;
      const attrs = pObj.attributes || {};
      if (typeof attrs.POSITION !== "number") return;
      const posAcc = root.accessors?.[attrs.POSITION];
      if (pObj.extensions?.KHR_draco_mesh_compression && typeof posAcc?.bufferView !== "number") {
        throw new Error("Este archivo GLB usa compresión Draco, que aún no está soportada directamente. Expórtalo sin compresión Draco (por ejemplo desde Blender).");
      }
      const positions = readAccessorFloats(root, binBytes, attrs.POSITION);
      const vertexCount = Math.floor(positions.length / 3);
      if (vertexCount === 0) return;

      let indices;
      if (typeof pObj.indices === "number") {
        indices = readAccessorInts(root, binBytes, pObj.indices);
        for (let i = 0; i < indices.length; i++) {
          if (indices[i] < 0 || indices[i] >= vertexCount) indices[i] = 0;
        }
      } else {
        indices = new Int32Array(vertexCount);
        for (let i = 0; i < vertexCount; i++) indices[i] = i;
      }

      let normals = typeof attrs.NORMAL === "number"
        ? readAccessorFloats(root, binBytes, attrs.NORMAL)
        : null;
      if (!normals || normals.length < vertexCount * 3) {
        normals = computeNormals(positions, indices);
      }

      let colors = null;
      if (typeof attrs.COLOR_0 === "number") {
        const comp = accessorCompCount(root, attrs.COLOR_0);
        const raw = readAccessorFloats(root, binBytes, attrs.COLOR_0);
        if (comp === 4) {
          colors = new Float32Array(vertexCount * 3);
          for (let v = 0; v < vertexCount; v++) {
            colors[v * 3] = raw[v * 4];
            colors[v * 3 + 1] = raw[v * 4 + 1];
            colors[v * 3 + 2] = raw[v * 4 + 2];
          }
        } else {
          colors = raw;
        }
      }

      const mat = materials[pObj.material] || {
        baseColor: [0.76, 0.81, 0.88, 1],
        baseColorTextureIndex: -1,
        baseColorTexCoord: 0,
        doubleSided: false,
        metallic: 0.25,
        roughness: 0.6
      };

      const uvKey = `TEXCOORD_${mat.baseColorTexCoord}`;
      const uvAttr = typeof attrs[uvKey] === "number" ? attrs[uvKey]
        : typeof attrs.TEXCOORD_0 === "number" ? attrs.TEXCOORD_0 : -1;
      const texCoords = uvAttr >= 0 ? readAccessorFloats(root, binBytes, uvAttr) : null;

      const joints = typeof attrs.JOINTS_0 === "number" ? readAccessorInts(root, binBytes, attrs.JOINTS_0) : null;
      const weights = typeof attrs.WEIGHTS_0 === "number"
        ? normalizeWeights(readAccessorFloats(root, binBytes, attrs.WEIGHTS_0), vertexCount)
        : null;

      prims.push({
        meshIndex: mIdx,
        primitiveIndex: pIdx,
        positions, normals, colors, texCoords, joints, weights, indices,
        baseColor: mat.baseColor,
        baseColorTextureIndex: mat.baseColorTextureIndex,
        doubleSided: mat.doubleSided,
        vertexCount
      });
    });
    return { index: mIdx, name: meshObj.name || `Malla_${mIdx}`, primitives: prims };
  });

  const animations = [];
  for (const aObj of (root.animations || [])) {
    const channels = [];
    let duration = 0;
    for (const cObj of (aObj.channels || [])) {
      const nodeIdx = cObj.target?.node;
      const path = cObj.target?.path;
      const sampler = aObj.samplers?.[cObj.sampler];
      if (typeof nodeIdx !== "number" || !sampler) continue;
      if (!["translation", "rotation", "scale"].includes(path)) continue;
      const times = readAccessorFloats(root, binBytes, sampler.input);
      const values = readAccessorFloats(root, binBytes, sampler.output);
      if (times.length > 0) {
        duration = Math.max(duration, times[times.length - 1]);
        channels.push({ targetNode: nodeIdx, path, times, values });
      }
    }
    if (channels.length > 0 && duration > 0) {
      animations.push({ name: aObj.name || `Animación_${animations.length + 1}`, duration, channels });
    }
  }

  const doc = {
    sourceName,
    fileSizeBytes: bytes.length,
    rootJson: root,
    binChunk: binBytes,
    nodes,
    skins,
    meshes,
    textures,
    animations,
    sceneRoots,
    autoRigAdded: false,
    weightsModified: false,
    geometryModified: false,
    texturesModified: false,
    quantizeAttributes: false,
    geometryVersion: 0,
    texturesVersion: 0,
    boundingBox: null
  };
  doc.boundingBox = computeBoundingBox(doc);
  return doc;
}

function parseTextures(root, bin) {
  const texturesArr = root.textures || [];
  const imagesArr = root.images || [];
  const samplersArr = root.samplers || [];
  const bufferViews = root.bufferViews || [];
  return texturesArr.map((tObj, tIdx) => {
    const ext = tObj.extensions || {};
    const sourceIdx = typeof tObj.source === "number" ? tObj.source
      : typeof ext.EXT_texture_webp?.source === "number" ? ext.EXT_texture_webp.source
      : typeof ext.KHR_texture_basisu?.source === "number" ? ext.KHR_texture_basisu.source
      : -1;
    let imgBytes = new Uint8Array(0);
    let mimeType = "image/png";
    if (sourceIdx >= 0 && sourceIdx < imagesArr.length) {
      const imgObj = imagesArr[sourceIdx];
      mimeType = imgObj.mimeType || "image/png";
      if (typeof imgObj.bufferView === "number" && bufferViews[imgObj.bufferView]) {
        const bv = bufferViews[imgObj.bufferView];
        const off = bv.byteOffset || 0;
        const len = bv.byteLength || 0;
        if (off >= 0 && len > 0 && off + len <= bin.length) {
          imgBytes = bin.subarray(off, off + len);
        }
      } else if (typeof imgObj.uri === "string" && imgObj.uri.startsWith("data:") && imgObj.uri.includes(";base64,")) {
        const header = imgObj.uri.slice(5, imgObj.uri.indexOf(";base64,"));
        if (header) mimeType = header;
        const b64 = imgObj.uri.split(";base64,")[1] || "";
        const raw = atob(b64);
        imgBytes = new Uint8Array(raw.length);
        for (let i = 0; i < raw.length; i++) imgBytes[i] = raw.charCodeAt(i);
      }
    }
    const samplerObj = typeof tObj.sampler === "number" ? samplersArr[tObj.sampler] : null;
    return {
      index: tIdx,
      bytes: imgBytes,
      mimeType,
      wrapS: samplerObj?.wrapS ?? 10497,
      wrapT: samplerObj?.wrapT ?? 10497,
      sourceImageIndex: sourceIdx
    };
  });
}

export function estimatedDataBytes(doc) {
  if (!doc) return 0;
  let total = (doc.textures || []).reduce((acc, t) => acc + (t.bytes?.length || 0), 0);
  const q = !!doc.quantizeAttributes;
  for (const m of doc.meshes || []) {
    for (const p of m.primitives || []) {
      total += (p.positions?.length || 0) * 4;
      total += (p.normals?.length || 0) * 4;
      if (p.colors?.length) {
        total += q ? p.vertexCount * 4 : p.colors.length * 4;
      }
      if (p.texCoords?.length) {
        let uvQ = q;
        if (uvQ) {
          for (let i = 0; i < p.texCoords.length; i++) {
            const v = p.texCoords[i];
            if (!Number.isFinite(v) || v < 0 || v > 1) { uvQ = false; break; }
          }
        }
        total += p.texCoords.length * (uvQ ? 2 : 4);
      }
      if (p.joints?.length) {
        let maxJ = 0;
        for (let i = 0; i < p.joints.length; i++) if (p.joints[i] > maxJ) maxJ = p.joints[i];
        total += p.joints.length * (q && maxJ <= 255 ? 1 : 2);
      }
      if (p.weights?.length) {
        total += p.weights.length * (q ? 1 : 4);
      }
      total += (p.indices?.length || 0) * (p.vertexCount > 65535 ? 4 : 2);
    }
  }
  return total;
}

export function computeWorldMatrices(doc) {
  const world = doc.nodes.map(() => new Mat4());
  const visited = new Uint8Array(doc.nodes.length);
  function dfs(idx, parentW) {
    if (idx < 0 || idx >= doc.nodes.length || visited[idx]) return;
    visited[idx] = 1;
    const n = doc.nodes[idx];
    const w = parentW.mul(Mat4.trs(n.translation, n.rotation, n.scale));
    world[idx] = w;
    for (const c of n.children) dfs(c, w);
  }
  for (const r of doc.sceneRoots) dfs(r, new Mat4());
  for (let i = 0; i < doc.nodes.length; i++) {
    if (!visited[i] && doc.nodes[i].parentIndex === -1) dfs(i, new Mat4());
  }
  return world;
}

export function computeBoundingBox(doc) {
  const world = computeWorldMatrices(doc);
  let minX = Infinity, minY = Infinity, minZ = Infinity;
  let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
  let any = false;

  for (const n of doc.nodes) {
    if (n.meshIndex >= 0 && doc.meshes[n.meshIndex]) {
      const m = n.skinIndex >= 0 ? null : world[n.index]?.m;
      for (const p of doc.meshes[n.meshIndex].primitives) {
        const pos = p.positions;
        for (let i = 0; i + 2 < pos.length; i += 3) {
          const px = pos[i], py = pos[i + 1], pz = pos[i + 2];
          if (!Number.isFinite(px) || !Number.isFinite(py) || !Number.isFinite(pz)) continue;
          let tx = px, ty = py, tz = pz;
          if (m) {
            tx = m[0] * px + m[4] * py + m[8] * pz + m[12];
            ty = m[1] * px + m[5] * py + m[9] * pz + m[13];
            tz = m[2] * px + m[6] * py + m[10] * pz + m[14];
            if (!Number.isFinite(tx) || !Number.isFinite(ty) || !Number.isFinite(tz)) continue;
          }
          if (tx < minX) minX = tx; if (tx > maxX) maxX = tx;
          if (ty < minY) minY = ty; if (ty > maxY) maxY = ty;
          if (tz < minZ) minZ = tz; if (tz > maxZ) maxZ = tz;
          any = true;
        }
      }
    }
    if (n.isJoint && world[n.index]) {
      const m = world[n.index].m;
      const tx = m[12], ty = m[13], tz = m[14];
      if (Number.isFinite(tx) && Number.isFinite(ty) && Number.isFinite(tz)) {
        if (tx < minX) minX = tx; if (tx > maxX) maxX = tx;
        if (ty < minY) minY = ty; if (ty > maxY) maxY = ty;
        if (tz < minZ) minZ = tz; if (tz > maxZ) maxZ = tz;
        any = true;
      }
    }
  }
  if (!any || !Number.isFinite(minX)) { minX = -1; minY = 0; minZ = -1; maxX = 1; maxY = 2; maxZ = 1; }
  const min = new Vec3(minX, minY, minZ);
  const max = new Vec3(maxX, maxY, maxZ);
  const size = max.sub(min);
  return { min, max, center: min.add(max).scale(0.5), size, radius: Math.max(size.length() * 0.5, 0.5) };
}

export function applyPivotEdit(doc, nodeIdx, newLocalPos) {
  const worldsBefore = computeWorldMatrices(doc);
  const node = doc.nodes[nodeIdx];
  if (!node) return;
  node.translation = newLocalPos.clone();
  node.restTranslation = newLocalPos.clone();

  const parentWorld = node.parentIndex >= 0 ? worldsBefore[node.parentIndex] : new Mat4();
  const newWorld = parentWorld.mul(Mat4.trs(node.translation, node.rotation, node.scale));
  const newWorldInv = newWorld.inverted();

  for (const childIdx of node.children) {
    const child = doc.nodes[childIdx];
    if (!child) continue;
    const childLocal = newWorldInv.mul(worldsBefore[childIdx]);
    const dec = childLocal.decomposeTRS();
    child.translation = dec.t; child.rotation = dec.r; child.scale = dec.s;
    child.restTranslation = dec.t.clone(); child.restRotation = dec.r.clone(); child.restScale = dec.s.clone();
  }

  const worldsAfter = computeWorldMatrices(doc);
  for (const skin of doc.skins) {
    skin.joints.forEach((jNode, slot) => {
      if (jNode === nodeIdx || node.children.includes(jNode)) {
        if (worldsAfter[jNode]) skin.inverseBindMatrices[slot] = worldsAfter[jNode].inverted();
      }
    });
  }
}

export function applyMultiPivotShift(doc, selectedSet, worldDelta) {
  if (!doc || !selectedSet || selectedSet.size === 0) return;
  const worldsBefore = computeWorldMatrices(doc);
  const topMost = [];
  for (const idx of selectedSet) {
    const n = doc.nodes[idx];
    if (n && !selectedSet.has(n.parentIndex)) topMost.push(idx);
  }
  for (const topIdx of topMost) {
    const node = doc.nodes[topIdx];
    const pRot = node.parentIndex >= 0 && worldsBefore[node.parentIndex]
      ? worldsBefore[node.parentIndex].decomposeTRS().r
      : new Quat(0, 0, 0, 1);
    const localDelta = pRot.conjugate().rotate(worldDelta);
    node.translation = node.translation.add(localDelta);
    node.restTranslation = node.translation.clone();
  }
  const worldsMid = computeWorldMatrices(doc);
  for (const selIdx of selectedSet) {
    const selNode = doc.nodes[selIdx];
    if (!selNode) continue;
    const selWorldInv = worldsMid[selIdx].inverted();
    for (const childIdx of selNode.children) {
      if (selectedSet.has(childIdx) || !doc.nodes[childIdx]) continue;
      const child = doc.nodes[childIdx];
      const dec = selWorldInv.mul(worldsBefore[childIdx]).decomposeTRS();
      child.translation = dec.t; child.rotation = dec.r; child.scale = dec.s;
      child.restTranslation = dec.t.clone(); child.restRotation = dec.r.clone(); child.restScale = dec.s.clone();
    }
  }
  const worldsAfter = computeWorldMatrices(doc);
  const hasSelectedAncestor = (nIdx) => {
    let cur = nIdx, steps = 0;
    while (cur >= 0 && cur < doc.nodes.length && steps++ < doc.nodes.length) {
      if (selectedSet.has(cur)) return true;
      cur = doc.nodes[cur].parentIndex;
    }
    return false;
  };
  for (const skin of doc.skins) {
    skin.joints.forEach((jNode, slot) => {
      if (worldsAfter[jNode] && hasSelectedAncestor(jNode)) {
        skin.inverseBindMatrices[slot] = worldsAfter[jNode].inverted();
      }
    });
  }
}

export function defaultChildJointName(doc, parentNodeIdx) {
  const parent = doc?.nodes?.[parentNodeIdx];
  const parentName = (parent?.name || "").trim() || "Hueso";
  const existing = new Set((doc?.nodes || []).map(n => (n.name || "").trim()));
  const base = `${parentName}_Hijo`;
  if (!existing.has(base)) return base;
  let k = 2;
  while (existing.has(`${base}_${k}`)) k++;
  return `${base}_${k}`;
}

export function addChildJoint(doc, parentNodeIdx, name) {
  const parent = doc.nodes[parentNodeIdx];
  if (!parent) return -1;
  const offsetY = Math.max(0.08, Math.min(0.5, doc.boundingBox.radius * 0.22));
  const newIdx = doc.nodes.length;
  const cleanName = (name || "").trim() || defaultChildJointName(doc, parentNodeIdx);
  const node = {
    index: newIdx,
    name: cleanName,
    children: [],
    parentIndex: parentNodeIdx,
    translation: new Vec3(0, offsetY, 0),
    rotation: new Quat(0, 0, 0, 1),
    scale: new Vec3(1, 1, 1),
    meshIndex: -1,
    skinIndex: -1,
    isJoint: true,
    restTranslation: new Vec3(0, offsetY, 0),
    restRotation: new Quat(0, 0, 0, 1),
    restScale: new Vec3(1, 1, 1)
  };
  doc.nodes.push(node);
  parent.children.push(newIdx);
  const worlds = computeWorldMatrices(doc);
  const skin = doc.skins[0];
  if (skin) {
    skin.joints.push(newIdx);
    skin.inverseBindMatrices.push(worlds[newIdx].inverted());
  }
  return newIdx;
}

export function deleteJoint(doc, nodeIdx) {
  const node = doc.nodes[nodeIdx];
  if (!node || !node.isJoint) return -1;
  if (doc.nodes.filter(n => n.isJoint).length <= 1) return -2;

  const worlds = computeWorldMatrices(doc);
  const parentIdx = node.parentIndex;
  const newParentWorldInv = parentIdx >= 0 ? worlds[parentIdx].inverted() : new Mat4();

  for (const childIdx of [...node.children]) {
    const child = doc.nodes[childIdx];
    if (!child) continue;
    const dec = newParentWorldInv.mul(worlds[childIdx]).decomposeTRS();
    child.translation = dec.t; child.rotation = dec.r; child.scale = dec.s;
    child.restTranslation = dec.t.clone(); child.restRotation = dec.r.clone(); child.restScale = dec.s.clone();
    child.parentIndex = parentIdx;
    if (parentIdx >= 0) doc.nodes[parentIdx].children.push(childIdx);
    else if (!doc.sceneRoots.includes(childIdx)) doc.sceneRoots.push(childIdx);
  }
  node.children = [];
  if (parentIdx >= 0) doc.nodes[parentIdx].children = doc.nodes[parentIdx].children.filter(c => c !== nodeIdx);
  doc.sceneRoots = doc.sceneRoots.filter(r => r !== nodeIdx);
  node.isJoint = false;

  const skin = doc.skins[0];
  if (skin) {
    const delSlot = skin.joints.indexOf(nodeIdx);
    if (delSlot >= 0) {
      const fb = parentIdx >= 0 ? Math.max(0, skin.joints.indexOf(parentIdx)) : 0;
      for (const mesh of doc.meshes) {
        for (const prim of mesh.primitives) {
          if (!prim.joints) continue;
          for (let k = 0; k < prim.joints.length; k++) {
            const s = prim.joints[k];
            if (s === delSlot) prim.joints[k] = fb > delSlot ? fb - 1 : fb;
            else if (s > delSlot) prim.joints[k] = s - 1;
          }
        }
      }
      skin.joints.splice(delSlot, 1);
      skin.inverseBindMatrices.splice(delSlot, 1);
      if (skin.skeletonNodeIndex === nodeIdx) skin.skeletonNodeIndex = skin.joints[0] ?? -1;
    }
  }
  return parentIdx >= 0 ? parentIdx : (doc.nodes.find(n => n.isJoint)?.index ?? -1);
}

export const SKELETON_TEMPLATES = [
  {
    id: "HUMANOID",
    name: "Humanoide",
    subtitle: "17 huesos • Columna, cabeza, brazos y piernas con pies",
    skinSuffix: "Humanoide"
  },
  {
    id: "ARM",
    name: "Brazo articulado",
    subtitle: "7 huesos • Base, hombro, brazo, codo, antebrazo, muñeca y pinza",
    skinSuffix: "Brazo"
  },
  {
    id: "PLUSH_BEAR",
    name: "Oso gordo de peluche",
    subtitle: "14 huesos • Panza amplia, cabeza, hocico, orejas, brazos y patas cortas",
    skinSuffix: "Oso_Peluche"
  }
];

function pointToSegmentDist(p, a, b) {
  const ab = b.sub(a);
  const lenSq = ab.dot(ab);
  if (lenSq <= 1e-8) return p.distanceTo(a);
  const t = Math.max(0, Math.min(1, p.sub(a).dot(ab) / lenSq));
  return p.distanceTo(a.add(ab.scale(t)));
}

function getTemplateSpecs(templateId, box) {
  if (templateId === "ARM") {
    const sx = box.size.x, sy = box.size.y, sz = box.size.z;
    if (sx > sy * 1.35 && sx >= sz) {
      return [
        ["Base", -1, -0.42, 0.50, 0.00],
        ["Hombro", 0, -0.30, 0.52, 0.00],
        ["Brazo", 1, -0.14, 0.52, 0.00],
        ["Codo", 2, 0.02, 0.50, -0.02],
        ["Antebrazo", 3, 0.18, 0.50, 0.02],
        ["Muneca", 4, 0.33, 0.50, 0.03],
        ["Mano_Pinza", 5, 0.44, 0.49, 0.04]
      ];
    }
    if (sz > sy * 1.35 && sz > sx) {
      return [
        ["Base", -1, 0.00, 0.50, -0.42],
        ["Hombro", 0, 0.00, 0.52, -0.30],
        ["Brazo", 1, 0.00, 0.52, -0.14],
        ["Codo", 2, 0.00, 0.50, 0.02],
        ["Antebrazo", 3, 0.00, 0.50, 0.18],
        ["Muneca", 4, 0.00, 0.50, 0.33],
        ["Mano_Pinza", 5, 0.00, 0.49, 0.44]
      ];
    }
    return [
      ["Base", -1, 0.00, 0.06, -0.14],
      ["Hombro", 0, 0.00, 0.24, -0.10],
      ["Brazo", 1, 0.00, 0.46, -0.04],
      ["Codo", 2, 0.00, 0.68, 0.04],
      ["Antebrazo", 3, 0.00, 0.80, 0.20],
      ["Muneca", 4, 0.00, 0.77, 0.35],
      ["Mano_Pinza", 5, 0.00, 0.69, 0.45]
    ];
  }
  if (templateId === "PLUSH_BEAR") {
    return [
      ["Panza_Raiz", -1, 0.00, 0.34, 0.00],
      ["Torso_Gordo", 0, 0.00, 0.52, 0.00],
      ["Cabeza", 1, 0.00, 0.73, 0.02],
      ["Hocico", 2, 0.00, 0.70, 0.28],
      ["Oreja_Izq", 2, 0.24, 0.90, -0.02],
      ["Oreja_Der", 2, -0.24, 0.90, -0.02],
      ["Hombro_Izq", 1, 0.21, 0.54, 0.02],
      ["Zarpa_Izq", 6, 0.38, 0.43, 0.08],
      ["Hombro_Der", 1, -0.21, 0.54, 0.02],
      ["Zarpa_Der", 8, -0.38, 0.43, 0.08],
      ["Muslo_Izq", 0, 0.17, 0.23, 0.02],
      ["Pata_Izq", 10, 0.20, 0.08, 0.09],
      ["Muslo_Der", 0, -0.17, 0.23, 0.02],
      ["Pata_Der", 12, -0.20, 0.08, 0.09]
    ];
  }
  return [
    ["Pelvis", -1, 0.00, 0.48, 0.00],
    ["Columna", 0, 0.00, 0.60, 0.00],
    ["Torso", 1, 0.00, 0.72, 0.00],
    ["Cuello", 2, 0.00, 0.82, 0.00],
    ["Cabeza", 3, 0.00, 0.91, 0.02],
    ["Hombro_Izq", 2, 0.17, 0.74, 0.00],
    ["Codo_Izq", 5, 0.29, 0.60, -0.02],
    ["Mano_Izq", 6, 0.40, 0.46, 0.04],
    ["Hombro_Der", 2, -0.17, 0.74, 0.00],
    ["Codo_Der", 8, -0.29, 0.60, -0.02],
    ["Mano_Der", 9, -0.40, 0.46, 0.04],
    ["Cadera_Izq", 0, 0.10, 0.44, 0.00],
    ["Rodilla_Izq", 11, 0.11, 0.24, 0.04],
    ["Pie_Izq", 12, 0.11, 0.05, 0.06],
    ["Cadera_Der", 0, -0.10, 0.44, 0.00],
    ["Rodilla_Der", 14, -0.11, 0.24, 0.04],
    ["Pie_Der", 15, -0.11, 0.05, 0.06]
  ];
}

function animRotEuler(doc, nodeIdx, times, eulersDeg) {
  if (nodeIdx < 0 || nodeIdx >= doc.nodes.length || times.length !== eulersDeg.length) return null;
  const values = new Float32Array(eulersDeg.length * 4);
  for (let i = 0; i < eulersDeg.length; i++) {
    const [rx, ry, rz] = eulersDeg[i];
    const q = Quat.fromEulerDeg(rx, ry, rz).normalized();
    const o = i * 4;
    values[o] = q.x;
    values[o + 1] = q.y;
    values[o + 2] = q.z;
    values[o + 3] = q.w;
  }
  return {
    targetNode: nodeIdx,
    path: "rotation",
    times: new Float32Array(times),
    values,
    interpolation: "LINEAR"
  };
}

function animTransOffsets(doc, nodeIdx, times, offsets) {
  if (nodeIdx < 0 || nodeIdx >= doc.nodes.length || times.length !== offsets.length) return null;
  const rest = doc.nodes[nodeIdx].restTranslation;
  const values = new Float32Array(offsets.length * 3);
  for (let i = 0; i < offsets.length; i++) {
    const [dx, dy, dz] = offsets[i];
    const o = i * 3;
    values[o] = rest.x + dx;
    values[o + 1] = rest.y + dy;
    values[o + 2] = rest.z + dz;
  }
  return {
    targetNode: nodeIdx,
    path: "translation",
    times: new Float32Array(times),
    values,
    interpolation: "LINEAR"
  };
}

function buildHumanoidAnimations(doc, base, box) {
  const h = Math.max(box.size.y, 0.15);
  const w = Math.max(box.size.x, 0.15);
  const pelvis = base + 0, columna = base + 1, torso = base + 2, cabeza = base + 4;
  const shL = base + 5, elL = base + 6, shR = base + 8, elR = base + 9;
  const hipL = base + 11, kneeL = base + 12, ankleL = base + 13;
  const hipR = base + 14, kneeR = base + 15, ankleR = base + 16;

  const walkT = [0, 0.15, 0.30, 0.45, 0.60, 0.75, 0.90, 1.05, 1.20];
  const walk = {
    name: "Caminata",
    duration: 1.20,
    channels: [
      animTransOffsets(doc, pelvis, walkT, [
        [0, 0, 0], [0, -0.015 * h, 0], [0, 0.025 * h, 0], [0, -0.015 * h, 0], [0, 0, 0],
        [0, -0.015 * h, 0], [0, 0.025 * h, 0], [0, -0.015 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, pelvis, walkT, [[2,0,0],[3,6,2],[2,3,3],[3,-5,-1],[2,0,0],[3,-6,-2],[2,-3,-3],[3,5,1],[2,0,0]]),
      animRotEuler(doc, torso, walkT, [[3,0,0],[4,-8,-2],[3,-4,-2],[4,6,1],[3,0,0],[4,8,2],[3,4,2],[4,-6,-1],[3,0,0]]),
      animRotEuler(doc, hipL, walkT, [[0,0,0],[-32,0,0],[-14,0,0],[14,0,0],[24,0,0],[12,0,0],[-18,0,0],[-26,0,0],[0,0,0]]),
      animRotEuler(doc, kneeL, walkT, [[10,0,0],[6,0,0],[14,0,0],[20,0,0],[35,0,0],[52,0,0],[38,0,0],[12,0,0],[10,0,0]]),
      animRotEuler(doc, ankleL, walkT, [[0,0,0],[-10,0,0],[0,0,0],[12,0,0],[18,0,0],[8,0,0],[-8,0,0],[-6,0,0],[0,0,0]]),
      animRotEuler(doc, hipR, walkT, [[0,0,0],[24,0,0],[12,0,0],[-18,0,0],[-32,0,0],[-14,0,0],[14,0,0],[22,0,0],[0,0,0]]),
      animRotEuler(doc, kneeR, walkT, [[10,0,0],[35,0,0],[52,0,0],[38,0,0],[6,0,0],[14,0,0],[20,0,0],[28,0,0],[10,0,0]]),
      animRotEuler(doc, ankleR, walkT, [[0,0,0],[18,0,0],[8,0,0],[-8,0,0],[-10,0,0],[0,0,0],[12,0,0],[14,0,0],[0,0,0]]),
      animRotEuler(doc, shL, walkT, [[0,0,4],[24,0,4],[12,0,4],[-14,0,4],[-28,0,4],[-12,0,4],[14,0,4],[20,0,4],[0,0,4]]),
      animRotEuler(doc, elL, walkT, [[-18,0,0],[-12,0,0],[-20,0,0],[-30,0,0],[-38,0,0],[-26,0,0],[-16,0,0],[-14,0,0],[-18,0,0]]),
      animRotEuler(doc, shR, walkT, [[0,0,-4],[-28,0,-4],[-12,0,-4],[14,0,-4],[24,0,-4],[12,0,-4],[-14,0,-4],[-22,0,-4],[0,0,-4]]),
      animRotEuler(doc, elR, walkT, [[-18,0,0],[-38,0,0],[-26,0,0],[-16,0,0],[-12,0,0],[-20,0,0],[-30,0,0],[-32,0,0],[-18,0,0]])
    ].filter(Boolean)
  };

  const runT = [0, 0.09, 0.18, 0.27, 0.36, 0.45, 0.54, 0.63, 0.72];
  const run = {
    name: "Correr",
    duration: 0.72,
    channels: [
      animTransOffsets(doc, pelvis, runT, [
        [0, 0.01 * h, 0], [0, -0.03 * h, 0], [0, 0.048 * h, 0], [0, 0.02 * h, 0], [0, -0.03 * h, 0],
        [0, 0.048 * h, 0], [0, 0.02 * h, 0], [0, -0.02 * h, 0], [0, 0.01 * h, 0]
      ]),
      animRotEuler(doc, pelvis, runT, [[8,0,0],[10,10,3],[8,6,4],[10,-6,-2],[10,-10,-3],[8,-6,-4],[10,6,2],[9,4,1],[8,0,0]]),
      animRotEuler(doc, torso, runT, [[12,0,0],[14,-15,-3],[12,-8,-3],[14,10,2],[14,15,3],[12,8,3],[14,-10,-2],[13,-6,-1],[12,0,0]]),
      animRotEuler(doc, cabeza, runT, [[-12,0,0],[-14,5,0],[-12,2,0],[-14,-4,0],[-14,-5,0],[-12,-2,0],[-14,4,0],[-13,2,0],[-12,0,0]]),
      animRotEuler(doc, hipL, runT, [[-10,0,0],[-58,0,0],[-24,0,0],[22,0,0],[44,0,0],[18,0,0],[-34,0,0],[-48,0,0],[-10,0,0]]),
      animRotEuler(doc, kneeL, runT, [[35,0,0],[22,0,0],[28,0,0],[52,0,0],[88,0,0],[92,0,0],[65,0,0],[26,0,0],[35,0,0]]),
      animRotEuler(doc, hipR, runT, [[15,0,0],[44,0,0],[18,0,0],[-34,0,0],[-58,0,0],[-24,0,0],[22,0,0],[36,0,0],[15,0,0]]),
      animRotEuler(doc, kneeR, runT, [[45,0,0],[88,0,0],[92,0,0],[65,0,0],[22,0,0],[28,0,0],[52,0,0],[70,0,0],[45,0,0]]),
      animRotEuler(doc, shL, runT, [[10,0,8],[48,0,8],[24,0,8],[-28,0,8],[-54,0,8],[-26,0,8],[22,0,8],[38,0,8],[10,0,8]]),
      animRotEuler(doc, elL, runT, [[-78,0,0],[-68,0,0],[-76,0,0],[-86,0,0],[-92,0,0],[-82,0,0],[-72,0,0],[-70,0,0],[-78,0,0]]),
      animRotEuler(doc, shR, runT, [[-10,0,-8],[-54,0,-8],[-26,0,-8],[22,0,-8],[48,0,-8],[24,0,-8],[-28,0,-8],[-42,0,-8],[-10,0,-8]]),
      animRotEuler(doc, elR, runT, [[-78,0,0],[-92,0,0],[-82,0,0],[-72,0,0],[-68,0,0],[-76,0,0],[-86,0,0],[-88,0,0],[-78,0,0]])
    ].filter(Boolean)
  };

  const danceT = [0, 0.20, 0.40, 0.60, 0.80, 1.00, 1.20, 1.40, 1.60];
  const dance = {
    name: "Baile",
    duration: 1.60,
    channels: [
      animTransOffsets(doc, pelvis, danceT, [
        [0, 0, 0], [0.055 * w, -0.04 * h, 0], [0.03 * w, 0.015 * h, 0], [-0.055 * w, -0.04 * h, 0],
        [0, 0.01 * h, 0], [0.055 * w, -0.04 * h, 0], [0.02 * w, 0.02 * h, 0], [-0.055 * w, -0.04 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, pelvis, danceT, [[0,0,0],[4,12,-8],[-2,6,-4],[4,-12,8],[0,0,0],[4,14,-9],[-2,5,-3],[4,-14,9],[0,0,0]]),
      animRotEuler(doc, torso, danceT, [[0,0,0],[-6,-14,10],[6,-6,5],[-6,14,-10],[4,0,0],[-8,-16,12],[6,-4,4],[-8,16,-12],[0,0,0]]),
      animRotEuler(doc, cabeza, danceT, [[0,0,0],[12,8,-8],[-6,4,4],[12,-8,8],[-4,0,0],[14,10,-10],[-6,0,0],[14,-10,10],[0,0,0]]),
      animRotEuler(doc, shL, danceT, [[-35,0,25],[-95,10,55],[-60,0,35],[-120,-15,75],[-50,0,30],[-115,12,70],[-55,0,35],[-80,-10,50],[-35,0,25]]),
      animRotEuler(doc, elL, danceT, [[-55,0,0],[-85,0,0],[-35,0,0],[-75,0,0],[-45,0,0],[-90,0,0],[-40,0,0],[-80,0,0],[-55,0,0]]),
      animRotEuler(doc, shR, danceT, [[-35,0,-25],[-120,15,-75],[-55,0,-35],[-95,-10,-55],[-50,0,-30],[-80,10,-50],[-60,0,-35],[-115,-12,-70],[-35,0,-25]]),
      animRotEuler(doc, elR, danceT, [[-55,0,0],[-75,0,0],[-40,0,0],[-85,0,0],[-45,0,0],[-80,0,0],[-35,0,0],[-90,0,0],[-55,0,0]]),
      animRotEuler(doc, hipL, danceT, [[0,0,0],[-24,0,5],[-6,0,2],[-14,0,-3],[0,0,0],[-26,0,6],[-6,0,2],[-14,0,-3],[0,0,0]]),
      animRotEuler(doc, kneeL, danceT, [[0,0,0],[42,0,0],[10,0,0],[26,0,0],[0,0,0],[46,0,0],[10,0,0],[26,0,0],[0,0,0]]),
      animRotEuler(doc, hipR, danceT, [[0,0,0],[-14,0,3],[-6,0,-2],[-24,0,-5],[0,0,0],[-14,0,3],[-6,0,-2],[-26,0,-6],[0,0,0]]),
      animRotEuler(doc, kneeR, danceT, [[0,0,0],[26,0,0],[10,0,0],[42,0,0],[0,0,0],[26,0,0],[10,0,0],[46,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const punchT = [0, 0.16, 0.34, 0.48, 0.72, 0.92, 1.10];
  const punch = {
    name: "Golpear",
    duration: 1.10,
    channels: [
      animTransOffsets(doc, pelvis, punchT, [
        [0, 0, 0], [0, -0.025 * h, 0], [0, -0.02 * h, 0.04 * w], [0, -0.025 * h, 0],
        [0, -0.02 * h, 0.04 * w], [0, -0.01 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, columna, punchT, [[0,0,0],[6,-14,0],[12,24,0],[6,0,0],[10,-22,0],[4,-6,0],[0,0,0]]),
      animRotEuler(doc, torso, punchT, [[0,0,0],[6,-14,0],[10,24,-5],[6,0,0],[10,-20,5],[4,-4,0],[0,0,0]]),
      animRotEuler(doc, cabeza, punchT, [[0,0,0],[-4,18,0],[-8,-26,0],[-4,0,0],[-8,22,0],[-2,6,0],[0,0,0]]),
      animRotEuler(doc, shR, punchT, [[0,0,0],[-38,-15,-25],[-94,10,-6],[-58,0,-16],[-48,-8,-20],[-24,0,-10],[0,0,0]]),
      animRotEuler(doc, elR, punchT, [[0,0,0],[-92,0,0],[-4,0,0],[-86,0,0],[-88,0,0],[-42,0,0],[0,0,0]]),
      animRotEuler(doc, shL, punchT, [[0,0,0],[-60,8,18],[-52,12,22],[-58,0,16],[-94,-10,6],[-35,0,10],[0,0,0]]),
      animRotEuler(doc, elL, punchT, [[0,0,0],[-86,0,0],[-92,0,0],[-84,0,0],[-4,0,0],[-40,0,0],[0,0,0]]),
      animRotEuler(doc, hipL, punchT, [[0,0,0],[-18,0,4],[-14,0,4],[-18,0,4],[-16,0,4],[-8,0,2],[0,0,0]]),
      animRotEuler(doc, kneeL, punchT, [[0,0,0],[32,0,0],[26,0,0],[30,0,0],[28,0,0],[14,0,0],[0,0,0]]),
      animRotEuler(doc, hipR, punchT, [[0,0,0],[12,0,-4],[16,0,-4],[10,0,-4],[14,0,-4],[6,0,-2],[0,0,0]]),
      animRotEuler(doc, kneeR, punchT, [[0,0,0],[24,0,0],[18,0,0],[24,0,0],[22,0,0],[12,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const kickT = [0, 0.20, 0.38, 0.56, 0.74, 0.96, 1.20];
  const kick = {
    name: "Patada",
    duration: 1.20,
    channels: [
      animTransOffsets(doc, pelvis, kickT, [
        [0, 0, 0], [-0.045 * w, -0.02 * h, 0], [-0.06 * w, -0.015 * h, 0], [-0.06 * w, -0.01 * h, 0],
        [-0.045 * w, -0.02 * h, 0], [-0.02 * w, -0.01 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, pelvis, kickT, [[0,0,0],[-4,-10,-6],[-10,-18,-10],[-14,-22,-12],[-8,-14,-8],[-3,-6,-3],[0,0,0]]),
      animRotEuler(doc, torso, kickT, [[0,0,0],[4,10,4],[-6,16,6],[-12,20,8],[-4,12,5],[0,4,2],[0,0,0]]),
      animRotEuler(doc, hipL, kickT, [[0,0,0],[-35,0,6],[-76,0,10],[-92,0,12],[-70,0,8],[-24,0,4],[0,0,0]]),
      animRotEuler(doc, kneeL, kickT, [[0,0,0],[55,0,0],[78,0,0],[0,0,0],[65,0,0],[22,0,0],[0,0,0]]),
      animRotEuler(doc, ankleL, kickT, [[0,0,0],[12,0,0],[18,0,0],[24,0,0],[14,0,0],[6,0,0],[0,0,0]]),
      animRotEuler(doc, hipR, kickT, [[0,0,0],[-10,0,-4],[-12,0,-6],[-12,0,-6],[-10,0,-4],[-4,0,-2],[0,0,0]]),
      animRotEuler(doc, kneeR, kickT, [[0,0,0],[18,0,0],[20,0,0],[20,0,0],[18,0,0],[8,0,0],[0,0,0]]),
      animRotEuler(doc, shL, kickT, [[0,0,0],[-40,0,20],[18,0,32],[28,0,38],[-20,0,22],[-10,0,10],[0,0,0]]),
      animRotEuler(doc, elL, kickT, [[0,0,0],[-70,0,0],[-45,0,0],[-35,0,0],[-65,0,0],[-30,0,0],[0,0,0]]),
      animRotEuler(doc, shR, kickT, [[0,0,0],[-55,0,-18],[-68,0,-24],[-75,0,-26],[-52,0,-18],[-25,0,-8],[0,0,0]]),
      animRotEuler(doc, elR, kickT, [[0,0,0],[-82,0,0],[-86,0,0],[-86,0,0],[-75,0,0],[-35,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const jumpT = [0, 0.20, 0.34, 0.54, 0.74, 0.88, 1.00, 1.10];
  const jump = {
    name: "Salto",
    duration: 1.10,
    channels: [
      animTransOffsets(doc, pelvis, jumpT, [
        [0, 0, 0], [0, -0.09 * h, 0], [0, 0.04 * h, 0], [0, 0.23 * h, 0],
        [0, 0.06 * h, 0], [0, -0.07 * h, 0], [0, -0.02 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, torso, jumpT, [[0,0,0],[18,0,0],[-6,0,0],[-10,0,0],[4,0,0],[14,0,0],[4,0,0],[0,0,0]]),
      animRotEuler(doc, shL, jumpT, [[0,0,0],[40,0,14],[-65,0,22],[-135,0,30],[-80,0,32],[-25,0,24],[-10,0,10],[0,0,0]]),
      animRotEuler(doc, elL, jumpT, [[0,0,0],[-24,0,0],[-18,0,0],[-22,0,0],[-30,0,0],[-42,0,0],[-18,0,0],[0,0,0]]),
      animRotEuler(doc, shR, jumpT, [[0,0,0],[40,0,-14],[-65,0,-22],[-135,0,-30],[-80,0,-32],[-25,0,-24],[-10,0,-10],[0,0,0]]),
      animRotEuler(doc, elR, jumpT, [[0,0,0],[-24,0,0],[-18,0,0],[-22,0,0],[-30,0,0],[-42,0,0],[-18,0,0],[0,0,0]]),
      animRotEuler(doc, hipL, jumpT, [[0,0,0],[-48,0,4],[8,0,0],[-38,0,4],[-14,0,2],[-42,0,4],[-12,0,0],[0,0,0]]),
      animRotEuler(doc, kneeL, jumpT, [[0,0,0],[84,0,0],[4,0,0],[62,0,0],[22,0,0],[72,0,0],[20,0,0],[0,0,0]]),
      animRotEuler(doc, hipR, jumpT, [[0,0,0],[-48,0,-4],[8,0,0],[-38,0,-4],[-14,0,-2],[-42,0,-4],[-12,0,0],[0,0,0]]),
      animRotEuler(doc, kneeR, jumpT, [[0,0,0],[84,0,0],[4,0,0],[62,0,0],[22,0,0],[72,0,0],[20,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  return [walk, run, dance, punch, kick, jump];
}

function buildPlushBearAnimations(doc, base, box) {
  const h = Math.max(box.size.y, 0.15);
  const w = Math.max(box.size.x, 0.15);
  const root = base + 0, torso = base + 1, head = base + 2, snout = base + 3;
  const earL = base + 4, earR = base + 5, shL = base + 6, pawL = base + 7;
  const shR = base + 8, pawR = base + 9, thL = base + 10, ftL = base + 11;
  const thR = base + 12, ftR = base + 13;

  const walkT = [0, 0.15, 0.30, 0.45, 0.60, 0.75, 0.90, 1.05, 1.20];
  const walk = {
    name: "Caminata",
    duration: 1.20,
    channels: [
      animTransOffsets(doc, root, walkT, [
        [0, 0, 0], [0.02 * w, -0.015 * h, 0], [0, 0.028 * h, 0], [-0.02 * w, -0.015 * h, 0], [0, 0, 0],
        [-0.02 * w, -0.015 * h, 0], [0, 0.028 * h, 0], [0.02 * w, -0.015 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, root, walkT, [[0,0,0],[3,8,-6],[2,4,-3],[3,-6,5],[0,0,0],[3,-8,6],[2,-4,3],[3,6,-5],[0,0,0]]),
      animRotEuler(doc, torso, walkT, [[2,0,0],[4,-9,5],[2,-4,2],[4,8,-4],[2,0,0],[4,9,-5],[2,4,-2],[4,-8,4],[2,0,0]]),
      animRotEuler(doc, head, walkT, [[0,0,0],[5,4,3],[-4,0,0],[5,-4,-3],[0,0,0],[5,-4,-3],[-4,0,0],[5,4,3],[0,0,0]]),
      animRotEuler(doc, earL, walkT, [[0,0,0],[10,0,8],[-8,0,-4],[8,0,6],[0,0,0],[10,0,8],[-8,0,-4],[8,0,6],[0,0,0]]),
      animRotEuler(doc, earR, walkT, [[0,0,0],[10,0,-8],[-8,0,4],[8,0,-6],[0,0,0],[10,0,-8],[-8,0,4],[8,0,-6],[0,0,0]]),
      animRotEuler(doc, shL, walkT, [[0,0,8],[26,0,10],[12,0,8],[-16,0,8],[-30,0,10],[-14,0,8],[16,0,8],[22,0,8],[0,0,8]]),
      animRotEuler(doc, shR, walkT, [[0,0,-8],[-30,0,-10],[-14,0,-8],[16,0,-8],[26,0,-10],[12,0,-8],[-16,0,-8],[-22,0,-8],[0,0,-8]]),
      animRotEuler(doc, thL, walkT, [[0,0,0],[-34,0,4],[-12,0,2],[16,0,0],[26,0,0],[12,0,0],[-20,0,2],[-28,0,4],[0,0,0]]),
      animRotEuler(doc, ftL, walkT, [[0,0,0],[-12,0,0],[0,0,0],[18,0,0],[24,0,0],[14,0,0],[-8,0,0],[-6,0,0],[0,0,0]]),
      animRotEuler(doc, thR, walkT, [[0,0,0],[26,0,0],[12,0,0],[-20,0,-2],[-34,0,-4],[-12,0,-2],[16,0,0],[22,0,0],[0,0,0]]),
      animRotEuler(doc, ftR, walkT, [[0,0,0],[24,0,0],[14,0,0],[-8,0,0],[-12,0,0],[0,0,0],[18,0,0],[16,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const runT = [0, 0.09, 0.18, 0.27, 0.36, 0.45, 0.54, 0.63, 0.72];
  const run = {
    name: "Correr",
    duration: 0.72,
    channels: [
      animTransOffsets(doc, root, runT, [
        [0, 0.01 * h, 0], [0, -0.03 * h, 0], [0, 0.055 * h, 0], [0, 0.02 * h, 0], [0, -0.03 * h, 0],
        [0, 0.055 * h, 0], [0, 0.02 * h, 0], [0, -0.02 * h, 0], [0, 0.01 * h, 0]
      ]),
      animRotEuler(doc, torso, runT, [[12,0,0],[15,-14,0],[10,-6,0],[15,12,0],[15,14,0],[10,6,0],[15,-12,0],[12,-6,0],[12,0,0]]),
      animRotEuler(doc, earL, runT, [[0,0,0],[22,0,14],[-14,0,-8],[16,0,10],[22,0,14],[-14,0,-8],[16,0,10],[8,0,4],[0,0,0]]),
      animRotEuler(doc, earR, runT, [[0,0,0],[22,0,-14],[-14,0,8],[16,0,-10],[22,0,-14],[-14,0,8],[16,0,-10],[8,0,-4],[0,0,0]]),
      animRotEuler(doc, shL, runT, [[10,0,12],[46,0,14],[20,0,12],[-32,0,14],[-56,0,16],[-24,0,12],[24,0,12],[36,0,12],[10,0,12]]),
      animRotEuler(doc, pawL, runT, [[-35,0,0],[-28,0,0],[-35,0,0],[-48,0,0],[-55,0,0],[-42,0,0],[-32,0,0],[-30,0,0],[-35,0,0]]),
      animRotEuler(doc, shR, runT, [[-10,0,-12],[-56,0,-16],[-24,0,-12],[24,0,-12],[46,0,-14],[20,0,-12],[-32,0,-14],[-42,0,-12],[-10,0,-12]]),
      animRotEuler(doc, pawR, runT, [[-35,0,0],[-55,0,0],[-42,0,0],[-32,0,0],[-28,0,0],[-35,0,0],[-48,0,0],[-46,0,0],[-35,0,0]]),
      animRotEuler(doc, thL, runT, [[-10,0,0],[-54,0,6],[-20,0,4],[22,0,0],[42,0,0],[18,0,0],[-30,0,4],[-44,0,6],[-10,0,0]]),
      animRotEuler(doc, thR, runT, [[12,0,0],[42,0,0],[18,0,0],[-30,0,-4],[-54,0,-6],[-20,0,-4],[22,0,0],[34,0,0],[12,0,0]])
    ].filter(Boolean)
  };

  const danceT = [0, 0.20, 0.40, 0.60, 0.80, 1.00, 1.20, 1.40, 1.60];
  const dance = {
    name: "Baile",
    duration: 1.60,
    channels: [
      animTransOffsets(doc, root, danceT, [
        [0, 0, 0], [0.06 * w, -0.045 * h, 0], [0.03 * w, 0.02 * h, 0], [-0.06 * w, -0.045 * h, 0],
        [0, 0.015 * h, 0], [0.06 * w, -0.045 * h, 0], [0.02 * w, 0.02 * h, 0], [-0.06 * w, -0.045 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, root, danceT, [[0,0,0],[4,14,-10],[-4,6,-4],[4,-14,10],[0,0,0],[4,16,-10],[-4,6,-4],[4,-16,10],[0,0,0]]),
      animRotEuler(doc, torso, danceT, [[0,0,0],[-6,-14,12],[6,-4,4],[-6,14,-12],[4,0,0],[-8,-16,14],[6,-4,4],[-8,16,-14],[0,0,0]]),
      animRotEuler(doc, head, danceT, [[0,0,0],[12,10,-10],[-6,4,4],[12,-10,10],[-4,0,0],[14,12,-12],[-6,0,0],[14,-12,12],[0,0,0]]),
      animRotEuler(doc, snout, danceT, [[0,0,0],[-10,8,0],[8,-6,0],[-10,-8,0],[6,0,0],[-12,8,0],[8,0,0],[-12,-8,0],[0,0,0]]),
      animRotEuler(doc, earL, danceT, [[0,0,0],[-12,0,16],[10,0,-8],[-12,0,16],[6,0,0],[-14,0,18],[10,0,-6],[-14,0,18],[0,0,0]]),
      animRotEuler(doc, earR, danceT, [[0,0,0],[-12,0,-16],[10,0,8],[-12,0,-16],[6,0,0],[-14,0,-18],[10,0,6],[-14,0,-18],[0,0,0]]),
      animRotEuler(doc, shL, danceT, [[-35,0,25],[-110,10,65],[-55,0,35],[-125,-12,80],[-45,0,30],[-115,14,75],[-55,0,35],[-90,-10,55],[-35,0,25]]),
      animRotEuler(doc, shR, danceT, [[-35,0,-25],[-125,12,-80],[-55,0,-35],[-110,-10,-65],[-45,0,-30],[-90,10,-55],[-55,0,-35],[-115,-14,-75],[-35,0,-25]]),
      animRotEuler(doc, thL, danceT, [[0,0,0],[-28,0,8],[-6,0,2],[-16,0,-4],[0,0,0],[-30,0,10],[-6,0,2],[-16,0,-4],[0,0,0]]),
      animRotEuler(doc, thR, danceT, [[0,0,0],[-16,0,4],[-6,0,-2],[-28,0,-8],[0,0,0],[-16,0,4],[-6,0,-2],[-30,0,-10],[0,0,0]])
    ].filter(Boolean)
  };

  const punchT = [0, 0.16, 0.34, 0.48, 0.72, 0.92, 1.10];
  const punch = {
    name: "Golpear",
    duration: 1.10,
    channels: [
      animTransOffsets(doc, root, punchT, [
        [0, 0, 0], [0, -0.025 * h, 0], [0, -0.02 * h, 0.04 * w], [0, -0.025 * h, 0],
        [0, -0.02 * h, 0.04 * w], [0, -0.01 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, torso, punchT, [[0,0,0],[8,-18,0],[12,28,-6],[6,0,0],[12,-26,6],[4,-6,0],[0,0,0]]),
      animRotEuler(doc, head, punchT, [[0,0,0],[-4,18,0],[-6,-24,0],[-4,0,0],[-6,22,0],[-2,6,0],[0,0,0]]),
      animRotEuler(doc, shR, punchT, [[0,0,0],[-36,-18,-26],[-92,18,-8],[-56,0,-18],[-45,-10,-22],[-22,0,-10],[0,0,0]]),
      animRotEuler(doc, pawR, punchT, [[0,0,0],[-50,0,0],[-8,0,0],[-45,0,0],[-45,0,0],[-20,0,0],[0,0,0]]),
      animRotEuler(doc, shL, punchT, [[0,0,0],[-56,10,20],[-48,12,24],[-56,0,18],[-92,-18,8],[-25,0,10],[0,0,0]]),
      animRotEuler(doc, pawL, punchT, [[0,0,0],[-45,0,0],[-50,0,0],[-45,0,0],[-8,0,0],[-20,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const kickT = [0, 0.20, 0.38, 0.56, 0.74, 0.96, 1.20];
  const kick = {
    name: "Patada",
    duration: 1.20,
    channels: [
      animTransOffsets(doc, root, kickT, [
        [0, 0, 0], [-0.055 * w, -0.02 * h, 0], [-0.07 * w, -0.01 * h, 0], [-0.07 * w, 0, 0],
        [-0.055 * w, -0.02 * h, 0], [-0.025 * w, -0.01 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, root, kickT, [[0,0,0],[-4,-10,-8],[-10,-16,-12],[-14,-20,-14],[-8,-12,-10],[-3,-5,-4],[0,0,0]]),
      animRotEuler(doc, torso, kickT, [[0,0,0],[4,10,6],[-6,16,8],[-10,18,10],[-4,12,6],[0,4,2],[0,0,0]]),
      animRotEuler(doc, thL, kickT, [[0,0,0],[-40,0,10],[-76,0,14],[-92,0,16],[-68,0,12],[-24,0,5],[0,0,0]]),
      animRotEuler(doc, ftL, kickT, [[0,0,0],[42,0,0],[56,0,0],[-10,0,0],[46,0,0],[16,0,0],[0,0,0]]),
      animRotEuler(doc, shL, kickT, [[0,0,0],[-30,0,26],[20,0,38],[28,0,44],[-16,0,26],[-8,0,12],[0,0,0]]),
      animRotEuler(doc, shR, kickT, [[0,0,0],[-52,0,-24],[-64,0,-32],[-72,0,-36],[-48,0,-24],[-20,0,-10],[0,0,0]])
    ].filter(Boolean)
  };

  const jumpT = [0, 0.20, 0.34, 0.54, 0.74, 0.88, 1.00, 1.10];
  const jump = {
    name: "Salto",
    duration: 1.10,
    channels: [
      animTransOffsets(doc, root, jumpT, [
        [0, 0, 0], [0, -0.09 * h, 0], [0, 0.04 * h, 0], [0, 0.22 * h, 0],
        [0, 0.05 * h, 0], [0, -0.08 * h, 0], [0, -0.02 * h, 0], [0, 0, 0]
      ]),
      animRotEuler(doc, torso, jumpT, [[0,0,0],[16,0,0],[-6,0,0],[-12,0,0],[4,0,0],[14,0,0],[4,0,0],[0,0,0]]),
      animRotEuler(doc, earL, jumpT, [[0,0,0],[12,0,8],[-18,0,-10],[-26,0,18],[12,0,12],[18,0,12],[4,0,4],[0,0,0]]),
      animRotEuler(doc, earR, jumpT, [[0,0,0],[12,0,-8],[-18,0,10],[-26,0,-18],[12,0,-12],[18,0,-12],[4,0,-4],[0,0,0]]),
      animRotEuler(doc, shL, jumpT, [[0,0,0],[36,0,18],[-70,0,30],[-130,0,42],[-75,0,38],[-22,0,26],[-8,0,12],[0,0,0]]),
      animRotEuler(doc, shR, jumpT, [[0,0,0],[36,0,-18],[-70,0,-30],[-130,0,-42],[-75,0,-38],[-22,0,-26],[-8,0,-12],[0,0,0]]),
      animRotEuler(doc, thL, jumpT, [[0,0,0],[-42,0,8],[6,0,0],[-36,0,10],[-12,0,4],[-38,0,8],[-10,0,2],[0,0,0]]),
      animRotEuler(doc, thR, jumpT, [[0,0,0],[-42,0,-8],[6,0,0],[-36,0,-10],[-12,0,-4],[-38,0,-8],[-10,0,-2],[0,0,0]])
    ].filter(Boolean)
  };

  return [walk, run, dance, punch, kick, jump];
}

function buildArmAnimations(doc, base, box) {
  const h = Math.max(box.size.y, 0.15);
  const b = base + 0, shoulder = base + 1, upper = base + 2, elbow = base + 3;
  const forearm = base + 4, wrist = base + 5, gripper = base + 6;

  const walkT = [0, 0.30, 0.60, 0.90, 1.20];
  const walk = {
    name: "Caminata",
    duration: 1.20,
    channels: [
      animRotEuler(doc, shoulder, walkT, [[0,0,0],[12,24,0],[0,0,0],[-12,-24,0],[0,0,0]]),
      animRotEuler(doc, upper, walkT, [[0,0,0],[-18,0,10],[0,0,0],[18,0,-10],[0,0,0]]),
      animRotEuler(doc, elbow, walkT, [[0,0,0],[-32,0,0],[10,0,0],[-28,0,0],[0,0,0]]),
      animRotEuler(doc, wrist, walkT, [[0,0,0],[16,0,20],[0,0,0],[-16,0,-20],[0,0,0]])
    ].filter(Boolean)
  };

  const runT = [0, 0.18, 0.36, 0.54, 0.72];
  const run = {
    name: "Correr",
    duration: 0.72,
    channels: [
      animRotEuler(doc, b, runT, [[0,0,0],[0,22,0],[0,0,0],[0,-22,0],[0,0,0]]),
      animRotEuler(doc, shoulder, runT, [[0,0,0],[-24,0,12],[0,0,0],[24,0,-12],[0,0,0]]),
      animRotEuler(doc, elbow, runT, [[0,0,0],[42,0,0],[-10,0,0],[42,0,0],[0,0,0]]),
      animRotEuler(doc, gripper, runT, [[0,0,0],[-26,18,0],[14,0,0],[-26,-18,0],[0,0,0]])
    ].filter(Boolean)
  };

  const danceT = [0, 0.40, 0.80, 1.20, 1.60];
  const dance = {
    name: "Baile",
    duration: 1.60,
    channels: [
      animRotEuler(doc, b, danceT, [[0,0,0],[8,35,12],[-8,0,-12],[8,-35,10],[0,0,0]]),
      animRotEuler(doc, upper, danceT, [[0,0,0],[-22,0,-20],[22,0,20],[-18,0,-16],[0,0,0]]),
      animRotEuler(doc, elbow, danceT, [[0,0,0],[36,15,0],[-32,-15,0],[30,10,0],[0,0,0]]),
      animRotEuler(doc, forearm, danceT, [[0,0,0],[0,0,28],[0,0,-28],[0,0,24],[0,0,0]]),
      animRotEuler(doc, wrist, danceT, [[0,0,0],[-25,30,0],[25,-30,0],[-20,20,0],[0,0,0]])
    ].filter(Boolean)
  };

  const punchT = [0, 0.22, 0.46, 0.74, 1.10];
  const punch = {
    name: "Golpear",
    duration: 1.10,
    channels: [
      animRotEuler(doc, shoulder, punchT, [[0,0,0],[28,0,0],[-48,0,0],[-18,0,0],[0,0,0]]),
      animRotEuler(doc, elbow, punchT, [[0,0,0],[-65,0,0],[12,0,0],[-22,0,0],[0,0,0]]),
      animRotEuler(doc, wrist, punchT, [[0,0,0],[-20,0,0],[18,0,90],[10,0,30],[0,0,0]]),
      animRotEuler(doc, gripper, punchT, [[0,0,0],[-25,0,0],[28,0,0],[10,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const kickT = [0, 0.30, 0.65, 1.00, 1.30];
  const kick = {
    name: "Patada",
    duration: 1.30,
    channels: [
      animRotEuler(doc, b, kickT, [[0,0,0],[0,-55,0],[0,65,0],[0,20,0],[0,0,0]]),
      animRotEuler(doc, elbow, kickT, [[0,0,0],[-25,0,18],[35,0,-22],[12,0,-8],[0,0,0]]),
      animRotEuler(doc, forearm, kickT, [[0,0,0],[0,0,-40],[0,0,45],[0,0,15],[0,0,0]]),
      animRotEuler(doc, gripper, kickT, [[0,0,0],[-20,0,0],[30,0,0],[10,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  const jumpT = [0, 0.22, 0.54, 0.86, 1.10];
  const jump = {
    name: "Salto",
    duration: 1.10,
    channels: [
      animTransOffsets(doc, b, jumpT, [[0,0,0],[0,-0.06*h,0],[0,0.18*h,0],[0,-0.04*h,0],[0,0,0]]),
      animRotEuler(doc, shoulder, jumpT, [[0,0,0],[26,0,0],[-24,0,0],[16,0,0],[0,0,0]]),
      animRotEuler(doc, elbow, jumpT, [[0,0,0],[-48,0,0],[24,0,0],[-28,0,0],[0,0,0]]),
      animRotEuler(doc, gripper, jumpT, [[0,0,0],[-18,0,0],[26,0,0],[-12,0,0],[0,0,0]])
    ].filter(Boolean)
  };

  return [walk, run, dance, punch, kick, jump];
}

function buildTemplateAnimations(templateId, doc, baseJointIdx, worldBox) {
  if (templateId === "PLUSH_BEAR") return buildPlushBearAnimations(doc, baseJointIdx, worldBox);
  if (templateId === "ARM") return buildArmAnimations(doc, baseJointIdx, worldBox);
  return buildHumanoidAnimations(doc, baseJointIdx, worldBox);
}

export function insertTemplateSkeleton(doc, templateId = "HUMANOID") {
  if (!doc || !doc.meshes || doc.meshes.length === 0) return -1;
  const tpl = SKELETON_TEMPLATES.find(t => t.id === templateId) || SKELETON_TEMPLATES[0];
  const oldMeshNodes = doc.nodes.filter(n => n.meshIndex >= 0 && doc.meshes[n.meshIndex]);
  if (oldMeshNodes.length === 0) return -1;

  const worldsBefore = computeWorldMatrices(doc);
  const bakedMeshes = new Set();
  let minX = Infinity, minY = Infinity, minZ = Infinity;
  let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;

  for (const node of oldMeshNodes) {
    const mesh = doc.meshes[node.meshIndex];
    const alreadyBaked = bakedMeshes.has(node.meshIndex);
    bakedMeshes.add(node.meshIndex);
    const nw = worldsBefore[node.index] || new Mat4();
    const skin = node.skinIndex >= 0 ? doc.skins[node.skinIndex] : null;
    const jointMats = skin ? skin.joints.map((jn, j) => (worldsBefore[jn] || new Mat4()).mul(skin.inverseBindMatrices[j] || new Mat4())) : null;

    for (const prim of mesh.primitives) {
      const pos = prim.positions, nrm = prim.normals, jts = prim.joints, wts = prim.weights;
      const canSkin = !alreadyBaked && jointMats && jointMats.length > 0 && jts && wts &&
        jts.length >= prim.vertexCount * 4 && wts.length >= prim.vertexCount * 4;

      for (let v = 0; v < prim.vertexCount; v++) {
        const p3 = v * 3;
        let vx = pos[p3], vy = pos[p3 + 1], vz = pos[p3 + 2];
        let nx = nrm[p3], ny = nrm[p3 + 1], nz = nrm[p3 + 2];

        if (!alreadyBaked) {
          if (canSkin) {
            const j4 = v * 4;
            let sx = 0, sy = 0, sz = 0, snx = 0, sny = 0, snz = 0, tw = 0;
            for (let k = 0; k < 4; k++) {
              const w = wts[j4 + k];
              if (w <= 1e-5) continue;
              const mat = jointMats[jts[j4 + k]];
              if (!mat) continue;
              const m = mat.m;
              sx += (m[0] * vx + m[4] * vy + m[8] * vz + m[12]) * w;
              sy += (m[1] * vx + m[5] * vy + m[9] * vz + m[13]) * w;
              sz += (m[2] * vx + m[6] * vy + m[10] * vz + m[14]) * w;
              snx += (m[0] * nx + m[4] * ny + m[8] * nz) * w;
              sny += (m[1] * nx + m[5] * ny + m[9] * nz) * w;
              snz += (m[2] * nx + m[6] * ny + m[10] * nz) * w;
              tw += w;
            }
            if (tw > 1e-4) {
              vx = sx; vy = sy; vz = sz;
              const nn = new Vec3(snx, sny, snz).normalized();
              nx = nn.x; ny = nn.y; nz = nn.z;
            } else {
              const wp = nw.transformPoint(new Vec3(vx, vy, vz));
              const wn = nw.transformDirection(new Vec3(nx, ny, nz)).normalized();
              vx = wp.x; vy = wp.y; vz = wp.z; nx = wn.x; ny = wn.y; nz = wn.z;
            }
          } else {
            const wp = nw.transformPoint(new Vec3(vx, vy, vz));
            const wn = nw.transformDirection(new Vec3(nx, ny, nz)).normalized();
            vx = wp.x; vy = wp.y; vz = wp.z; nx = wn.x; ny = wn.y; nz = wn.z;
          }
          pos[p3] = vx; pos[p3 + 1] = vy; pos[p3 + 2] = vz;
          nrm[p3] = nx; nrm[p3 + 1] = ny; nrm[p3 + 2] = nz;
        }
        if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
        if (vy < minY) minY = vy; if (vy > maxY) maxY = vy;
        if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;
      }
    }
  }

  if (!Number.isFinite(minX) || !Number.isFinite(maxX)) {
    minX = -0.5; minY = 0; minZ = -0.5; maxX = 0.5; maxY = 1.6; maxZ = 0.5;
  }
  const minV = new Vec3(minX, minY, minZ);
  const maxV = new Vec3(maxX, maxY, maxZ);
  const sizeV = maxV.sub(minV);
  const worldBox = {
    min: minV,
    max: maxV,
    center: minV.add(maxV).scale(0.5),
    size: sizeV,
    radius: Math.max(sizeV.length() * 0.5, 0.5)
  };

  const specs = getTemplateSpecs(tpl.id, worldBox);
  const cx = worldBox.center.x, cz = worldBox.center.z, bMinY = worldBox.min.y;
  const w = Math.max(worldBox.size.x, 0.15);
  const h = Math.max(worldBox.size.y, 0.15);
  const d = Math.max(worldBox.size.z, 0.15);
  const jointWorldPositions = specs.map(([, , nx, ny, nz]) => new Vec3(cx + nx * w, bMinY + ny * h, cz + nz * d));

  doc.nodes = [];
  doc.sceneRoots = [];
  doc.skins = [];
  doc.animations = [];

  oldMeshNodes.forEach((old, idx) => {
    doc.nodes.push({
      index: idx,
      name: old.name,
      children: [],
      parentIndex: -1,
      translation: new Vec3(0, 0, 0),
      rotation: new Quat(0, 0, 0, 1),
      scale: new Vec3(1, 1, 1),
      meshIndex: old.meshIndex,
      skinIndex: 0,
      isJoint: false,
      restTranslation: new Vec3(0, 0, 0),
      restRotation: new Quat(0, 0, 0, 1),
      restScale: new Vec3(1, 1, 1)
    });
    doc.sceneRoots.push(idx);
  });

  const baseJointIdx = doc.nodes.length;
  const jointIndices = [];
  const ibms = [];

  specs.forEach(([jName, parentLocal], i) => {
    const nodeIdx = baseJointIdx + i;
    const parentGlobal = parentLocal >= 0 ? baseJointIdx + parentLocal : -1;
    const wPos = jointWorldPositions[i];
    const pPos = parentLocal >= 0 ? jointWorldPositions[parentLocal] : new Vec3(0, 0, 0);
    const localPos = wPos.sub(pPos);
    doc.nodes.push({
      index: nodeIdx,
      name: jName,
      children: [],
      parentIndex: parentGlobal,
      translation: localPos,
      rotation: new Quat(0, 0, 0, 1),
      scale: new Vec3(1, 1, 1),
      meshIndex: -1,
      skinIndex: -1,
      isJoint: true,
      restTranslation: localPos.clone(),
      restRotation: new Quat(0, 0, 0, 1),
      restScale: new Vec3(1, 1, 1)
    });
    if (parentGlobal >= 0) doc.nodes[parentGlobal].children.push(nodeIdx);
    else doc.sceneRoots.push(nodeIdx);
    jointIndices.push(nodeIdx);
    ibms.push(Mat4.translation(wPos).inverted());
  });

  doc.skins.push({
    index: 0,
    name: `Esqueleto_${tpl.skinSuffix}`,
    skeletonNodeIndex: baseJointIdx,
    joints: jointIndices,
    inverseBindMatrices: ibms
  });

  const childrenByLocal = specs.map(() => []);
  specs.forEach(([, pLocal], i) => { if (pLocal >= 0) childrenByLocal[pLocal].push(i); });
  const boneSegments = specs.map(([, pLocal], i) => {
    const p = jointWorldPositions[i];
    const ch = childrenByLocal[i];
    if (ch.length > 0) return ch.map(cIdx => [p, p.lerp(jointWorldPositions[cIdx], 0.65)]);
    if (pLocal >= 0) return [[jointWorldPositions[pLocal].lerp(p, 0.55), p]];
    return [[p, p]];
  });

  const sigma = Math.max(worldBox.radius * 0.22, 0.06);
  const twoSigmaSq = 2 * sigma * sigma;

  for (const mesh of doc.meshes) {
    for (const prim of mesh.primitives) {
      const vc = prim.vertexCount;
      const jts = new Int32Array(vc * 4);
      const wts = new Float32Array(vc * 4);
      const pos = prim.positions;
      for (let v = 0; v < vc; v++) {
        const p3 = v * 3;
        const wp = new Vec3(pos[p3], pos[p3 + 1], pos[p3 + 2]);
        let b0 = 0, b1 = 0, b2 = 0, b3 = 0;
        let w0 = -1, w1 = -1, w2 = -1, w3 = -1;
        for (let j = 0; j < boneSegments.length; j++) {
          let minD = Infinity;
          for (const [a, b] of boneSegments[j]) {
            const dSeg = pointToSegmentDist(wp, a, b);
            if (dSeg < minD) minD = dSeg;
          }
          const sc = Math.exp(-(minD * minD) / twoSigmaSq);
          if (sc > w0) {
            w3 = w2; b3 = b2; w2 = w1; b2 = b1; w1 = w0; b1 = b0; w0 = sc; b0 = j;
          } else if (sc > w1) {
            w3 = w2; b3 = b2; w2 = w1; b2 = b1; w1 = sc; b1 = j;
          } else if (sc > w2) {
            w3 = w2; b3 = b2; w2 = sc; b2 = j;
          } else if (sc > w3) {
            w3 = sc; b3 = j;
          }
        }
        const idxs = [b0, b1, b2, b3];
        const ws = [Math.max(0, w0), Math.max(0, w1), Math.max(0, w2), Math.max(0, w3)];
        const sum = ws[0] + ws[1] + ws[2] + ws[3];
        const j4 = v * 4;
        if (sum > 1e-6) {
          for (let k = 0; k < 4; k++) { jts[j4 + k] = idxs[k]; wts[j4 + k] = ws[k] / sum; }
        } else {
          jts[j4] = b0; wts[j4] = 1;
        }
      }
      prim.joints = jts;
      prim.weights = wts;
    }
  }

  doc.animations = buildTemplateAnimations(tpl.id, doc, baseJointIdx, worldBox);

  doc.boundingBox = worldBox;
  doc.autoRigAdded = true;
  doc.weightsModified = true;
  doc.geometryModified = true;
  doc.geometryVersion = (doc.geometryVersion || 0) + 1;
  return baseJointIdx;
}

export function createAutoSkeleton(doc) {
  return insertTemplateSkeleton(doc, "HUMANOID");
}

export function paintWeightsInSphere(doc, targetNodeIndex, centerWorld, radiusWorld, strength, action, rigid = false) {
  if (radiusWorld <= 1e-5) return 0;
  const worlds = computeWorldMatrices(doc);
  let modified = 0;

  for (const node of doc.nodes) {
    if (node.meshIndex < 0 || node.skinIndex < 0) continue;
    const mesh = doc.meshes[node.meshIndex];
    const skin = doc.skins[node.skinIndex];
    if (!mesh || !skin) continue;
    const targetSlot = skin.joints.indexOf(targetNodeIndex);
    if (targetSlot < 0) continue;

    const parentNode = doc.nodes[targetNodeIndex]?.parentIndex ?? -1;
    const parentSlot = parentNode >= 0 ? skin.joints.indexOf(parentNode) : -1;
    const fallbackSlot = parentSlot >= 0 ? parentSlot : (targetSlot !== 0 ? 0 : (skin.joints.length > 1 ? 1 : 0));

    const jointMats = skin.joints.map((jn, j) => (worlds[jn] || new Mat4()).mul(skin.inverseBindMatrices[j] || new Mat4()));
    const rSq = radiusWorld * radiusWorld;

    for (const prim of mesh.primitives) {
      const jts = prim.joints, wts = prim.weights, pos = prim.positions;
      if (!jts || !wts) continue;

      for (let v = 0; v < prim.vertexCount; v++) {
        const p3 = v * 3;
        const px = pos[p3], py = pos[p3 + 1], pz = pos[p3 + 2];
        const j4 = v * 4;
        let sx = 0, sy = 0, sz = 0, tw = 0;
        for (let k = 0; k < 4; k++) {
          const w = wts[j4 + k];
          if (w <= 1e-5) continue;
          const mat = jointMats[jts[j4 + k]];
          if (!mat) continue;
          const m = mat.m;
          sx += (m[0] * px + m[4] * py + m[8] * pz + m[12]) * w;
          sy += (m[1] * px + m[5] * py + m[9] * pz + m[13]) * w;
          sz += (m[2] * px + m[6] * py + m[10] * pz + m[14]) * w;
          tw += w;
        }
        const unalloc = Math.max(0, 1 - tw);
        const wp = tw > 1e-4 ? new Vec3(sx + px * unalloc, sy + py * unalloc, sz + pz * unalloc) : new Vec3(px, py, pz);
        const dx = wp.x - centerWorld.x, dy = wp.y - centerWorld.y, dz = wp.z - centerWorld.z;
        const dSq = dx * dx + dy * dy + dz * dz;
        if (dSq > rSq) continue;

        const dist = Math.sqrt(dSq);
        const falloff = rigid ? 1 : (() => { const t = Math.max(0, Math.min(1, 1 - dist / radiusWorld)); return t * t * (3 - 2 * t); })();
        const factor = Math.max(0, Math.min(1, falloff * strength));
        if (factor <= 1e-4) continue;

        applyVertexWeightJs(jts, wts, j4, targetSlot, fallbackSlot, factor, action);
        modified++;
      }
    }
  }
  if (modified > 0) doc.weightsModified = true;
  return modified;
}

function applyVertexWeightJs(jts, wts, j4, targetSlot, fallbackSlot, factor, action) {
  if (action === "SET_FULL" && factor >= 0.99) {
    jts[j4] = targetSlot; wts[j4] = 1;
    jts[j4 + 1] = fallbackSlot; wts[j4 + 1] = 0;
    jts[j4 + 2] = 0; wts[j4 + 2] = 0;
    jts[j4 + 3] = 0; wts[j4 + 3] = 0;
    return;
  }
  let foundIdx = -1, minIdx = 0, minW = Infinity;
  for (let k = 0; k < 4; k++) {
    if (jts[j4 + k] === targetSlot) { foundIdx = k; break; }
    if (wts[j4 + k] < minW) { minW = wts[j4 + k]; minIdx = k; }
  }
  const slotPos = foundIdx >= 0 ? foundIdx : (() => { jts[j4 + minIdx] = targetSlot; wts[j4 + minIdx] = 0; return minIdx; })();
  const curW = wts[j4 + slotPos];
  const newW = action === "SUBTRACT"
    ? Math.max(0, Math.min(1, curW * (1 - factor)))
    : Math.max(0, Math.min(1, curW + factor * (1 - curW)));

  let otherSum = 0;
  for (let k = 0; k < 4; k++) if (k !== slotPos) otherSum += wts[j4 + k];
  if (newW >= 0.999) {
    for (let k = 0; k < 4; k++) wts[j4 + k] = k === slotPos ? 1 : 0;
    return;
  }
  const rem = 1 - newW;
  if (otherSum > 1e-5) {
    const sc = rem / otherSum;
    for (let k = 0; k < 4; k++) wts[j4 + k] = k === slotPos ? newW : wts[j4 + k] * sc;
  } else {
    for (let k = 0; k < 4; k++) wts[j4 + k] = k === slotPos ? newW : 0;
  }
}

export function clearNodeWeights(doc, targetNodeIndex) {
  let affected = 0;
  for (const node of doc.nodes) {
    if (node.meshIndex < 0 || node.skinIndex < 0) continue;
    const mesh = doc.meshes[node.meshIndex];
    const skin = doc.skins[node.skinIndex];
    if (!mesh || !skin) continue;
    const targetSlot = skin.joints.indexOf(targetNodeIndex);
    if (targetSlot < 0) continue;

    for (const prim of mesh.primitives) {
      const jts = prim.joints;
      const wts = prim.weights;
      if (!jts || !wts) continue;
      for (let v = 0; v < prim.vertexCount; v++) {
        const j4 = v * 4;
        let removedAny = false;
        let remSum = 0;
        for (let k = 0; k < 4; k++) {
          if (jts[j4 + k] === targetSlot) {
            if (wts[j4 + k] > 1e-5) removedAny = true;
            wts[j4 + k] = 0;
            jts[j4 + k] = 0;
          } else {
            remSum += wts[j4 + k];
          }
        }
        if (removedAny) {
          if (remSum > 1e-5) {
            const inv = 1 / remSum;
            for (let k = 0; k < 4; k++) wts[j4 + k] *= inv;
          }
          affected++;
        }
      }
    }
  }
  if (affected > 0) doc.weightsModified = true;
  return affected;
}

export function clearAllWeights(doc) {
  let cleared = 0;
  for (const node of doc.nodes) {
    if (node.meshIndex < 0 || node.skinIndex < 0) continue;
    const mesh = doc.meshes[node.meshIndex];
    if (!mesh) continue;
    for (const prim of mesh.primitives) {
      const vc = prim.vertexCount;
      const jts = prim.joints || (prim.joints = new Int32Array(vc * 4));
      const wts = prim.weights || (prim.weights = new Float32Array(vc * 4));
      jts.fill(0);
      wts.fill(0);
      cleared += vc;
    }
  }
  if (cleared > 0) doc.weightsModified = true;
  return cleared;
}

export function recomputeAllAutoWeights(doc) {
  const worlds = computeWorldMatrices(doc);
  const sigma = Math.max(doc.boundingBox.radius * 0.28, 0.12);
  const twoSigmaSq = 2 * sigma * sigma;
  let updated = 0;

  for (const node of doc.nodes) {
    if (node.meshIndex < 0 || node.skinIndex < 0) continue;
    const mesh = doc.meshes[node.meshIndex];
    const skin = doc.skins[node.skinIndex];
    if (!mesh || !skin || skin.joints.length === 0) continue;

    const jointPositions = skin.joints.map(jn => (worlds[jn] || new Mat4()).extractTranslation());
    for (const prim of mesh.primitives) {
      const vc = prim.vertexCount;
      const jts = prim.joints || (prim.joints = new Int32Array(vc * 4));
      const wts = prim.weights || (prim.weights = new Float32Array(vc * 4));
      const pos = prim.positions;
      for (let v = 0; v < vc; v++) {
        const p3 = v * 3;
        const wp = new Vec3(pos[p3], pos[p3 + 1], pos[p3 + 2]);
        const top = jointPositions.map((jp, jIdx) => {
          const d = wp.sub(jp);
          return [jIdx, Math.exp(-(d.x * d.x + d.y * d.y + d.z * d.z) / twoSigmaSq)];
        }).sort((a, b) => b[1] - a[1]);

        let sum = 0;
        for (let k = 0; k < 4; k++) {
          if (k < top.length) { jts[v * 4 + k] = top[k][0]; wts[v * 4 + k] = top[k][1]; sum += top[k][1]; }
          else { jts[v * 4 + k] = 0; wts[v * 4 + k] = 0; }
        }
        if (sum > 1e-6) for (let k = 0; k < 4; k++) wts[v * 4 + k] /= sum;
        else wts[v * 4] = 1;
        updated++;
      }
    }
  }
  if (updated > 0) doc.weightsModified = true;
  return updated;
}

export function exportGlbBytes(doc) {
  const json = JSON.parse(JSON.stringify(doc.rootJson));
  const quantize = !!doc.quantizeAttributes;
  const compactMode = !!(doc.geometryModified || doc.texturesModified || quantize);
  const origBufferViews = json.bufferViews || [];
  const origAccessors = json.accessors || [];

  const chunks = compactMode ? [] : [new Uint8Array(doc.binChunk)];
  let binLen = compactMode ? 0 : doc.binChunk.length;

  function padBin4() {
    const pad = (4 - (binLen % 4)) % 4;
    if (pad > 0) {
      chunks.push(new Uint8Array(pad));
      binLen += pad;
    }
  }
  function pushBytes(u8) {
    chunks.push(u8);
    binLen += u8.length;
  }

  json.bufferViews = compactMode ? [] : (json.bufferViews || []);
  json.accessors = compactMode ? [] : (json.accessors || []);
  json.scenes = json.scenes || [{}];
  const sIdx = Math.max(0, Math.min(json.scenes.length - 1, json.scene ?? 0));
  json.scenes[sIdx].nodes = [...doc.sceneRoots];
  json.scene = sIdx;

  function writeFloatAccessor(arr, type, count, withBounds = false) {
    padBin4();
    const off = binLen;
    const buf = new ArrayBuffer(arr.length * 4);
    const dv = new DataView(buf);
    let minX = Infinity, minY = Infinity, minZ = Infinity;
    let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
    if (withBounds) {
      for (let i = 0; i + 2 < arr.length; i += 3) {
        const x = arr[i], y = arr[i + 1], z = arr[i + 2];
        if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z;
        if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z;
        dv.setFloat32(i * 4, x, true);
        dv.setFloat32((i + 1) * 4, y, true);
        dv.setFloat32((i + 2) * 4, z, true);
      }
    } else {
      for (let i = 0; i < arr.length; i++) dv.setFloat32(i * 4, arr[i], true);
    }
    pushBytes(new Uint8Array(buf));
    const bv = json.bufferViews.length;
    json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: buf.byteLength });
    const acc = json.accessors.length;
    const accObj = { bufferView: bv, componentType: 5126, count, type };
    if (withBounds && count > 0 && Number.isFinite(minX) && Number.isFinite(maxX)) {
      accObj.min = [minX, minY, minZ];
      accObj.max = [maxX, maxY, maxZ];
    }
    json.accessors.push(accObj);
    return acc;
  }

  function writeIndexAccessor(indices) {
    let maxIdx = 0;
    for (let i = 0; i < indices.length; i++) if (indices[i] > maxIdx) maxIdx = indices[i];
    const useUint = maxIdx > 65535;
    padBin4();
    const off = binLen;
    const buf = new ArrayBuffer(indices.length * (useUint ? 4 : 2));
    const dv = new DataView(buf);
    if (useUint) {
      for (let i = 0; i < indices.length; i++) dv.setUint32(i * 4, indices[i], true);
    } else {
      for (let i = 0; i < indices.length; i++) dv.setUint16(i * 2, indices[i], true);
    }
    pushBytes(new Uint8Array(buf));
    const bv = json.bufferViews.length;
    json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: buf.byteLength });
    const acc = json.accessors.length;
    json.accessors.push({
      bufferView: bv,
      componentType: useUint ? 5125 : 5123,
      count: indices.length,
      type: "SCALAR"
    });
    return acc;
  }

  function writeJointsAndWeights(prim, attrs) {
    if (!prim.joints || !prim.weights) return;
    let maxJ = 0;
    for (let i = 0; i < prim.joints.length; i++) if (prim.joints[i] > maxJ) maxJ = prim.joints[i];
    const useU8Joints = quantize && maxJ <= 255;

    padBin4();
    const jOff = binLen;
    if (useU8Joints) {
      const jU8 = new Uint8Array(prim.joints.length);
      for (let i = 0; i < prim.joints.length; i++) jU8[i] = Math.max(0, Math.min(255, prim.joints[i]));
      pushBytes(jU8);
      const jBv = json.bufferViews.length;
      json.bufferViews.push({ buffer: 0, byteOffset: jOff, byteLength: jU8.byteLength });
      const jAcc = json.accessors.length;
      json.accessors.push({ bufferView: jBv, componentType: 5121, count: prim.vertexCount, type: "VEC4" });
      attrs.JOINTS_0 = jAcc;
    } else {
      const jBuf = new ArrayBuffer(prim.joints.length * 2);
      const jDv = new DataView(jBuf);
      for (let i = 0; i < prim.joints.length; i++) jDv.setUint16(i * 2, prim.joints[i], true);
      pushBytes(new Uint8Array(jBuf));
      const jBv = json.bufferViews.length;
      json.bufferViews.push({ buffer: 0, byteOffset: jOff, byteLength: jBuf.byteLength });
      const jAcc = json.accessors.length;
      json.accessors.push({ bufferView: jBv, componentType: 5123, count: prim.vertexCount, type: "VEC4" });
      attrs.JOINTS_0 = jAcc;
    }

    if (quantize) {
      padBin4();
      const wOff = binLen;
      const wU8 = new Uint8Array(prim.vertexCount * 4);
      for (let v = 0; v < prim.vertexCount; v++) {
        const b = v * 4;
        let sum = 0, maxK = 0, maxV = -1;
        for (let k = 0; k < 4; k++) {
          const w = Math.max(0, Math.min(1, prim.weights[b + k] || 0));
          const qv = Math.max(0, Math.min(255, Math.round(w * 255)));
          wU8[b + k] = qv;
          sum += qv;
          if (qv > maxV) { maxV = qv; maxK = k; }
        }
        if (sum > 0 && sum !== 255) {
          wU8[b + maxK] = Math.max(0, Math.min(255, wU8[b + maxK] + (255 - sum)));
        }
      }
      pushBytes(wU8);
      const wBv = json.bufferViews.length;
      json.bufferViews.push({ buffer: 0, byteOffset: wOff, byteLength: wU8.byteLength });
      const wAcc = json.accessors.length;
      json.accessors.push({ bufferView: wBv, componentType: 5121, normalized: true, count: prim.vertexCount, type: "VEC4" });
      attrs.WEIGHTS_0 = wAcc;
    } else {
      attrs.WEIGHTS_0 = writeFloatAccessor(prim.weights, "VEC4", prim.vertexCount, false);
    }
  }

  function writeQuantizedTexCoords(uv, count) {
    let unitRange = true;
    for (let i = 0; i < uv.length; i++) {
      const v = uv[i];
      if (!Number.isFinite(v) || v < 0 || v > 1) { unitRange = false; break; }
    }
    if (!quantize || !unitRange) {
      return writeFloatAccessor(uv, "VEC2", count, false);
    }
    padBin4();
    const off = binLen;
    const buf = new ArrayBuffer(uv.length * 2);
    const dv = new DataView(buf);
    for (let i = 0; i < uv.length; i++) {
      dv.setUint16(i * 2, Math.max(0, Math.min(65535, Math.round(uv[i] * 65535))), true);
    }
    pushBytes(new Uint8Array(buf));
    const bv = json.bufferViews.length;
    json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: buf.byteLength });
    const acc = json.accessors.length;
    json.accessors.push({ bufferView: bv, componentType: 5123, normalized: true, count, type: "VEC2" });
    return acc;
  }

  function writeQuantizedColors(col, count) {
    if (!quantize) return writeFloatAccessor(col, "VEC3", count, false);
    padBin4();
    const off = binLen;
    const u8 = new Uint8Array(count * 4);
    for (let v = 0; v < count; v++) {
      const s = v * 3, d = v * 4;
      u8[d]     = Math.max(0, Math.min(255, Math.round((col[s]     ?? 1) * 255)));
      u8[d + 1] = Math.max(0, Math.min(255, Math.round((col[s + 1] ?? 1) * 255)));
      u8[d + 2] = Math.max(0, Math.min(255, Math.round((col[s + 2] ?? 1) * 255)));
      u8[d + 3] = 255;
    }
    pushBytes(u8);
    const bv = json.bufferViews.length;
    json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: u8.byteLength });
    const acc = json.accessors.length;
    json.accessors.push({ bufferView: bv, componentType: 5121, normalized: true, count, type: "VEC4" });
    return acc;
  }

  json.nodes = doc.nodes.map(n => {
    const orig = json.nodes?.[n.index] ? { ...json.nodes[n.index] } : {};
    delete orig.matrix;
    orig.name = n.name;
    orig.translation = [n.translation.x, n.translation.y, n.translation.z];
    orig.rotation = [n.rotation.x, n.rotation.y, n.rotation.z, n.rotation.w];
    orig.scale = [n.scale.x, n.scale.y, n.scale.z];
    if (n.children.length > 0) orig.children = [...n.children]; else delete orig.children;
    if (n.meshIndex >= 0) orig.mesh = n.meshIndex; else delete orig.mesh;
    if (n.skinIndex >= 0) orig.skin = n.skinIndex; else delete orig.skin;
    return orig;
  });

  if ((compactMode || doc.autoRigAdded || doc.weightsModified) && Array.isArray(json.meshes)) {
    for (const mesh of doc.meshes) {
      for (const prim of mesh.primitives) {
        const pObj = json.meshes[mesh.index]?.primitives?.[prim.primitiveIndex];
        if (!pObj) continue;
        pObj.attributes = pObj.attributes || {};

        if (compactMode) {
          const newAttrs = {
            POSITION: writeFloatAccessor(prim.positions, "VEC3", prim.vertexCount, true),
            NORMAL: writeFloatAccessor(prim.normals, "VEC3", prim.vertexCount, false)
          };
          if (prim.texCoords && prim.texCoords.length >= prim.vertexCount * 2) {
            newAttrs.TEXCOORD_0 = writeQuantizedTexCoords(prim.texCoords, prim.vertexCount);
          }
          if (prim.colors && prim.colors.length >= prim.vertexCount * 3) {
            newAttrs.COLOR_0 = writeQuantizedColors(prim.colors, prim.vertexCount);
          }
          writeJointsAndWeights(prim, newAttrs);
          pObj.attributes = newAttrs;
          delete pObj.targets;
          if (prim.indices && prim.indices.length > 0) {
            pObj.indices = writeIndexAccessor(prim.indices);
          }
        } else if (doc.autoRigAdded || doc.weightsModified) {
          writeJointsAndWeights(prim, pObj.attributes);
        }
      }
    }
    if (compactMode && Array.isArray(json.materials)) {
      for (const mat of json.materials) {
        if (mat?.pbrMetallicRoughness?.baseColorTexture) delete mat.pbrMetallicRoughness.baseColorTexture.texCoord;
        if (mat?.extensions?.KHR_materials_pbrSpecularGlossiness?.diffuseTexture) {
          delete mat.extensions.KHR_materials_pbrSpecularGlossiness.diffuseTexture.texCoord;
        }
      }
    }
  }

  function writeScalarTimesAccessor(times) {
    padBin4();
    const off = binLen;
    const buf = new ArrayBuffer(times.length * 4);
    const dv = new DataView(buf);
    let minT = Infinity, maxT = -Infinity;
    for (let i = 0; i < times.length; i++) {
      const t = times[i];
      if (t < minT) minT = t;
      if (t > maxT) maxT = t;
      dv.setFloat32(i * 4, t, true);
    }
    pushBytes(new Uint8Array(buf));
    const bv = json.bufferViews.length;
    json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: buf.byteLength });
    const acc = json.accessors.length;
    const accObj = { bufferView: bv, componentType: 5126, count: times.length, type: "SCALAR" };
    if (times.length > 0 && Number.isFinite(minT) && Number.isFinite(maxT)) {
      accObj.min = [minT];
      accObj.max = [maxT];
    }
    json.accessors.push(accObj);
    return acc;
  }

  if (compactMode || doc.autoRigAdded) {
    if (!doc.animations || doc.animations.length === 0) {
      delete json.animations;
    } else {
      const outAnims = [];
      for (const anim of doc.animations) {
        const samplers = [];
        const channels = [];
        for (const ch of (anim.channels || [])) {
          if (!ch.times || ch.times.length === 0) continue;
          if (ch.targetNode < 0 || ch.targetNode >= doc.nodes.length) continue;
          const accType = ch.path === "rotation" ? "VEC4" : "VEC3";
          const compCount = ch.path === "rotation" ? 4 : 3;
          const expectedLen = ch.times.length * compCount;
          let vals = ch.values;
          if (!vals || vals.length !== expectedLen) {
            const copy = new Float32Array(expectedLen);
            if (vals) copy.set(vals.subarray(0, Math.min(vals.length, expectedLen)));
            vals = copy;
          }
          const inAcc = writeScalarTimesAccessor(ch.times);
          const outAcc = writeFloatAccessor(vals, accType, ch.times.length, false);
          const sIdx = samplers.length;
          samplers.push({ input: inAcc, interpolation: ch.interpolation || "LINEAR", output: outAcc });
          channels.push({ sampler: sIdx, target: { node: ch.targetNode, path: ch.path } });
        }
        if (channels.length > 0) {
          outAnims.push({ name: anim.name, samplers, channels });
        }
      }
      if (outAnims.length > 0) json.animations = outAnims;
      else delete json.animations;
    }
  }

  if (compactMode) {

    if (Array.isArray(json.images)) {
      const texBySource = new Map();
      for (const t of (doc.textures || [])) {
        if (t.sourceImageIndex >= 0 && !texBySource.has(t.sourceImageIndex)) {
          texBySource.set(t.sourceImageIndex, t);
        }
      }
      json.images.forEach((imgObj, imgIdx) => {
        if (!imgObj) return;
        const editedTex = texBySource.get(imgIdx);
        if (editedTex && editedTex.bytes && editedTex.bytes.length > 0) {
          padBin4();
          const off = binLen;
          pushBytes(editedTex.bytes);
          const bvIdx = json.bufferViews.length;
          json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: editedTex.bytes.length });
          imgObj.bufferView = bvIdx;
          imgObj.mimeType = editedTex.mimeType;
          delete imgObj.uri;
        } else if (typeof imgObj.bufferView === "number" && origBufferViews[imgObj.bufferView]) {
          const oldBv = origBufferViews[imgObj.bufferView];
          const off = oldBv.byteOffset || 0;
          const len = oldBv.byteLength || 0;
          if (off >= 0 && len > 0 && off + len <= doc.binChunk.length) {
            padBin4();
            const newOff = binLen;
            pushBytes(doc.binChunk.subarray(off, off + len));
            const bvIdx = json.bufferViews.length;
            json.bufferViews.push({ buffer: 0, byteOffset: newOff, byteLength: len });
            imgObj.bufferView = bvIdx;
          }
        }
      });
    }
  }

  if (doc.skins.length > 0) {
    json.skins = doc.skins.map(skin => {
      const sObj = { name: skin.name, joints: [...skin.joints] };
      if (skin.skeletonNodeIndex >= 0) sObj.skeleton = skin.skeletonNodeIndex;
      if (skin.inverseBindMatrices.length > 0) {
        padBin4();
        const off = binLen;
        const ab = new ArrayBuffer(skin.inverseBindMatrices.length * 64);
        const dv = new DataView(ab);
        let p = 0;
        for (const mat of skin.inverseBindMatrices) {
          for (let i = 0; i < 16; i++) { dv.setFloat32(p, mat.m[i], true); p += 4; }
        }
        pushBytes(new Uint8Array(ab));
        const bv = json.bufferViews.length;
        json.bufferViews.push({ buffer: 0, byteOffset: off, byteLength: ab.byteLength });
        const acc = json.accessors.length;
        json.accessors.push({ bufferView: bv, componentType: 5126, count: skin.inverseBindMatrices.length, type: "MAT4" });
        sObj.inverseBindMatrices = acc;
      }
      return sObj;
    });
  }

  padBin4();
  const finalBin = new Uint8Array(binLen);
  let pos = 0;
  for (const c of chunks) { finalBin.set(c, pos); pos += c.length; }

  json.buffers = json.buffers || [{}];
  delete json.buffers[0].uri;
  json.buffers[0].byteLength = finalBin.length;

  const rawJson = new TextEncoder().encode(JSON.stringify(json));
  const jsonPad = (4 - (rawJson.length % 4)) % 4;
  const paddedJsonLen = rawJson.length + jsonPad;
  const hasBin = finalBin.length > 0;
  const totalLen = 12 + 8 + paddedJsonLen + (hasBin ? 8 + finalBin.length : 0);

  const out = new Uint8Array(totalLen);
  const dv = new DataView(out.buffer);
  dv.setUint32(0, GLB_MAGIC, true);
  dv.setUint32(4, 2, true);
  dv.setUint32(8, totalLen, true);
  dv.setUint32(12, paddedJsonLen, true);
  dv.setUint32(16, CHUNK_JSON, true);
  out.set(rawJson, 20);
  for (let i = 0; i < jsonPad; i++) out[20 + rawJson.length + i] = 0x20;
  if (hasBin) {
    const bStart = 20 + paddedJsonLen;
    dv.setUint32(bStart, finalBin.length, true);
    dv.setUint32(bStart + 4, CHUNK_BIN, true);
    out.set(finalBin, bStart + 8);
  }
  return out;
}

export function generateSampleGlbBuffer(sampleId) {
  const mb = { pos: [], nrm: [], col: [], jts: [], wts: [], idx: [] };
  const addLimb = (p0, p1, r0, r1, j0, j1, col, sides = 10) => {
    const dir = p1.sub(p0);
    const len = dir.length();
    if (len < 1e-5) return;
    const axis = dir.scale(1 / len);
    const up = Math.abs(axis.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
    const tan = axis.cross(up).normalized();
    const bit = axis.cross(tan).normalized();
    const base = mb.pos.length / 3;
    const rings = 5;
    for (let ring = 0; ring <= rings; ring++) {
      const t = ring / rings;
      const c = p0.lerp(p1, t);
      const r = r0 + (r1 - r0) * t;
      for (let s = 0; s < sides; s++) {
        const a = (2 * Math.PI * s) / sides;
        const rad = tan.scale(Math.cos(a)).add(bit.scale(Math.sin(a)));
        const p = c.add(rad.scale(r));
        const n = rad.normalized();
        mb.pos.push(p.x, p.y, p.z);
        mb.nrm.push(n.x, n.y, n.z);
        mb.col.push(col[0], col[1], col[2]);
        mb.jts.push(j0, j1, 0, 0);
        mb.wts.push(1 - t, t, 0, 0);
      }
    }
    for (let ring = 0; ring < rings; ring++) {
      for (let s = 0; s < sides; s++) {
        const nx = (s + 1) % sides;
        const a = base + ring * sides + s, b = base + ring * sides + nx;
        const c = base + (ring + 1) * sides + s, d = base + (ring + 1) * sides + nx;
        mb.idx.push(a, c, b, b, c, d);
      }
    }
  };
  const addBox = (c, he, jIdx, col) => {
    const faces = [
      [new Vec3(0,0,1), [[-he.x,-he.y,he.z],[he.x,-he.y,he.z],[he.x,he.y,he.z],[-he.x,he.y,he.z]]],
      [new Vec3(0,0,-1), [[he.x,-he.y,-he.z],[-he.x,-he.y,-he.z],[-he.x,he.y,-he.z],[he.x,he.y,-he.z]]],
      [new Vec3(1,0,0), [[he.x,-he.y,he.z],[he.x,-he.y,-he.z],[he.x,he.y,-he.z],[he.x,he.y,he.z]]],
      [new Vec3(-1,0,0), [[-he.x,-he.y,-he.z],[-he.x,-he.y,he.z],[-he.x,he.y,he.z],[-he.x,he.y,-he.z]]],
      [new Vec3(0,1,0), [[-he.x,he.y,he.z],[he.x,he.y,he.z],[he.x,he.y,-he.z],[-he.x,he.y,-he.z]]],
      [new Vec3(0,-1,0), [[-he.x,-he.y,-he.z],[he.x,-he.y,-he.z],[he.x,-he.y,he.z],[-he.x,-he.y,he.z]]]
    ];
    for (const [n, vs] of faces) {
      const base = mb.pos.length / 3;
      for (const [vx, vy, vz] of vs) {
        mb.pos.push(c.x + vx, c.y + vy, c.z + vz);
        mb.nrm.push(n.x, n.y, n.z);
        mb.col.push(col[0], col[1], col[2]);
        mb.jts.push(jIdx, 0, 0, 0);
        mb.wts.push(1, 0, 0, 0);
      }
      mb.idx.push(base, base + 1, base + 2, base, base + 2, base + 3);
    }
  };

  let specs, name;
  if (sampleId === "ROBOT_ARM") {
    name = "Brazo_Mecanico";
    specs = [
      ["Base", -1, new Vec3(0, 0.08, 0)],
      ["Torreta", 0, new Vec3(0, 0.30, 0)],
      ["Brazo_Inf", 1, new Vec3(0, 0.50, 0)],
      ["Codo", 2, new Vec3(0, 1.08, 0.08)],
      ["Antebrazo", 3, new Vec3(0, 1.38, 0.52)],
      ["Muneca", 4, new Vec3(0, 1.36, 0.86)],
      ["Pinza", 5, new Vec3(0, 1.24, 0.98)]
    ];
    const steel = [0.55, 0.62, 0.72], orange = [0.95, 0.52, 0.18], dark = [0.22, 0.27, 0.35], glow = [0.22, 0.76, 0.95];
    addBox(new Vec3(0, 0.07, 0), new Vec3(0.32, 0.07, 0.32), 0, dark);
    addLimb(specs[0][2], specs[1][2], 0.22, 0.18, 0, 1, steel, 12);
    addLimb(specs[1][2], specs[2][2], 0.16, 0.13, 1, 2, orange, 12);
    addLimb(specs[2][2], specs[3][2], 0.11, 0.09, 2, 3, orange, 10);
    addLimb(specs[3][2], specs[4][2], 0.095, 0.075, 3, 4, steel, 10);
    addLimb(specs[4][2], specs[5][2], 0.075, 0.06, 4, 5, dark, 10);
    addLimb(specs[5][2], specs[6][2], 0.055, 0.04, 5, 6, glow, 8);
    addBox(specs[6][2].add(new Vec3(-0.06, -0.08, 0.03)), new Vec3(0.018, 0.08, 0.03), 6, steel);
    addBox(specs[6][2].add(new Vec3(0.06, -0.08, 0.03)), new Vec3(0.018, 0.08, 0.03), 6, steel);
  } else {
    name = "Humanoide_Rig";
    specs = [
      ["Pelvis", -1, new Vec3(0, 0.95, 0)],
      ["Columna", 0, new Vec3(0, 1.18, 0)],
      ["Torso", 1, new Vec3(0, 1.44, 0)],
      ["Cuello", 2, new Vec3(0, 1.58, 0)],
      ["Cabeza", 3, new Vec3(0, 1.74, 0)],
      ["Hombro_Izq", 2, new Vec3(-0.26, 1.46, 0)],
      ["Codo_Izq", 5, new Vec3(-0.46, 1.22, 0)],
      ["Mano_Izq", 6, new Vec3(-0.58, 0.96, 0)],
      ["Hombro_Der", 2, new Vec3(0.26, 1.46, 0)],
      ["Codo_Der", 8, new Vec3(0.46, 1.22, 0)],
      ["Mano_Der", 9, new Vec3(0.58, 0.96, 0)],
      ["Cadera_Izq", 0, new Vec3(-0.14, 0.88, 0)],
      ["Rodilla_Izq", 11, new Vec3(-0.16, 0.48, 0)],
      ["Cadera_Der", 0, new Vec3(0.14, 0.88, 0)],
      ["Rodilla_Der", 13, new Vec3(0.16, 0.48, 0)]
    ];
    const slate = [0.56, 0.65, 0.78], armor = [0.26, 0.58, 0.84], accent = [0.95, 0.58, 0.24], dark = [0.24, 0.29, 0.38];
    addBox(new Vec3(0, 0.94, 0), new Vec3(0.17, 0.08, 0.11), 0, dark);
    addLimb(specs[0][2], specs[1][2], 0.12, 0.11, 0, 1, slate);
    addLimb(specs[1][2], specs[2][2], 0.14, 0.19, 1, 2, armor);
    addBox(new Vec3(0, 1.41, 0.01), new Vec3(0.20, 0.11, 0.12), 2, armor);
    addLimb(specs[2][2], specs[3][2], 0.065, 0.055, 2, 3, dark);
    addLimb(specs[3][2], specs[4][2], 0.055, 0.07, 3, 4, slate);
    addBox(new Vec3(0, 1.77, 0), new Vec3(0.11, 0.12, 0.12), 4, slate);
    addBox(new Vec3(0, 1.78, 0.115), new Vec3(0.085, 0.032, 0.02), 4, accent);
    addLimb(specs[2][2], specs[5][2], 0.08, 0.065, 2, 5, dark);
    addLimb(specs[5][2], specs[6][2], 0.068, 0.052, 5, 6, slate);
    addLimb(specs[6][2], specs[7][2], 0.052, 0.042, 6, 7, armor);
    addBox(specs[7][2].add(new Vec3(0, -0.05, 0)), new Vec3(0.045, 0.06, 0.035), 7, accent);
    addLimb(specs[2][2], specs[8][2], 0.08, 0.065, 2, 8, dark);
    addLimb(specs[8][2], specs[9][2], 0.068, 0.052, 8, 9, slate);
    addLimb(specs[9][2], specs[10][2], 0.052, 0.042, 9, 10, armor);
    addBox(specs[10][2].add(new Vec3(0, -0.05, 0)), new Vec3(0.045, 0.06, 0.035), 10, accent);
    addLimb(specs[0][2], specs[11][2], 0.09, 0.085, 0, 11, dark);
    addLimb(specs[11][2], specs[12][2], 0.095, 0.072, 11, 12, slate);
    addLimb(specs[12][2], new Vec3(-0.16, 0.06, 0), 0.072, 0.055, 12, 12, armor);
    addBox(new Vec3(-0.16, 0.035, 0.045), new Vec3(0.065, 0.035, 0.11), 12, dark);
    addLimb(specs[0][2], specs[13][2], 0.09, 0.085, 0, 13, dark);
    addLimb(specs[13][2], specs[14][2], 0.095, 0.072, 13, 14, slate);
    addLimb(specs[14][2], new Vec3(0.16, 0.06, 0), 0.072, 0.055, 14, 14, armor);
    addBox(new Vec3(0.16, 0.035, 0.045), new Vec3(0.065, 0.035, 0.11), 14, dark);
  }

  const binChunks = [];
  let binLen = 0;
  const bufferViews = [], accessors = [];
  const pad4 = () => { const p = (4 - (binLen % 4)) % 4; if (p) { binChunks.push(new Uint8Array(p)); binLen += p; } };
  const addFloats = (arr, type, comp) => {
    pad4();
    const off = binLen;
    const f32 = new Float32Array(arr);
    const u8 = new Uint8Array(f32.buffer);
    binChunks.push(u8); binLen += u8.length;
    const bv = bufferViews.length;
    bufferViews.push({ buffer: 0, byteOffset: off, byteLength: u8.length });
    const acc = accessors.length;
    accessors.push({ bufferView: bv, componentType: 5126, count: arr.length / comp, type });
    return acc;
  };
  const addU16 = (arr, type, comp) => {
    pad4();
    const off = binLen;
    const u16 = new Uint16Array(arr);
    const u8 = new Uint8Array(u16.buffer);
    binChunks.push(u8); binLen += u8.length;
    const bv = bufferViews.length;
    bufferViews.push({ buffer: 0, byteOffset: off, byteLength: u8.length });
    const acc = accessors.length;
    accessors.push({ bufferView: bv, componentType: 5123, count: arr.length / comp, type });
    return acc;
  };

  const posAcc = addFloats(mb.pos, "VEC3", 3);
  const nrmAcc = addFloats(mb.nrm, "VEC3", 3);
  const colAcc = addFloats(mb.col, "VEC3", 3);
  const jtsAcc = addU16(mb.jts, "VEC4", 4);
  const wtsAcc = addFloats(mb.wts, "VEC4", 4);
  const idxAcc = addU16(mb.idx, "SCALAR", 1);

  const ibmFloats = [];
  for (const [, , wp] of specs) ibmFloats.push(...Mat4.translation(wp).inverted().m);
  const ibmAcc = addFloats(ibmFloats, "MAT4", 16);
  pad4();

  const binBytes = new Uint8Array(binLen);
  let p = 0;
  for (const c of binChunks) { binBytes.set(c, p); p += c.length; }

  const childrenMap = new Map();
  specs.forEach(([, parent], idx) => {
    if (parent >= 0) {
      if (!childrenMap.has(parent)) childrenMap.set(parent, []);
      childrenMap.get(parent).push(idx + 1);
    }
  });
  const nodes = [{ name: `${name}_Malla`, mesh: 0, skin: 0 }];
  specs.forEach(([jName, parent, wp], idx) => {
    const pPos = parent >= 0 ? specs[parent][2] : new Vec3(0, 0, 0);
    const lPos = wp.sub(pPos);
    const obj = {
      name: jName,
      translation: [lPos.x, lPos.y, lPos.z],
      rotation: [0, 0, 0, 1],
      scale: [1, 1, 1]
    };
    if (childrenMap.has(idx)) obj.children = childrenMap.get(idx);
    nodes.push(obj);
  });

  const jsonObj = {
    asset: { version: "2.0", generator: "RigCraft 3D Web" },
    scene: 0,
    scenes: [{ name, nodes: [0, 1] }],
    nodes,
    skins: [{ name: "Esqueleto_Principal", skeleton: 1, joints: specs.map((_, i) => i + 1), inverseBindMatrices: ibmAcc }],
    materials: [{ name: "Material_Estudio", pbrMetallicRoughness: { baseColorFactor: [1, 1, 1, 1], metallicFactor: 0.25, roughnessFactor: 0.55 } }],
    meshes: [{ name, primitives: [{ attributes: { POSITION: posAcc, NORMAL: nrmAcc, COLOR_0: colAcc, JOINTS_0: jtsAcc, WEIGHTS_0: wtsAcc }, indices: idxAcc, material: 0 }] }],
    buffers: [{ byteLength: binBytes.length }],
    bufferViews,
    accessors
  };

  const rawJson = new TextEncoder().encode(JSON.stringify(jsonObj));
  const jPad = (4 - (rawJson.length % 4)) % 4;
  const pJsonLen = rawJson.length + jPad;
  const total = 12 + 8 + pJsonLen + 8 + binBytes.length;
  const out = new Uint8Array(total);
  const dv = new DataView(out.buffer);
  dv.setUint32(0, GLB_MAGIC, true); dv.setUint32(4, 2, true); dv.setUint32(8, total, true);
  dv.setUint32(12, pJsonLen, true); dv.setUint32(16, CHUNK_JSON, true);
  out.set(rawJson, 20);
  for (let i = 0; i < jPad; i++) out[20 + rawJson.length + i] = 0x20;
  const bOff = 20 + pJsonLen;
  dv.setUint32(bOff, binBytes.length, true); dv.setUint32(bOff + 4, CHUNK_BIN, true);
  out.set(binBytes, bOff + 8);
  return out.buffer;
}

function accessorCompCount(root, idx) {
  const t = root.accessors?.[idx]?.type;
  return t === "SCALAR" ? 1 : t === "VEC2" ? 2 : t === "VEC3" ? 3 : t === "VEC4" ? 4 : t === "MAT4" ? 16 : 1;
}
function compByteSize(ct) { return (ct === 5120 || ct === 5121) ? 1 : (ct === 5122 || ct === 5123) ? 2 : 4; }

function readAccessorFloats(root, bin, idx) {
  const acc = root.accessors?.[idx];
  if (!acc || typeof acc.count !== "number" || acc.count <= 0) return new Float32Array(0);
  const count = acc.count, cc = accessorCompCount(root, idx), ct = acc.componentType, norm = !!acc.normalized;
  if (typeof acc.bufferView !== "number") return new Float32Array(count * cc);
  const bv = root.bufferViews?.[acc.bufferView];
  if (!bv) return new Float32Array(count * cc);
  const baseOff = (bv.byteOffset || 0) + (acc.byteOffset || 0);
  const cs = compByteSize(ct), stride = Math.max(cc * cs, bv.byteStride || 0);
  if (ct === 5126 && stride === cc * 4 && baseOff >= 0 && baseOff + count * stride <= bin.length && ((bin.byteOffset + baseOff) & 3) === 0) {
    return new Float32Array(bin.buffer, bin.byteOffset + baseOff, count * cc).slice();
  }
  const dv = new DataView(bin.buffer, bin.byteOffset, bin.byteLength);
  const out = new Float32Array(count * cc);
  for (let i = 0; i < count; i++) {
    const row = baseOff + i * stride;
    for (let c = 0; c < cc; c++) {
      const o = row + c * cs;
      if (o < 0 || o + cs > bin.length) continue;
      let v = 0;
      if (ct === 5126) v = dv.getFloat32(o, true);
      else if (ct === 5121) v = norm ? dv.getUint8(o) / 255 : dv.getUint8(o);
      else if (ct === 5120) v = norm ? Math.max(-1, dv.getInt8(o) / 127) : dv.getInt8(o);
      else if (ct === 5123) v = norm ? dv.getUint16(o, true) / 65535 : dv.getUint16(o, true);
      else if (ct === 5122) v = norm ? Math.max(-1, dv.getInt16(o, true) / 32767) : dv.getInt16(o, true);
      else if (ct === 5125) v = dv.getUint32(o, true);
      out[i * cc + c] = v;
    }
  }
  return out;
}

function readAccessorInts(root, bin, idx) {
  const acc = root.accessors?.[idx];
  if (!acc || typeof acc.count !== "number" || acc.count <= 0) return new Int32Array(0);
  const count = acc.count, cc = accessorCompCount(root, idx), ct = acc.componentType;
  if (typeof acc.bufferView !== "number") return new Int32Array(count * cc);
  const bv = root.bufferViews?.[acc.bufferView];
  if (!bv) return new Int32Array(count * cc);
  const baseOff = (bv.byteOffset || 0) + (acc.byteOffset || 0);
  const cs = compByteSize(ct), stride = Math.max(cc * cs, bv.byteStride || 0);
  const dv = new DataView(bin.buffer, bin.byteOffset, bin.byteLength);
  const out = new Int32Array(count * cc);
  for (let i = 0; i < count; i++) {
    const row = baseOff + i * stride;
    for (let c = 0; c < cc; c++) {
      const o = row + c * cs;
      if (o < 0 || o + cs > bin.length) continue;
      out[i * cc + c] = ct === 5121 ? dv.getUint8(o) : ct === 5120 ? dv.getInt8(o)
        : ct === 5123 ? dv.getUint16(o, true) : ct === 5122 ? dv.getInt16(o, true)
        : ct === 5125 ? dv.getUint32(o, true) : Math.trunc(dv.getFloat32(o, true));
    }
  }
  return out;
}

function normalizeWeights(w, vc) {
  const out = new Float32Array(w);
  for (let v = 0; v < vc; v++) {
    const b = v * 4;
    const s = out[b] + out[b + 1] + out[b + 2] + out[b + 3];
    if (s > 1e-5) { const inv = 1 / s; out[b] *= inv; out[b + 1] *= inv; out[b + 2] *= inv; out[b + 3] *= inv; }
    else { out[b] = 0; out[b + 1] = 0; out[b + 2] = 0; out[b + 3] = 0; }
  }
  return out;
}

function computeNormals(pos, idx) {
  const nrm = new Float32Array(pos.length);
  for (let i = 0; i + 2 < idx.length; i += 3) {
    const i0 = idx[i] * 3, i1 = idx[i + 1] * 3, i2 = idx[i + 2] * 3;
    if (i0 < 0 || i1 < 0 || i2 < 0 || i0 + 2 >= pos.length || i1 + 2 >= pos.length || i2 + 2 >= pos.length) continue;
    const p0x = pos[i0], p0y = pos[i0 + 1], p0z = pos[i0 + 2];
    const ux = pos[i1] - p0x, uy = pos[i1 + 1] - p0y, uz = pos[i1 + 2] - p0z;
    const vx = pos[i2] - p0x, vy = pos[i2 + 1] - p0y, vz = pos[i2 + 2] - p0z;
    const nx = uy * vz - uz * vy;
    const ny = uz * vx - ux * vz;
    const nz = ux * vy - uy * vx;
    nrm[i0] += nx; nrm[i0 + 1] += ny; nrm[i0 + 2] += nz;
    nrm[i1] += nx; nrm[i1 + 1] += ny; nrm[i1 + 2] += nz;
    nrm[i2] += nx; nrm[i2 + 1] += ny; nrm[i2 + 2] += nz;
  }
  for (let i = 0; i + 2 < nrm.length; i += 3) {
    const nx = nrm[i], ny = nrm[i + 1], nz = nrm[i + 2];
    const l = Math.hypot(nx, ny, nz);
    if (l > 1e-7) {
      const inv = 1 / l;
      nrm[i] = nx * inv; nrm[i + 1] = ny * inv; nrm[i + 2] = nz * inv;
    } else {
      nrm[i] = 0; nrm[i + 1] = 1; nrm[i + 2] = 0;
    }
  }
  return nrm;
}

// ============================================================
// Model Orientation & Geometry Editing Transforms
// ============================================================
export function rotateModel180Y(doc) { rotateModel(doc, 0, 180, 0); }
export function rotateModelY(doc, angleDeg) { rotateModel(doc, 0, angleDeg, 0); }
export function rotateModelX(doc, angleDeg) { rotateModel(doc, angleDeg, 0, 0); }

export function rotateModel(doc, axisXDeg = 0, axisYDeg = 0, axisZDeg = 0) {
  const c = doc.boundingBox.center;
  const pivot = new Vec3(c.x, (Math.abs(axisXDeg) > 0.01 || Math.abs(axisZDeg) > 0.01) ? c.y : 0, c.z);
  const rot = Quat.fromEulerDeg(axisXDeg, axisYDeg, axisZDeg);
  const mat = Mat4.trs(new Vec3(0, 0, 0), rot, new Vec3(1, 1, 1));
  if (pivot.length() > 1e-4) translateModelInternal(doc, pivot.neg());
  applyLinearWorldTransform(doc, mat, mat.inverted(), false);
  if (pivot.length() > 1e-4) translateModelInternal(doc, pivot);
  finalizeGeometryChange(doc);
}

export function mirrorModelZ(doc) {
  const cz = doc.boundingBox.center.z;
  const pivot = new Vec3(0, 0, cz);
  const mirrorZ = new Mat4([
    1, 0, 0, 0,
    0, 1, 0, 0,
    0, 0, -1, 0,
    0, 0, 0, 1
  ]);
  if (Math.abs(cz) > 1e-5) translateModelInternal(doc, pivot.neg());
  applyLinearWorldTransform(doc, mirrorZ, mirrorZ, true);
  if (Math.abs(cz) > 1e-5) translateModelInternal(doc, pivot);
  finalizeGeometryChange(doc);
}

export function mirrorModelX(doc) {
  const cx = doc.boundingBox.center.x;
  const pivot = new Vec3(cx, 0, 0);
  const mirrorX = new Mat4([
    -1, 0, 0, 0,
    0, 1, 0, 0,
    0, 0, 1, 0,
    0, 0, 0, 1
  ]);
  if (Math.abs(cx) > 1e-5) translateModelInternal(doc, pivot.neg());
  applyLinearWorldTransform(doc, mirrorX, mirrorX, true);
  if (Math.abs(cx) > 1e-5) translateModelInternal(doc, pivot);
  finalizeGeometryChange(doc);
}

export function invertModelFaces(doc) {
  for (const mesh of doc.meshes) {
    for (const prim of mesh.primitives) {
      const idx = prim.indices;
      for (let i = 0; i + 2 < idx.length; i += 3) {
        const tmp = idx[i + 1];
        idx[i + 1] = idx[i + 2];
        idx[i + 2] = tmp;
      }
      const nrm = prim.normals;
      for (let k = 0; k < nrm.length; k++) nrm[k] = -nrm[k];
    }
  }
  finalizeGeometryChange(doc);
}

export function centerModelOnFloor(doc) {
  const box = doc.boundingBox;
  const offset = new Vec3(-box.center.x, -box.min.y, -box.center.z);
  translateModelInternal(doc, offset);
  finalizeGeometryChange(doc);
}

export function scaleModel(doc, scaleFactor) {
  if (!doc || !Number.isFinite(scaleFactor) || scaleFactor <= 0) return;
  const s = Math.max(0.01, Math.min(100, scaleFactor));
  if (Math.abs(s - 1) < 1e-4) return;
  const box = doc.boundingBox || computeBoundingBox(doc);
  const pivot = new Vec3(box.center.x, box.min.y, box.center.z);
  const scaleMat = Mat4.trs(new Vec3(0, 0, 0), new Quat(0, 0, 0, 1), new Vec3(s, s, s));
  const scaleMatInv = Mat4.trs(new Vec3(0, 0, 0), new Quat(0, 0, 0, 1), new Vec3(1 / s, 1 / s, 1 / s));
  if (pivot.length() > 1e-5) translateModelInternal(doc, pivot.neg());
  applyLinearWorldTransform(doc, scaleMat, scaleMatInv, false);
  if (pivot.length() > 1e-5) translateModelInternal(doc, pivot);
  finalizeGeometryChange(doc);
}

function translateModelInternal(doc, offset) {
  const rootSet = new Set(doc.nodes.filter(n => n.parentIndex === -1).map(n => n.index));
  for (const idx of rootSet) {
    const n = doc.nodes[idx];
    n.translation = n.translation.add(offset);
    n.restTranslation = n.restTranslation.add(offset);
  }
  const skinnedMeshes = new Set(
    doc.nodes.filter(n => n.skinIndex >= 0 && n.meshIndex >= 0).map(n => n.meshIndex)
  );
  for (const mIdx of skinnedMeshes) {
    const mesh = doc.meshes[mIdx];
    if (!mesh) continue;
    for (const prim of mesh.primitives) {
      const pos = prim.positions;
      for (let i = 0; i + 2 < pos.length; i += 3) {
        pos[i] += offset.x;
        pos[i + 1] += offset.y;
        pos[i + 2] += offset.z;
      }
    }
  }
  const invOffsetMat = Mat4.translation(offset.neg());
  for (const skin of doc.skins) {
    for (let j = 0; j < skin.inverseBindMatrices.length; j++) {
      skin.inverseBindMatrices[j] = skin.inverseBindMatrices[j].mul(invOffsetMat);
    }
  }
  for (const anim of doc.animations) {
    for (const ch of anim.channels) {
      if (rootSet.has(ch.targetNode) && ch.path === "translation") {
        for (let i = 0; i + 2 < ch.values.length; i += 3) {
          ch.values[i] += offset.x;
          ch.values[i + 1] += offset.y;
          ch.values[i + 2] += offset.z;
        }
      }
    }
  }
}

function applyLinearWorldTransform(doc, m, mInv, isReflection) {
  for (const n of doc.nodes) {
    const localCur = m.mul(Mat4.trs(n.translation, n.rotation, n.scale)).mul(mInv);
    const dec = localCur.decomposeTRS();
    n.translation = dec.t; n.rotation = dec.r; n.scale = dec.s;

    const localRest = m.mul(Mat4.trs(n.restTranslation, n.restRotation, n.restScale)).mul(mInv);
    const rDec = localRest.decomposeTRS();
    n.restTranslation = rDec.t; n.restRotation = rDec.r; n.restScale = rDec.s;
  }
  for (const skin of doc.skins) {
    for (let j = 0; j < skin.inverseBindMatrices.length; j++) {
      skin.inverseBindMatrices[j] = m.mul(skin.inverseBindMatrices[j]).mul(mInv);
    }
  }
  for (const mesh of doc.meshes) {
    for (const prim of mesh.primitives) {
      const pos = prim.positions;
      for (let i = 0; i + 2 < pos.length; i += 3) {
        const p = m.transformPoint(new Vec3(pos[i], pos[i + 1], pos[i + 2]));
        pos[i] = p.x; pos[i + 1] = p.y; pos[i + 2] = p.z;
      }
      const nrm = prim.normals;
      for (let j = 0; j + 2 < nrm.length; j += 3) {
        const nr = m.transformDirection(new Vec3(nrm[j], nrm[j + 1], nrm[j + 2])).normalized();
        nrm[j] = nr.x; nrm[j + 1] = nr.y; nrm[j + 2] = nr.z;
      }
      if (isReflection) {
        const idx = prim.indices;
        for (let k = 0; k + 2 < idx.length; k += 3) {
          const tmp = idx[k + 1];
          idx[k + 1] = idx[k + 2];
          idx[k + 2] = tmp;
        }
      }
    }
  }
  for (const anim of doc.animations) {
    for (const ch of anim.channels) {
      if (ch.path === "translation") {
        for (let i = 0; i + 2 < ch.values.length; i += 3) {
          const p = m.transformPoint(new Vec3(ch.values[i], ch.values[i + 1], ch.values[i + 2]));
          ch.values[i] = p.x; ch.values[i + 1] = p.y; ch.values[i + 2] = p.z;
        }
      } else if (ch.path === "rotation") {
        for (let i = 0; i + 3 < ch.values.length; i += 4) {
          const q = new Quat(ch.values[i], ch.values[i + 1], ch.values[i + 2], ch.values[i + 3]).normalized();
          const { r: nr } = m.mul(Mat4.trs(new Vec3(0, 0, 0), q, new Vec3(1, 1, 1))).mul(mInv).decomposeTRS();
          ch.values[i] = nr.x; ch.values[i + 1] = nr.y; ch.values[i + 2] = nr.z; ch.values[i + 3] = nr.w;
        }
      }
    }
  }
}

function finalizeGeometryChange(doc) {
  doc.geometryModified = true;
  doc.geometryVersion = (doc.geometryVersion || 0) + 1;
  doc.boundingBox = computeBoundingBox(doc);
}

// ============================================================
// Mesh Simplification (Watertight Spatial-Welded QEM + UV Seam Preservation)
// ============================================================
const yieldBrowserFrame = () => new Promise((resolve) => setTimeout(resolve, 0));

export async function simplifyPrimitive(prim, targetRatio, onProgress = null) {
  const origV = prim.vertexCount;
  const origIdx = prim.indices;
  const origTriCount = Math.floor(origIdx.length / 3);
  if (origV < 12 || origTriCount < 6) return false;

  const ratio = Math.max(0.05, Math.min(0.99, targetRatio));
  const targetTris = Math.max(4, Math.round(origTriCount * ratio));
  if (targetTris >= origTriCount) return false;

  let lastYield = typeof performance !== "undefined" ? performance.now() : Date.now();
  const maybeYield = async () => {
    const now = typeof performance !== "undefined" ? performance.now() : Date.now();
    if (now - lastYield > 16) {
      await yieldBrowserFrame();
      lastYield = typeof performance !== "undefined" ? performance.now() : Date.now();
    }
  };

  const pos = prim.positions;
  const nrm = prim.normals;
  const col = prim.colors;
  const uv = prim.texCoords;
  const jts = prim.joints;
  const wts = prim.weights;
  const hasCol = !!(col && col.length >= origV * 3);
  const hasUv = !!(uv && uv.length >= origV * 2);
  const hasSkin = !!(jts && wts && jts.length >= origV * 4 && wts.length >= origV * 4);

  // 1. Spatial welding: map coincident 3D seam vertices to the exact same spatial node ID
  let minX = Infinity, minY = Infinity, minZ = Infinity;
  let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
  for (let v = 0; v < origV; v++) {
    const p3 = v * 3;
    const x = pos[p3], y = pos[p3 + 1], z = pos[p3 + 2];
    if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z;
    if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z;
  }
  const dx = maxX - minX, dy = maxY - minY, dz = maxZ - minZ;
  const diag = Math.max(1e-5, Math.hypot(dx, dy, dz));
  const invEps = 1.0 / Math.max(diag * 1e-5, 1e-6);

  const origToSpatial = new Int32Array(origV);
  const spatialMap = new Map();
  const sPosArr = [];
  const sCounts = [];
  let spatialCount = 0;

  for (let v = 0; v < origV; v++) {
    const p3 = v * 3;
    const x = pos[p3], y = pos[p3 + 1], z = pos[p3 + 2];
    const qx = Math.max(0, Math.min(131071, Math.round((x - minX) * invEps)));
    const qy = Math.max(0, Math.min(131071, Math.round((y - minY) * invEps)));
    const qz = Math.max(0, Math.min(131071, Math.round((z - minZ) * invEps)));
    const key = (qx * 131072 + qy) * 131072 + qz;
    const existing = spatialMap.get(key);
    if (existing !== undefined) {
      origToSpatial[v] = existing;
      const e3 = existing * 3;
      sPosArr[e3] += x; sPosArr[e3 + 1] += y; sPosArr[e3 + 2] += z;
      sCounts[existing]++;
    } else {
      const id = spatialCount++;
      spatialMap.set(key, id);
      origToSpatial[v] = id;
      sPosArr.push(x, y, z);
      sCounts.push(1);
    }
  }

  const sPos = new Float64Array(spatialCount * 3);
  for (let s = 0; s < spatialCount; s++) {
    const inv = 1.0 / sCounts[s];
    const s3 = s * 3;
    sPos[s3] = sPosArr[s3] * inv;
    sPos[s3 + 1] = sPosArr[s3 + 1] * inv;
    sPos[s3 + 2] = sPosArr[s3 + 2] * inv;
  }

  // 2. Build triangle & per-corner attribute arrays
  const triV = new Int32Array(origTriCount * 3);
  const triAlive = new Uint8Array(origTriCount);
  const cNrm = new Float32Array(origTriCount * 9);
  const cCol = hasCol ? new Float32Array(origTriCount * 9) : null;
  const cUv = hasUv ? new Float32Array(origTriCount * 6) : null;
  const cJts = hasSkin ? new Int32Array(origTriCount * 12) : null;
  const cWts = hasSkin ? new Float32Array(origTriCount * 12) : null;

  const vTris = Array.from({ length: spatialCount }, () => []);
  const vAlive = new Uint8Array(spatialCount);
  const vVersion = new Int32Array(spatialCount);
  let aliveTris = 0;

  for (let t = 0; t < origTriCount; t++) {
    const b = t * 3;
    const ov0 = Math.max(0, Math.min(origV - 1, origIdx[b]));
    const ov1 = Math.max(0, Math.min(origV - 1, origIdx[b + 1]));
    const ov2 = Math.max(0, Math.min(origV - 1, origIdx[b + 2]));
    const s0 = origToSpatial[ov0], s1 = origToSpatial[ov1], s2 = origToSpatial[ov2];
    if (s0 === s1 || s1 === s2 || s2 === s0) continue;

    triV[b] = s0; triV[b + 1] = s1; triV[b + 2] = s2;
    triAlive[t] = 1;
    aliveTris++;
    vAlive[s0] = 1; vAlive[s1] = 1; vAlive[s2] = 1;
    vTris[s0].push(t); vTris[s1].push(t); vTris[s2].push(t);

    const ovArr = [ov0, ov1, ov2];
    for (let c = 0; c < 3; c++) {
      const ov = ovArr[c];
      const cIdx = b + c;
      const c3 = cIdx * 3, ov3 = ov * 3;
      cNrm[c3] = nrm[ov3] ?? 0; cNrm[c3 + 1] = nrm[ov3 + 1] ?? 1; cNrm[c3 + 2] = nrm[ov3 + 2] ?? 0;
      if (cCol && col) {
        cCol[c3] = col[ov3]; cCol[c3 + 1] = col[ov3 + 1]; cCol[c3 + 2] = col[ov3 + 2];
      }
      if (cUv && uv) {
        const c2 = cIdx * 2, ov2 = ov * 2;
        cUv[c2] = Number.isFinite(uv[ov2]) ? uv[ov2] : 0;
        cUv[c2 + 1] = Number.isFinite(uv[ov2 + 1]) ? uv[ov2 + 1] : 0;
      }
      if (cJts && cWts && jts && wts) {
        const c4 = cIdx * 4, ov4 = ov * 4;
        for (let k = 0; k < 4; k++) { cJts[c4 + k] = jts[ov4 + k]; cWts[c4 + k] = wts[ov4 + k]; }
      }
    }
  }

  if (aliveTris <= targetTris || aliveTris < 6) return false;

  // 3. Accumulate area-weighted face quadrics + boundary/UV-seam perpendicular planes
  const quadrics = new Float64Array(spatialCount * 10);
  const addPlaneQuadric = (s, a, b, c, d, w) => {
    const q = s * 10;
    quadrics[q] += w * a * a;     quadrics[q + 1] += w * a * b; quadrics[q + 2] += w * a * c; quadrics[q + 3] += w * a * d;
    quadrics[q + 4] += w * b * b; quadrics[q + 5] += w * b * c; quadrics[q + 6] += w * b * d;
    quadrics[q + 7] += w * c * c; quadrics[q + 8] += w * c * d; quadrics[q + 9] += w * d * d;
  };

  const findCorner = (tri, spatial) => {
    const b = tri * 3;
    return triV[b] === spatial ? 0 : triV[b + 1] === spatial ? 1 : 2;
  };
  const uvClose = (c0, c1, eps) =>
    Math.abs(cUv[c0 * 2] - cUv[c1 * 2]) <= eps && Math.abs(cUv[c0 * 2 + 1] - cUv[c1 * 2 + 1]) <= eps;

  const edgeStride = 67108864;
  const edgeTriMap = new Map();
  for (let t = 0; t < origTriCount; t++) {
    if (!triAlive[t]) continue;
    const b = t * 3;
    const s0 = triV[b], s1 = triV[b + 1], s2 = triV[b + 2];
    const p0 = s0 * 3, p1 = s1 * 3, p2 = s2 * 3;
    const ux = sPos[p1] - sPos[p0], uy = sPos[p1 + 1] - sPos[p0 + 1], uz = sPos[p1 + 2] - sPos[p0 + 2];
    const vx = sPos[p2] - sPos[p0], vy = sPos[p2 + 1] - sPos[p0 + 1], vz = sPos[p2 + 2] - sPos[p0 + 2];
    const cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
    const len = Math.hypot(cx, cy, cz);
    if (len > 1e-14) {
      const nx = cx / len, ny = cy / len, nz = cz / len;
      const d = -(nx * sPos[p0] + ny * sPos[p0 + 1] + nz * sPos[p0 + 2]);
      const areaW = len * 0.5;
      addPlaneQuadric(s0, nx, ny, nz, d, areaW);
      addPlaneQuadric(s1, nx, ny, nz, d, areaW);
      addPlaneQuadric(s2, nx, ny, nz, d, areaW);
    }
    for (let e = 0; e < 3; e++) {
      const u = triV[b + e], v = triV[b + ((e + 1) % 3)];
      const lo = Math.min(u, v), hi = Math.max(u, v);
      const eKey = lo * edgeStride + hi;
      let list = edgeTriMap.get(eKey);
      if (!list) { list = []; edgeTriMap.set(eKey, list); }
      list.push(t);
    }
  }

  for (const [eKey, incTris] of edgeTriMap.entries()) {
    const sa = Math.floor(eKey / edgeStride);
    const sb = eKey - sa * edgeStride;
    let isConstraintEdge = incTris.length !== 2;
    let penaltyScale = incTris.length === 1 ? 24.0 : 8.0;
    if (!isConstraintEdge && cUv) {
      const t0 = incTris[0], t1 = incTris[1];
      if (!uvClose(t0 * 3 + findCorner(t0, sa), t1 * 3 + findCorner(t1, sa), 1e-4) ||
          !uvClose(t0 * 3 + findCorner(t0, sb), t1 * 3 + findCorner(t1, sb), 1e-4)) {
        isConstraintEdge = true;
        penaltyScale = 8.0;
      }
    }
    if (isConstraintEdge && incTris.length > 0) {
      const t0 = incTris[0], b = t0 * 3;
      const p0 = triV[b] * 3, p1 = triV[b + 1] * 3, p2 = triV[b + 2] * 3;
      const cx = (sPos[p1 + 1] - sPos[p0 + 1]) * (sPos[p2 + 2] - sPos[p0 + 2]) - (sPos[p1 + 2] - sPos[p0 + 2]) * (sPos[p2 + 1] - sPos[p0 + 1]);
      const cy = (sPos[p1 + 2] - sPos[p0 + 2]) * (sPos[p2] - sPos[p0]) - (sPos[p1] - sPos[p0]) * (sPos[p2 + 2] - sPos[p0 + 2]);
      const cz = (sPos[p1] - sPos[p0]) * (sPos[p2 + 1] - sPos[p0 + 1]) - (sPos[p1 + 1] - sPos[p0 + 1]) * (sPos[p2] - sPos[p0]);
      const nLen = Math.hypot(cx, cy, cz);
      const pa = sa * 3, pb = sb * 3;
      const ex = sPos[pb] - sPos[pa], ey = sPos[pb + 1] - sPos[pa + 1], ez = sPos[pb + 2] - sPos[pa + 2];
      const eLen = Math.hypot(ex, ey, ez);
      if (nLen > 1e-14 && eLen > 1e-10) {
        const nx = cx / nLen, ny = cy / nLen, nz = cz / nLen;
        const mx = ey * nz - ez * ny, my = ez * nx - ex * nz, mz = ex * ny - ey * nx;
        const mLen = Math.hypot(mx, my, mz);
        if (mLen > 1e-12) {
          const pmx = mx / mLen, pmy = my / mLen, pmz = mz / mLen;
          const dm = -(pmx * sPos[pa] + pmy * sPos[pa + 1] + pmz * sPos[pa + 2]);
          const w = penaltyScale * eLen * eLen;
          addPlaneQuadric(sa, pmx, pmy, pmz, dm, w);
          addPlaneQuadric(sb, pmx, pmy, pmz, dm, w);
        }
      }
    }
  }

  // Reusable scratch containers
  const sharedTris = [];
  const sharedOpp = new Set();
  const nbSetA = new Set();
  const degCount = new Map();
  const matchedCornerA = new Int32Array(8);
  const matchedCornerB = new Int32Array(8);
  const candPos = new Float64Array(4);

  const isVertexOnOtherBoundary = (v, ignoreOther) => {
    degCount.clear();
    const list = vTris[v];
    for (let i = 0; i < list.length; i++) {
      const t = list[i];
      if (!triAlive[t]) continue;
      const b = t * 3;
      for (let c = 0; c < 3; c++) {
        const nb = triV[b + c];
        if (nb !== v) degCount.set(nb, (degCount.get(nb) || 0) + 1);
      }
    }
    for (const [nb, cnt] of degCount.entries()) {
      if (nb !== ignoreOther && cnt === 1) return true;
    }
    return false;
  };

  const evaluateEdge = (sa, sb) => {
    if (!vAlive[sa] || !vAlive[sb] || sa === sb) return Infinity;
    sharedTris.length = 0;
    sharedOpp.clear();
    nbSetA.clear();
    const listA = vTris[sa];
    for (let i = 0; i < listA.length; i++) {
      const t = listA[i];
      if (!triAlive[t]) continue;
      const b = t * 3;
      let hasB = false, other = -1;
      for (let c = 0; c < 3; c++) {
        const v = triV[b + c];
        if (v !== sa) {
          nbSetA.add(v);
          if (v === sb) hasB = true; else other = v;
        }
      }
      if (hasB) {
        sharedTris.push(t);
        if (other >= 0) sharedOpp.add(other);
      }
    }
    if (sharedTris.length === 0) return Infinity;

    const countedCommon = new Set();
    const listB = vTris[sb];
    for (let i = 0; i < listB.length; i++) {
      const t = listB[i];
      if (!triAlive[t]) continue;
      const b = t * 3;
      for (let c = 0; c < 3; c++) {
        const nb = triV[b + c];
        if (nb !== sb && nb !== sa && nbSetA.has(nb)) countedCommon.add(nb);
      }
    }
    if (countedCommon.size > sharedOpp.size) return Infinity;

    const boundA = isVertexOnOtherBoundary(sa, sb);
    const boundB = isVertexOnOtherBoundary(sb, sa);
    let canMoveA = !(boundA && !boundB);
    let canMoveB = !(boundB && !boundA);
    if (sharedTris.length === 1 && (boundA || boundB)) {
      if (boundA && !boundB) canMoveA = false;
      if (boundB && !boundA) canMoveB = false;
    }

    let hasSeam = false;
    if (cUv) {
      const shCount = Math.min(sharedTris.length, 8);
      for (let k = 0; k < shCount; k++) {
        const st = sharedTris[k];
        matchedCornerA[k] = st * 3 + findCorner(st, sa);
        matchedCornerB[k] = st * 3 + findCorner(st, sb);
      }
      if (shCount >= 2) {
        for (let k = 1; k < shCount; k++) {
          if (!uvClose(matchedCornerA[0], matchedCornerA[k], 1e-4) || !uvClose(matchedCornerB[0], matchedCornerB[k], 1e-4)) {
            hasSeam = true; break;
          }
        }
      }
      if (canMoveA) {
        for (let i = 0; i < listA.length; i++) {
          const t = listA[i];
          if (!triAlive[t] || sharedTris.includes(t)) continue;
          const cIdx = t * 3 + findCorner(t, sa);
          let ok = false;
          for (let k = 0; k < shCount; k++) if (uvClose(cIdx, matchedCornerA[k], 1e-3)) { ok = true; break; }
          if (!ok) { canMoveA = false; break; }
        }
      }
      if (canMoveB) {
        for (let i = 0; i < listB.length; i++) {
          const t = listB[i];
          if (!triAlive[t] || sharedTris.includes(t)) continue;
          const cIdx = t * 3 + findCorner(t, sb);
          let ok = false;
          for (let k = 0; k < shCount; k++) if (uvClose(cIdx, matchedCornerB[k], 1e-3)) { ok = true; break; }
          if (!ok) { canMoveB = false; break; }
        }
      }
    }
    if (!canMoveA && !canMoveB) return Infinity;

    const pa3 = sa * 3, pb3 = sb * 3;
    const ax = sPos[pa3], ay = sPos[pa3 + 1], az = sPos[pa3 + 2];
    const bx = sPos[pb3], by = sPos[pb3 + 1], bz = sPos[pb3 + 2];
    const ex = bx - ax, ey = by - ay, ez = bz - az;
    const eLenSq = ex * ex + ey * ey + ez * ez;
    const eLen = Math.sqrt(eLenSq);

    const qa = sa * 10, qb = sb * 10;
    const q00 = quadrics[qa] + quadrics[qb], q01 = quadrics[qa + 1] + quadrics[qb + 1], q02 = quadrics[qa + 2] + quadrics[qb + 2], q03 = quadrics[qa + 3] + quadrics[qb + 3];
    const q11 = quadrics[qa + 4] + quadrics[qb + 4], q12 = quadrics[qa + 5] + quadrics[qb + 5], q13 = quadrics[qa + 6] + quadrics[qb + 6];
    const q22 = quadrics[qa + 7] + quadrics[qb + 7], q23 = quadrics[qa + 8] + quadrics[qb + 8], q33 = quadrics[qa + 9] + quadrics[qb + 9];

    const qemErr = (x, y, z) => {
      const e = q00 * x * x + 2 * q01 * x * y + 2 * q02 * x * z + 2 * q03 * x + q11 * y * y + 2 * q12 * y * z + 2 * q13 * y + q22 * z * z + 2 * q23 * z + q33;
      return e > 0 ? e : 0;
    };

    let bestX = ax, bestY = ay, bestZ = az, bestT = 0, bestErr = Infinity;
    const consider = (cx, cy, cz, ct) => {
      const err = qemErr(cx, cy, cz);
      if (err < bestErr) { bestErr = err; bestX = cx; bestY = cy; bestZ = cz; bestT = ct; }
    };

    if (canMoveA && canMoveB) {
      consider(0.5 * (ax + bx), 0.5 * (ay + by), 0.5 * (az + bz), 0.5);
      consider(ax, ay, az, 0);
      consider(bx, by, bz, 1);
      if (!hasSeam && sharedTris.length === 2) {
        const c00 = q11 * q22 - q12 * q12, c01 = q02 * q12 - q01 * q22, c02 = q01 * q12 - q02 * q11;
        const det = q00 * c00 + q01 * c01 + q02 * c02;
        if (Math.abs(det) > 1e-10) {
          const invDet = 1 / det;
          const c11 = q00 * q22 - q02 * q02, c12 = q02 * q01 - q00 * q12, c22 = q00 * q11 - q01 * q01;
          const sx = -(c00 * q03 + c01 * q13 + c02 * q23) * invDet;
          const sy = -(c01 * q03 + c11 * q13 + c12 * q23) * invDet;
          const sz = -(c02 * q03 + c12 * q13 + c22 * q23) * invDet;
          const mx = 0.5 * (ax + bx), my = 0.5 * (ay + by), mz = 0.5 * (az + bz);
          if (Math.hypot(sx - mx, sy - my, sz - mz) <= Math.max(eLen * 1.2, diag * 1e-4)) {
            const projT = eLenSq > 1e-14 ? Math.max(0, Math.min(1, ((sx - ax) * ex + (sy - ay) * ey + (sz - az) * ez) / eLenSq)) : 0.5;
            consider(sx, sy, sz, projT);
          }
        }
      }
    } else if (!canMoveA) {
      consider(ax, ay, az, 0);
    } else {
      consider(bx, by, bz, 1);
    }

    const createsFoldover = (v, nx, ny, nz) => {
      const list = vTris[v];
      for (let i = 0; i < list.length; i++) {
        const t = list[i];
        if (!triAlive[t] || sharedTris.includes(t)) continue;
        const b = t * 3;
        const v0 = triV[b], v1 = triV[b + 1], v2 = triV[b + 2];
        const i0 = v0 * 3, i1 = v1 * 3, i2 = v2 * 3;
        const ox0 = sPos[i0], oy0 = sPos[i0 + 1], oz0 = sPos[i0 + 2];
        const ox1 = sPos[i1], oy1 = sPos[i1 + 1], oz1 = sPos[i1 + 2];
        const ox2 = sPos[i2], oy2 = sPos[i2 + 1], oz2 = sPos[i2 + 2];
        const oux = ox1 - ox0, ouy = oy1 - oy0, ouz = oz1 - oz0;
        const ovx = ox2 - ox0, ovy = oy2 - oy0, ovz = oz2 - oz0;
        const ocx = ouy * ovz - ouz * ovy, ocy = ouz * ovx - oux * ovz, ocz = oux * ovy - ouy * ovx;
        const oLenSq = ocx * ocx + ocy * ocy + ocz * ocz;

        const nx0 = v0 === v ? nx : ox0, ny0 = v0 === v ? ny : oy0, nz0 = v0 === v ? nz : oz0;
        const nx1 = v1 === v ? nx : ox1, ny1 = v1 === v ? ny : oy1, nz1 = v1 === v ? nz : oz1;
        const nx2 = v2 === v ? nx : ox2, ny2 = v2 === v ? ny : oy2, nz2 = v2 === v ? nz : oz2;
        const nux = nx1 - nx0, nuy = ny1 - ny0, nuz = nz1 - nz0;
        const nvx = nx2 - nx0, nvy = ny2 - ny0, nvz = nz2 - nz0;
        const ncx = nuy * nvz - nuz * nvy, ncy = nuz * nvx - nux * nvz, ncz = nux * nvy - nuy * nvx;
        const nLenSq = ncx * ncx + ncy * ncy + ncz * ncz;
        if (nLenSq < 1e-18) return true;
        if (oLenSq > 1e-16 && (ocx * ncx + ocy * ncy + ocz * ncz) < 0.25 * Math.sqrt(oLenSq * nLenSq)) return true;
      }
      return false;
    };

    if ((bestT > 1e-6 && createsFoldover(sa, bestX, bestY, bestZ)) ||
        (bestT < 1 - 1e-6 && createsFoldover(sb, bestX, bestY, bestZ))) {
      return Infinity;
    }

    candPos[0] = bestX; candPos[1] = bestY; candPos[2] = bestZ; candPos[3] = bestT;
    return bestErr + eLenSq * 1e-10;
  };

  // 4. Min-heap of candidate collapses
  const heap = new EdgeCollapseHeapJs(Math.max(64, origTriCount * 2));
  const seenEdges = new Set();
  for (let t = 0; t < origTriCount; t++) {
    if (!triAlive[t]) continue;
    const b = t * 3;
    for (let e = 0; e < 3; e++) {
      const u = triV[b + e], v = triV[b + ((e + 1) % 3)];
      const lo = Math.min(u, v), hi = Math.max(u, v);
      const eKey = lo * edgeStride + hi;
      if (!seenEdges.has(eKey)) {
        seenEdges.add(eKey);
        const err = evaluateEdge(lo, hi);
        if (Number.isFinite(err)) heap.push(err, lo, hi, vVersion[lo], vVersion[hi]);
      }
    }
    if ((t & 511) === 0) {
      if (onProgress) onProgress(0.25 * (t / origTriCount));
      await maybeYield();
    }
  }

  const pickMatchingSharedTri = (targetSpatial, cornerIdx) => {
    if (sharedTris.length === 1 || !cUv) return sharedTris[0];
    let bestSt = sharedTris[0], bestDist = Infinity;
    const u0 = cUv[cornerIdx * 2], v0 = cUv[cornerIdx * 2 + 1];
    for (let k = 0; k < sharedTris.length; k++) {
      const st = sharedTris[k];
      const sc = st * 3 + findCorner(st, targetSpatial);
      const du = cUv[sc * 2] - u0, dv = cUv[sc * 2 + 1] - v0;
      const d = du * du + dv * dv;
      if (d < bestDist) { bestDist = d; bestSt = st; }
    }
    return bestSt;
  };

  const blendCornerAttrs = (dstCorner, srcCornerA, srcCornerB, tVal) => {
    const wA = 1 - tVal, wB = tVal;
    const d3 = dstCorner * 3, a3 = srcCornerA * 3, b3 = srcCornerB * 3;
    const nx = cNrm[a3] * wA + cNrm[b3] * wB, ny = cNrm[a3 + 1] * wA + cNrm[b3 + 1] * wB, nz = cNrm[a3 + 2] * wA + cNrm[b3 + 2] * wB;
    const nl = Math.hypot(nx, ny, nz);
    if (nl > 1e-6) { cNrm[d3] = nx / nl; cNrm[d3 + 1] = ny / nl; cNrm[d3 + 2] = nz / nl; }
    if (cCol) {
      cCol[d3] = cCol[a3] * wA + cCol[b3] * wB;
      cCol[d3 + 1] = cCol[a3 + 1] * wA + cCol[b3 + 1] * wB;
      cCol[d3 + 2] = cCol[a3 + 2] * wA + cCol[b3 + 2] * wB;
    }
    if (cUv) {
      const d2 = dstCorner * 2, a2 = srcCornerA * 2, b2 = srcCornerB * 2;
      cUv[d2] = cUv[a2] * wA + cUv[b2] * wB;
      cUv[d2 + 1] = cUv[a2 + 1] * wA + cUv[b2 + 1] * wB;
    }
    if (cJts && cWts) {
      if (wB <= 1e-5) {
        if (dstCorner !== srcCornerA) {
          const d4 = dstCorner * 4, a4 = srcCornerA * 4;
          for (let k = 0; k < 4; k++) { cJts[d4 + k] = cJts[a4 + k]; cWts[d4 + k] = cWts[a4 + k]; }
        }
      } else if (wA <= 1e-5) {
        if (dstCorner !== srcCornerB) {
          const d4 = dstCorner * 4, b4 = srcCornerB * 4;
          for (let k = 0; k < 4; k++) { cJts[d4 + k] = cJts[b4 + k]; cWts[d4 + k] = cWts[b4 + k]; }
        }
      } else {
        const map = new Map();
        const a4 = srcCornerA * 4, b4 = srcCornerB * 4;
        for (let k = 0; k < 4; k++) {
          const wa = cWts[a4 + k] * wA;
          if (wa > 1e-5) map.set(cJts[a4 + k], (map.get(cJts[a4 + k]) || 0) + wa);
          const wb = cWts[b4 + k] * wB;
          if (wb > 1e-5) map.set(cJts[b4 + k], (map.get(cJts[b4 + k]) || 0) + wb);
        }
        const top = [...map.entries()].sort((x, y) => y[1] - x[1]);
        const d4 = dstCorner * 4;
        let sum = 0;
        for (let k = 0; k < 4; k++) {
          if (k < top.length) { cJts[d4 + k] = top[k][0]; cWts[d4 + k] = top[k][1]; sum += top[k][1]; }
          else { cJts[d4 + k] = 0; cWts[d4 + k] = 0; }
        }
        if (sum > 1e-5) for (let k = 0; k < 4; k++) cWts[d4 + k] /= sum;
        else cWts[d4] = 1;
      }
    }
  };

  // 5. Iteratively collapse lowest-error edges
  const neighborScratch = new Set();
  const initialToRemove = Math.max(1, aliveTris - targetTris);
  let collapseIter = 0;
  while (aliveTris > targetTris && !heap.isEmpty()) {
    const idx = heap.popIndex();
    const sa = heap.edgeA[idx], sb = heap.edgeB[idx];
    if (!vAlive[sa] || !vAlive[sb]) continue;
    if (heap.verA[idx] !== vVersion[sa] || heap.verB[idx] !== vVersion[sb]) continue;

    const err = evaluateEdge(sa, sb);
    if (!Number.isFinite(err)) continue;

    const newX = candPos[0], newY = candPos[1], newZ = candPos[2], tVal = candPos[3];
    if (tVal > 1e-5) {
      const listA = vTris[sa];
      for (let i = 0; i < listA.length; i++) {
        const t = listA[i];
        if (!triAlive[t] || sharedTris.includes(t)) continue;
        const ca = t * 3 + findCorner(t, sa);
        const st = pickMatchingSharedTri(sa, ca);
        const cb = st * 3 + findCorner(st, sb);
        blendCornerAttrs(ca, ca, cb, tVal);
      }
    }
    const listB = vTris[sb];
    for (let i = 0; i < listB.length; i++) {
      const t = listB[i];
      if (!triAlive[t] || sharedTris.includes(t)) continue;
      const localB = findCorner(t, sb);
      const cb = t * 3 + localB;
      const st = pickMatchingSharedTri(sb, cb);
      const ca = st * 3 + findCorner(st, sa);
      blendCornerAttrs(cb, ca, cb, tVal);
      triV[t * 3 + localB] = sa;
    }

    for (let k = 0; k < sharedTris.length; k++) {
      const st = sharedTris[k];
      if (triAlive[st]) { triAlive[st] = 0; aliveTris--; }
    }

    const pa3 = sa * 3;
    sPos[pa3] = newX; sPos[pa3 + 1] = newY; sPos[pa3 + 2] = newZ;
    const qa = sa * 10, qb = sb * 10;
    for (let k = 0; k < 10; k++) quadrics[qa + k] += quadrics[qb + k];

    const merged = [];
    for (const t of vTris[sa]) if (triAlive[t]) merged.push(t);
    for (const t of vTris[sb]) if (triAlive[t]) merged.push(t);
    vTris[sa] = merged;
    vTris[sb] = [];
    vAlive[sb] = 0;
    vVersion[sa]++;
    vVersion[sb]++;

    neighborScratch.clear();
    for (let i = 0; i < merged.length; i++) {
      const b = merged[i] * 3;
      for (let c = 0; c < 3; c++) {
        const nb = triV[b + c];
        if (nb !== sa && vAlive[nb]) neighborScratch.add(nb);
      }
    }
    for (const nb of neighborScratch) {
      const lo = Math.min(sa, nb), hi = Math.max(sa, nb);
      const e2 = evaluateEdge(lo, hi);
      if (Number.isFinite(e2)) heap.push(e2, lo, hi, vVersion[lo], vVersion[hi]);
    }
    if ((++collapseIter & 63) === 0) {
      if (onProgress) {
        const removed = Math.max(0, origTriCount - aliveTris);
        onProgress(0.25 + 0.70 * Math.min(1, removed / initialToRemove));
      }
      await maybeYield();
    }
  }

  // 6. Rebuild deduplicated watertight output buffers
  const outPosArr = [], outNrmArr = [];
  const outColArr = hasCol ? [] : null;
  const outUvArr = hasUv ? [] : null;
  const outJtsArr = hasSkin ? [] : null;
  const outWtsArr = hasSkin ? [] : null;
  const outIdxArr = [];
  const vertexCache = new Map();
  let outVCount = 0;

  for (let t = 0; t < origTriCount; t++) {
    if (!triAlive[t]) continue;
    const b = t * 3;
    const s0 = triV[b], s1 = triV[b + 1], s2 = triV[b + 2];
    if (s0 === s1 || s1 === s2 || s2 === s0) continue;

    const triOut = [0, 0, 0];
    for (let c = 0; c < 3; c++) {
      const s = triV[b + c];
      const cIdx = b + c;
      const n3 = cIdx * 3;
      const qnx = Math.round(cNrm[n3] * 16), qny = Math.round(cNrm[n3 + 1] * 16), qnz = Math.round(cNrm[n3 + 2] * 16);
      const qu = cUv ? Math.round(cUv[cIdx * 2] * 512) : 0;
      const qv = cUv ? Math.round(cUv[cIdx * 2 + 1] * 512) : 0;
      const vKey = `${s}|${qnx},${qny},${qnz}|${qu},${qv}`;
      let cached = vertexCache.get(vKey);
      if (cached === undefined) {
        cached = outVCount++;
        vertexCache.set(vKey, cached);
        const s3 = s * 3;
        outPosArr.push(sPos[s3], sPos[s3 + 1], sPos[s3 + 2]);
        const nx = cNrm[n3], ny = cNrm[n3 + 1], nz = cNrm[n3 + 2];
        const nl = Math.hypot(nx, ny, nz);
        if (nl > 1e-6) outNrmArr.push(nx / nl, ny / nl, nz / nl);
        else outNrmArr.push(0, 1, 0);
        if (outColArr && cCol) outColArr.push(cCol[n3], cCol[n3 + 1], cCol[n3 + 2]);
        if (outUvArr && cUv) outUvArr.push(cUv[cIdx * 2], cUv[cIdx * 2 + 1]);
        if (outJtsArr && outWtsArr && cJts && cWts) {
          const w4 = cIdx * 4;
          let sum = 0;
          for (let k = 0; k < 4; k++) {
            outJtsArr.push(cJts[w4 + k]);
            const w = cWts[w4 + k];
            outWtsArr.push(w);
            sum += w;
          }
          if (sum > 1e-5) {
            const baseOut = cached * 4;
            for (let k = 0; k < 4; k++) outWtsArr[baseOut + k] /= sum;
          } else {
            outWtsArr[cached * 4] = 1;
          }
        }
      }
      triOut[c] = cached;
    }
    if (triOut[0] !== triOut[1] && triOut[1] !== triOut[2] && triOut[2] !== triOut[0]) {
      outIdxArr.push(triOut[0], triOut[1], triOut[2]);
    }
  }

  if (outIdxArr.length < 3 || outVCount < 3) return false;
  if (outIdxArr.length >= origIdx.length && outVCount >= origV) return false;

  prim.positions = new Float32Array(outPosArr);
  prim.normals = new Float32Array(outNrmArr);
  prim.colors = outColArr ? new Float32Array(outColArr) : null;
  prim.texCoords = outUvArr ? new Float32Array(outUvArr) : null;
  prim.joints = outJtsArr ? new Int32Array(outJtsArr) : null;
  prim.weights = outWtsArr ? new Float32Array(outWtsArr) : null;
  prim.indices = new Int32Array(outIdxArr);
  prim.vertexCount = outVCount;
  return true;
}

class EdgeCollapseHeapJs {
  constructor(cap) {
    this.size = 0;
    this.errs = new Float64Array(cap);
    this.edgeA = new Int32Array(cap);
    this.edgeB = new Int32Array(cap);
    this.verA = new Int32Array(cap);
    this.verB = new Int32Array(cap);
  }
  isEmpty() { return this.size === 0; }
  _grow() {
    const next = this.errs.length * 2;
    const growF = (a) => { const n = new Float64Array(next); n.set(a); return n; };
    const growI = (a) => { const n = new Int32Array(next); n.set(a); return n; };
    this.errs = growF(this.errs);
    this.edgeA = growI(this.edgeA);
    this.edgeB = growI(this.edgeB);
    this.verA = growI(this.verA);
    this.verB = growI(this.verB);
  }
  push(err, a, b, va, vb) {
    if (this.size >= this.errs.length) this._grow();
    let i = this.size++;
    while (i > 0) {
      const p = (i - 1) >> 1;
      if (this.errs[p] <= err) break;
      this.errs[i] = this.errs[p];
      this.edgeA[i] = this.edgeA[p]; this.edgeB[i] = this.edgeB[p];
      this.verA[i] = this.verA[p]; this.verB[i] = this.verB[p];
      i = p;
    }
    this.errs[i] = err;
    this.edgeA[i] = a; this.edgeB[i] = b;
    this.verA[i] = va; this.verB[i] = vb;
  }
  popIndex() {
    const last = --this.size;
    if (last > 0) {
      const e = this.errs[last], a = this.edgeA[last], b = this.edgeB[last];
      const va = this.verA[last], vb = this.verB[last];
      const topE = this.errs[0], topA = this.edgeA[0], topB = this.edgeB[0], topVa = this.verA[0], topVb = this.verB[0];
      let i = 0;
      const half = last >> 1;
      while (i < half) {
        let child = (i << 1) + 1;
        const right = child + 1;
        if (right < last && this.errs[right] < this.errs[child]) child = right;
        if (e <= this.errs[child]) break;
        this.errs[i] = this.errs[child];
        this.edgeA[i] = this.edgeA[child]; this.edgeB[i] = this.edgeB[child];
        this.verA[i] = this.verA[child]; this.verB[i] = this.verB[child];
        i = child;
      }
      this.errs[i] = e;
      this.edgeA[i] = a; this.edgeB[i] = b;
      this.verA[i] = va; this.verB[i] = vb;
      this.errs[last] = topE;
      this.edgeA[last] = topA; this.edgeB[last] = topB;
      this.verA[last] = topVa; this.verB[last] = topVb;
    }
    return last;
  }
}

function dilateTransparentBordersJs(canvas, ctx) {
  const w = canvas.width, h = canvas.height;
  if (w <= 2 || h <= 2) return;
  const imgData = ctx.getImageData(0, 0, w, h);
  const px = imgData.data;
  let anyTransparent = false;
  for (let i = 3; i < px.length; i += 32) {
    if (px[i] < 128) { anyTransparent = true; break; }
  }
  if (!anyTransparent) return;

  const total = w * h;
  let filled = new Uint8Array(total);
  for (let i = 0; i < total; i++) filled[i] = px[i * 4 + 3] >= 128 ? 1 : 0;
  let curr = new Uint8ClampedArray(px);
  let next = new Uint8ClampedArray(px);
  const nextFilled = new Uint8Array(filled);

  for (let pass = 0; pass < 4; pass++) {
    let changed = false;
    next.set(curr);
    for (let y = 0; y < h; y++) {
      const row = y * w;
      for (let x = 0; x < w; x++) {
        const idx = row + x;
        if (filled[idx]) continue;
        let rSum = 0, gSum = 0, bSum = 0, cnt = 0;
        for (let dy = -1; dy <= 1; dy++) {
          const ny = y + dy;
          if (ny < 0 || ny >= h) continue;
          const nRow = ny * w;
          for (let dx = -1; dx <= 1; dx++) {
            if (dx === 0 && dy === 0) continue;
            const nx = x + dx;
            if (nx < 0 || nx >= w) continue;
            const nIdx = nRow + nx;
            if (filled[nIdx]) {
              const p4 = nIdx * 4;
              rSum += curr[p4]; gSum += curr[p4 + 1]; bSum += curr[p4 + 2];
              cnt++;
            }
          }
        }
        if (cnt > 0) {
          const p4 = idx * 4;
          next[p4] = Math.round(rSum / cnt);
          next[p4 + 1] = Math.round(gSum / cnt);
          next[p4 + 2] = Math.round(bSum / cnt);
          nextFilled[idx] = 1;
          changed = true;
        }
      }
    }
    if (!changed) break;
    const tmp = curr; curr = next; next = tmp;
    filled.set(nextFilled);
  }
  imgData.data.set(curr);
  ctx.putImageData(imgData, 0, 0);
}

export function deduplicatePrimitiveVertices(prim) {
  const vc = prim.vertexCount;
  const idx = prim.indices;
  if (vc < 4 || !idx || idx.length < 3) return false;

  const pos = prim.positions, nrm = prim.normals, col = prim.colors, uv = prim.texCoords;
  const jts = prim.joints, wts = prim.weights;
  const hasCol = !!(col && col.length >= vc * 3);
  const hasUv = !!(uv && uv.length >= vc * 2);
  const hasSkin = !!(jts && wts && jts.length >= vc * 4 && wts.length >= vc * 4);

  const buckets = new Map();
  const remap = new Int32Array(vc);
  const kept = [];

  const nearlyEq = (vA, vB) => {
    const a3 = vA * 3, b3 = vB * 3;
    if (Math.abs(pos[a3] - pos[b3]) > 1e-6 || Math.abs(pos[a3 + 1] - pos[b3 + 1]) > 1e-6 || Math.abs(pos[a3 + 2] - pos[b3 + 2]) > 1e-6) return false;
    if (Math.abs((nrm[a3] ?? 0) - (nrm[b3] ?? 0)) > 1e-3 || Math.abs((nrm[a3 + 1] ?? 1) - (nrm[b3 + 1] ?? 1)) > 1e-3 || Math.abs((nrm[a3 + 2] ?? 0) - (nrm[b3 + 2] ?? 0)) > 1e-3) return false;
    if (hasUv) {
      const a2 = vA * 2, b2 = vB * 2;
      if (Math.abs(uv[a2] - uv[b2]) > 1e-5 || Math.abs(uv[a2 + 1] - uv[b2 + 1]) > 1e-5) return false;
    }
    if (hasCol) {
      if (Math.abs(col[a3] - col[b3]) > 1e-3 || Math.abs(col[a3 + 1] - col[b3 + 1]) > 1e-3 || Math.abs(col[a3 + 2] - col[b3 + 2]) > 1e-3) return false;
    }
    if (hasSkin) {
      const a4 = vA * 4, b4 = vB * 4;
      for (let k = 0; k < 4; k++) {
        if (jts[a4 + k] !== jts[b4 + k] || Math.abs(wts[a4 + k] - wts[b4 + k]) > 1e-3) return false;
      }
    }
    return true;
  };

  for (let v = 0; v < vc; v++) {
    const p3 = v * 3;
    const key = `${Math.round(pos[p3] * 10000)},${Math.round(pos[p3 + 1] * 10000)},${Math.round(pos[p3 + 2] * 10000)}|${Math.round((nrm[p3] ?? 0) * 100)},${Math.round((nrm[p3 + 1] ?? 1) * 100)},${Math.round((nrm[p3 + 2] ?? 0) * 100)}|${hasUv ? `${Math.round(uv[v * 2] * 2048)},${Math.round(uv[v * 2 + 1] * 2048)}` : ""}`;
    let list = buckets.get(key);
    let match = -1;
    if (list) {
      for (let i = 0; i < list.length; i++) {
        if (nearlyEq(kept[list[i]], v)) { match = list[i]; break; }
      }
    } else {
      list = [];
      buckets.set(key, list);
    }
    if (match >= 0) {
      remap[v] = match;
    } else {
      const nid = kept.length;
      kept.push(v);
      list.push(nid);
      remap[v] = nid;
    }
  }

  const nv = kept.length;
  if (nv >= vc || nv < 3) return false;

  const nPos = new Float32Array(nv * 3);
  const nNrm = new Float32Array(nv * 3);
  const nCol = hasCol ? new Float32Array(nv * 3) : null;
  const nUv = hasUv ? new Float32Array(nv * 2) : null;
  const nJts = hasSkin ? new Int32Array(nv * 4) : null;
  const nWts = hasSkin ? new Float32Array(nv * 4) : null;

  for (let i = 0; i < nv; i++) {
    const o = kept[i];
    const i3 = i * 3, o3 = o * 3;
    nPos[i3] = pos[o3]; nPos[i3 + 1] = pos[o3 + 1]; nPos[i3 + 2] = pos[o3 + 2];
    nNrm[i3] = nrm[o3] ?? 0; nNrm[i3 + 1] = nrm[o3 + 1] ?? 1; nNrm[i3 + 2] = nrm[o3 + 2] ?? 0;
    if (nCol && col) { nCol[i3] = col[o3]; nCol[i3 + 1] = col[o3 + 1]; nCol[i3 + 2] = col[o3 + 2]; }
    if (nUv && uv) { nUv[i * 2] = uv[o * 2]; nUv[i * 2 + 1] = uv[o * 2 + 1]; }
    if (nJts && nWts && jts && wts) {
      const i4 = i * 4, o4 = o * 4;
      for (let k = 0; k < 4; k++) { nJts[i4 + k] = jts[o4 + k]; nWts[i4 + k] = wts[o4 + k]; }
    }
  }

  const nIdx = new Int32Array(idx.length);
  for (let i = 0; i < idx.length; i++) nIdx[i] = remap[Math.max(0, Math.min(vc - 1, idx[i]))];

  prim.positions = nPos;
  prim.normals = nNrm;
  prim.colors = nCol;
  prim.texCoords = nUv;
  prim.joints = nJts;
  prim.weights = nWts;
  prim.indices = nIdx;
  prim.vertexCount = nv;
  return true;
}

async function optimizeTextureJs(tex, maxSize, convertOpaqueToJpeg = false) {
  if (!tex?.bytes || tex.bytes.length === 0) return false;
  const isJpegAlready = (tex.mimeType || "").toLowerCase().includes("jpeg") || (tex.mimeType || "").toLowerCase().includes("jpg");
  if (maxSize <= 0 && (!convertOpaqueToJpeg || isJpegAlready)) return false;
  if (typeof document === "undefined" || typeof Image === "undefined") return false;
  return new Promise((resolve) => {
    const blob = new Blob([tex.bytes], { type: tex.mimeType || "image/png" });
    const url = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      const needsResize = maxSize > 0 && (img.width > maxSize || img.height > maxSize);
      if (!needsResize && (!convertOpaqueToJpeg || isJpegAlready)) { resolve(false); return; }

      const srcCanvas = document.createElement("canvas");
      srcCanvas.width = img.width; srcCanvas.height = img.height;
      const srcCtx = srcCanvas.getContext("2d");
      srcCtx.drawImage(img, 0, 0);
      if (needsResize) dilateTransparentBordersJs(srcCanvas, srcCtx);

      const scale = needsResize ? (maxSize / Math.max(img.width, img.height)) : 1;
      const nw = Math.max(1, Math.round(img.width * scale));
      const nh = Math.max(1, Math.round(img.height * scale));
      const canvas = document.createElement("canvas");
      canvas.width = nw; canvas.height = nh;
      const ctx = canvas.getContext("2d");
      ctx.imageSmoothingEnabled = true;
      ctx.imageSmoothingQuality = "high";
      ctx.drawImage(srcCanvas, 0, 0, nw, nh);
      const data = ctx.getImageData(0, 0, nw, nh).data;
      let hasAlpha = false;
      for (let i = 3; i < data.length; i += 16) {
        if (data[i] < 250) { hasAlpha = true; break; }
      }
      if (!needsResize && hasAlpha) { resolve(false); return; }
      const mime = (!hasAlpha && (convertOpaqueToJpeg || needsResize)) ? "image/jpeg" : "image/png";
      canvas.toBlob(async (outBlob) => {
        if (!outBlob) { resolve(false); return; }
        const ab = await outBlob.arrayBuffer();
        const outBytes = new Uint8Array(ab);
        if (!needsResize && outBytes.length >= tex.bytes.length) {
          resolve(false);
          return;
        }
        tex.bytes = outBytes;
        tex.mimeType = mime;
        resolve(true);
      }, mime, mime === "image/jpeg" ? 0.82 : 0.90);
    };
    img.onerror = () => { URL.revokeObjectURL(url); resolve(false); };
    img.src = url;
  });
}

export async function simplifyDocument(doc, targetRatio, maxTextureSize = 0, options = {}) {
  const {
    convertOpaqueToJpeg = false,
    quantizeAttributes = false,
    stripRedundantColors = false,
    deduplicateVertices = false,
    onProgress = null
  } = options || {};

  const beforeVertices = doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + p.vertexCount, 0), 0);
  const beforeTriangles = doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + Math.floor(p.indices.length / 3), 0), 0);

  let anyGeom = false;
  let colorsStripped = 0;
  let totalPrims = 0;
  for (const m of doc.meshes) totalPrims += m.primitives.length;
  let donePrims = 0;

  for (const mesh of doc.meshes) {
    for (const prim of mesh.primitives) {
      const pStart = totalPrims > 0 ? donePrims / totalPrims : 0;
      const pSpan = totalPrims > 0 ? 1 / totalPrims : 1;
      if (targetRatio < 0.995) {
        onProgress?.(Math.round((pStart) * 75), `Simplificando malla (${donePrims + 1}/${totalPrims})...`);
        const simplified = await simplifyPrimitive(prim, targetRatio, (f) => {
          onProgress?.(Math.round((pStart + f * pSpan) * 75), `Simplificando triángulos (${Math.round(f * 100)}%)...`);
        });
        if (simplified) anyGeom = true;
      } else if (deduplicateVertices) {
        onProgress?.(Math.round((pStart) * 75), `Soldando vértices duplicados...`);
        if (deduplicatePrimitiveVertices(prim)) anyGeom = true;
        await yieldBrowserFrame();
      }
      if (stripRedundantColors && prim.colors && prim.baseColorTextureIndex >= 0 && prim.texCoords) {
        prim.colors = null;
        colorsStripped++;
        anyGeom = true;
      }
      donePrims++;
    }
  }

  let texturesResized = 0;
  if ((maxTextureSize > 0 || convertOpaqueToJpeg) && Array.isArray(doc.textures) && doc.textures.length > 0) {
    for (let i = 0; i < doc.textures.length; i++) {
      onProgress?.(78 + Math.round((i / doc.textures.length) * 18), `Optimizando texturas (${i + 1}/${doc.textures.length})...`);
      if (await optimizeTextureJs(doc.textures[i], maxTextureSize, convertOpaqueToJpeg)) texturesResized++;
    }
    if (texturesResized > 0) {
      doc.texturesModified = true;
      doc.texturesVersion = (doc.texturesVersion || 0) + 1;
    }
  }

  let quantizedApplied = false;
  if (quantizeAttributes && !doc.quantizeAttributes) {
    doc.quantizeAttributes = true;
    quantizedApplied = true;
  }

  if (anyGeom) finalizeGeometryChange(doc);
  onProgress?.(100, "Finalizando...");

  const afterVertices = doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + p.vertexCount, 0), 0);
  const afterTriangles = doc.meshes.reduce((a, m) => a + m.primitives.reduce((b, p) => b + Math.floor(p.indices.length / 3), 0), 0);
  return {
    beforeVertices,
    beforeTriangles,
    afterVertices,
    afterTriangles,
    texturesResized,
    colorsStripped,
    quantizedApplied
  };
}
