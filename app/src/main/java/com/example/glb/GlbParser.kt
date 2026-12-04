package com.example.glb

import android.util.Base64
import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Vec3
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

object GlbParser {

    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942  // "BIN\0"

    fun parse(bytes: ByteArray, sourceName: String): GlbDocument {
        if (bytes.size < 12) {
            throw IllegalArgumentException("Archivo demasiado pequeño para ser un GLB válido.")
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int

        val jsonText: String
        var binBytes = ByteArray(0)

        if (magic == GLB_MAGIC) {
            val version = buf.int
            if (version != 2) {
                throw IllegalArgumentException("Solo se admite glTF versión 2 (detectada v$version).")
            }
            val totalLength = buf.int
            if (totalLength > bytes.size) {
                throw IllegalArgumentException("Archivo GLB truncado o dañado.")
            }

            var jsonFound: String? = null
            while (buf.position() + 8 <= totalLength) {
                val chunkLength = buf.int
                val chunkType = buf.int
                if (chunkLength < 0 || buf.position() + chunkLength > bytes.size) {
                    throw IllegalArgumentException("Bloque GLB inválido.")
                }
                val chunkData = ByteArray(chunkLength)
                buf.get(chunkData)
                when (chunkType) {
                    CHUNK_JSON -> jsonFound = String(chunkData, Charsets.UTF_8).trimEnd('\u0000', ' ')
                    CHUNK_BIN -> binBytes = chunkData
                }
            }
            jsonText = jsonFound ?: throw IllegalArgumentException("El archivo GLB no contiene bloque JSON.")
        } else {
            // Try parsing as JSON .gltf with embedded base64 buffer
            val text = String(bytes, Charsets.UTF_8).trim()
            if (!text.startsWith("{")) {
                throw IllegalArgumentException("El archivo seleccionado no es un modelo GLB/glTF 2.0 válido.")
            }
            jsonText = text
        }

        val root = JSONObject(jsonText)
        if (binBytes.isEmpty()) {
            binBytes = extractBase64Buffer(root)
        }

        val nodes = parseNodes(root)
        val sceneRoots = parseSceneRoots(root, nodes)
        val skins = parseSkins(root, binBytes, nodes)
        val textures = parseTextures(root, binBytes)
        val materials = parseMaterials(root)
        val meshes = parseMeshes(root, binBytes, materials)
        val animations = parseAnimations(root, binBytes)

        val bbox = computeRestBoundingBox(nodes, meshes, sceneRoots)

        return GlbDocument(
            sourceName = sourceName,
            fileSizeBytes = bytes.size,
            rootJson = root,
            binChunk = binBytes,
            nodes = nodes,
            skins = skins,
            meshes = meshes,
            animations = animations,
            sceneRoots = sceneRoots,
            boundingBox = bbox,
            textures = textures
        )
    }

    private fun extractBase64Buffer(root: JSONObject): ByteArray {
        val buffers = root.optJSONArray("buffers") ?: return ByteArray(0)
        if (buffers.length() == 0) return ByteArray(0)
        val uri = buffers.getJSONObject(0).optString("uri", "")
        if (uri.startsWith("data:") && uri.contains(";base64,")) {
            val b64 = uri.substringAfter(";base64,")
            return Base64.decode(b64, Base64.DEFAULT)
        }
        return ByteArray(0)
    }

    private fun parseNodes(root: JSONObject): MutableList<GltfNode> {
        val nodesArr = root.optJSONArray("nodes") ?: return mutableListOf()
        val list = MutableList(nodesArr.length()) { idx ->
            val obj = nodesArr.getJSONObject(idx)
            val name = obj.optString("name", "").ifBlank { "Nodo_$idx" }

            val children = mutableListOf<Int>()
            obj.optJSONArray("children")?.let { cArr ->
                for (i in 0 until cArr.length()) {
                    children.add(cArr.getInt(i))
                }
            }

            var t = Vec3.ZERO
            var r = Quat.IDENTITY
            var s = Vec3.ONE

            val matArr = obj.optJSONArray("matrix")
            if (matArr != null && matArr.length() == 16) {
                val m = FloatArray(16) { matArr.getDouble(it).toFloat() }
                val (dt, dr, ds) = Mat4(m).decomposeTRS()
                t = dt; r = dr; s = ds
            } else {
                obj.optJSONArray("translation")?.let { a ->
                    if (a.length() >= 3) {
                        t = Vec3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())
                    }
                }
                obj.optJSONArray("rotation")?.let { a ->
                    if (a.length() >= 4) {
                        r = Quat(
                            a.getDouble(0).toFloat(),
                            a.getDouble(1).toFloat(),
                            a.getDouble(2).toFloat(),
                            a.getDouble(3).toFloat()
                        ).normalized()
                    }
                }
                obj.optJSONArray("scale")?.let { a ->
                    if (a.length() >= 3) {
                        s = Vec3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())
                    }
                }
            }

            GltfNode(
                index = idx,
                name = name,
                children = children,
                translation = t,
                rotation = r,
                scale = s,
                meshIndex = obj.optInt("mesh", -1),
                skinIndex = obj.optInt("skin", -1),
                restTranslation = t,
                restRotation = r,
                restScale = s
            )
        }

