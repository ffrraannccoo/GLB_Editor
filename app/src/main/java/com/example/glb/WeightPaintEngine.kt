package com.example.glb

import com.example.math.Mat4
import com.example.math.Vec3
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

enum class BrushAction(val label: String) {
    ADD("+ Pintar"),
    SUBTRACT("− Borrar"),
    SET_FULL("100% Fijo")
}

object WeightPaintEngine {

    /**
     * Paints or erases vertex skin weights for [targetNodeIndex] within [radiusWorld] of [centerWorld]
     * evaluated in current deformed world space. Returns count of updated vertices.
     */
    fun paintWeightsInSphere(
        doc: GlbDocument,
        targetNodeIndex: Int,
        centerWorld: Vec3,
        radiusWorld: Float,
        strength: Float,
        action: BrushAction,
        rigid: Boolean = false
    ): Int {
        if (radiusWorld <= 1e-5f) return 0
        val worlds = doc.computeWorldMatrices()
        var modifiedCount = 0

        for (node in doc.nodes) {
            if (node.meshIndex !in doc.meshes.indices || node.skinIndex !in doc.skins.indices) continue
            val mesh = doc.meshes[node.meshIndex]
            val skin = doc.skins[node.skinIndex]
            val targetSlot = skin.joints.indexOf(targetNodeIndex)
            if (targetSlot < 0) continue

            val parentNode = doc.nodes.getOrNull(targetNodeIndex)?.parentIndex ?: -1
            val fallbackSlot = when {
                parentNode >= 0 && skin.joints.indexOf(parentNode) >= 0 -> skin.joints.indexOf(parentNode)
                targetSlot != 0 -> 0
                skin.joints.size > 1 -> 1
                else -> 0
            }

            val jointMatrices = Array(skin.joints.size) { j ->
                val jn = skin.joints[j]
                val w = worlds.getOrElse(jn) { Mat4.IDENTITY }
                val ibm = skin.inverseBindMatrices.getOrElse(j) { Mat4.IDENTITY }
                w * ibm
            }

            val rSq = radiusWorld * radiusWorld
            for (prim in mesh.primitives) {
                val jts = prim.joints ?: continue
                val wts = prim.weights ?: continue
                val pos = prim.positions

                for (v in 0 until prim.vertexCount) {
                    val p3 = v * 3
                    val px = pos[p3]; val py = pos[p3 + 1]; val pz = pos[p3 + 2]
                    val j4 = v * 4

                    var sx = 0f; var sy = 0f; var sz = 0f; var tw = 0f
                    for (k in 0..3) {
                        val w = wts[j4 + k]
                        if (w <= 1e-5f) continue
                        val jIdx = jts[j4 + k]
                        if (jIdx !in jointMatrices.indices) continue
                        val m = jointMatrices[jIdx].m
                        sx += (m[0] * px + m[4] * py + m[8] * pz + m[12]) * w
                        sy += (m[1] * px + m[5] * py + m[9] * pz + m[13]) * w
                        sz += (m[2] * px + m[6] * py + m[10] * pz + m[14]) * w
                        tw += w
                    }
                    val unallocated = (1f - tw).coerceAtLeast(0f)
                    val wp = if (tw > 1e-4f) {
                        Vec3(sx + px * unallocated, sy + py * unallocated, sz + pz * unallocated)
                    } else {
                        Vec3(px, py, pz)
                    }
                    val dx = wp.x - centerWorld.x
                    val dy = wp.y - centerWorld.y
                    val dz = wp.z - centerWorld.z
                    val dSq = dx * dx + dy * dy + dz * dz
                    if (dSq > rSq) continue

                    val dist = sqrt(dSq)
                    val falloff = if (rigid) 1f else {
                        val t = (1f - dist / radiusWorld).coerceIn(0f, 1f)
                        t * t * (3f - 2f * t)
                    }
                    val factor = (falloff * strength).coerceIn(0f, 1f)
                    if (factor <= 1e-4f) continue

                    applyVertexWeight(jts, wts, j4, targetSlot, fallbackSlot, factor, action)
                    modifiedCount++
                }
            }
        }

        if (modifiedCount > 0) {
            doc.weightsModified = true
        }
        return modifiedCount
    }

    internal fun applyVertexWeight(
        jts: IntArray,
        wts: FloatArray,
        j4: Int,
        targetSlot: Int,
        fallbackSlot: Int,
        factor: Float,
        action: BrushAction
    ) {
        if (action == BrushAction.SET_FULL && factor >= 0.99f) {
            jts[j4] = targetSlot; wts[j4] = 1f
            jts[j4 + 1] = fallbackSlot; wts[j4 + 1] = 0f
            jts[j4 + 2] = 0; wts[j4 + 2] = 0f
            jts[j4 + 3] = 0; wts[j4 + 3] = 0f
            return
        }

        // Locate existing slot or smallest slot
        var foundIdx = -1
        var minIdx = 0
        var minW = Float.MAX_VALUE
        for (k in 0..3) {
            if (jts[j4 + k] == targetSlot) {
                foundIdx = k
                break
            }
            if (wts[j4 + k] < minW) {
                minW = wts[j4 + k]
                minIdx = k
            }
        }

        val slotPos = if (foundIdx >= 0) foundIdx else {
            jts[j4 + minIdx] = targetSlot
            wts[j4 + minIdx] = 0f
            minIdx
        }

        val currentW = wts[j4 + slotPos]
        val newTargetW = when (action) {
            BrushAction.ADD -> (currentW + factor * (1f - currentW)).coerceIn(0f, 1f)
            BrushAction.SET_FULL -> (currentW + factor * (1f - currentW)).coerceIn(0f, 1f)
            BrushAction.SUBTRACT -> (currentW * (1f - factor)).coerceIn(0f, 1f)
        }

        var otherSum = 0f
        for (k in 0..3) {
            if (k != slotPos) otherSum += wts[j4 + k]
        }

        if (newTargetW >= 0.999f) {
            for (k in 0..3) wts[j4 + k] = if (k == slotPos) 1f else 0f
            return
        }

        val targetOtherSum = 1f - newTargetW
        if (otherSum > 1e-5f) {
            val scale = targetOtherSum / otherSum
            for (k in 0..3) {
                wts[j4 + k] = if (k == slotPos) newTargetW else (wts[j4 + k] * scale)
            }
        } else {
            // Either painting onto an unweighted vertex (from 0%) or subtracting the sole bone's weight toward 0:
            // keep remaining slots at 0 so no phantom fallback bone weight is injected.
            for (k in 0..3) {
                wts[j4 + k] = if (k == slotPos) newTargetW else 0f
            }
        }
    }

