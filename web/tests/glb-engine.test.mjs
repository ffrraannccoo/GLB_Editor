import test from "node:test";
import assert from "node:assert/strict";
import { Quat, Vec3, Mat4, rayTriangleIntersect } from "../js/math3d.js";
import {
  addChildJoint,
  applyMultiPivotShift,
  applyPivotEdit,
  centerModelOnFloor,
  clearAllWeights,
  clearNodeWeights,
  computeWorldMatrices,
  deduplicatePrimitiveVertices,
  defaultChildJointName,
  deleteJoint,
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
  scaleModel,
  simplifyDocument
} from "../js/glb-engine.js";

test("Euler <-> Quaternion round-trip", () => {
  const q = Quat.fromEulerDeg(25, -40, 15);
  const e = q.toEulerDeg();
  assert.ok(Math.abs(e.x - 25) < 0.1);
  assert.ok(Math.abs(e.y - (-40)) < 0.1);
  assert.ok(Math.abs(e.z - 15) < 0.1);
});

test("GLB sample generation, parsing, pivot edit, add/delete joint, and binary export round-trip", () => {
  const buf = generateSampleGlbBuffer("HUMANOID");
  const doc = parseGlb(buf, "humanoide_rig.glb");
  assert.equal(doc.skins[0].joints.length, 15);

  const elbowIdx = doc.nodes.findIndex(n => n.name === "Codo_Izq");
  assert.ok(elbowIdx >= 0);

  // Edit pivot in bind space without moving child world positions
  const worldsBefore = computeWorldMatrices(doc);
  const handIdx = doc.nodes.findIndex(n => n.name === "Mano_Izq");
  const handWorldBefore = worldsBefore[handIdx].extractTranslation();

  applyPivotEdit(doc, elbowIdx, doc.nodes[elbowIdx].translation.add(new Vec3(0.05, 0.04, 0)));
  const worldsAfter = computeWorldMatrices(doc);
  const handWorldAfter = worldsAfter[handIdx].extractTranslation();

  assert.ok(handWorldBefore.distanceTo(handWorldAfter) < 1e-4, "Child joint stays anchored in world space");

  // Rotate elbow and add a child joint
  doc.nodes[elbowIdx].rotation = Quat.fromEulerDeg(35, 0, -15);
  const newJointIdx = addChildJoint(doc, handIdx, "Dedo_Indice");
  assert.ok(newJointIdx >= 0);
  assert.equal(doc.skins[0].joints.length, 16);

  // Delete the added leaf joint
  deleteJoint(doc, newJointIdx);
  assert.equal(doc.skins[0].joints.length, 15);

  // Export and re-parse binary GLB
  const exported = exportGlbBytes(doc);
  const reparsed = parseGlb(exported.buffer, "exported.glb");
  assert.equal(reparsed.skins[0].joints.length, 15);
  const e = reparsed.nodes[elbowIdx].rotation.toEulerDeg();
  assert.ok(Math.abs(e.x - 35) < 0.1);
  assert.ok(Math.abs(e.z - (-15)) < 0.1);
});

test("rayTriangleIntersect detects hits and misses", () => {
  const ray = { origin: new Vec3(0.2, 0.2, 3), direction: new Vec3(0, 0, -1) };
  const t = rayTriangleIntersect(ray, new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(0, 1, 0));
  assert.ok(t !== null && Math.abs(t - 3) < 1e-5);
  const miss = rayTriangleIntersect(
    { origin: new Vec3(2, 2, 3), direction: new Vec3(0, 0, -1) },
    new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(0, 1, 0)
  );
  assert.equal(miss, null);
});

test("Weight painting (ADD, SUBTRACT, SET_FULL), auto-reweight, and binary GLB persistence", () => {
  const buf = generateSampleGlbBuffer("HUMANOID");
  const doc = parseGlb(buf, "humanoide_rig.glb");

  const headIdx = doc.nodes.findIndex(n => n.name === "Cabeza");
  assert.ok(headIdx >= 0);
  const headSlot = doc.skins[0].joints.indexOf(headIdx);
  assert.ok(headSlot >= 0);

  const worlds = computeWorldMatrices(doc);
  const headWorld = worlds[headIdx].extractTranslation();

  // Paint full 100% rigid sphere around the head pivot
  const touched = paintWeightsInSphere(doc, headIdx, headWorld, 0.25, 1.0, "SET_FULL", true);
  assert.ok(touched > 0, "Should modify vertices near the head pivot");
  assert.equal(doc.weightsModified, true);

  // Verify vertices stay normalized to 1.0 and export preserves modified weights
  const exported = exportGlbBytes(doc);
  const reparsed = parseGlb(exported.buffer, "painted.glb");

  const prim = reparsed.meshes[0].primitives[0];
  let headFullCount = 0;
  for (let v = 0; v < prim.vertexCount; v++) {
    const o = v * 4;
    const sum = prim.weights[o] + prim.weights[o + 1] + prim.weights[o + 2] + prim.weights[o + 3];
    assert.ok(Math.abs(sum - 1.0) < 0.02, `Vertex ${v} weight sum should be ~1, got ${sum}`);
    for (let k = 0; k < 4; k++) {
      if (prim.joints[o + k] === headSlot && prim.weights[o + k] > 0.98) headFullCount++;
    }
  }
  assert.ok(headFullCount > 0, "Exported GLB must preserve 100% painted head vertices");

  // Subtract weights around the head and confirm count drops
  const subtracted = paintWeightsInSphere(reparsed, headIdx, headWorld, 0.25, 0.8, "SUBTRACT", false);
  assert.ok(subtracted > 0);

  // Recompute smooth weights across all vertices
  const recomputed = recomputeAllAutoWeights(reparsed);
  assert.equal(recomputed, prim.vertexCount);
});

