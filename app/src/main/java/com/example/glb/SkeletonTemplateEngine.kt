package com.example.glb

import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Vec3
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

enum class SkeletonTemplateType(
    val displayName: String,
    val subtitle: String,
    val skinSuffix: String,
    val jointCountHint: Int
) {
    HUMANOID(
        displayName = "Humanoide",
        subtitle = "17 huesos • Columna, cabeza, brazos y piernas con pies",
        skinSuffix = "Humanoide",
        jointCountHint = 17
    ),
    ARM(
        displayName = "Brazo articulado",
        subtitle = "7 huesos • Base, hombro, brazo, codo, antebrazo, muñeca y pinza",
        skinSuffix = "Brazo",
        jointCountHint = 7
    ),
    PLUSH_BEAR(
        displayName = "Oso gordo de peluche",
        subtitle = "14 huesos • Panza amplia, cabeza, hocico, orejas, brazos y patas cortas",
        skinSuffix = "Oso_Peluche",
        jointCountHint = 14
    )
}

private data class TemplateJointSpec(
    val name: String,
    val parentLocalIndex: Int,
    val nx: Float,
    val ny: Float,
    val nz: Float
)

object SkeletonTemplateEngine {

    fun insertTemplateSkeleton(doc: GlbDocument, type: SkeletonTemplateType): Int {
        if (doc.meshes.isEmpty()) return -1

        val worldsBefore = doc.computeWorldMatrices()
        val bakedMeshes = HashSet<Int>()

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        val oldMeshNodes = doc.nodes.filter { it.meshIndex in doc.meshes.indices }
        if (oldMeshNodes.isEmpty()) return -1

        // 1. Bake current node/skin transforms into world-space rest geometry
        for (node in oldMeshNodes) {
            val mesh = doc.meshes[node.meshIndex]
            val alreadyBaked = !bakedMeshes.add(node.meshIndex)
            val nodeWorld = worldsBefore.getOrElse(node.index) { Mat4.IDENTITY }
            val skin = if (node.skinIndex in doc.skins.indices) doc.skins[node.skinIndex] else null
            val jointMats = skin?.let { sk ->
                Array(sk.joints.size) { j ->
                    val jNodeIdx = sk.joints[j]
                    val jWorld = worldsBefore.getOrElse(jNodeIdx) { Mat4.IDENTITY }
                    val ibm = sk.inverseBindMatrices.getOrElse(j) { Mat4.IDENTITY }
                    jWorld * ibm
                }
            }

            for (prim in mesh.primitives) {
                val pos = prim.positions
                val nrm = prim.normals
                val jts = prim.joints
                val wts = prim.weights
                val canSkin = !alreadyBaked && jointMats != null && jointMats.isNotEmpty() &&
                    jts != null && wts != null &&
                    jts.size >= prim.vertexCount * 4 && wts.size >= prim.vertexCount * 4

                for (v in 0 until prim.vertexCount) {
                    val p3 = v * 3
                    var vx = pos[p3]
                    var vy = pos[p3 + 1]
                    var vz = pos[p3 + 2]
                    var nx = nrm[p3]
                    var ny = nrm[p3 + 1]
                    var nz = nrm[p3 + 2]

                    if (!alreadyBaked) {
                        if (canSkin && jointMats != null && jts != null && wts != null) {
                            val j4 = v * 4
                            var sx = 0f; var sy = 0f; var sz = 0f
                            var snx = 0f; var sny = 0f; var snz = 0f
                            var tw = 0f
                            for (k in 0..3) {
                                val w = wts[j4 + k]
                                if (w <= 1e-5f) continue
                                val jSlot = jts[j4 + k]
                                if (jSlot !in jointMats.indices) continue
                                val m = jointMats[jSlot].m
                                sx += (m[0] * vx + m[4] * vy + m[8] * vz + m[12]) * w
                                sy += (m[1] * vx + m[5] * vy + m[9] * vz + m[13]) * w
                                sz += (m[2] * vx + m[6] * vy + m[10] * vz + m[14]) * w

                                snx += (m[0] * nx + m[4] * ny + m[8] * nz) * w
                                sny += (m[1] * nx + m[5] * ny + m[9] * nz) * w
                                snz += (m[2] * nx + m[6] * ny + m[10] * nz) * w
                                tw += w
                            }
                            if (tw > 1e-4f) {
                                vx = sx; vy = sy; vz = sz
                                val nn = Vec3(snx, sny, snz).normalized()
                                nx = nn.x; ny = nn.y; nz = nn.z
                            } else {
                                val wp = nodeWorld.transformPoint(Vec3(vx, vy, vz))
                                val wn = nodeWorld.transformDirection(Vec3(nx, ny, nz)).normalized()
                                vx = wp.x; vy = wp.y; vz = wp.z
                                nx = wn.x; ny = wn.y; nz = wn.z
                            }
                        } else {
                            val wp = nodeWorld.transformPoint(Vec3(vx, vy, vz))
                            val wn = nodeWorld.transformDirection(Vec3(nx, ny, nz)).normalized()
                            vx = wp.x; vy = wp.y; vz = wp.z
                            nx = wn.x; ny = wn.y; nz = wn.z
                        }
                        pos[p3] = vx; pos[p3 + 1] = vy; pos[p3 + 2] = vz
                        nrm[p3] = nx; nrm[p3 + 1] = ny; nrm[p3 + 2] = nz
                    }

                    if (vx < minX) minX = vx; if (vx > maxX) maxX = vx
                    if (vy < minY) minY = vy; if (vy > maxY) maxY = vy
                    if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz
                }
            }
        }

        if (!minX.isFinite() || !maxX.isFinite()) {
            minX = -0.5f; minY = 0f; minZ = -0.5f
            maxX = 0.5f; maxY = 1.6f; maxZ = 0.5f
        }
        val worldBox = BoundingBox(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))

