package com.example.glb

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SimplifyResult(
    val beforeVertices: Int,
    val beforeTriangles: Int,
    val afterVertices: Int,
    val afterTriangles: Int,
    val texturesResized: Int,
    val colorsStripped: Int = 0,
    val quantizedApplied: Boolean = false
)

object MeshSimplifier {

    /**
     * Simplifies and compacts all primitives in [doc]:
     * - If [targetRatio] < 0.999f: watertight spatial-welded QEM edge-collapse decimation
     *   keeping UV seams locked and preserving vertex colors, normals, and skin weights.
     * - If [deduplicateVertices]: losslessly welds identical vertices (position+normal+uv+skin+color).
     * - If [stripRedundantColors]: removes COLOR_0 on primitives that already have a base texture.
     * - If [quantizeAttributes]: enables 8/16-bit normalized attribute packing on GLB export.
     * - If [maxTextureSize] > 0 or [convertOpaqueToJpeg]: downscales and/or converts opaque PNGs to JPEG.
     */
    fun simplifyDocument(
        doc: GlbDocument,
        targetRatio: Float,
        maxTextureSize: Int = 0,
        convertOpaqueToJpeg: Boolean = false,
        quantizeAttributes: Boolean = false,
        stripRedundantColors: Boolean = false,
        deduplicateVertices: Boolean = false
    ): SimplifyResult {
        val ratio = targetRatio.coerceIn(0.05f, 1.0f)
        val beforeVertices = doc.totalVertexCount()
        val beforeTriangles = doc.totalTriangleCount()

        var anyGeometryChanged = false
        var colorsStripped = 0
        for (mesh in doc.meshes) {
            for (prim in mesh.primitives) {
                if (stripRedundantColors && prim.colors != null && prim.baseColorTextureIndex >= 0) {
                    prim.colors = null
                    colorsStripped++
                    anyGeometryChanged = true
                }
                if (ratio < 0.995f) {
                    if (simplifyPrimitive(prim, ratio)) {
                        anyGeometryChanged = true
                    }
                } else if (deduplicateVertices) {
                    if (deduplicatePrimitiveVertices(prim)) {
                        anyGeometryChanged = true
                    }
                }
            }
        }

        if (deduplicateVertices && ratio < 0.995f) {
            for (mesh in doc.meshes) {
                for (prim in mesh.primitives) {
                    if (deduplicatePrimitiveVertices(prim)) {
                        anyGeometryChanged = true
                    }
                }
            }
        }

        var texturesResized = 0
        if (maxTextureSize > 0 || convertOpaqueToJpeg) {
            for (tex in doc.textures) {
                if (optimizeTexture(tex, maxTextureSize, convertOpaqueToJpeg)) {
                    texturesResized++
                }
            }
            if (texturesResized > 0) {
                doc.texturesModified = true
                doc.texturesVersion++
            }
        }

        var quantizedApplied = false
        if (quantizeAttributes && !doc.quantizeAttributes) {
            doc.quantizeAttributes = true
            quantizedApplied = true
        }

        if (anyGeometryChanged) {
            doc.geometryModified = true
            doc.geometryVersion++
            doc.boundingBox = GlbParser.computeRestBoundingBox(doc.nodes, doc.meshes, doc.sceneRoots)
        } else if (quantizedApplied) {
            doc.geometryModified = true
        }

        return SimplifyResult(
            beforeVertices = beforeVertices,
            beforeTriangles = beforeTriangles,
            afterVertices = doc.totalVertexCount(),
            afterTriangles = doc.totalTriangleCount(),
            texturesResized = texturesResized,
            colorsStripped = colorsStripped,
            quantizedApplied = quantizedApplied
        )
    }

    /**
     * Lossless vertex deduplication: merges vertices whose position, normal, UV, color,
     * and skinning weights/joints match cleanly without altering any triangle topology.
     */
    fun deduplicatePrimitiveVertices(prim: GltfPrimitive): Boolean {
        val origV = prim.vertexCount
        val idx = prim.indices
        if (origV < 4 || idx.size < 3) return false

        val pos = prim.positions
        val nrm = prim.normals
        val col = prim.colors
        val uv = prim.texCoords
        val jts = prim.joints
        val wts = prim.weights
        val hasCol = col != null && col.size >= origV * 3
        val hasUv = uv != null && uv.size >= origV * 2
        val hasSkin = jts != null && wts != null && jts.size >= origV * 4 && wts.size >= origV * 4

        val buckets = HashMap<Long, ArrayList<Int>>(origV)
        val remap = IntArray(origV)
        val keepList = ArrayList<Int>(origV)

        fun sameVertex(a: Int, b: Int): Boolean {
            val a3 = a * 3; val b3 = b * 3
            if (abs(pos[a3] - pos[b3]) > 1e-6f ||
                abs(pos[a3 + 1] - pos[b3 + 1]) > 1e-6f ||
                abs(pos[a3 + 2] - pos[b3 + 2]) > 1e-6f
            ) return false
            if (abs(nrm[a3] - nrm[b3]) > 1e-3f ||
                abs(nrm[a3 + 1] - nrm[b3 + 1]) > 1e-3f ||
                abs(nrm[a3 + 2] - nrm[b3 + 2]) > 1e-3f
            ) return false
            if (hasUv && uv != null) {
                val a2 = a * 2; val b2 = b * 2
                if (abs(uv[a2] - uv[b2]) > 1e-5f || abs(uv[a2 + 1] - uv[b2 + 1]) > 1e-5f) return false
            }
            if (hasCol && col != null) {
                if (abs(col[a3] - col[b3]) > 1e-3f ||
                    abs(col[a3 + 1] - col[b3 + 1]) > 1e-3f ||
                    abs(col[a3 + 2] - col[b3 + 2]) > 1e-3f
                ) return false
            }
            if (hasSkin && jts != null && wts != null) {
                val a4 = a * 4; val b4 = b * 4
                for (k in 0 until 4) {
                    if (jts[a4 + k] != jts[b4 + k] || abs(wts[a4 + k] - wts[b4 + k]) > 1e-3f) return false
                }
            }
            return true
        }

        for (v in 0 until origV) {
            val p3 = v * 3
            val qx = (pos[p3] * 10000f).roundToInt().toLong()
            val qy = (pos[p3 + 1] * 10000f).roundToInt().toLong()
            val qz = (pos[p3 + 2] * 10000f).roundToInt().toLong()
            val hash = (qx * 73856093L) xor (qy * 19349663L) xor (qz * 83492791L)
            val list = buckets.getOrPut(hash) { ArrayList(2) }
            var found = -1
            for (candNewIdx in list) {
                if (sameVertex(keepList[candNewIdx], v)) {
                    found = candNewIdx
                    break
                }
            }
            if (found >= 0) {
                remap[v] = found
            } else {
                val newIdx = keepList.size
                keepList.add(v)
                list.add(newIdx)
                remap[v] = newIdx
            }
        }

        val newV = keepList.size
        if (newV >= origV) return false

        val newPos = FloatArray(newV * 3)
        val newNrm = FloatArray(newV * 3)
        val newCol = if (hasCol) FloatArray(newV * 3) else null
        val newUv = if (hasUv) FloatArray(newV * 2) else null
        val newJts = if (hasSkin) IntArray(newV * 4) else null
        val newWts = if (hasSkin) FloatArray(newV * 4) else null

        for (i in 0 until newV) {
            val src = keepList[i]
            val s3 = src * 3; val d3 = i * 3
            newPos[d3] = pos[s3]; newPos[d3 + 1] = pos[s3 + 1]; newPos[d3 + 2] = pos[s3 + 2]
            newNrm[d3] = nrm[s3]; newNrm[d3 + 1] = nrm[s3 + 1]; newNrm[d3 + 2] = nrm[s3 + 2]
            if (newCol != null && col != null) {
                newCol[d3] = col[s3]; newCol[d3 + 1] = col[s3 + 1]; newCol[d3 + 2] = col[s3 + 2]
            }
            if (newUv != null && uv != null) {
                val s2 = src * 2; val d2 = i * 2
                newUv[d2] = uv[s2]; newUv[d2 + 1] = uv[s2 + 1]
            }
            if (newJts != null && newWts != null && jts != null && wts != null) {
                val s4 = src * 4; val d4 = i * 4
                for (k in 0 until 4) {
                    newJts[d4 + k] = jts[s4 + k]
                    newWts[d4 + k] = wts[s4 + k]
                }
            }
        }

        val newIdx = IntArray(idx.size) { k -> remap[idx[k].coerceIn(0, origV - 1)] }
        prim.positions = newPos
        prim.normals = newNrm
        prim.colors = newCol
        prim.texCoords = newUv
        prim.joints = newJts
        prim.weights = newWts
        prim.indices = newIdx
        prim.vertexCount = newV
        return true
    }

