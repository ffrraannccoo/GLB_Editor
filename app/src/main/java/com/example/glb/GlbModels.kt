package com.example.glb

import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Vec3
import org.json.JSONObject

data class GltfNode(
    val index: Int,
    var name: String,
    val children: MutableList<Int> = mutableListOf(),
    var parentIndex: Int = -1,
    var translation: Vec3 = Vec3.ZERO,
    var rotation: Quat = Quat.IDENTITY,
    var scale: Vec3 = Vec3.ONE,
    var meshIndex: Int = -1,
    var skinIndex: Int = -1,
    var isJoint: Boolean = false,
    var restTranslation: Vec3 = Vec3.ZERO,
    var restRotation: Quat = Quat.IDENTITY,
    var restScale: Vec3 = Vec3.ONE
) {
    fun localMatrix(): Mat4 = Mat4.trs(translation, rotation, scale)

    fun copyNode(): GltfNode = copy(
        children = children.toMutableList()
    )
}

data class GltfSkin(
    val index: Int,
    var name: String,
    var skeletonNodeIndex: Int = -1,
    val joints: MutableList<Int> = mutableListOf(),
    val inverseBindMatrices: MutableList<Mat4> = mutableListOf(),
    val ibmAccessorIndex: Int = -1
) {
    fun copySkin(): GltfSkin = copy(
        joints = joints.toMutableList(),
        inverseBindMatrices = inverseBindMatrices.map { it.copy() }.toMutableList()
    )
}

data class GltfTextureImage(
    val index: Int,
    var imageBytes: ByteArray,
    var mimeType: String,
    val wrapS: Int = 10497,
    val wrapT: Int = 10497,
    val sourceImageIndex: Int = -1
)

data class GltfPrimitive(
    val meshIndex: Int,
    val primitiveIndex: Int,
    var positions: FloatArray,
    var normals: FloatArray,
    var colors: FloatArray?,
    var texCoords: FloatArray? = null,
    var joints: IntArray?,
    var weights: FloatArray?,
    var indices: IntArray,
    val baseColor: FloatArray,
    val baseColorTextureIndex: Int = -1,
    val doubleSided: Boolean = false,
    val metallic: Float,
    val roughness: Float,
    var vertexCount: Int
)

data class GltfMesh(
    val index: Int,
    val name: String,
    val primitives: MutableList<GltfPrimitive>
)

data class AnimationChannelData(
    val targetNode: Int,
    val path: String, // "translation", "rotation", "scale"
    val times: FloatArray,
    val values: FloatArray, // 3 floats per keyframe (T/S) or 4 (R)
    val interpolation: String
)

data class GltfAnimation(
    val name: String,
    val duration: Float,
    val channels: List<AnimationChannelData>
)

data class BoundingBox(
    val min: Vec3,
    val max: Vec3
) {
    val center: Vec3 get() = (min + max) * 0.5f
    val size: Vec3 get() = max - min
    val radius: Float get() = maxOf(size.length() * 0.5f, 0.5f)
}

