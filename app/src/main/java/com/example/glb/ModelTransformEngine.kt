package com.example.glb

import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Vec3
import kotlin.math.abs

object ModelTransformEngine {

    fun rotateModel180Y(doc: GlbDocument) = rotateModel(doc, axisYDeg = 180f)

    fun rotateModelY(doc: GlbDocument, angleDeg: Float) = rotateModel(doc, axisYDeg = angleDeg)

    fun rotateModelX(doc: GlbDocument, angleDeg: Float) = rotateModel(doc, axisXDeg = angleDeg)

    fun rotateModel(
        doc: GlbDocument,
        axisXDeg: Float = 0f,
        axisYDeg: Float = 0f,
        axisZDeg: Float = 0f
    ) {
        val center = doc.boundingBox.center
        val pivot = Vec3(center.x, if (abs(axisXDeg) > 0.01f || abs(axisZDeg) > 0.01f) center.y else 0f, center.z)
        val rot = Quat.fromEulerDeg(axisXDeg, axisYDeg, axisZDeg)
        val mat = Mat4.trs(Vec3.ZERO, rot, Vec3.ONE)

        if (pivot.lengthSquared() > 1e-8f) translateModelInternal(doc, -pivot)
        applyLinearWorldTransform(doc, mat, mat.inverted(), isReflection = false)
        if (pivot.lengthSquared() > 1e-8f) translateModelInternal(doc, pivot)

        finalizeGeometryChange(doc)
    }

    fun mirrorModelZ(doc: GlbDocument) {
        val cz = doc.boundingBox.center.z
        val pivot = Vec3(0f, 0f, cz)
        val mirrorZ = Mat4(
            floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, -1f, 0f,
                0f, 0f, 0f, 1f
            )
        )
        if (abs(cz) > 1e-5f) translateModelInternal(doc, -pivot)
        applyLinearWorldTransform(doc, mirrorZ, mirrorZ, isReflection = true)
        if (abs(cz) > 1e-5f) translateModelInternal(doc, pivot)