    fun simplifyPrimitive(prim: GltfPrimitive, targetRatio: Float): Boolean {
        val origV = prim.vertexCount
        val origIdx = prim.indices
        val origTriCount = origIdx.size / 3
        if (origV < 12 || origTriCount < 6) return false

        val ratio = targetRatio.coerceIn(0.05f, 0.98f)
        val targetTris = max(4, (origTriCount * ratio).roundToInt())
        if (targetTris >= origTriCount) return false

        val pos = prim.positions
        val nrm = prim.normals
        val col = prim.colors
        val uv = prim.texCoords
        val jts = prim.joints
        val wts = prim.weights
        val hasCol = col != null && col.size >= origV * 3
        val hasUv = uv != null && uv.size >= origV * 2
        val hasSkin = jts != null && wts != null && jts.size >= origV * 4 && wts.size >= origV * 4

        // 1. Spatial welding: map coincident 3D seam vertices to the exact same spatial node ID
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (v in 0 until origV) {
            val p3 = v * 3
            val x = pos[p3]; val y = pos[p3 + 1]; val z = pos[p3 + 2]
            if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
            if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
        }
        val dx = (maxX - minX).toDouble()
        val dy = (maxY - minY).toDouble()
        val dz = (maxZ - minZ).toDouble()
        val diag = max(1e-5, sqrt(dx * dx + dy * dy + dz * dz))
        val invEps = 1.0 / max(diag * 1e-5, 1e-6)

        val origToSpatial = IntArray(origV)
        val spatialMap = HashMap<Long, Int>(origV)
        val sPosList = ArrayList<Double>(origV * 3)
        val sCounts = ArrayList<Int>(origV)
        var spatialCount = 0

        for (v in 0 until origV) {
            val p3 = v * 3
            val x = pos[p3].toDouble()
            val y = pos[p3 + 1].toDouble()
            val z = pos[p3 + 2].toDouble()
            val qx = kotlin.math.round((x - minX) * invEps).toLong().coerceIn(0L, 1_048_575L)
            val qy = kotlin.math.round((y - minY) * invEps).toLong().coerceIn(0L, 1_048_575L)
            val qz = kotlin.math.round((z - minZ) * invEps).toLong().coerceIn(0L, 1_048_575L)
            val key = (qx shl 40) or (qy shl 20) or qz
            val existing = spatialMap[key]
            if (existing != null) {
                origToSpatial[v] = existing
                val e3 = existing * 3
                sPosList[e3] = sPosList[e3] + x
                sPosList[e3 + 1] = sPosList[e3 + 1] + y
                sPosList[e3 + 2] = sPosList[e3 + 2] + z
                sCounts[existing] = sCounts[existing] + 1
            } else {
                val id = spatialCount++
                spatialMap[key] = id
                origToSpatial[v] = id
                sPosList.add(x); sPosList.add(y); sPosList.add(z)
                sCounts.add(1)
            }
        }

        val sPos = DoubleArray(spatialCount * 3)
        for (s in 0 until spatialCount) {
            val inv = 1.0 / sCounts[s].toDouble()
            val s3 = s * 3
            sPos[s3] = sPosList[s3] * inv
            sPos[s3 + 1] = sPosList[s3 + 1] * inv
            sPos[s3 + 2] = sPosList[s3 + 2] * inv
        }

        // 2. Build triangle & per-corner attribute arrays
        val triV = IntArray(origTriCount * 3)
        val triAlive = BooleanArray(origTriCount)
        val cNrm = FloatArray(origTriCount * 9)
        val cCol = if (hasCol) FloatArray(origTriCount * 9) else null
        val cUv = if (hasUv) FloatArray(origTriCount * 6) else null
        val cJts = if (hasSkin) IntArray(origTriCount * 12) else null
        val cWts = if (hasSkin) FloatArray(origTriCount * 12) else null

        val vTris = Array(spatialCount) { ArrayList<Int>(6) }
        val vAlive = BooleanArray(spatialCount)
        val vVersion = IntArray(spatialCount)
        var aliveTris = 0

        for (t in 0 until origTriCount) {
            val b = t * 3
            val ov0 = origIdx[b].coerceIn(0, origV - 1)
            val ov1 = origIdx[b + 1].coerceIn(0, origV - 1)
            val ov2 = origIdx[b + 2].coerceIn(0, origV - 1)
            val s0 = origToSpatial[ov0]
            val s1 = origToSpatial[ov1]
            val s2 = origToSpatial[ov2]
            if (s0 == s1 || s1 == s2 || s2 == s0) continue

            triV[b] = s0; triV[b + 1] = s1; triV[b + 2] = s2
            triAlive[t] = true
            aliveTris++
            vAlive[s0] = true; vAlive[s1] = true; vAlive[s2] = true
            vTris[s0].add(t); vTris[s1].add(t); vTris[s2].add(t)

            val ovArr = intArrayOf(ov0, ov1, ov2)
            for (c in 0 until 3) {
                val ov = ovArr[c]
                val cIdx = b + c
                val c3 = cIdx * 3
                val ov3 = ov * 3
                cNrm[c3] = nrm.getOrElse(ov3) { 0f }
                cNrm[c3 + 1] = nrm.getOrElse(ov3 + 1) { 1f }
                cNrm[c3 + 2] = nrm.getOrElse(ov3 + 2) { 0f }

                if (cCol != null && col != null) {
                    cCol[c3] = col[ov3]
                    cCol[c3 + 1] = col[ov3 + 1]
                    cCol[c3 + 2] = col[ov3 + 2]
                }
                if (cUv != null && uv != null) {
                    val c2 = cIdx * 2
                    val ov2 = ov * 2
                    val u = uv[ov2]
                    val vv = uv[ov2 + 1]
                    cUv[c2] = if (u.isFinite()) u else 0f
                    cUv[c2 + 1] = if (vv.isFinite()) vv else 0f
                }
                if (cJts != null && cWts != null && jts != null && wts != null) {
                    val c4 = cIdx * 4
                    val ov4 = ov * 4
                    for (k in 0 until 4) {
                        cJts[c4 + k] = jts[ov4 + k]
                        cWts[c4 + k] = wts[ov4 + k]
                    }
                }
            }
        }

        if (aliveTris <= targetTris || aliveTris < 6) return false

        // 3. Accumulate area-weighted face quadrics + boundary/UV-seam perpendicular planes
        val quadrics = DoubleArray(spatialCount * 10)
        fun addPlaneQuadric(s: Int, a: Double, b: Double, c: Double, d: Double, weight: Double) {
            val q = s * 10
            quadrics[q] += weight * a * a
            quadrics[q + 1] += weight * a * b
            quadrics[q + 2] += weight * a * c
            quadrics[q + 3] += weight * a * d
            quadrics[q + 4] += weight * b * b
            quadrics[q + 5] += weight * b * c
            quadrics[q + 6] += weight * b * d
            quadrics[q + 7] += weight * c * c
            quadrics[q + 8] += weight * c * d
            quadrics[q + 9] += weight * d * d
        }

        val edgeTriMap = HashMap<Long, ArrayList<Int>>(aliveTris * 2)
        for (t in 0 until origTriCount) {
            if (!triAlive[t]) continue
            val b = t * 3
            val s0 = triV[b]; val s1 = triV[b + 1]; val s2 = triV[b + 2]
            val p0 = s0 * 3; val p1 = s1 * 3; val p2 = s2 * 3
            val ux = sPos[p1] - sPos[p0]; val uy = sPos[p1 + 1] - sPos[p0 + 1]; val uz = sPos[p1 + 2] - sPos[p0 + 2]
            val vx = sPos[p2] - sPos[p0]; val vy = sPos[p2 + 1] - sPos[p0 + 1]; val vz = sPos[p2 + 2] - sPos[p0 + 2]
            val cx = uy * vz - uz * vy
            val cy = uz * vx - ux * vz
            val cz = ux * vy - uy * vx
            val len = sqrt(cx * cx + cy * cy + cz * cz)
            if (len > 1e-14) {
                val nx = cx / len; val ny = cy / len; val nz = cz / len
                val d = -(nx * sPos[p0] + ny * sPos[p0 + 1] + nz * sPos[p0 + 2])
                val areaW = len * 0.5
                addPlaneQuadric(s0, nx, ny, nz, d, areaW)
                addPlaneQuadric(s1, nx, ny, nz, d, areaW)
                addPlaneQuadric(s2, nx, ny, nz, d, areaW)
            }
            for (e in 0 until 3) {
                val u = triV[b + e]
                val v = triV[b + ((e + 1) % 3)]
                val lo = min(u, v); val hi = max(u, v)
                val eKey = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                edgeTriMap.getOrPut(eKey) { ArrayList(2) }.add(t)
            }
        }

        for ((eKey, incTris) in edgeTriMap) {
            val sa = (eKey ushr 32).toInt()
            val sb = eKey.toInt()
            var isConstraintEdge = incTris.size != 2
            var penaltyScale = if (incTris.size == 1) 24.0 else 8.0
            if (!isConstraintEdge && cUv != null) {
                val t0 = incTris[0]
                val t1 = incTris[1]
                val c0a = findCorner(triV, t0, sa)
                val c0b = findCorner(triV, t0, sb)
                val c1a = findCorner(triV, t1, sa)
                val c1b = findCorner(triV, t1, sb)
                if (!uvClose(cUv, t0 * 3 + c0a, t1 * 3 + c1a, 1e-4f) ||
                    !uvClose(cUv, t0 * 3 + c0b, t1 * 3 + c1b, 1e-4f)
                ) {
                    isConstraintEdge = true
                    penaltyScale = 8.0
                }
            }
            if (isConstraintEdge && incTris.isNotEmpty()) {
                val t0 = incTris[0]
                val b = t0 * 3
                val s0 = triV[b]; val s1 = triV[b + 1]; val s2 = triV[b + 2]
                val p0 = s0 * 3; val p1 = s1 * 3; val p2 = s2 * 3
                val cx = (sPos[p1 + 1] - sPos[p0 + 1]) * (sPos[p2 + 2] - sPos[p0 + 2]) -
                    (sPos[p1 + 2] - sPos[p0 + 2]) * (sPos[p2 + 1] - sPos[p0 + 1])
                val cy = (sPos[p1 + 2] - sPos[p0 + 2]) * (sPos[p2] - sPos[p0]) -
                    (sPos[p1] - sPos[p0]) * (sPos[p2 + 2] - sPos[p0 + 2])
                val cz = (sPos[p1] - sPos[p0]) * (sPos[p2 + 1] - sPos[p0 + 1]) -
                    (sPos[p1 + 1] - sPos[p0 + 1]) * (sPos[p2] - sPos[p0])
                val nLen = sqrt(cx * cx + cy * cy + cz * cz)
                val pa = sa * 3; val pb = sb * 3
                val ex = sPos[pb] - sPos[pa]
                val ey = sPos[pb + 1] - sPos[pa + 1]
                val ez = sPos[pb + 2] - sPos[pa + 2]
                val eLen = sqrt(ex * ex + ey * ey + ez * ez)
                if (nLen > 1e-14 && eLen > 1e-10) {
                    val nx = cx / nLen; val ny = cy / nLen; val nz = cz / nLen
                    val mx = ey * nz - ez * ny
                    val my = ez * nx - ex * nz
                    val mz = ex * ny - ey * nx
                    val mLen = sqrt(mx * mx + my * my + mz * mz)
                    if (mLen > 1e-12) {
                        val pmx = mx / mLen; val pmy = my / mLen; val pmz = mz / mLen
                        val dm = -(pmx * sPos[pa] + pmy * sPos[pa + 1] + pmz * sPos[pa + 2])
                        val w = penaltyScale * eLen * eLen
                        addPlaneQuadric(sa, pmx, pmy, pmz, dm, w)
                        addPlaneQuadric(sb, pmx, pmy, pmz, dm, w)
                    }
                }
            }
        }

        // Reusable evaluation scratch buffers
        val sharedTris = ArrayList<Int>(4)
        val sharedOpp = HashSet<Int>(4)
        val nbSetA = HashSet<Int>(16)
        val degCount = HashMap<Int, Int>(16)
        val matchedCornerA = IntArray(8)
        val matchedCornerB = IntArray(8)
        val candidatePos = DoubleArray(4) // x, y, z, t

        fun isVertexOnOtherBoundary(v: Int, ignoreOther: Int): Boolean {
            degCount.clear()
            for (t in vTris[v]) {
                if (!triAlive[t]) continue
                val b = t * 3
                for (c in 0 until 3) {
                    val nb = triV[b + c]
                    if (nb != v) degCount[nb] = (degCount[nb] ?: 0) + 1
                }
            }
            for ((nb, count) in degCount) {
                if (nb != ignoreOther && count == 1) return true
            }
            return false
        }

        fun evaluateEdge(sa: Int, sb: Int): Double {
            if (!vAlive[sa] || !vAlive[sb] || sa == sb) return Double.POSITIVE_INFINITY

            sharedTris.clear()
            sharedOpp.clear()
            nbSetA.clear()
            for (t in vTris[sa]) {
                if (!triAlive[t]) continue
                val b = t * 3
                var hasB = false
                var other = -1
                for (c in 0 until 3) {
                    val v = triV[b + c]
                    if (v != sa) {
                        nbSetA.add(v)
                        if (v == sb) hasB = true else other = v
                    }
                }
                if (hasB) {
                    sharedTris.add(t)
                    if (other >= 0) sharedOpp.add(other)
                }
            }
            if (sharedTris.isEmpty()) return Double.POSITIVE_INFINITY

            // Topology link condition: every common neighbor of sa & sb must belong to a shared triangle
            var commonCount = 0
            val countedCommon = HashSet<Int>(8)
            for (t in vTris[sb]) {
                if (!triAlive[t]) continue
                val b = t * 3
                for (c in 0 until 3) {
                    val nb = triV[b + c]
                    if (nb != sb && nb != sa && nbSetA.contains(nb) && countedCommon.add(nb)) {
                        commonCount++
                    }
                }
            }
            if (commonCount > sharedOpp.size) return Double.POSITIVE_INFINITY

            val boundA = isVertexOnOtherBoundary(sa, sb)
            val boundB = isVertexOnOtherBoundary(sb, sa)
            var canMoveA = !(boundA && !boundB)
            var canMoveB = !(boundB && !boundA)
            if (sharedTris.size == 1 && (boundA || boundB)) {
                if (boundA && !boundB) canMoveA = false
                if (boundB && !boundA) canMoveB = false
            }

            var hasSeam = false
            if (cUv != null) {
                val shCount = min(sharedTris.size, 8)
                for (k in 0 until shCount) {
                    val st = sharedTris[k]
                    matchedCornerA[k] = st * 3 + findCorner(triV, st, sa)
                    matchedCornerB[k] = st * 3 + findCorner(triV, st, sb)
                }
                if (shCount >= 2) {
                    for (k in 1 until shCount) {
                        if (!uvClose(cUv, matchedCornerA[0], matchedCornerA[k], 1e-4f) ||
                            !uvClose(cUv, matchedCornerB[0], matchedCornerB[k], 1e-4f)
                        ) {
                            hasSeam = true
                            break
                        }
                    }
                }
                if (canMoveA) {
                    for (t in vTris[sa]) {
                        if (!triAlive[t] || sharedTris.contains(t)) continue
                        val cIdx = t * 3 + findCorner(triV, t, sa)
                        var ok = false
                        for (k in 0 until shCount) {
                            if (uvClose(cUv, cIdx, matchedCornerA[k], 1e-3f)) {
                                ok = true; break
                            }
                        }
                        if (!ok) {
                            canMoveA = false; break
                        }
                    }
                }
                if (canMoveB) {
                    for (t in vTris[sb]) {
                        if (!triAlive[t] || sharedTris.contains(t)) continue
                        val cIdx = t * 3 + findCorner(triV, t, sb)
                        var ok = false
                        for (k in 0 until shCount) {
                            if (uvClose(cUv, cIdx, matchedCornerB[k], 1e-3f)) {
                                ok = true; break
                            }
                        }
                        if (!ok) {
                            canMoveB = false; break
                        }
                    }
                }
            }

            if (!canMoveA && !canMoveB) return Double.POSITIVE_INFINITY

            val pa3 = sa * 3; val pb3 = sb * 3
            val ax = sPos[pa3]; val ay = sPos[pa3 + 1]; val az = sPos[pa3 + 2]
            val bx = sPos[pb3]; val by = sPos[pb3 + 1]; val bz = sPos[pb3 + 2]
            val ex = bx - ax; val ey = by - ay; val ez = bz - az
            val eLenSq = ex * ex + ey * ey + ez * ez
            val eLen = sqrt(eLenSq)

            val qa = sa * 10; val qb = sb * 10
            val q00 = quadrics[qa] + quadrics[qb]
            val q01 = quadrics[qa + 1] + quadrics[qb + 1]
            val q02 = quadrics[qa + 2] + quadrics[qb + 2]
            val q03 = quadrics[qa + 3] + quadrics[qb + 3]
            val q11 = quadrics[qa + 4] + quadrics[qb + 4]
            val q12 = quadrics[qa + 5] + quadrics[qb + 5]
            val q13 = quadrics[qa + 6] + quadrics[qb + 6]
            val q22 = quadrics[qa + 7] + quadrics[qb + 7]
            val q23 = quadrics[qa + 8] + quadrics[qb + 8]
            val q33 = quadrics[qa + 9] + quadrics[qb + 9]

            fun qemErr(x: Double, y: Double, z: Double): Double {
                val e = q00 * x * x + 2.0 * q01 * x * y + 2.0 * q02 * x * z + 2.0 * q03 * x +
                    q11 * y * y + 2.0 * q12 * y * z + 2.0 * q13 * y +
                    q22 * z * z + 2.0 * q23 * z + q33
                return if (e > 0.0) e else 0.0
            }

            var bestX = ax; var bestY = ay; var bestZ = az; var bestT = 0.0
            var bestErr = Double.POSITIVE_INFINITY

            fun considerCandidate(cx: Double, cy: Double, cz: Double, ct: Double) {
                val err = qemErr(cx, cy, cz)
                if (err < bestErr) {
                    bestErr = err
                    bestX = cx; bestY = cy; bestZ = cz; bestT = ct
                }
            }

            if (canMoveA && canMoveB) {
                considerCandidate(0.5 * (ax + bx), 0.5 * (ay + by), 0.5 * (az + bz), 0.5)
                considerCandidate(ax, ay, az, 0.0)
                considerCandidate(bx, by, bz, 1.0)
                if (!hasSeam && sharedTris.size == 2) {
                    // Solve 3x3 symmetric linear system for interior unconstrained edge
                    val c00 = q11 * q22 - q12 * q12
                    val c01 = q02 * q12 - q01 * q22
                    val c02 = q01 * q12 - q02 * q11
                    val det = q00 * c00 + q01 * c01 + q02 * c02
                    if (abs(det) > 1e-10) {
                        val invDet = 1.0 / det
                        val c11 = q00 * q22 - q02 * q02
                        val c12 = q02 * q01 - q00 * q12
                        val c22 = q00 * q11 - q01 * q01
                        val sx = -(c00 * q03 + c01 * q13 + c02 * q23) * invDet
                        val sy = -(c01 * q03 + c11 * q13 + c12 * q23) * invDet
                        val sz = -(c02 * q03 + c12 * q13 + c22 * q23) * invDet
                        val mx = 0.5 * (ax + bx); val my = 0.5 * (ay + by); val mz = 0.5 * (az + bz)
                        val dMid = sqrt((sx - mx) * (sx - mx) + (sy - my) * (sy - my) + (sz - mz) * (sz - mz))
                        if (dMid <= max(eLen * 1.2, diag * 1e-4)) {
                            val projT = if (eLenSq > 1e-14) {
                                (((sx - ax) * ex + (sy - ay) * ey + (sz - az) * ez) / eLenSq).coerceIn(0.0, 1.0)
                            } else 0.5
                            considerCandidate(sx, sy, sz, projT)
                        }
                    }
                }
            } else if (!canMoveA) {
                considerCandidate(ax, ay, az, 0.0)
            } else {
                considerCandidate(bx, by, bz, 1.0)
            }

            // Check triangle normal flips / zero-area collapses for the chosen point
            fun createsFoldover(v: Int, nx: Double, ny: Double, nz: Double, skipSet: ArrayList<Int>): Boolean {
                for (t in vTris[v]) {
                    if (!triAlive[t] || skipSet.contains(t)) continue
                    val b = t * 3
                    val v0 = triV[b]; val v1 = triV[b + 1]; val v2 = triV[b + 2]
                    val i0 = v0 * 3; val i1 = v1 * 3; val i2 = v2 * 3
                    val ox0 = sPos[i0]; val oy0 = sPos[i0 + 1]; val oz0 = sPos[i0 + 2]
                    val ox1 = sPos[i1]; val oy1 = sPos[i1 + 1]; val oz1 = sPos[i1 + 2]
                    val ox2 = sPos[i2]; val oy2 = sPos[i2 + 1]; val oz2 = sPos[i2 + 2]
                    val oux = ox1 - ox0; val ouy = oy1 - oy0; val ouz = oz1 - oz0
                    val ovx = ox2 - ox0; val ovy = oy2 - oy0; val ovz = oz2 - oz0
                    val ocx = ouy * ovz - ouz * ovy
                    val ocy = ouz * ovx - oux * ovz
                    val ocz = oux * ovy - ouy * ovx
                    val oLenSq = ocx * ocx + ocy * ocy + ocz * ocz

                    val nx0 = if (v0 == v) nx else ox0; val ny0 = if (v0 == v) ny else oy0; val nz0 = if (v0 == v) nz else oz0
                    val nx1 = if (v1 == v) nx else ox1; val ny1 = if (v1 == v) ny else oy1; val nz1 = if (v1 == v) nz else oz1
                    val nx2 = if (v2 == v) nx else ox2; val ny2 = if (v2 == v) ny else oy2; val nz2 = if (v2 == v) nz else oz2
                    val nux = nx1 - nx0; val nuy = ny1 - ny0; val nuz = nz1 - nz0
                    val nvx = nx2 - nx0; val nvy = ny2 - ny0; val nvz = nz2 - nz0
                    val ncx = nuy * nvz - nuz * nvy
                    val ncy = nuz * nvx - nux * nvz
                    val ncz = nux * nvy - nuy * nvx
                    val nLenSq = ncx * ncx + ncy * ncy + ncz * ncz

                    if (nLenSq < 1e-18) return true
                    if (oLenSq > 1e-16) {
                        val dot = ocx * ncx + ocy * ncy + ocz * ncz
                        if (dot < 0.25 * sqrt(oLenSq * nLenSq)) return true
                    }
                }
                return false
            }

            if ((bestT > 1e-6 && createsFoldover(sa, bestX, bestY, bestZ, sharedTris)) ||
                (bestT < 1.0 - 1e-6 && createsFoldover(sb, bestX, bestY, bestZ, sharedTris))
            ) {
                return Double.POSITIVE_INFINITY
            }

            candidatePos[0] = bestX
            candidatePos[1] = bestY
            candidatePos[2] = bestZ
            candidatePos[3] = bestT
            return bestErr + eLenSq * 1e-10
        }

        // 4. Min-heap of candidate collapses
        val initCap = max(64, origTriCount * 2)
        val heap = EdgeCollapseHeap(initCap)
        val seenEdges = HashSet<Long>(origTriCount * 2)

        for (t in 0 until origTriCount) {
            if (!triAlive[t]) continue
            val b = t * 3
            for (e in 0 until 3) {
                val u = triV[b + e]
                val v = triV[b + ((e + 1) % 3)]
                val lo = min(u, v); val hi = max(u, v)
                val eKey = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                if (seenEdges.add(eKey)) {
                    val err = evaluateEdge(lo, hi)
                    if (err.isFinite()) {
                        heap.push(err, lo, hi, vVersion[lo], vVersion[hi])
                    }
                }
            }
        }

        fun pickMatchingSharedTri(targetSpatial: Int, cornerIdx: Int): Int {
            if (sharedTris.size == 1 || cUv == null) return sharedTris[0]
            var bestSt = sharedTris[0]
            var bestDist = Float.POSITIVE_INFINITY
            val u0 = cUv[cornerIdx * 2]; val v0 = cUv[cornerIdx * 2 + 1]
            for (st in sharedTris) {
                val sc = st * 3 + findCorner(triV, st, targetSpatial)
                val du = cUv[sc * 2] - u0
                val dv = cUv[sc * 2 + 1] - v0
                val d = du * du + dv * dv
                if (d < bestDist) {
                    bestDist = d
                    bestSt = st
                }
            }
            return bestSt
        }

        fun blendCornerAttrs(dstCorner: Int, srcCornerA: Int, srcCornerB: Int, tVal: Float) {
            val wA = 1f - tVal
            val wB = tVal
            val d3 = dstCorner * 3; val a3 = srcCornerA * 3; val b3 = srcCornerB * 3
            val nx = cNrm[a3] * wA + cNrm[b3] * wB
            val ny = cNrm[a3 + 1] * wA + cNrm[b3 + 1] * wB
            val nz = cNrm[a3 + 2] * wA + cNrm[b3 + 2] * wB
            val nl = sqrt(nx * nx + ny * ny + nz * nz)
            if (nl > 1e-6f) {
                cNrm[d3] = nx / nl; cNrm[d3 + 1] = ny / nl; cNrm[d3 + 2] = nz / nl
            }
            if (cCol != null) {
                cCol[d3] = cCol[a3] * wA + cCol[b3] * wB
                cCol[d3 + 1] = cCol[a3 + 1] * wA + cCol[b3 + 1] * wB
                cCol[d3 + 2] = cCol[a3 + 2] * wA + cCol[b3 + 2] * wB
            }
            if (cUv != null) {
                val d2 = dstCorner * 2; val a2 = srcCornerA * 2; val b2 = srcCornerB * 2
                cUv[d2] = cUv[a2] * wA + cUv[b2] * wB
                cUv[d2 + 1] = cUv[a2 + 1] * wA + cUv[b2 + 1] * wB
            }
            if (cJts != null && cWts != null) {
                if (wB <= 1e-5f) {
                    if (dstCorner != srcCornerA) {
                        val d4 = dstCorner * 4; val a4 = srcCornerA * 4
                        for (k in 0 until 4) { cJts[d4 + k] = cJts[a4 + k]; cWts[d4 + k] = cWts[a4 + k] }
                    }
                } else if (wA <= 1e-5f) {
                    if (dstCorner != srcCornerB) {
                        val d4 = dstCorner * 4; val b4 = srcCornerB * 4
                        for (k in 0 until 4) { cJts[d4 + k] = cJts[b4 + k]; cWts[d4 + k] = cWts[b4 + k] }
                    }
                } else {
                    val slotMap = HashMap<Int, Float>(6)
                    val a4 = srcCornerA * 4; val b4 = srcCornerB * 4
                    for (k in 0 until 4) {
                        val wa = cWts[a4 + k] * wA
                        if (wa > 1e-5f) {
                            val j = cJts[a4 + k]
                            slotMap[j] = (slotMap[j] ?: 0f) + wa
                        }
                        val wb = cWts[b4 + k] * wB
                        if (wb > 1e-5f) {
                            val j = cJts[b4 + k]
                            slotMap[j] = (slotMap[j] ?: 0f) + wb
                        }
                    }
                    val top = slotMap.entries.sortedByDescending { it.value }
                    val d4 = dstCorner * 4
                    var sum = 0f
                    for (k in 0 until 4) {
                        if (k < top.size) {
                            cJts[d4 + k] = top[k].key
                            cWts[d4 + k] = top[k].value
                            sum += top[k].value
                        } else {
                            cJts[d4 + k] = 0
                            cWts[d4 + k] = 0f
                        }
                    }
                    if (sum > 1e-5f) {
                        for (k in 0 until 4) cWts[d4 + k] /= sum
                    } else {
                        cWts[d4] = 1f
                    }
                }
            }
        }

        val neighborScratch = HashSet<Int>(16)

        // 5. Iteratively collapse lowest-error edges until targetTris reached
        while (aliveTris > targetTris && !heap.isEmpty()) {
            val idx = heap.popIndex()
            val sa = heap.edgeA[idx]
            val sb = heap.edgeB[idx]
            if (!vAlive[sa] || !vAlive[sb]) continue
            if (heap.verA[idx] != vVersion[sa] || heap.verB[idx] != vVersion[sb]) continue

            val err = evaluateEdge(sa, sb)
            if (!err.isFinite()) continue

            val newX = candidatePos[0]
            val newY = candidatePos[1]
            val newZ = candidatePos[2]
            val tVal = candidatePos[3].toFloat()

            // Update surviving corners BEFORE deleting sharedTris
            if (tVal > 1e-5f) {
                for (t in vTris[sa]) {
                    if (!triAlive[t] || sharedTris.contains(t)) continue
                    val ca = t * 3 + findCorner(triV, t, sa)
                    val st = pickMatchingSharedTri(sa, ca)
                    val cb = st * 3 + findCorner(triV, st, sb)
                    blendCornerAttrs(ca, ca, cb, tVal)
                }
            }
            for (t in vTris[sb]) {
                if (!triAlive[t] || sharedTris.contains(t)) continue
                val localB = findCorner(triV, t, sb)
                val cb = t * 3 + localB
                val st = pickMatchingSharedTri(sb, cb)
                val ca = st * 3 + findCorner(triV, st, sa)
                blendCornerAttrs(cb, ca, cb, tVal)
                triV[t * 3 + localB] = sa
            }

            // Delete shared triangles
            for (st in sharedTris) {
                if (!triAlive[st]) continue
                triAlive[st] = false
                aliveTris--
            }

            // Move sa position & accumulate quadrics
            val pa3 = sa * 3
            sPos[pa3] = newX; sPos[pa3 + 1] = newY; sPos[pa3 + 2] = newZ
            val qa = sa * 10; val qb = sb * 10
            for (k in 0 until 10) quadrics[qa + k] += quadrics[qb + k]

            // Merge triangle adjacency lists into sa & prune dead triangles
            val merged = ArrayList<Int>(vTris[sa].size + vTris[sb].size)
            for (t in vTris[sa]) if (triAlive[t]) merged.add(t)
            for (t in vTris[sb]) if (triAlive[t]) merged.add(t)
            vTris[sa] = merged
            vTris[sb].clear()
            vAlive[sb] = false
            vVersion[sa]++
            vVersion[sb]++

            // Re-evaluate edges around sa
            neighborScratch.clear()
            for (t in vTris[sa]) {
                val b = t * 3
                for (c in 0 until 3) {
                    val nb = triV[b + c]
                    if (nb != sa && vAlive[nb]) neighborScratch.add(nb)
                }
            }
            for (nb in neighborScratch) {
                val lo = min(sa, nb); val hi = max(sa, nb)
                val e2 = evaluateEdge(lo, hi)
                if (e2.isFinite()) {
                    heap.push(e2, lo, hi, vVersion[lo], vVersion[hi])
                }
            }
        }

        // 6. Rebuild deduplicated output buffers (watertight: identical spatial node -> bit-identical XYZ)
        val outPosList = ArrayList<Float>(aliveTris * 3)
        val outNrmList = ArrayList<Float>(aliveTris * 3)
        val outColList = if (hasCol) ArrayList<Float>(aliveTris * 3) else null
        val outUvList = if (hasUv) ArrayList<Float>(aliveTris * 2) else null
        val outJtsList = if (hasSkin) ArrayList<Int>(aliveTris * 4) else null
        val outWtsList = if (hasSkin) ArrayList<Float>(aliveTris * 4) else null
        val outIndicesList = ArrayList<Int>(aliveTris * 3)

        val vertexCache = HashMap<Long, Int>(aliveTris * 2)
        var outVCount = 0

        for (t in 0 until origTriCount) {
            if (!triAlive[t]) continue
            val b = t * 3
            val s0 = triV[b]; val s1 = triV[b + 1]; val s2 = triV[b + 2]
            if (s0 == s1 || s1 == s2 || s2 == s0) continue

            val triOut = IntArray(3)
            for (c in 0 until 3) {
                val s = triV[b + c]
                val cIdx = b + c
                val n3 = cIdx * 3
                val qnx = (cNrm[n3] * 16f).roundToInt().coerceIn(-16, 16) + 16
                val qny = (cNrm[n3 + 1] * 16f).roundToInt().coerceIn(-16, 16) + 16
                val qnz = (cNrm[n3 + 2] * 16f).roundToInt().coerceIn(-16, 16) + 16
                var key = (s.toLong() shl 40) or ((qnx.toLong() and 0x3FL) shl 34) or
                    ((qny.toLong() and 0x3FL) shl 28) or ((qnz.toLong() and 0x3FL) shl 22)
                if (cUv != null) {
                    val u = cUv[cIdx * 2]
                    val vv = cUv[cIdx * 2 + 1]
                    val qu = (u * 512f).roundToInt().coerceIn(-1024, 1023) + 1024
                    val qv = (vv * 512f).roundToInt().coerceIn(-1024, 1023) + 1024
                    key = key or (((qu.toLong() and 0x7FFL) shl 11) or (qv.toLong() and 0x7FFL))
                }
                val cachedV = vertexCache[key]
                if (cachedV != null) {
                    triOut[c] = cachedV
                } else {
                    val newV = outVCount++
                    vertexCache[key] = newV
                    val s3 = s * 3
                    outPosList.add(sPos[s3].toFloat())
                    outPosList.add(sPos[s3 + 1].toFloat())
                    outPosList.add(sPos[s3 + 2].toFloat())

                    val nx = cNrm[n3]; val ny = cNrm[n3 + 1]; val nz = cNrm[n3 + 2]
                    val nl = sqrt(nx * nx + ny * ny + nz * nz)
                    if (nl > 1e-6f) {
                        outNrmList.add(nx / nl); outNrmList.add(ny / nl); outNrmList.add(nz / nl)
                    } else {
                        outNrmList.add(0f); outNrmList.add(1f); outNrmList.add(0f)
                    }

                    if (outColList != null && cCol != null) {
                        outColList.add(cCol[n3]); outColList.add(cCol[n3 + 1]); outColList.add(cCol[n3 + 2])
                    }
                    if (outUvList != null && cUv != null) {
                        val u2 = cIdx * 2
                        outUvList.add(cUv[u2]); outUvList.add(cUv[u2 + 1])
                    }
                    if (outJtsList != null && outWtsList != null && cJts != null && cWts != null) {
                        val w4 = cIdx * 4
                        var sum = 0f
                        for (k in 0 until 4) {
                            outJtsList.add(cJts[w4 + k])
                            val w = cWts[w4 + k]
                            outWtsList.add(w)
                            sum += w
                        }
                        if (sum > 1e-5f) {
                            val baseOut = newV * 4
                            for (k in 0 until 4) outWtsList[baseOut + k] = outWtsList[baseOut + k] / sum
                        } else {
                            outWtsList[newV * 4] = 1f
                        }
                    }
                    triOut[c] = newV
                }
            }
            if (triOut[0] != triOut[1] && triOut[1] != triOut[2] && triOut[2] != triOut[0]) {
                outIndicesList.add(triOut[0]); outIndicesList.add(triOut[1]); outIndicesList.add(triOut[2])
            }
        }

        if (outIndicesList.size < 3 || outVCount < 3) return false
        if (outIndicesList.size >= origIdx.size && outVCount >= origV) return false

        prim.positions = outPosList.toFloatArray()
        prim.normals = outNrmList.toFloatArray()
        prim.colors = outColList?.toFloatArray()
        prim.texCoords = outUvList?.toFloatArray()
        prim.joints = outJtsList?.toIntArray()
        prim.weights = outWtsList?.toFloatArray()
        prim.indices = outIndicesList.toIntArray()
        prim.vertexCount = outVCount
        return true
    }