class GlbDocument(
    var sourceName: String,
    var fileSizeBytes: Int,
    val rootJson: JSONObject,
    var binChunk: ByteArray,
    val nodes: MutableList<GltfNode>,
    val skins: MutableList<GltfSkin>,
    val meshes: MutableList<GltfMesh>,
    val animations: MutableList<GltfAnimation>,
    val sceneRoots: MutableList<Int>,
    var boundingBox: BoundingBox,
    val textures: MutableList<GltfTextureImage> = mutableListOf(),
    var autoRigAdded: Boolean = false,
    var weightsModified: Boolean = false,
    var geometryModified: Boolean = false,
    var texturesModified: Boolean = false,
    var quantizeAttributes: Boolean = false,
    var geometryVersion: Int = 0,
    var texturesVersion: Int = 0
) {
    fun totalVertexCount(): Int = meshes.sumOf { m -> m.primitives.sumOf { it.vertexCount } }
    fun totalTriangleCount(): Int = meshes.sumOf { m -> m.primitives.sumOf { it.indices.size / 3 } }
    fun totalJointCount(): Int {
        val skinJoints = skins.flatMap { it.joints }.toSet()
        return if (skinJoints.isNotEmpty()) skinJoints.size else nodes.count { it.isJoint }
    }

    fun estimatedDataBytes(): Int {
        var total = textures.sumOf { it.imageBytes.size }
        for (m in meshes) {
            for (p in m.primitives) {
                total += p.positions.size * 4
                total += p.normals.size * 4
                total += if (p.colors != null) {
                    if (quantizeAttributes) p.vertexCount * 4 else p.colors!!.size * 4
                } else 0
                total += if (p.texCoords != null) {
                    if (quantizeAttributes) p.vertexCount * 4 else p.texCoords!!.size * 4
                } else 0
                total += if (p.joints != null) {
                    if (quantizeAttributes) p.vertexCount * 4 else p.joints!!.size * 2
                } else 0
                total += if (p.weights != null) {
                    if (quantizeAttributes) p.vertexCount * 4 else p.weights!!.size * 4
                } else 0
                total += p.indices.size * if (p.vertexCount > 65535) 4 else 2
            }
        }
        return total
    }

    /**
     * Computes world transform matrix for every node in the scene graph.
     */
    fun computeWorldMatrices(): Array<Mat4> {
        val world = Array(nodes.size) { Mat4.IDENTITY }
        val visited = BooleanArray(nodes.size)

        fun dfs(nodeIdx: Int, parentWorld: Mat4) {
            if (nodeIdx !in nodes.indices || visited[nodeIdx]) return
            visited[nodeIdx] = true
            val node = nodes[nodeIdx]
            val w = parentWorld * node.localMatrix()
            world[nodeIdx] = w
            for (child in node.children) {
                dfs(child, w)
            }
        }

        for (root in sceneRoots) {
            dfs(root, Mat4.IDENTITY)
        }
        // Fallback for any disconnected nodes
        for (i in nodes.indices) {
            if (!visited[i] && nodes[i].parentIndex == -1) {
                dfs(i, Mat4.IDENTITY)
            }
        }
        return world
    }

    fun snapshotState(includeGeometry: Boolean = geometryModified || texturesModified): DocumentSnapshot {
        val primSnaps = mutableListOf<PrimitiveSnapshot>()
        for (m in meshes) {
            for (p in m.primitives) {
                primSnaps.add(
                    PrimitiveSnapshot(
                        meshIndex = p.meshIndex,
                        primitiveIndex = p.primitiveIndex,
                        joints = p.joints?.copyOf(),
                        weights = p.weights?.copyOf(),
                        vertexCount = p.vertexCount,
                        positions = if (includeGeometry) p.positions.copyOf() else null,
                        normals = if (includeGeometry) p.normals.copyOf() else null,
                        colors = if (includeGeometry) p.colors?.copyOf() else null,
                        texCoords = if (includeGeometry) p.texCoords?.copyOf() else null,
                        indices = if (includeGeometry) p.indices.copyOf() else null
                    )
                )
            }
        }
        val texSnaps = if (includeGeometry) {
            textures.map { TextureSnapshot(it.index, it.imageBytes.copyOf(), it.mimeType) }
        } else null
        val animSnaps = if (includeGeometry) {
            animations.map { a ->
                a.copy(
                    channels = a.channels.map { ch ->
                        ch.copy(times = ch.times.copyOf(), values = ch.values.copyOf())
                    }
                )
            }
        } else null
        return DocumentSnapshot(
            nodes = nodes.map { it.copyNode() },
            skins = skins.map { it.copySkin() },
            sceneRoots = sceneRoots.toList(),
            primitiveSnapshots = primSnaps,
            textureSnapshots = texSnaps,
            animations = animSnaps,
            weightsModified = weightsModified,
            geometryModified = geometryModified,
            texturesModified = texturesModified,
            quantizeAttributes = quantizeAttributes,
            hasGeometry = includeGeometry,
            boundingBox = boundingBox
        )
    }

    fun restoreSnapshot(snap: DocumentSnapshot) {
        nodes.clear()
        nodes.addAll(snap.nodes.map { it.copyNode() })
        skins.clear()
        skins.addAll(snap.skins.map { it.copySkin() })
        sceneRoots.clear()
        sceneRoots.addAll(snap.sceneRoots)
        if (snap.animations != null) {
            animations.clear()
            animations.addAll(
                snap.animations.map { a ->
                    a.copy(
                        channels = a.channels.map { ch ->
                            ch.copy(times = ch.times.copyOf(), values = ch.values.copyOf())
                        }
                    )
                }
            )
        }
        weightsModified = snap.weightsModified
        geometryModified = snap.geometryModified
        texturesModified = snap.texturesModified
        quantizeAttributes = snap.quantizeAttributes
        if (snap.boundingBox != null) {
            boundingBox = snap.boundingBox
        }
        for (ps in snap.primitiveSnapshots) {
            val prim = meshes.getOrNull(ps.meshIndex)?.primitives?.firstOrNull {
                it.primitiveIndex == ps.primitiveIndex
            } ?: continue
            prim.joints = ps.joints?.copyOf()
            prim.weights = ps.weights?.copyOf()
            if (ps.positions != null) prim.positions = ps.positions.copyOf()
            if (ps.normals != null) prim.normals = ps.normals.copyOf()
            if (ps.colors != null) prim.colors = ps.colors.copyOf()
            if (ps.texCoords != null) prim.texCoords = ps.texCoords.copyOf()
            if (ps.indices != null) prim.indices = ps.indices.copyOf()
            if (ps.vertexCount > 0) prim.vertexCount = ps.vertexCount
        }
        var texChanged = false
        snap.textureSnapshots?.forEach { ts ->
            val tex = textures.getOrNull(ts.index)
            if (tex != null) {
                tex.imageBytes = ts.imageBytes.copyOf()
                tex.mimeType = ts.mimeType
                texChanged = true
            }
        }
        if (snap.hasGeometry) {
            geometryVersion++
        }
        if (texChanged) {
            texturesVersion++
        }
    }
}

data class TextureSnapshot(
    val index: Int,
    val imageBytes: ByteArray,
    val mimeType: String
)

data class PrimitiveSnapshot(
    val meshIndex: Int,
    val primitiveIndex: Int,
    val joints: IntArray?,
    val weights: FloatArray?,
    val vertexCount: Int = 0,
    val positions: FloatArray? = null,
    val normals: FloatArray? = null,
    val colors: FloatArray? = null,
    val texCoords: FloatArray? = null,
    val indices: IntArray? = null
)

data class DocumentSnapshot(
    val nodes: List<GltfNode>,
    val skins: List<GltfSkin>,
    val sceneRoots: List<Int>,
    val primitiveSnapshots: List<PrimitiveSnapshot> = emptyList(),
    val textureSnapshots: List<TextureSnapshot>? = null,
    val animations: List<GltfAnimation>? = null,
    val weightsModified: Boolean = false,
    val geometryModified: Boolean = false,
    val texturesModified: Boolean = false,
    val quantizeAttributes: Boolean = false,
    val hasGeometry: Boolean = false,
    val boundingBox: BoundingBox? = null
)