        finalizeGeometryChange(doc)
    }

    fun mirrorModelX(doc: GlbDocument) {
        val cx = doc.boundingBox.center.x
        val pivot = Vec3(cx, 0f, 0f)
        val mirrorX = Mat4(
            floatArrayOf(
                -1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f
            )
        )
        if (abs(cx) > 1e-5f) translateModelInternal(doc, -pivot)
        applyLinearWorldTransform(doc, mirrorX, mirrorX, isReflection = true)
        if (abs(cx) > 1e-5f) translateModelInternal(doc, pivot)

        finalizeGeometryChange(doc)
    }

    fun invertFaceWindingAndNormals(doc: GlbDocument) {
        for (mesh in doc.meshes) {
            for (prim in mesh.primitives) {
                val idx = prim.indices
                var i = 0
                while (i + 2 < idx.size) {
                    val tmp = idx[i + 1]
                    idx[i + 1] = idx[i + 2]
                    idx[i + 2] = tmp
                    i += 3
                }
                val nrm = prim.normals
                for (k in nrm.indices) {
                    nrm[k] = -nrm[k]
                }
            }
        }
        finalizeGeometryChange(doc)
    }

    fun centerModelOnFloor(doc: GlbDocument) {
        val box = doc.boundingBox
        val offset = Vec3(-box.center.x, -box.min.y, -box.center.z)
        translateModelInternal(doc, offset)
        finalizeGeometryChange(doc)
    }

    fun scaleModel(doc: GlbDocument, scaleFactor: Float) {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        val s = scaleFactor.coerceIn(0.01f, 100f)
        if (abs(s - 1f) < 1e-4f) return
        doc.boundingBox = scaleSceneData(
            nodes = doc.nodes,
            skins = doc.skins,
            meshes = doc.meshes,
            animations = doc.animations,
            sceneRoots = doc.sceneRoots,
            boundingBox = doc.boundingBox,
            scaleFactor = s
        )
        doc.geometryModified = true
        doc.geometryVersion++
    }

    internal fun scaleSceneData(
        nodes: List<GltfNode>,
        skins: List<GltfSkin>,
        meshes: List<GltfMesh>,
        animations: List<GltfAnimation>,
        sceneRoots: List<Int>,
        boundingBox: BoundingBox,
        scaleFactor: Float
    ): BoundingBox {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return boundingBox
        val s = scaleFactor.coerceIn(0.01f, 100f)
        if (abs(s - 1f) < 1e-4f) return boundingBox

        val pivot = Vec3(boundingBox.center.x, boundingBox.min.y, boundingBox.center.z)
        val scaleMat = Mat4.trs(Vec3.ZERO, Quat.IDENTITY, Vec3(s, s, s))
        val scaleMatInv = Mat4.trs(Vec3.ZERO, Quat.IDENTITY, Vec3(1f / s, 1f / s, 1f / s))

        if (pivot.lengthSquared() > 1e-8f) {
            translateSceneInternal(nodes, skins, meshes, animations, -pivot)
        }
        applyLinearWorldTransformInternal(
            nodes = nodes,
            skins = skins,
            meshes = meshes,
            animations = animations,
            m = scaleMat,
            mInv = scaleMatInv,
            isReflection = false
        )
        if (pivot.lengthSquared() > 1e-8f) {
            translateSceneInternal(nodes, skins, meshes, animations, pivot)
        }
        return GlbParser.computeRestBoundingBox(nodes, meshes, sceneRoots)
    }

    private fun translateModelInternal(doc: GlbDocument, offset: Vec3) {
        translateSceneInternal(doc.nodes, doc.skins, doc.meshes, doc.animations, offset)
    }

    private fun translateSceneInternal(
        nodes: List<GltfNode>,
        skins: List<GltfSkin>,
        meshes: List<GltfMesh>,
        animations: List<GltfAnimation>,
        offset: Vec3
    ) {
        val rootIndices = nodes.filter { it.parentIndex == -1 }.map { it.index }.toSet()
        for (idx in rootIndices) {
            val node = nodes[idx]
            node.translation = node.translation + offset
            node.restTranslation = node.restTranslation + offset
        }

        val skinnedMeshes = nodes
            .filter { it.skinIndex >= 0 && it.meshIndex in meshes.indices }
            .map { it.meshIndex }
            .toSet()

        for (meshIdx in skinnedMeshes) {
            for (prim in meshes[meshIdx].primitives) {
                val pos = prim.positions
                var i = 0
                while (i + 2 < pos.size) {
                    pos[i] += offset.x
                    pos[i + 1] += offset.y
                    pos[i + 2] += offset.z
                    i += 3
                }
            }
        }

        val invOffsetMat = Mat4.translation(-offset)
        for (skin in skins) {
            for (j in skin.inverseBindMatrices.indices) {
                skin.inverseBindMatrices[j] = skin.inverseBindMatrices[j] * invOffsetMat
            }
        }

        for (anim in animations) {
            for (ch in anim.channels) {
                if (ch.targetNode in rootIndices && ch.path == "translation") {
                    var i = 0
                    while (i + 2 < ch.values.size) {
                        ch.values[i] += offset.x
                        ch.values[i + 1] += offset.y
                        ch.values[i + 2] += offset.z
                        i += 3
                    }
                }
            }
        }
    }

    private fun applyLinearWorldTransform(
        doc: GlbDocument,
        m: Mat4,
        mInv: Mat4,
        isReflection: Boolean
    ) {
        applyLinearWorldTransformInternal(doc.nodes, doc.skins, doc.meshes, doc.animations, m, mInv, isReflection)
    }

    private fun applyLinearWorldTransformInternal(
        nodes: List<GltfNode>,
        skins: List<GltfSkin>,
        meshes: List<GltfMesh>,
        animations: List<GltfAnimation>,
        m: Mat4,
        mInv: Mat4,
        isReflection: Boolean
    ) {
        for (node in nodes) {
            val localCur = m * node.localMatrix() * mInv
            val (t, r, s) = localCur.decomposeTRS()
            node.translation = t
            node.rotation = r
            node.scale = s

            val localRest = m * Mat4.trs(node.restTranslation, node.restRotation, node.restScale) * mInv
            val (rt, rr, rs) = localRest.decomposeTRS()
            node.restTranslation = rt
            node.restRotation = rr
            node.restScale = rs
        }

        for (skin in skins) {
            for (j in skin.inverseBindMatrices.indices) {
                skin.inverseBindMatrices[j] = m * skin.inverseBindMatrices[j] * mInv
            }
        }

        for (mesh in meshes) {
            for (prim in mesh.primitives) {
                val pos = prim.positions
                var i = 0
                while (i + 2 < pos.size) {
                    val p = m.transformPoint(Vec3(pos[i], pos[i + 1], pos[i + 2]))
                    pos[i] = p.x; pos[i + 1] = p.y; pos[i + 2] = p.z
                    i += 3
                }
                val nrm = prim.normals
                var j = 0
                while (j + 2 < nrm.size) {
                    val n = m.transformDirection(Vec3(nrm[j], nrm[j + 1], nrm[j + 2])).normalized()
                    nrm[j] = n.x; nrm[j + 1] = n.y; nrm[j + 2] = n.z
                    j += 3
                }
                if (isReflection) {
                    val idx = prim.indices
                    var k = 0
                    while (k + 2 < idx.size) {
                        val tmp = idx[k + 1]
                        idx[k + 1] = idx[k + 2]
                        idx[k + 2] = tmp
                        k += 3
                    }
                }
            }
        }

        for (anim in animations) {
            for (ch in anim.channels) {
                when (ch.path) {
                    "translation" -> {
                        var i = 0
                        while (i + 2 < ch.values.size) {
                            val p = m.transformPoint(Vec3(ch.values[i], ch.values[i + 1], ch.values[i + 2]))
                            ch.values[i] = p.x; ch.values[i + 1] = p.y; ch.values[i + 2] = p.z
                            i += 3
                        }
                    }
                    "rotation" -> {
                        var i = 0
                        while (i + 3 < ch.values.size) {
                            val q = Quat(ch.values[i], ch.values[i + 1], ch.values[i + 2], ch.values[i + 3]).normalized()
                            val (_, nr, _) = (m * Mat4.trs(Vec3.ZERO, q, Vec3.ONE) * mInv).decomposeTRS()
                            ch.values[i] = nr.x; ch.values[i + 1] = nr.y; ch.values[i + 2] = nr.z; ch.values[i + 3] = nr.w
                            i += 4
                        }
                    }
                }
            }
        }
    }

    private fun finalizeGeometryChange(doc: GlbDocument) {
        doc.geometryModified = true
        doc.geometryVersion++
        doc.boundingBox = GlbParser.computeRestBoundingBox(doc.nodes, doc.meshes, doc.sceneRoots)
    }
}