    private fun findCorner(triV: IntArray, tri: Int, spatial: Int): Int {
        val b = tri * 3
        return when (spatial) {
            triV[b] -> 0
            triV[b + 1] -> 1
            else -> 2
        }
    }

    private fun uvClose(cUv: FloatArray, c0: Int, c1: Int, eps: Float): Boolean {
        return abs(cUv[c0 * 2] - cUv[c1 * 2]) <= eps &&
            abs(cUv[c0 * 2 + 1] - cUv[c1 * 2 + 1]) <= eps
    }

    private class EdgeCollapseHeap(initialCap: Int) {
        var size = 0
        var errs = DoubleArray(initialCap)
        var edgeA = IntArray(initialCap)
        var edgeB = IntArray(initialCap)
        var verA = IntArray(initialCap)
        var verB = IntArray(initialCap)

        fun isEmpty(): Boolean = size == 0

        fun push(err: Double, a: Int, b: Int, va: Int, vb: Int) {
            if (size >= errs.size) {
                val next = errs.size * 2
                errs = errs.copyOf(next)
                edgeA = edgeA.copyOf(next)
                edgeB = edgeB.copyOf(next)
                verA = verA.copyOf(next)
                verB = verB.copyOf(next)
            }
            var i = size++
            while (i > 0) {
                val p = (i - 1) ushr 1
                if (errs[p] <= err) break
                errs[i] = errs[p]
                edgeA[i] = edgeA[p]; edgeB[i] = edgeB[p]
                verA[i] = verA[p]; verB[i] = verB[p]
                i = p
            }
            errs[i] = err
            edgeA[i] = a; edgeB[i] = b
            verA[i] = va; verB[i] = vb
        }