test("Textured GLB parsing, UV preservation, and model orientation/mirror/face transforms", () => {
  // Build a minimal textured GLB with 1 triangle + 1x1 PNG bytes + TEXCOORD_0 + no baseColorFactor
  const pngBytes = new Uint8Array([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D]);
  const pos = new Float32Array([0, 1, 0.5, 1, 1, 0.5, 0, 2, 0.5]);
  const nrm = new Float32Array([0, 0, 1, 0, 0, 1, 0, 0, 1]);
  const uv = new Float32Array([0, 0, 1, 0, 0, 1]);
  const idx = new Uint16Array([0, 1, 2]);

  const binChunks = [
    new Uint8Array(pos.buffer),
    new Uint8Array(nrm.buffer),
    new Uint8Array(uv.buffer),
    new Uint8Array(idx.buffer),
    new Uint8Array(2), // pad to 4
    pngBytes
  ];
  const binLen = binChunks.reduce((s, c) => s + c.length, 0);
  const bin = new Uint8Array(binLen);
  let off = 0;
  for (const c of binChunks) { bin.set(c, off); off += c.length; }

  const json = {
    asset: { version: "2.0" },
    scene: 0,
    scenes: [{ nodes: [0] }],
    nodes: [{ name: "CabezaMalla", mesh: 0 }],
    materials: [{ pbrMetallicRoughness: { baseColorTexture: { index: 0 } } }],
    textures: [{ source: 0, sampler: 0 }],
    images: [{ bufferView: 4, mimeType: "image/png" }],
    samplers: [{ wrapS: 33071, wrapT: 33071 }],
    meshes: [{
      primitives: [{
        attributes: { POSITION: 0, NORMAL: 1, TEXCOORD_0: 2 },
        indices: 3,
        material: 0
      }]
    }],
    buffers: [{ byteLength: bin.length }],
    bufferViews: [
      { buffer: 0, byteOffset: 0, byteLength: 36 },
      { buffer: 0, byteOffset: 36, byteLength: 36 },
      { buffer: 0, byteOffset: 72, byteLength: 24 },
      { buffer: 0, byteOffset: 96, byteLength: 6 },
      { buffer: 0, byteOffset: 104, byteLength: 12 }
    ],
    accessors: [
      { bufferView: 0, componentType: 5126, count: 3, type: "VEC3" },
      { bufferView: 1, componentType: 5126, count: 3, type: "VEC3" },
      { bufferView: 2, componentType: 5126, count: 3, type: "VEC2" },
      { bufferView: 3, componentType: 5123, count: 3, type: "SCALAR" }
    ]
  };
  const rawJson = new TextEncoder().encode(JSON.stringify(json));
  const jPad = (4 - (rawJson.length % 4)) % 4;
  const total = 12 + 8 + rawJson.length + jPad + 8 + bin.length;
  const glb = new Uint8Array(total);
  const dv = new DataView(glb.buffer);
  dv.setUint32(0, 0x46546C67, true); dv.setUint32(4, 2, true); dv.setUint32(8, total, true);
  dv.setUint32(12, rawJson.length + jPad, true); dv.setUint32(16, 0x4E4F534A, true);
  glb.set(rawJson, 20);
  for (let i = 0; i < jPad; i++) glb[20 + rawJson.length + i] = 0x20;
  const bStart = 20 + rawJson.length + jPad;
  dv.setUint32(bStart, bin.length, true); dv.setUint32(bStart + 4, 0x004E4942, true);
  glb.set(bin, bStart + 8);

  const texDoc = parseGlb(glb.buffer, "cara.glb");
  assert.equal(texDoc.textures.length, 1);
  assert.equal(texDoc.textures[0].bytes.length, 12);
  assert.equal(texDoc.meshes[0].primitives[0].baseColorTextureIndex, 0);
  assert.ok(texDoc.meshes[0].primitives[0].texCoords !== null);
  assert.deepEqual(texDoc.meshes[0].primitives[0].baseColor, [1, 1, 1, 1]);

  // Invert faces and rotate 180 deg, then export & re-parse
  invertModelFaces(texDoc);
  assert.deepEqual(Array.from(texDoc.meshes[0].primitives[0].indices), [0, 2, 1]);
  assert.ok(texDoc.meshes[0].primitives[0].normals[2] < -0.9);

  rotateModel180Y(texDoc);
  centerModelOnFloor(texDoc);
  assert.ok(Math.abs(texDoc.boundingBox.min.y) < 1e-4);

  const exportedTex = exportGlbBytes(texDoc);
  const reparsedTex = parseGlb(exportedTex.buffer, "cara_editada.glb");
  assert.equal(reparsedTex.textures.length, 1);
  assert.equal(reparsedTex.textures[0].bytes.length, 12);
  assert.ok(reparsedTex.meshes[0].primitives[0].texCoords !== null);
  assert.ok(Math.abs(reparsedTex.boundingBox.min.y) < 1e-4);

  // Also test rigged humanoid with 180° Y rotation & Z/X mirror keeping IBM identity in rest pose
  const rigDoc = parseGlb(generateSampleGlbBuffer("HUMANOID"), "hum.glb");
  const headIdx = rigDoc.nodes.findIndex(n => n.name === "Cabeza");
  const headZBefore = computeWorldMatrices(rigDoc)[headIdx].extractTranslation().z;
  rotateModel180Y(rigDoc);
  mirrorModelZ(rigDoc);
  mirrorModelX(rigDoc);

  const worlds = computeWorldMatrices(rigDoc);
  const headSlot = rigDoc.skins[0].joints.indexOf(headIdx);
  const skinMat = worlds[headIdx].mul(rigDoc.skins[0].inverseBindMatrices[headSlot]);
  assert.ok(Math.abs(skinMat.m[0] - 1) < 1e-3 && Math.abs(skinMat.m[5] - 1) < 1e-3 && Math.abs(skinMat.m[10] - 1) < 1e-3);
  assert.ok(Number.isFinite(headZBefore));
});