        // 2. Build template joint positions fitted proportionally to the model bounding box
        val fittedJoints = fitTemplateJoints(type, worldBox)

        // 3. Rebuild clean node list: mesh root nodes followed by new template joint nodes
        doc.nodes.clear()
        doc.sceneRoots.clear()
        doc.skins.clear()
        doc.animations.clear()

        oldMeshNodes.forEachIndexed { idx, old ->
            doc.nodes.add(
                GltfNode(
                    index = idx,
                    name = old.name,
                    children = mutableListOf(),
                    parentIndex = -1,
                    translation = Vec3.ZERO,
                    rotation = Quat.IDENTITY,
                    scale = Vec3.ONE,
                    meshIndex = old.meshIndex,
                    skinIndex = 0,
                    isJoint = false,
                    restTranslation = Vec3.ZERO,
                    restRotation = Quat.IDENTITY,
                    restScale = Vec3.ONE
                )
            )
            doc.sceneRoots.add(idx)
        }

        val baseJointIdx = doc.nodes.size
        val jointNodeIndices = mutableListOf<Int>()
        val ibms = mutableListOf<Mat4>()

        fittedJoints.forEachIndexed { i, fj ->
            val nodeIdx = baseJointIdx + i
            val parentGlobalIdx = if (fj.parentLocalIndex >= 0) baseJointIdx + fj.parentLocalIndex else -1
            val wPos = fj.worldPos
            val pPos = if (fj.parentLocalIndex >= 0) fittedJoints[fj.parentLocalIndex].worldPos else Vec3.ZERO
            val localPos = wPos - pPos

            doc.nodes.add(
                GltfNode(
                    index = nodeIdx,
                    name = fj.name,
                    children = mutableListOf(),
                    parentIndex = parentGlobalIdx,
                    translation = localPos,
                    rotation = Quat.IDENTITY,
                    scale = Vec3.ONE,
                    meshIndex = -1,
                    skinIndex = -1,
                    isJoint = true,
                    restTranslation = localPos,
                    restRotation = Quat.IDENTITY,
                    restScale = Vec3.ONE
                )
            )
            if (parentGlobalIdx >= 0) {
                doc.nodes[parentGlobalIdx].children.add(nodeIdx)
            } else {
                doc.sceneRoots.add(nodeIdx)
            }
            jointNodeIndices.add(nodeIdx)
            ibms.add(Mat4.translation(wPos).inverted())
        }