    /**
     * Clears/zeros all skin weights attributed to [targetNodeIndex] across every skinned primitive.
     * Any other active bone weights on affected vertices are renormalized; vertices exclusively bound
     * to [targetNodeIndex] become unweighted (0.0). Returns count of affected vertices.
     */
    fun clearNodeWeights(doc: GlbDocument, targetNodeIndex: Int): Int {
        var affected = 0
        for (node in doc.nodes) {
            if (node.meshIndex !in doc.meshes.indices || node.skinIndex !in doc.skins.indices) continue
            val mesh = doc.meshes[node.meshIndex]
            val skin = doc.skins[node.skinIndex]
            val targetSlot = skin.joints.indexOf(targetNodeIndex)
            if (targetSlot < 0) continue

            for (prim in mesh.primitives) {
                val jts = prim.joints ?: continue
                val wts = prim.weights ?: continue
                for (v in 0 until prim.vertexCount) {
                    val j4 = v * 4
                    var removedAny = false
                    var remSum = 0f
                    for (k in 0..3) {
                        if (jts[j4 + k] == targetSlot) {
                            if (wts[j4 + k] > 1e-5f) removedAny = true
                            wts[j4 + k] = 0f
                            jts[j4 + k] = 0
                        } else {
                            remSum += wts[j4 + k]
                        }
                    }
                    if (removedAny) {
                        if (remSum > 1e-5f) {
                            val inv = 1f / remSum
                            for (k in 0..3) wts[j4 + k] *= inv
                        }
                        affected++
                    }
                }
            }
        }
        if (affected > 0) {
            doc.weightsModified = true
        }
        return affected
    }

    /**
     * Clears/zeros all skeleton weights across the entire mesh so the user can paint weights from scratch (0%).
     * Returns total number of vertices cleared.
     */
    fun clearAllWeights(doc: GlbDocument): Int {
        var cleared = 0
        for (node in doc.nodes) {
            if (node.meshIndex !in doc.meshes.indices || node.skinIndex !in doc.skins.indices) continue
            val mesh = doc.meshes[node.meshIndex]
            for (prim in mesh.primitives) {
                val vc = prim.vertexCount
                val jts = prim.joints ?: IntArray(vc * 4).also { prim.joints = it }
                val wts = prim.weights ?: FloatArray(vc * 4).also { prim.weights = it }
                jts.fill(0)
                wts.fill(0f)
                cleared += vc
            }
        }
        if (cleared > 0) {
            doc.weightsModified = true
        }
        return cleared
    }

    /**
     * Recomputes smooth distance-based skin weights across all joints in each skin.
     */
    fun recomputeAllAutoWeights(doc: GlbDocument): Int {
        val worlds = doc.computeWorldMatrices()
        val sigma = max(doc.boundingBox.radius * 0.28f, 0.12f)
        val twoSigmaSq = 2f * sigma * sigma
        var updated = 0

        for (node in doc.nodes) {
            if (node.meshIndex !in doc.meshes.indices || node.skinIndex !in doc.skins.indices) continue
            val mesh = doc.meshes[node.meshIndex]
            val skin = doc.skins[node.skinIndex]
            if (skin.joints.isEmpty()) continue

            val jointPositions = skin.joints.map { jn ->
                worlds.getOrElse(jn) { Mat4.IDENTITY }.extractTranslation()
            }

            for (prim in mesh.primitives) {
                val vc = prim.vertexCount
                val jts = prim.joints ?: IntArray(vc * 4).also { prim.joints = it }
                val wts = prim.weights ?: FloatArray(vc * 4).also { prim.weights = it }
                val pos = prim.positions

                for (v in 0 until vc) {
                    val p3 = v * 3
                    val wp = Vec3(pos[p3], pos[p3 + 1], pos[p3 + 2])
                    val top = jointPositions.mapIndexed { jIdx, jp ->
                        val dSq = (wp - jp).lengthSquared()
                        jIdx to exp(-dSq / twoSigmaSq)
                    }.sortedByDescending { it.second }

                    var sum = 0f
                    for (k in 0..3) {
                        if (k < top.size) {
                            jts[v * 4 + k] = top[k].first
                            wts[v * 4 + k] = top[k].second
                            sum += top[k].second
                        } else {
                            jts[v * 4 + k] = 0
                            wts[v * 4 + k] = 0f
                        }
                    }
                    if (sum > 1e-6f) {
                        for (k in 0..3) wts[v * 4 + k] /= sum
                    } else {
                        wts[v * 4] = 1f
                    }
                    updated++
                }
            }
        }
        if (updated > 0) {
            doc.weightsModified = true
        }
        return updated
    }
}