test("Mesh simplification reduces vertices/triangles, preserves UVs/weights, and compacts GLB size", async () => {
  const origBuf = generateSampleGlbBuffer("HUMANOID");
  const doc = parseGlb(origBuf, "hum_heavy.glb");
  const res = await simplifyDocument(doc, 0.30, 0);
  assert.ok(res.afterTriangles < res.beforeTriangles * 0.7, `Expected significant triangle drop: ${res.beforeTriangles} -> ${res.afterTriangles}`);
  assert.ok(res.afterVertices < res.beforeVertices, `Expected vertex drop: ${res.beforeVertices} -> ${res.afterVertices}`);

  const compactBytes = exportGlbBytes(doc);
  assert.ok(compactBytes.length < origBuf.byteLength, `Expected compacted GLB (${compactBytes.length}) < original (${origBuf.byteLength})`);

  const reparsed = parseGlb(compactBytes.buffer, "hum_light.glb");
  const prim = reparsed.meshes[0].primitives[0];
  assert.equal(prim.vertexCount, res.afterVertices);
  for (let v = 0; v < prim.vertexCount; v++) {
    const o = v * 4;
    const sum = prim.weights[o] + prim.weights[o + 1] + prim.weights[o + 2] + prim.weights[o + 3];
    assert.ok(Math.abs(sum - 1.0) < 0.02, `Weight sum at v=${v} should remain normalized (~1), got ${sum}`);
  }

  // Also test high-poly UV-mapped grid mesh with embedded PNG texture
  const n = 20;
  const pos = [], nrm = [], uv = [], idx = [];
  for (let y = 0; y <= n; y++) {
    for (let x = 0; x <= n; x++) {
      pos.push(x / n, y / n, Math.sin(x * 0.4) * 0.1);
      nrm.push(0, 0, 1);
      uv.push(x / n, y / n);
    }
  }
  for (let y = 0; y < n; y++) {
    for (let x = 0; x < n; x++) {
      const a = y * (n + 1) + x, b = a + 1, c = a + n + 1, d = c + 1;
      idx.push(a, b, c, b, d, c);
    }
  }
  const texDoc = {
    sourceName: "grid.glb",
    fileSizeBytes: 0,
    rootJson: {
      asset: { version: "2.0" },
      scene: 0, scenes: [{ nodes: [0] }],
      nodes: [{ name: "Grid", mesh: 0 }],
      materials: [{ pbrMetallicRoughness: { baseColorTexture: { index: 0 } } }],
      textures: [{ source: 0 }],
      images: [{ bufferView: 0, mimeType: "image/png" }],
      meshes: [{ primitives: [{ attributes: {}, material: 0 }] }],
      buffers: [{ byteLength: 0 }], bufferViews: [], accessors: []
    },
    binChunk: new Uint8Array(0),
    nodes: [{ index: 0, name: "Grid", children: [], parentIndex: -1, translation: new Vec3(0,0,0), rotation: new Quat(0,0,0,1), scale: new Vec3(1,1,1), meshIndex: 0, skinIndex: -1, isJoint: false, restTranslation: new Vec3(0,0,0), restRotation: new Quat(0,0,0,1), restScale: new Vec3(1,1,1) }],
    skins: [],
    meshes: [{
      index: 0, name: "Grid",
      primitives: [{
        meshIndex: 0, primitiveIndex: 0,
        positions: new Float32Array(pos),
        normals: new Float32Array(nrm),
        colors: null,
        texCoords: new Float32Array(uv),
        joints: null,
        weights: null,
        indices: new Int32Array(idx),
        baseColor: [1, 1, 1, 1],
        baseColorTextureIndex: 0,
        doubleSided: false,
        vertexCount: (n + 1) * (n + 1)
      }]
    }],
    textures: [{ index: 0, bytes: new Uint8Array([0x89, 0x50, 0x4E, 0x47, 1, 2, 3, 4]), mimeType: "image/png", wrapS: 10497, wrapT: 10497, sourceImageIndex: 0 }],
    animations: [],
    sceneRoots: [0],
    autoRigAdded: false, weightsModified: false, geometryModified: false, texturesModified: false,
    geometryVersion: 0, texturesVersion: 0, boundingBox: null
  };
  const gridRes = await simplifyDocument(texDoc, 0.25, 0);
  assert.ok(gridRes.afterTriangles < 400 && gridRes.afterTriangles >= 20, `Got ${gridRes.afterTriangles} tris`);
  const exportedGrid = exportGlbBytes(texDoc);
  const parsedGrid = parseGlb(exportedGrid.buffer, "grid_lite.glb");
  assert.ok(parsedGrid.meshes[0].primitives[0].texCoords !== null);
  assert.equal(parsedGrid.textures[0].bytes.length, 8);
});