        doc.skins.add(
            GltfSkin(
                index = 0,
                name = "Esqueleto_${type.skinSuffix}",
                skeletonNodeIndex = baseJointIdx,
                joints = jointNodeIndices,
                inverseBindMatrices = ibms
            )
        )

        // 4. Compute smooth segment-aware automatic skin weights
        assignTemplateWeights(doc.meshes, fittedJoints, worldBox)

        // 5. Generate preloaded test animations (Caminata, Correr, Baile, Golpear, Patada, Salto)
        doc.animations.clear()
        doc.animations.addAll(TemplateAnimationBuilder.buildAnimations(type, doc, baseJointIdx, worldBox))

        doc.boundingBox = worldBox
        doc.autoRigAdded = true
        doc.weightsModified = true
        doc.geometryModified = true
        doc.geometryVersion++

        return baseJointIdx
    }

    internal data class FittedTemplateJoint(
        val name: String,
        val parentLocalIndex: Int,
        val worldPos: Vec3
    )

    internal fun fitTemplateJoints(type: SkeletonTemplateType, box: BoundingBox): List<FittedTemplateJoint> {
        val specs = buildTemplateSpecs(type, box)
        val cx = box.center.x
        val cz = box.center.z
        val bMinY = box.min.y
        val w = max(box.size.x, 0.15f)
        val h = max(box.size.y, 0.15f)
        val d = max(box.size.z, 0.15f)
        return specs.map { sp ->
            FittedTemplateJoint(
                name = sp.name,
                parentLocalIndex = sp.parentLocalIndex,
                worldPos = Vec3(cx + sp.nx * w, bMinY + sp.ny * h, cz + sp.nz * d)
            )
        }
    }

    internal fun assignTemplateWeights(
        meshes: List<GltfMesh>,
        fittedJoints: List<FittedTemplateJoint>,
        worldBox: BoundingBox
    ) {
        val childrenByLocal = Array(fittedJoints.size) { mutableListOf<Int>() }
        fittedJoints.forEachIndexed { i, fj ->
            if (fj.parentLocalIndex >= 0) childrenByLocal[fj.parentLocalIndex].add(i)
        }

        val boneSegments = Array(fittedJoints.size) { i ->
            val p = fittedJoints[i].worldPos
            val children = childrenByLocal[i]
            if (children.isNotEmpty()) {
                children.map { cIdx ->
                    val cPos = fittedJoints[cIdx].worldPos
                    p to p.lerp(cPos, 0.65f)
                }
            } else {
                val pIdx = fittedJoints[i].parentLocalIndex
                if (pIdx >= 0) {
                    val parentPos = fittedJoints[pIdx].worldPos
                    listOf(parentPos.lerp(p, 0.55f) to p)
                } else {
                    listOf(p to p)
                }
            }
        }

        val sigma = max(worldBox.radius * 0.22f, 0.06f)
        val twoSigmaSq = 2f * sigma * sigma

        for (mesh in meshes) {
            for (prim in mesh.primitives) {
                val vc = prim.vertexCount
                val jts = IntArray(vc * 4)
                val wts = FloatArray(vc * 4)
                val pos = prim.positions

                for (v in 0 until vc) {
                    val p3 = v * 3
                    val wp = Vec3(pos[p3], pos[p3 + 1], pos[p3 + 2])

                    var bestIdx0 = 0; var bestIdx1 = 0; var bestIdx2 = 0; var bestIdx3 = 0
                    var bestW0 = -1f; var bestW1 = -1f; var bestW2 = -1f; var bestW3 = -1f

                    for (j in boneSegments.indices) {
                        var minDist = Float.POSITIVE_INFINITY
                        for ((a, b) in boneSegments[j]) {
                            val dSeg = pointToSegmentDistance(wp, a, b)
                            if (dSeg < minDist) minDist = dSeg
                        }
                        val score = exp(-(minDist * minDist) / twoSigmaSq)
                        if (score > bestW0) {
                            bestW3 = bestW2; bestIdx3 = bestIdx2
                            bestW2 = bestW1; bestIdx2 = bestIdx1
                            bestW1 = bestW0; bestIdx1 = bestIdx0
                            bestW0 = score; bestIdx0 = j
                        } else if (score > bestW1) {
                            bestW3 = bestW2; bestIdx3 = bestIdx2
                            bestW2 = bestW1; bestIdx2 = bestIdx1
                            bestW1 = score; bestIdx1 = j
                        } else if (score > bestW2) {
                            bestW3 = bestW2; bestIdx3 = bestIdx2
                            bestW2 = score; bestIdx2 = j
                        } else if (score > bestW3) {
                            bestW3 = score; bestIdx3 = j
                        }
                    }

                    val topIdx = intArrayOf(bestIdx0, bestIdx1, bestIdx2, bestIdx3)
                    val topW = floatArrayOf(
                        max(bestW0, 0f),
                        max(bestW1, 0f),
                        max(bestW2, 0f),
                        max(bestW3, 0f)
                    )
                    val sum = topW[0] + topW[1] + topW[2] + topW[3]
                    val j4 = v * 4
                    if (sum > 1e-6f) {
                        for (k in 0..3) {
                            jts[j4 + k] = topIdx[k]
                            wts[j4 + k] = topW[k] / sum
                        }
                    } else {
                        jts[j4] = bestIdx0
                        wts[j4] = 1f
                    }
                }
                prim.joints = jts
                prim.weights = wts
            }
        }
    }

    private fun buildTemplateSpecs(type: SkeletonTemplateType, box: BoundingBox): List<TemplateJointSpec> {
        return when (type) {
            SkeletonTemplateType.HUMANOID -> listOf(
                TemplateJointSpec("Pelvis", -1, 0.00f, 0.48f, 0.00f),
                TemplateJointSpec("Columna", 0, 0.00f, 0.60f, 0.00f),
                TemplateJointSpec("Torso", 1, 0.00f, 0.72f, 0.00f),
                TemplateJointSpec("Cuello", 2, 0.00f, 0.82f, 0.00f),
                TemplateJointSpec("Cabeza", 3, 0.00f, 0.91f, 0.02f),
                TemplateJointSpec("Hombro_Izq", 2, 0.17f, 0.74f, 0.00f),
                TemplateJointSpec("Codo_Izq", 5, 0.29f, 0.60f, -0.02f),
                TemplateJointSpec("Mano_Izq", 6, 0.40f, 0.46f, 0.04f),
                TemplateJointSpec("Hombro_Der", 2, -0.17f, 0.74f, 0.00f),
                TemplateJointSpec("Codo_Der", 8, -0.29f, 0.60f, -0.02f),
                TemplateJointSpec("Mano_Der", 9, -0.40f, 0.46f, 0.04f),
                TemplateJointSpec("Cadera_Izq", 0, 0.10f, 0.44f, 0.00f),
                TemplateJointSpec("Rodilla_Izq", 11, 0.11f, 0.24f, 0.04f),
                TemplateJointSpec("Pie_Izq", 12, 0.11f, 0.05f, 0.06f),
                TemplateJointSpec("Cadera_Der", 0, -0.10f, 0.44f, 0.00f),
                TemplateJointSpec("Rodilla_Der", 14, -0.11f, 0.24f, 0.04f),
                TemplateJointSpec("Pie_Der", 15, -0.11f, 0.05f, 0.06f)
            )
            SkeletonTemplateType.ARM -> {
                val sx = box.size.x
                val sy = box.size.y
                val sz = box.size.z
                when {
                    // Horizontal arm along X axis
                    sx > sy * 1.35f && sx >= sz -> listOf(
                        TemplateJointSpec("Base", -1, -0.42f, 0.50f, 0.00f),
                        TemplateJointSpec("Hombro", 0, -0.30f, 0.52f, 0.00f),
                        TemplateJointSpec("Brazo", 1, -0.14f, 0.52f, 0.00f),
                        TemplateJointSpec("Codo", 2, 0.02f, 0.50f, -0.02f),
                        TemplateJointSpec("Antebrazo", 3, 0.18f, 0.50f, 0.02f),
                        TemplateJointSpec("Muneca", 4, 0.33f, 0.50f, 0.03f),
                        TemplateJointSpec("Mano_Pinza", 5, 0.44f, 0.49f, 0.04f)
                    )
                    // Horizontal arm along Z axis
                    sz > sy * 1.35f && sz > sx -> listOf(
                        TemplateJointSpec("Base", -1, 0.00f, 0.50f, -0.42f),
                        TemplateJointSpec("Hombro", 0, 0.00f, 0.52f, -0.30f),
                        TemplateJointSpec("Brazo", 1, 0.00f, 0.52f, -0.14f),
                        TemplateJointSpec("Codo", 2, 0.00f, 0.50f, 0.02f),
                        TemplateJointSpec("Antebrazo", 3, 0.00f, 0.50f, 0.18f),
                        TemplateJointSpec("Muneca", 4, 0.00f, 0.50f, 0.33f),
                        TemplateJointSpec("Mano_Pinza", 5, 0.00f, 0.49f, 0.44f)
                    )
                    // Upright articulated / robotic arm
                    else -> listOf(
                        TemplateJointSpec("Base", -1, 0.00f, 0.06f, -0.14f),
                        TemplateJointSpec("Hombro", 0, 0.00f, 0.24f, -0.10f),
                        TemplateJointSpec("Brazo", 1, 0.00f, 0.46f, -0.04f),
                        TemplateJointSpec("Codo", 2, 0.00f, 0.68f, 0.04f),
                        TemplateJointSpec("Antebrazo", 3, 0.00f, 0.80f, 0.20f),
                        TemplateJointSpec("Muneca", 4, 0.00f, 0.77f, 0.35f),
                        TemplateJointSpec("Mano_Pinza", 5, 0.00f, 0.69f, 0.45f)
                    )
                }
            }
            SkeletonTemplateType.PLUSH_BEAR -> listOf(
                TemplateJointSpec("Panza_Raiz", -1, 0.00f, 0.34f, 0.00f),
                TemplateJointSpec("Torso_Gordo", 0, 0.00f, 0.52f, 0.00f),
                TemplateJointSpec("Cabeza", 1, 0.00f, 0.73f, 0.02f),
                TemplateJointSpec("Hocico", 2, 0.00f, 0.70f, 0.28f),
                TemplateJointSpec("Oreja_Izq", 2, 0.24f, 0.90f, -0.02f),
                TemplateJointSpec("Oreja_Der", 2, -0.24f, 0.90f, -0.02f),
                TemplateJointSpec("Hombro_Izq", 1, 0.21f, 0.54f, 0.02f),
                TemplateJointSpec("Zarpa_Izq", 6, 0.38f, 0.43f, 0.08f),
                TemplateJointSpec("Hombro_Der", 1, -0.21f, 0.54f, 0.02f),
                TemplateJointSpec("Zarpa_Der", 8, -0.38f, 0.43f, 0.08f),
                TemplateJointSpec("Muslo_Izq", 0, 0.17f, 0.23f, 0.02f),
                TemplateJointSpec("Pata_Izq", 10, 0.20f, 0.08f, 0.09f),
                TemplateJointSpec("Muslo_Der", 0, -0.17f, 0.23f, 0.02f),
                TemplateJointSpec("Pata_Der", 12, -0.20f, 0.08f, 0.09f)
            )
        }
    }

    private fun pointToSegmentDistance(p: Vec3, a: Vec3, b: Vec3): Float {
        val ab = b - a
        val lenSq = ab.lengthSquared()
        if (lenSq <= 1e-8f) return p.distanceTo(a)
        val t = min(1f, max(0f, ((p - a).dot(ab)) / lenSq))
        val proj = a + ab * t
        return p.distanceTo(proj)
    }
}