        fun popIndex(): Int {
            val last = --size
            if (last > 0) {
                val e = errs[last]; val a = edgeA[last]; val b = edgeB[last]
                val va = verA[last]; val vb = verB[last]
                // Store popped top temporarily at `last` after sifting down
                val topA = edgeA[0]; val topB = edgeB[0]
                val topVa = verA[0]; val topVb = verB[0]
                val topErr = errs[0]
                var i = 0
                val half = last ushr 1
                while (i < half) {
                    var child = (i shl 1) + 1
                    val right = child + 1
                    if (right < last && errs[right] < errs[child]) child = right
                    if (e <= errs[child]) break
                    errs[i] = errs[child]
                    edgeA[i] = edgeA[child]; edgeB[i] = edgeB[child]
                    verA[i] = verA[child]; verB[i] = verB[child]
                    i = child
                }
                errs[i] = e
                edgeA[i] = a; edgeB[i] = b
                verA[i] = va; verB[i] = vb

                errs[last] = topErr
                edgeA[last] = topA; edgeB[last] = topB
                verA[last] = topVa; verB[last] = topVb
            }
            return last
        }
    }

    private fun optimizeTexture(
        tex: GltfTextureImage,
        maxSize: Int,
        convertOpaqueToJpeg: Boolean
    ): Boolean {
        if (tex.imageBytes.isEmpty()) return false
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(tex.imageBytes, 0, tex.imageBytes.size, boundsOpts)
        val w = boundsOpts.outWidth
        val h = boundsOpts.outHeight
        if (w <= 0 || h <= 0) return false

        val needsResize = maxSize > 0 && (w > maxSize || h > maxSize)
        val isJpeg = tex.mimeType.equals("image/jpeg", ignoreCase = true) ||
            tex.mimeType.equals("image/jpg", ignoreCase = true)
        if (!needsResize && (!convertOpaqueToJpeg || isJpeg)) return false

        val bitmap = BitmapFactory.decodeByteArray(tex.imageBytes, 0, tex.imageBytes.size) ?: return false
        val working: Bitmap = if (needsResize) {
            val scale = maxSize.toFloat() / max(w, h).toFloat()
            val newW = max(1, (w * scale).roundToInt())
            val newH = max(1, (h * scale).roundToInt())
            val padded = dilateTransparentBorders(bitmap)
            if (padded !== bitmap) bitmap.recycle()
            val scaled = Bitmap.createScaledBitmap(padded, newW, newH, true)
            if (scaled !== padded) padded.recycle()
            scaled
        } else {
            bitmap
        }

        val hasRealAlpha = hasTransparentPixels(working)
        val out = ByteArrayOutputStream()
        val newMime: String
        if (hasRealAlpha) {
            if (!needsResize) {
                working.recycle()
                return false
            }
            working.compress(Bitmap.CompressFormat.PNG, 100, out)
            newMime = "image/png"
        } else {
            val quality = if (convertOpaqueToJpeg) 82 else 86
            working.compress(Bitmap.CompressFormat.JPEG, quality, out)
            newMime = "image/jpeg"
        }
        working.recycle()

        val newBytes = out.toByteArray()
        if (newBytes.isNotEmpty() && (needsResize || newBytes.size < tex.imageBytes.size)) {
            tex.imageBytes = newBytes
            tex.mimeType = newMime
            return true
        }
        return false
    }