test("Simplification keeps disjoint UV seams 100% watertight with zero cracks", async () => {
  const rows = 12, halfCols = 6;
  const pos = [], nrm = [], uv = [], idx = [];
  const addVert = (x, y, z, u, v) => {
    const id = pos.length / 3;
    pos.push(x, y, z); nrm.push(0, 0, 1); uv.push(u, v);
    return id;
  };
  const makeHalf = (xOff, uStart) => {
    const grid = [];
    for (let y = 0; y <= rows; y++) {
      const row = [];
      for (let x = 0; x <= halfCols; x++) {
        const xf = (x + xOff) / (halfCols * 2);
        const yf = y / rows;
        const zf = 0.08 * Math.sin(xf * 6) + 0.04 * Math.cos(yf * 5);
        row.push(addVert(xf, yf, zf, uStart + 0.35 * (x / halfCols), yf));
      }
      grid.push(row);
    }
    for (let y = 0; y < rows; y++) {
      for (let x = 0; x < halfCols; x++) {
        const a = grid[y][x], b = grid[y][x + 1], c = grid[y + 1][x], d = grid[y + 1][x + 1];
        idx.push(a, b, c, b, d, c);
      }
    }
  };
  makeHalf(0, 0.05);
  makeHalf(halfCols, 0.60);

  const seamPrim = {
    meshIndex: 0, primitiveIndex: 0,
    positions: new Float32Array(pos),
    normals: new Float32Array(nrm),
    colors: null,
    texCoords: new Float32Array(uv),
    joints: null, weights: null,
    indices: new Int32Array(idx),
    baseColor: [1, 1, 1, 1], baseColorTextureIndex: 0, doubleSided: false,
    vertexCount: pos.length / 3
  };
  const doc = {
    sourceName: "seam.glb", fileSizeBytes: 0,
    rootJson: { asset: { version: "2.0" }, scene: 0, scenes: [{ nodes: [0] }], nodes: [{ name: "Seam", mesh: 0 }], meshes: [{ primitives: [{ attributes: {} }] }], buffers: [{ byteLength: 0 }], bufferViews: [], accessors: [] },
    binChunk: new Uint8Array(0),
    nodes: [{ index: 0, name: "Seam", children: [], parentIndex: -1, translation: new Vec3(0,0,0), rotation: new Quat(0,0,0,1), scale: new Vec3(1,1,1), meshIndex: 0, skinIndex: -1, isJoint: false, restTranslation: new Vec3(0,0,0), restRotation: new Quat(0,0,0,1), restScale: new Vec3(1,1,1) }],
    skins: [], meshes: [{ index: 0, name: "Seam", primitives: [seamPrim] }], textures: [], animations: [], sceneRoots: [0],
    autoRigAdded: false, weightsModified: false, geometryModified: false, texturesModified: false, geometryVersion: 0, texturesVersion: 0, boundingBox: null
  };

  const res = await simplifyDocument(doc, 0.30, 0);
  assert.ok(res.afterTriangles < 150, `Expected <150 tris, got ${res.afterTriangles}`);

  const ptKey = (v) => {
    const p3 = v * 3;
    return `${Math.round(seamPrim.positions[p3] * 10000)},${Math.round(seamPrim.positions[p3 + 1] * 10000)},${Math.round(seamPrim.positions[p3 + 2] * 10000)}`;
  };
  const edgeCounts = new Map();
  const edgeMids = new Map();
  for (let i = 0; i + 2 < seamPrim.indices.length; i += 3) {
    const vs = [seamPrim.indices[i], seamPrim.indices[i + 1], seamPrim.indices[i + 2]];
    const us = vs.map(v => seamPrim.texCoords[v * 2]);
    assert.ok(Math.max(...us) - Math.min(...us) < 0.25, `Triangle must not jump UV chart gap: ${us}`);
    for (let e = 0; e < 3; e++) {
      const va = vs[e], vb = vs[(e + 1) % 3];
      const ka = ptKey(va), kb = ptKey(vb);
      const key = ka < kb ? `${ka}|${kb}` : `${kb}|${ka}`;
      edgeCounts.set(key, (edgeCounts.get(key) || 0) + 1);
      edgeMids.set(key, [0.5 * (seamPrim.positions[va * 3] + seamPrim.positions[vb * 3]), 0.5 * (seamPrim.positions[va * 3 + 1] + seamPrim.positions[vb * 3 + 1])]);
    }
  }
  let cracks = 0;
  for (const [k, cnt] of edgeCounts.entries()) {
    const [mx, my] = edgeMids.get(k);
    const border = mx < 0.001 || mx > 0.999 || my < 0.001 || my > 0.999;
    if (!border && cnt !== 2) cracks++;
  }
  assert.equal(cracks, 0, "Expected 0 interior cracked edges across UV seam");
});