        for (node in list) {
            for (childIdx in node.children) {
                if (childIdx in list.indices) {
                    list[childIdx].parentIndex = node.index
                }
            }
        }
        return list
    }

    private fun parseSceneRoots(root: JSONObject, nodes: List<GltfNode>): MutableList<Int> {
        val sceneIndex = root.optInt("scene", 0)
        val scenes = root.optJSONArray("scenes")
        val roots = mutableListOf<Int>()
        if (scenes != null && sceneIndex in 0 until scenes.length()) {
            val sceneNodes = scenes.getJSONObject(sceneIndex).optJSONArray("nodes")
            if (sceneNodes != null) {
                for (i in 0 until sceneNodes.length()) {
                    val idx = sceneNodes.getInt(i)
                    if (idx in nodes.indices) roots.add(idx)
                }
            }
        }
        if (roots.isEmpty()) {
            nodes.filter { it.parentIndex == -1 }.forEach { roots.add(it.index) }
        }
        return roots
    }

    private fun parseSkins(
        root: JSONObject,
        bin: ByteArray,
        nodes: MutableList<GltfNode>
    ): MutableList<GltfSkin> {
        val skinsArr = root.optJSONArray("skins") ?: return mutableListOf()
        val result = mutableListOf<GltfSkin>()
        for (i in 0 until skinsArr.length()) {
            val obj = skinsArr.getJSONObject(i)
            val name = obj.optString("name", "").ifBlank { "Esqueleto_$i" }
            val skeletonNode = obj.optInt("skeleton", -1)
            val jointsArr = obj.optJSONArray("joints") ?: JSONArray()
            val joints = mutableListOf<Int>()
            for (j in 0 until jointsArr.length()) {
                val jIdx = jointsArr.getInt(j)
                joints.add(jIdx)
                if (jIdx in nodes.indices) {
                    nodes[jIdx].isJoint = true
                }
            }
            if (skeletonNode in nodes.indices) {
                nodes[skeletonNode].isJoint = true
            }

            val ibmAccessor = obj.optInt("inverseBindMatrices", -1)
            val ibms = mutableListOf<Mat4>()
            if (ibmAccessor >= 0) {
                val rawFloats = readAccessorAsFloats(root, bin, ibmAccessor)
                val count = rawFloats.size / 16
                for (mIdx in 0 until count) {
                    val slice = FloatArray(16) { k -> rawFloats[mIdx * 16 + k] }
                    ibms.add(Mat4(slice))
                }
            }
            while (ibms.size < joints.size) {
                ibms.add(Mat4.IDENTITY)
            }

            result.add(
                GltfSkin(
                    index = i,
                    name = name,
                    skeletonNodeIndex = skeletonNode,
                    joints = joints,
                    inverseBindMatrices = ibms,
                    ibmAccessorIndex = ibmAccessor
                )
            )
        }
        return result
    }

    private data class MaterialInfo(
        val baseColor: FloatArray,
        val baseColorTextureIndex: Int,
        val baseColorTexCoord: Int,
        val doubleSided: Boolean,
        val metallic: Float,
        val roughness: Float
    )

    private fun parseTextures(root: JSONObject, bin: ByteArray): MutableList<GltfTextureImage> {
        val texturesArr = root.optJSONArray("textures") ?: return mutableListOf()
        val imagesArr = root.optJSONArray("images") ?: return mutableListOf()
        val samplersArr = root.optJSONArray("samplers")
        val bufferViewsArr = root.optJSONArray("bufferViews")
        val result = mutableListOf<GltfTextureImage>()

        for (tIdx in 0 until texturesArr.length()) {
            val tObj = texturesArr.getJSONObject(tIdx)
            val ext = tObj.optJSONObject("extensions")
            val sourceIdx = when {
                tObj.has("source") -> tObj.optInt("source", -1)
                ext?.optJSONObject("EXT_texture_webp")?.has("source") == true ->
                    ext.getJSONObject("EXT_texture_webp").optInt("source", -1)
                ext?.optJSONObject("KHR_texture_basisu")?.has("source") == true ->
                    ext.getJSONObject("KHR_texture_basisu").optInt("source", -1)
                else -> -1
            }

            var bytes = ByteArray(0)
            var mime = "image/png"
            if (sourceIdx in 0 until imagesArr.length()) {
                val imgObj = imagesArr.getJSONObject(sourceIdx)
                mime = imgObj.optString("mimeType", "image/png").ifBlank { "image/png" }
                val bvIdx = imgObj.optInt("bufferView", -1)
                if (bvIdx >= 0 && bufferViewsArr != null && bvIdx < bufferViewsArr.length()) {
                    val bv = bufferViewsArr.getJSONObject(bvIdx)
                    val offset = bv.optInt("byteOffset", 0)
                    val len = bv.optInt("byteLength", 0)
                    if (offset >= 0 && len > 0 && offset + len <= bin.size) {
                        bytes = bin.copyOfRange(offset, offset + len)
                    }
                } else {
                    val uri = imgObj.optString("uri", "")
                    if (uri.startsWith("data:") && uri.contains(";base64,")) {
                        val header = uri.substringAfter("data:").substringBefore(";base64,")
                        if (header.isNotBlank()) mime = header
                        val b64 = uri.substringAfter(";base64,")
                        bytes = Base64.decode(b64, Base64.DEFAULT)
                    }
                }
            }

            val samplerIdx = tObj.optInt("sampler", -1)
            val samplerObj = if (samplerIdx >= 0 && samplersArr != null && samplerIdx < samplersArr.length()) {
                samplersArr.getJSONObject(samplerIdx)
            } else null

            result.add(
                GltfTextureImage(
                    index = tIdx,
                    imageBytes = bytes,
                    mimeType = mime,
                    wrapS = samplerObj?.optInt("wrapS", 10497) ?: 10497,
                    wrapT = samplerObj?.optInt("wrapT", 10497) ?: 10497,
                    sourceImageIndex = sourceIdx
                )
            )
        }
        return result
    }

    private fun parseMaterials(root: JSONObject): List<MaterialInfo> {
        val mats = root.optJSONArray("materials") ?: return emptyList()
        return List(mats.length()) { idx ->
            val obj = mats.getJSONObject(idx)
            val pbr = obj.optJSONObject("pbrMetallicRoughness")
            val specGloss = obj.optJSONObject("extensions")?.optJSONObject("KHR_materials_pbrSpecularGlossiness")
            val baseTexObj = pbr?.optJSONObject("baseColorTexture") ?: specGloss?.optJSONObject("diffuseTexture")
            val baseTexIdx = baseTexObj?.optInt("index", -1) ?: -1
            val baseTexCoord = baseTexObj?.optInt("texCoord", 0) ?: 0

            val hasFactor = pbr?.has("baseColorFactor") == true || specGloss?.has("diffuseFactor") == true
            val color = if (baseTexIdx >= 0 && !hasFactor) {
                floatArrayOf(1f, 1f, 1f, 1f)
            } else {
                floatArrayOf(0.75f, 0.80f, 0.86f, 1f)
            }
            val factorArr = pbr?.optJSONArray("baseColorFactor") ?: specGloss?.optJSONArray("diffuseFactor")
            if (factorArr != null) {
                for (c in 0 until min(4, factorArr.length())) {
                    color[c] = factorArr.getDouble(c).toFloat()
                }
            }

            MaterialInfo(
                baseColor = color,
                baseColorTextureIndex = baseTexIdx,
                baseColorTexCoord = baseTexCoord,
                doubleSided = obj.optBoolean("doubleSided", false),
                metallic = pbr?.optDouble("metallicFactor", 0.25)?.toFloat() ?: 0.25f,
                roughness = pbr?.optDouble("roughnessFactor", 0.65)?.toFloat() ?: 0.65f
            )
        }
    }

    private fun parseMeshes(
        root: JSONObject,
        bin: ByteArray,
        materials: List<MaterialInfo>
    ): MutableList<GltfMesh> {
        val meshesArr = root.optJSONArray("meshes") ?: return mutableListOf()
        val result = mutableListOf<GltfMesh>()

        for (mIdx in 0 until meshesArr.length()) {
            val meshObj = meshesArr.getJSONObject(mIdx)
            val meshName = meshObj.optString("name", "").ifBlank { "Malla_$mIdx" }
            val primsArr = meshObj.optJSONArray("primitives") ?: JSONArray()
            val prims = mutableListOf<GltfPrimitive>()

            for (pIdx in 0 until primsArr.length()) {
                val pObj = primsArr.getJSONObject(pIdx)
                val mode = pObj.optInt("mode", 4) // 4 = TRIANGLES
                if (mode != 4) continue

                val attrs = pObj.optJSONObject("attributes") ?: continue
                val posIdx = attrs.optInt("POSITION", -1)
                if (posIdx < 0) continue

                val positions = readAccessorAsFloats(root, bin, posIdx)
                val vertexCount = positions.size / 3
                if (vertexCount == 0) continue

                val indicesIdx = pObj.optInt("indices", -1)
                val indices = if (indicesIdx >= 0) {
                    readAccessorAsInts(root, bin, indicesIdx)
                } else {
                    IntArray(vertexCount) { it }
                }

                val normIdx = attrs.optInt("NORMAL", -1)
                val normals = if (normIdx >= 0) {
                    readAccessorAsFloats(root, bin, normIdx)
                } else {
                    computeNormals(positions, indices)
                }

                val colorIdx = attrs.optInt("COLOR_0", -1)
                val colors = if (colorIdx >= 0) {
                    val compCount = accessorComponentCount(root, colorIdx)
                    val raw = readAccessorAsFloats(root, bin, colorIdx)
                    if (compCount == 4) {
                        FloatArray(vertexCount * 3) { v ->
                            val vi = v / 3
                            val ci = v % 3
                            raw.getOrElse(vi * 4 + ci) { 1f }
                        }
                    } else raw
                } else null

                val matIdx = pObj.optInt("material", -1)
                val mat = if (matIdx in materials.indices) materials[matIdx] else MaterialInfo(
                    baseColor = floatArrayOf(0.76f, 0.81f, 0.88f, 1f),
                    baseColorTextureIndex = -1,
                    baseColorTexCoord = 0,
                    doubleSided = false,
                    metallic = 0.25f,
                    roughness = 0.6f
                )

                val uvAttrName = "TEXCOORD_${mat.baseColorTexCoord}"
                val uvIdx = attrs.optInt(uvAttrName, attrs.optInt("TEXCOORD_0", -1))
                val texCoords = if (uvIdx >= 0) {
                    readAccessorAsFloats(root, bin, uvIdx)
                } else null

                val jointsIdx = attrs.optInt("JOINTS_0", -1)
                val joints = if (jointsIdx >= 0) {
                    readAccessorAsInts(root, bin, jointsIdx)
                } else null

                val weightsIdx = attrs.optInt("WEIGHTS_0", -1)
                val weights = if (weightsIdx >= 0) {
                    normalizeVertexWeights(readAccessorAsFloats(root, bin, weightsIdx), vertexCount)
                } else null

                prims.add(
                    GltfPrimitive(
                        meshIndex = mIdx,
                        primitiveIndex = pIdx,
                        positions = positions,
                        normals = normals,
                        colors = colors,
                        texCoords = texCoords,
                        joints = joints,
                        weights = weights,
                        indices = indices,
                        baseColor = mat.baseColor,
                        baseColorTextureIndex = mat.baseColorTextureIndex,
                        doubleSided = mat.doubleSided,
                        metallic = mat.metallic,
                        roughness = mat.roughness,
                        vertexCount = vertexCount
                    )
                )
            }

            result.add(GltfMesh(mIdx, meshName, prims))
        }
        return result
    }

    private fun normalizeVertexWeights(weights: FloatArray, vertexCount: Int): FloatArray {
        val out = weights.copyOf()
        for (v in 0 until vertexCount) {
            val base = v * 4
            if (base + 3 >= out.size) break
            val sum = out[base] + out[base + 1] + out[base + 2] + out[base + 3]
            if (sum > 1e-5f) {
                val inv = 1f / sum
                out[base] *= inv
                out[base + 1] *= inv
                out[base + 2] *= inv
                out[base + 3] *= inv
            } else {
                out[base] = 0f
                out[base + 1] = 0f
                out[base + 2] = 0f
                out[base + 3] = 0f
            }
        }
        return out
    }

    private fun computeNormals(positions: FloatArray, indices: IntArray): FloatArray {
        val normals = FloatArray(positions.size)
        for (i in indices.indices step 3) {
            if (i + 2 >= indices.size) break
            val i0 = indices[i] * 3
            val i1 = indices[i + 1] * 3
            val i2 = indices[i + 2] * 3
            if (i0 + 2 >= positions.size || i1 + 2 >= positions.size || i2 + 2 >= positions.size) continue
            val p0 = Vec3(positions[i0], positions[i0 + 1], positions[i0 + 2])
            val p1 = Vec3(positions[i1], positions[i1 + 1], positions[i1 + 2])
            val p2 = Vec3(positions[i2], positions[i2 + 1], positions[i2 + 2])
            val n = (p1 - p0).cross(p2 - p0)
            for (idx in intArrayOf(i0, i1, i2)) {
                normals[idx] += n.x
                normals[idx + 1] += n.y
                normals[idx + 2] += n.z
            }
        }
        for (i in normals.indices step 3) {
            val n = Vec3(normals[i], normals[i + 1], normals[i + 2]).normalized()
            normals[i] = n.x; normals[i + 1] = n.y; normals[i + 2] = n.z
        }
        return normals
    }

    private fun parseAnimations(root: JSONObject, bin: ByteArray): MutableList<GltfAnimation> {
        val animsArr = root.optJSONArray("animations") ?: return mutableListOf()
        val result = mutableListOf<GltfAnimation>()
        for (aIdx in 0 until animsArr.length()) {
            val aObj = animsArr.getJSONObject(aIdx)
            val name = aObj.optString("name", "").ifBlank { "Animación_${aIdx + 1}" }
            val samplers = aObj.optJSONArray("samplers") ?: continue
            val channels = aObj.optJSONArray("channels") ?: continue
            val channelList = mutableListOf<AnimationChannelData>()
            var maxTime = 0f

            for (cIdx in 0 until channels.length()) {
                val cObj = channels.getJSONObject(cIdx)
                val target = cObj.optJSONObject("target") ?: continue
                val targetNode = target.optInt("node", -1)
                val path = target.optString("path", "")
                if (targetNode < 0 || (path != "translation" && path != "rotation" && path != "scale")) continue
                val samplerIdx = cObj.optInt("sampler", -1)
                if (samplerIdx !in 0 until samplers.length()) continue
                val sampler = samplers.getJSONObject(samplerIdx)
                val inputAcc = sampler.optInt("input", -1)
                val outputAcc = sampler.optInt("output", -1)
                if (inputAcc < 0 || outputAcc < 0) continue

                val times = readAccessorAsFloats(root, bin, inputAcc)
                val values = readAccessorAsFloats(root, bin, outputAcc)
                if (times.isNotEmpty()) {
                    maxTime = max(maxTime, times.last())
                    channelList.add(
                        AnimationChannelData(
                            targetNode = targetNode,
                            path = path,
                            times = times,
                            values = values,
                            interpolation = sampler.optString("interpolation", "LINEAR")
                        )
                    )
                }
            }
            if (channelList.isNotEmpty() && maxTime > 0f) {
                result.add(GltfAnimation(name, maxTime, channelList))
            }
        }
        return result
    }

    fun computeRestBoundingBox(
        nodes: List<GltfNode>,
        meshes: List<GltfMesh>,
        roots: List<Int>
    ): BoundingBox {
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY

        val world = Array(nodes.size) { Mat4.IDENTITY }
        val visited = BooleanArray(nodes.size)
        fun dfs(idx: Int, parent: Mat4) {
            if (idx !in nodes.indices || visited[idx]) return
            visited[idx] = true
            val w = parent * nodes[idx].localMatrix()
            world[idx] = w
            nodes[idx].children.forEach { dfs(it, w) }
        }
        roots.forEach { dfs(it, Mat4.IDENTITY) }
        nodes.indices.forEach { if (!visited[it] && nodes[it].parentIndex == -1) dfs(it, Mat4.IDENTITY) }

        var anyPoint = false
        for (node in nodes) {
            if (node.meshIndex in meshes.indices) {
                val mesh = meshes[node.meshIndex]
                val m = if (node.skinIndex >= 0) Mat4.IDENTITY else world[node.index]
                for (prim in mesh.primitives) {
                    val pos = prim.positions
                    for (i in pos.indices step 3) {
                        val p = m.transformPoint(Vec3(pos[i], pos[i + 1], pos[i + 2]))
                        minX = min(minX, p.x); minY = min(minY, p.y); minZ = min(minZ, p.z)
                        maxX = max(maxX, p.x); maxY = max(maxY, p.y); maxZ = max(maxZ, p.z)
                        anyPoint = true
                    }
                }
            }
            if (node.isJoint) {
                val p = world[node.index].extractTranslation()
                minX = min(minX, p.x); minY = min(minY, p.y); minZ = min(minZ, p.z)
                maxX = max(maxX, p.x); maxY = max(maxY, p.y); maxZ = max(maxZ, p.z)
                anyPoint = true
            }
        }

        return if (!anyPoint) {
            BoundingBox(Vec3(-1f, 0f, -1f), Vec3(1f, 2f, 1f))
        } else {
            BoundingBox(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
        }
    }

    private fun accessorComponentCount(root: JSONObject, accessorIdx: Int): Int {
        val acc = root.getJSONArray("accessors").getJSONObject(accessorIdx)
        return when (acc.getString("type")) {
            "SCALAR" -> 1
            "VEC2" -> 2
            "VEC3" -> 3
            "VEC4" -> 4
            "MAT2" -> 4
            "MAT3" -> 9
            "MAT4" -> 16
            else -> 1
        }
    }

    private fun componentByteSize(componentType: Int): Int = when (componentType) {
        5120, 5121 -> 1 // BYTE, UNSIGNED_BYTE
        5122, 5123 -> 2 // SHORT, UNSIGNED_SHORT
        5125, 5126 -> 4 // UNSIGNED_INT, FLOAT
        else -> 4
    }

    private fun readAccessorAsFloats(root: JSONObject, bin: ByteArray, accessorIdx: Int): FloatArray {
        val accessors = root.getJSONArray("accessors")
        val acc = accessors.getJSONObject(accessorIdx)
        val count = acc.getInt("count")
        val compCount = accessorComponentCount(root, accessorIdx)
        val componentType = acc.getInt("componentType")
        val normalized = acc.optBoolean("normalized", false)

        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx < 0) return FloatArray(count * compCount)

        val bv = root.getJSONArray("bufferViews").getJSONObject(bvIdx)
        val bvOffset = bv.optInt("byteOffset", 0)
        val accOffset = acc.optInt("byteOffset", 0)
        val compSize = componentByteSize(componentType)
        val defaultStride = compCount * compSize
        val stride = max(defaultStride, bv.optInt("byteStride", defaultStride))

        val out = FloatArray(count * compCount)
        val bb = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until count) {
            val rowOffset = bvOffset + accOffset + i * stride
            for (c in 0 until compCount) {
                val offset = rowOffset + c * compSize
                if (offset + compSize > bin.size) continue
                val value: Float = when (componentType) {
                    5126 -> bb.getFloat(offset)
                    5121 -> {
                        val v = (bin[offset].toInt() and 0xFF).toFloat()
                        if (normalized) v / 255f else v
                    }
                    5120 -> {
                        val v = bin[offset].toFloat()
                        if (normalized) max(v / 127f, -1f) else v
                    }
                    5123 -> {
                        val v = (bb.getShort(offset).toInt() and 0xFFFF).toFloat()
                        if (normalized) v / 65535f else v
                    }
                    5122 -> {
                        val v = bb.getShort(offset).toFloat()
                        if (normalized) max(v / 32767f, -1f) else v
                    }
                    5125 -> (bb.getInt(offset).toLong() and 0xFFFFFFFFL).toFloat()
                    else -> 0f
                }
                out[i * compCount + c] = value
            }
        }
        return out
    }

    private fun readAccessorAsInts(root: JSONObject, bin: ByteArray, accessorIdx: Int): IntArray {
        val acc = root.getJSONArray("accessors").getJSONObject(accessorIdx)
        val count = acc.getInt("count")
        val compCount = accessorComponentCount(root, accessorIdx)
        val componentType = acc.getInt("componentType")

        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx < 0) return IntArray(count * compCount)

        val bv = root.getJSONArray("bufferViews").getJSONObject(bvIdx)
        val bvOffset = bv.optInt("byteOffset", 0)
        val accOffset = acc.optInt("byteOffset", 0)
        val compSize = componentByteSize(componentType)
        val defaultStride = compCount * compSize
        val stride = max(defaultStride, bv.optInt("byteStride", defaultStride))

        val out = IntArray(count * compCount)
        val bb = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until count) {
            val rowOffset = bvOffset + accOffset + i * stride
            for (c in 0 until compCount) {
                val offset = rowOffset + c * compSize
                if (offset + compSize > bin.size) continue
                val value: Int = when (componentType) {
                    5121 -> bin[offset].toInt() and 0xFF
                    5120 -> bin[offset].toInt()
                    5123 -> bb.getShort(offset).toInt() and 0xFFFF
                    5122 -> bb.getShort(offset).toInt()
                    5125 -> bb.getInt(offset)
                    5126 -> bb.getFloat(offset).toInt()
                    else -> 0
                }
                out[i * compCount + c] = value
            }
        }
        return out
    }
}