    /**
     * Dilates RGB values from opaque pixels into adjacent transparent atlas gutter pixels
     * (keeping alpha intact) so bilinear downscaling never bleeds black border halos onto UV seams.
     */
    private fun dilateTransparentBorders(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 2 || h <= 2 || !src.hasAlpha()) return src
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        var anyTransparent = false
        for (i in pixels.indices step 8) {
            if (((pixels[i] ushr 24) and 0xFF) < 128) {
                anyTransparent = true
                break
            }
        }
        if (!anyTransparent) return src

        var curr = pixels
        var next = IntArray(w * h)
        val filled = BooleanArray(w * h) { ((pixels[it] ushr 24) and 0xFF) >= 128 }
        val nextFilled = filled.copyOf()

        for (pass in 0 until 4) {
            var changed = false
            System.arraycopy(curr, 0, next, 0, curr.size)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    if (filled[idx]) continue
                    var rSum = 0; var gSum = 0; var bSum = 0; var cnt = 0
                    for (dy in -1..1) {
                        val ny = y + dy
                        if (ny < 0 || ny >= h) continue
                        val nRow = ny * w
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = x + dx
                            if (nx < 0 || nx >= w) continue
                            val nIdx = nRow + nx
                            if (filled[nIdx]) {
                                val c = curr[nIdx]
                                rSum += (c ushr 16) and 0xFF
                                gSum += (c ushr 8) and 0xFF
                                bSum += c and 0xFF
                                cnt++
                            }
                        }
                    }
                    if (cnt > 0) {
                        val origAlpha = curr[idx] and 0xFF000000.toInt()
                        val r = rSum / cnt
                        val g = gSum / cnt
                        val b = bSum / cnt
                        next[idx] = origAlpha or (r shl 16) or (g shl 8) or b
                        nextFilled[idx] = true
                        changed = true
                    }
                }
            }
            if (!changed) break
            val tmp = curr; curr = next; next = tmp
            System.arraycopy(nextFilled, 0, filled, 0, filled.size)
        }

        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        outBmp.setPixels(curr, 0, w, 0, 0, w, h)
        return outBmp
    }

    private fun hasTransparentPixels(bmp: Bitmap): Boolean {
        if (!bmp.hasAlpha()) return false
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        val stepY = max(1, h / 64)
        for (y in 0 until h step stepY) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w step 4) {
                if (((row[x] ushr 24) and 0xFF) < 250) return true
            }
        }
        return false
    }
}