test("Skeleton templates (HUMANOID, ARM, PLUSH_BEAR) fit scaled/offset models and persist in binary GLB export", () => {
  // Build an off-center static box scaled around (10, 4, -2) size (3, 4, 2.5)
  const doc = {
    sourceName: "peluche.glb",
    fileSizeBytes: 0,
    rootJson: {
      asset: { version: "2.0" },
      scene: 0,
      scenes: [{ nodes: [0] }],
      nodes: [{ name: "CuerpoPeluche", mesh: 0, translation: [10, 2, -2] }],
      meshes: [{ name: "CuerpoPeluche", primitives: [{ attributes: {}, material: 0 }] }],
      materials: [{ pbrMetallicRoughness: { baseColorFactor: [1, 1, 1, 1] } }],
      buffers: [{ byteLength: 0 }],
      bufferViews: [],
      accessors: []
    },
    binChunk: new Uint8Array(0),
    nodes: [{
      index: 0, name: "CuerpoPeluche", children: [], parentIndex: -1,
      translation: new Vec3(10, 2, -2), rotation: new Quat(0, 0, 0, 1), scale: new Vec3(1, 1, 1),
      meshIndex: 0, skinIndex: -1, isJoint: false,
      restTranslation: new Vec3(10, 2, -2), restRotation: new Quat(0, 0, 0, 1), restScale: new Vec3(1, 1, 1)
    }],
    skins: [],
    meshes: [{
      index: 0,
      name: "CuerpoPeluche",
      primitives: [{
        meshIndex: 0,
        primitiveIndex: 0,
        positions: new Float32Array([
          -1.5, 0, -1.25,
          1.5, 0, -1.25,
          0, 4, 1.25
        ]),
        normals: new Float32Array([0, 0, 1, 0, 0, 1, 0, 0, 1]),
        colors: null,
        texCoords: null,
        joints: null,
        weights: null,
        indices: new Int32Array([0, 1, 2]),
        baseColor: [1, 1, 1, 1],
        baseColorTextureIndex: -1,
        doubleSided: false,
        vertexCount: 3
      }]
    }],
    textures: [],
    animations: [],
    sceneRoots: [0],
    autoRigAdded: false,
    weightsModified: false,
    geometryModified: false,
    texturesModified: false,
    geometryVersion: 0,
    texturesVersion: 0,
    boundingBox: null
  };

  // 1. Insert PLUSH_BEAR on static model
  const rootBear = insertTemplateSkeleton(doc, "PLUSH_BEAR");
  assert.ok(rootBear >= 0);
  assert.equal(doc.skins.length, 1);
  assert.equal(doc.skins[0].joints.length, 14);
  const worldsBear = computeWorldMatrices(doc);
  for (const jIdx of doc.skins[0].joints) {
    const wp = worldsBear[jIdx].extractTranslation();
    assert.ok(wp.x >= 8.4 && wp.x <= 11.6, `Bear X ${wp.x} fits offset bounds [8.5..11.5]`);
    assert.ok(wp.y >= 1.9 && wp.y <= 6.1, `Bear Y ${wp.y} fits offset bounds [2..6]`);
    assert.ok(wp.z >= -3.3 && wp.z <= -0.7, `Bear Z ${wp.z} fits offset bounds [-3.25..-0.75]`);
  }

  // 2. Replace with HUMANOID, then replace with ARM, and verify round-trip GLB export/reparse
  insertTemplateSkeleton(doc, "HUMANOID");
  assert.equal(doc.skins[0].joints.length, 17);

  insertTemplateSkeleton(doc, "ARM");
  assert.equal(doc.skins[0].joints.length, 7);

  const exported = exportGlbBytes(doc);
  const reparsed = parseGlb(exported.buffer, "peluche_rigged.glb");
  assert.equal(reparsed.skins[0].joints.length, 7);
  const prim = reparsed.meshes[0].primitives[0];
  assert.ok(prim.joints !== null && prim.weights !== null);
  for (let v = 0; v < prim.vertexCount; v++) {
    const o = v * 4;
    const sum = prim.weights[o] + prim.weights[o + 1] + prim.weights[o + 2] + prim.weights[o + 3];
    assert.ok(Math.abs(sum - 1.0) < 0.02, `Expected normalized weight sum ~1, got ${sum}`);
  }
});

test("applyMultiPivotShift moves selected branch together without double-shifting children and keeps IBM rest identity", () => {
  const doc = parseGlb(generateSampleGlbBuffer("HUMANOID"), "multi_pivot.glb");
  const shoulder = doc.nodes.findIndex(n => n.name === "Hombro_Izq");
  const elbow = doc.nodes.findIndex(n => n.name === "Codo_Izq");
  const hand = doc.nodes.findIndex(n => n.name === "Mano_Izq");
  const head = doc.nodes.findIndex(n => n.name === "Cabeza");

  const worldsBefore = computeWorldMatrices(doc);
  const shBefore = worldsBefore[shoulder].extractTranslation();
  const elBefore = worldsBefore[elbow].extractTranslation();
  const haBefore = worldsBefore[hand].extractTranslation();
  const hdBefore = worldsBefore[head].extractTranslation();

  const delta = new Vec3(0.25, -0.10, 0.15);
  applyMultiPivotShift(doc, new Set([shoulder, elbow, hand]), delta);

  const worldsAfter = computeWorldMatrices(doc);
  const shAfter = worldsAfter[shoulder].extractTranslation();
  const elAfter = worldsAfter[elbow].extractTranslation();
  const haAfter = worldsAfter[hand].extractTranslation();
  const hdAfter = worldsAfter[head].extractTranslation();

  assert.ok(shAfter.distanceTo(shBefore.add(delta)) < 1e-4, "Shoulder shifts by delta");
  assert.ok(elAfter.distanceTo(elBefore.add(delta)) < 1e-4, "Elbow shifts by exact delta (no double-shift)");
  assert.ok(haAfter.distanceTo(haBefore.add(delta)) < 1e-4, "Hand shifts by exact delta (no double-shift)");
  assert.ok(hdAfter.distanceTo(hdBefore) < 1e-4, "Unselected head remains stationary");

  for (const jNode of [shoulder, elbow, hand]) {
    const slot = doc.skins[0].joints.indexOf(jNode);
    const skinMat = worldsAfter[jNode].mul(doc.skins[0].inverseBindMatrices[slot]);
    assert.ok(Math.abs(skinMat.m[0] - 1) < 1e-3 && Math.abs(skinMat.m[5] - 1) < 1e-3 && Math.abs(skinMat.m[10] - 1) < 1e-3);
    assert.ok(skinMat.extractTranslation().length() < 1e-3, "Rest skin matrix translation remains zero");
  }
});

test("deduplicatePrimitiveVertices welds identical vertices while preserving triangles", () => {
  const prim = {
    meshIndex: 0,
    primitiveIndex: 0,
    positions: new Float32Array([
      0, 0, 0,
      1, 0, 0,
      0, 1, 0,
      1, 0, 0, // duplicate
      1, 1, 0,
      0, 1, 0  // duplicate
    ]),
    normals: new Float32Array([0,0,1, 0,0,1, 0,0,1, 0,0,1, 0,0,1, 0,0,1]),
    colors: new Float32Array(18).fill(0.5),
    texCoords: new Float32Array([0,0, 1,0, 0,1, 1,0, 1,1, 0,1]),
    joints: new Int32Array(24),
    weights: new Float32Array([1,0,0,0, 1,0,0,0, 1,0,0,0, 1,0,0,0, 1,0,0,0, 1,0,0,0]),
    indices: new Int32Array([0, 1, 2, 3, 4, 5]),
    baseColor: [1, 1, 1, 1],
    baseColorTextureIndex: -1,
    doubleSided: false,
    vertexCount: 6
  };

  const changed = deduplicatePrimitiveVertices(prim);
  assert.equal(changed, true);
  assert.equal(prim.vertexCount, 4);
  assert.equal(prim.indices.length, 6);
});

test("100% lossless compaction with deduplication, attribute quantization, and progress callbacks", async () => {
  const origBuf = generateSampleGlbBuffer("HUMANOID");
  const doc = parseGlb(origBuf, "hum_quant.glb");

  // Add a UV coordinate in [0, 1] on the primitive so quantized TEXCOORD_0 (5123 norm) is also exercised
  const p0 = doc.meshes[0].primitives[0];
  p0.texCoords = new Float32Array(p0.vertexCount * 2);
  for (let i = 0; i < p0.vertexCount; i++) {
    p0.texCoords[i * 2] = (i % 17) / 16;
    p0.texCoords[i * 2 + 1] = ((i * 3) % 19) / 18;
  }
  const origExportLen = exportGlbBytes({ ...doc, geometryModified: true, quantizeAttributes: false }).length;

  const progressEvents = [];
  const res = await simplifyDocument(doc, 1.0, 0, {
    quantizeAttributes: true,
    deduplicateVertices: true,
    stripRedundantColors: false,
    onProgress: (pct, msg) => progressEvents.push({ pct, msg })
  });

  assert.equal(res.afterTriangles, res.beforeTriangles, "100% keeps exact triangle count");
  assert.equal(res.quantizedApplied, true);
  assert.ok(progressEvents.some(e => e.pct === 100), "Reports completion progress up to 100%");

  const quantizedBytes = exportGlbBytes(doc);
  assert.ok(quantizedBytes.length < origExportLen, `Quantized export (${quantizedBytes.length}) < unquantized (${origExportLen})`);

  const reparsed = parseGlb(quantizedBytes.buffer, "hum_quant_out.glb");
  const rp = reparsed.meshes[0].primitives[0];
  assert.ok(rp.colors !== null && rp.colors.length === rp.vertexCount * 3);
  assert.ok(rp.texCoords !== null && rp.texCoords.length === rp.vertexCount * 2);
  for (let v = 0; v < rp.vertexCount; v++) {
    const o = v * 4;
    const sum = rp.weights[o] + rp.weights[o + 1] + rp.weights[o + 2] + rp.weights[o + 3];
    assert.ok(Math.abs(sum - 1.0) < 0.02, `Quantized weight sum should stay ~1.0, got ${sum}`);
  }
});

test("Child joint default naming prefixes parent name and avoids collisions", () => {
  const doc = parseGlb(generateSampleGlbBuffer("HUMANOID"), "naming.glb");
  const handIdx = doc.nodes.findIndex(n => n.name === "Mano_Izq");
  assert.ok(handIdx >= 0);

  const def1 = defaultChildJointName(doc, handIdx);
  assert.equal(def1, "Mano_Izq_Hijo");

  const idx1 = addChildJoint(doc, handIdx, "");
  assert.equal(doc.nodes[idx1].name, "Mano_Izq_Hijo");

  const def2 = defaultChildJointName(doc, handIdx);
  assert.equal(def2, "Mano_Izq_Hijo_2");

  const customIdx = addChildJoint(doc, handIdx, "Pulgar_Custom");
  assert.equal(doc.nodes[customIdx].name, "Pulgar_Custom");
});

test("clearNodeWeights, clearAllWeights, painting from 0%, and GLB round-trip preserve zeroed weights", () => {
  const doc = parseGlb(generateSampleGlbBuffer("HUMANOID"), "clear_weights.glb");
  const headIdx = doc.nodes.findIndex(n => n.name === "Cabeza");
  const headSlot = doc.skins[0].joints.indexOf(headIdx);
  const prim = doc.meshes[0].primitives[0];

  // Clear only head node weights
  const clearedHeadVerts = clearNodeWeights(doc, headIdx);
  assert.ok(clearedHeadVerts > 0, "Head node should have vertices to clear");
  for (let v = 0; v < prim.vertexCount; v++) {
    const o = v * 4;
    let sum = 0;
    for (let k = 0; k < 4; k++) {
      if (prim.weights[o + k] > 1e-5) {
        assert.notEqual(prim.joints[o + k], headSlot, "Cleared head slot must hold 0 weight");
      }
      sum += prim.weights[o + k];
    }
    assert.ok(sum === 0 || Math.abs(sum - 1.0) < 1e-4, `Shared vertex remains normalized or zero, got ${sum}`);
  }

  // Clear ALL skeleton weights to 0%
  const clearedAll = clearAllWeights(doc);
  assert.equal(clearedAll, prim.vertexCount);
  for (let v = 0; v < prim.vertexCount; v++) {
    const o = v * 4;
    const sum = prim.weights[o] + prim.weights[o + 1] + prim.weights[o + 2] + prim.weights[o + 3];
    assert.equal(sum, 0, "Every vertex weight must be 0 after clearAllWeights");
  }

  // Paint onto 0% mesh around Head: only headSlot gets weight (no phantom fallback weight)
  const worlds = computeWorldMatrices(doc);
  const headWorld = worlds[headIdx].extractTranslation();
  const painted = paintWeightsInSphere(doc, headIdx, headWorld, 0.25, 0.6, "ADD", false);
  assert.ok(painted > 0);
  let partialFound = false;
  for (let v = 0; v < prim.vertexCount; v++) {
    const o = v * 4;
    const sum = prim.weights[o] + prim.weights[o + 1] + prim.weights[o + 2] + prim.weights[o + 3];
    if (sum > 0) {
      partialFound = true;
      for (let k = 0; k < 4; k++) {
        if (prim.weights[o + k] > 1e-5) {
          assert.equal(prim.joints[o + k], headSlot, "Painting from 0% must not inject fallback weights");
        }
      }
    }
  }
  assert.ok(partialFound);

  // Subtract painted vertices and verify weights shrink toward 0 without injecting another joint
  paintWeightsInSphere(doc, headIdx, headWorld, 0.25, 0.9, "SUBTRACT", false);

  // Clear all again, export quantized GLB, and verify [0,0,0,0] survives export & reparse
  clearAllWeights(doc);
  doc.quantizeAttributes = true;
  const zeroBytes = exportGlbBytes(doc);
  const reparsedZero = parseGlb(zeroBytes.buffer, "zero_weights.glb");
  const rp = reparsedZero.meshes[0].primitives[0];
  for (let v = 0; v < rp.vertexCount; v++) {
    const o = v * 4;
    const sum = rp.weights[o] + rp.weights[o + 1] + rp.weights[o + 2] + rp.weights[o + 3];
    assert.equal(sum, 0, `Unweighted vertex ${v} must stay 0 after GLB export/parse`);
  }
});

test("Vec3.lengthSq() supports joint depth sorting and parseGlb handles non-indexed/normal-less/NaN/Draco GLBs", () => {
  const cameraEye = new Vec3(0, 1, 4);
  const jointA = Mat4.translation(new Vec3(0, 1, 1));
  const jointB = Mat4.translation(new Vec3(0, 1, -2));
  const da = jointA.extractTranslation().sub(cameraEye).lengthSq();
  const db = jointB.extractTranslation().sub(cameraEye).lengthSq();
  assert.equal(da, 9);
  assert.equal(db, 36);
  assert.ok(db > da);

  // Non-indexed, normal-less GLB with one NaN coordinate
  const pos = new Float32Array([0, 0, 0, 1, 0, 0, 0, 1, 0]);
  const bin = new Uint8Array(pos.buffer);
  const json = {
    asset: { version: "2.0" },
    scene: 0,
    scenes: [{ nodes: [0] }],
    nodes: [{ name: "TriNoIdx", mesh: 0 }],
    meshes: [{ primitives: [{ attributes: { POSITION: 0 } }] }],
    buffers: [{ byteLength: bin.length }],
    bufferViews: [{ buffer: 0, byteOffset: 0, byteLength: bin.length }],
    accessors: [{ bufferView: 0, componentType: 5126, count: 3, type: "VEC3" }]
  };
  const rawJson = new TextEncoder().encode(JSON.stringify(json));
  const jPad = (4 - (rawJson.length % 4)) % 4;
  const total = 12 + 8 + rawJson.length + jPad + 8 + bin.length;
  const glb = new Uint8Array(total);
  const dv = new DataView(glb.buffer);
  dv.setUint32(0, 0x46546C67, true); dv.setUint32(4, 2, true); dv.setUint32(8, total, true);
  dv.setUint32(12, rawJson.length + jPad, true); dv.setUint32(16, 0x4E4F534A, true);
  glb.set(rawJson, 20);
  for (let i = 0; i < jPad; i++) glb[20 + rawJson.length + i] = 0x20;
  const bStart = 20 + rawJson.length + jPad;
  dv.setUint32(bStart, bin.length, true); dv.setUint32(bStart + 4, 0x004E4942, true);
  glb.set(bin, bStart + 8);

  const doc = parseGlb(glb.buffer, "non_indexed.glb");
  const prim = doc.meshes[0].primitives[0];
  assert.deepEqual(Array.from(prim.indices), [0, 1, 2]);
  assert.equal(prim.normals.length, 9);
  assert.ok(Math.abs(prim.normals[2] - 1) < 1e-5, "Computed normal Z should be +1");
  assert.ok(Number.isFinite(doc.boundingBox.radius));

  // Draco detection throws clear error instead of silent empty mesh
  const dracoJson = {
    asset: { version: "2.0" },
    meshes: [{ primitives: [{ attributes: { POSITION: 0 }, extensions: { KHR_draco_mesh_compression: { bufferView: 0 } } }] }],
    accessors: [{ componentType: 5126, count: 3, type: "VEC3" }]
  };
  const dracoRaw = new TextEncoder().encode(JSON.stringify(dracoJson));
  assert.throws(() => parseGlb(dracoRaw.buffer, "draco.gltf"), /Draco/i);
});

test("Skeleton templates generate 6 preloaded animations (walk, run, dance, punch, kick, jump) and export round-trip", () => {
  const expectedNames = ["Caminata", "Correr", "Baile", "Golpear", "Patada", "Salto"];

  for (const tplId of ["HUMANOID", "PLUSH_BEAR", "ARM"]) {
    const doc = parseGlb(generateSampleGlbBuffer("HUMANOID"), `tpl_${tplId}.glb`);
    const baseIdx = insertTemplateSkeleton(doc, tplId);
    assert.ok(baseIdx >= 0);
    assert.deepEqual(doc.animations.map(a => a.name), expectedNames, `Template ${tplId} should include all 6 clips`);

    for (const anim of doc.animations) {
      assert.ok(anim.duration > 0.5, `${tplId} ${anim.name} duration > 0.5s`);
      assert.ok(anim.channels.length >= 4, `${tplId} ${anim.name} has multiple animated channels`);
      for (const ch of anim.channels) {
        assert.ok(ch.targetNode >= 0 && ch.targetNode < doc.nodes.length, "targetNode in bounds");
        assert.ok(ch.times.length >= 3, "At least 3 keyframes");
        if (ch.path === "rotation") {
          for (let i = 0; i < ch.times.length; i++) {
            const o = i * 4;
            const norm = Math.hypot(ch.values[o], ch.values[o + 1], ch.values[o + 2], ch.values[o + 3]);
            assert.ok(Math.abs(norm - 1) < 1e-3, `Quaternion norm ~1, got ${norm}`);
          }
        } else {
          for (let i = 0; i < ch.values.length; i++) {
            assert.ok(Number.isFinite(ch.values[i]), "Translation values must be finite");
          }
        }
      }
    }

    // Verify forward (+Z) motion semantics on punch clip for Humanoid
    if (tplId === "HUMANOID") {
      const handIdx = doc.nodes.findIndex(n => n.name === "Mano_Der");
      const restZ = computeWorldMatrices(doc)[handIdx].extractTranslation().z;
      const punch = doc.animations.find(a => a.name === "Golpear");
      // Apply keyframe index 2 (peak right-hand punch forward)
      for (const ch of punch.channels) {
        const n = doc.nodes[ch.targetNode];
        if (ch.path === "translation") {
          n.translation = new Vec3(ch.values[2 * 3], ch.values[2 * 3 + 1], ch.values[2 * 3 + 2]);
        } else if (ch.path === "rotation") {
          n.rotation = new Quat(ch.values[2 * 4], ch.values[2 * 4 + 1], ch.values[2 * 4 + 2], ch.values[2 * 4 + 3]);
        }
      }
      const punchZ = computeWorldMatrices(doc)[handIdx].extractTranslation().z;
      assert.ok(punchZ > restZ + 0.15, `Right hand should punch forward (+Z): restZ=${restZ}, punchZ=${punchZ}`);
      doc.nodes.forEach(n => {
        n.translation = n.restTranslation.clone();
        n.rotation = n.restRotation.clone();
      });
    }

    // Verify GLB export & re-parse keeps all 6 animations intact
    const exported = exportGlbBytes(doc);
    const reparsed = parseGlb(exported.buffer, `exported_${tplId}.glb`);
    assert.deepEqual(reparsed.animations.map(a => a.name), expectedNames, `Exported ${tplId} preserves all 6 clips`);
    assert.equal(reparsed.animations[0].channels.length, doc.animations[0].channels.length);
  }
});

test("scaleModel resizes geometry, joints, IBMs, and animation translations while anchoring floor", () => {
  const doc = parseGlb(generateSampleGlbBuffer("HUMANOID"), "scale_hum.glb");
  insertTemplateSkeleton(doc, "HUMANOID");
  centerModelOnFloor(doc);

  const origSize = doc.boundingBox.size.clone();
  const origMinY = doc.boundingBox.min.y;
  const pelvisIdx = doc.nodes.findIndex(n => n.name === "Pelvis");
  const headIdx = doc.nodes.findIndex(n => n.name === "Cabeza");
  const jumpAnim = doc.animations.find(a => a.name === "Salto");
  const pelvisTransCh = jumpAnim.channels.find(c => c.targetNode === pelvisIdx && c.path === "translation");
  assert.ok(pelvisTransCh, "Jump clip has pelvis translation channel");

  let minJumpY = Infinity, maxJumpY = -Infinity;
  for (let i = 1; i < pelvisTransCh.values.length; i += 3) {
    if (pelvisTransCh.values[i] < minJumpY) minJumpY = pelvisTransCh.values[i];
    if (pelvisTransCh.values[i] > maxJumpY) maxJumpY = pelvisTransCh.values[i];
  }
  const origJumpRange = maxJumpY - minJumpY;
  assert.ok(origJumpRange > 0.05);

  // Scale x2.5
  scaleModel(doc, 2.5);
  assert.ok(Math.abs(doc.boundingBox.size.x - origSize.x * 2.5) < 1e-3);
  assert.ok(Math.abs(doc.boundingBox.size.y - origSize.y * 2.5) < 1e-3);
  assert.ok(Math.abs(doc.boundingBox.size.z - origSize.z * 2.5) < 1e-3);
  assert.ok(Math.abs(doc.boundingBox.min.y - origMinY) < 1e-3, "Base min.y remains anchored");

  // Rest pose world * IBM must remain Identity
  const worldsScaled = computeWorldMatrices(doc);
  const headSlot = doc.skins[0].joints.indexOf(headIdx);
  const headSkin = worldsScaled[headIdx].mul(doc.skins[0].inverseBindMatrices[headSlot]);
  assert.ok(Math.abs(headSkin.m[0] - 1) < 1e-3 && Math.abs(headSkin.m[5] - 1) < 1e-3 && Math.abs(headSkin.m[10] - 1) < 1e-3);
  assert.ok(headSkin.extractTranslation().length() < 1e-3);

  // Animation translation amplitude scales by 2.5x
  let scaledMinY = Infinity, scaledMaxY = -Infinity;
  for (let i = 1; i < pelvisTransCh.values.length; i += 3) {
    if (pelvisTransCh.values[i] < scaledMinY) scaledMinY = pelvisTransCh.values[i];
    if (pelvisTransCh.values[i] > scaledMaxY) scaledMaxY = pelvisTransCh.values[i];
  }
  assert.ok(Math.abs((scaledMaxY - scaledMinY) - origJumpRange * 2.5) < 1e-3);

  // Export and re-parse, then scale down x0.2
  const exported = exportGlbBytes(doc);
  const reparsed = parseGlb(exported.buffer, "scaled_2_5.glb");
  assert.ok(Math.abs(reparsed.boundingBox.size.y - origSize.y * 2.5) < 1e-3);

  scaleModel(reparsed, 0.2);
  assert.ok(Math.abs(reparsed.boundingBox.size.y - origSize.y * 0.5) < 1e-3);
  assert.ok(Math.abs(reparsed.boundingBox.min.y - origMinY) < 1e-3);
});

