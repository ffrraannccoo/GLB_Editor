package com.example.glb

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object GlbExporter {

    private const val GLB_MAGIC = 0x46546C67
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942

    fun exportToBytes(doc: GlbDocument): ByteArray {
        val json = JSONObject(doc.rootJson.toString())
        val compactMode = doc.geometryModified || doc.texturesModified || doc.quantizeAttributes
        val quantize = doc.quantizeAttributes
        val origBufferViews = json.optJSONArray("bufferViews")
        val origAccessors = json.optJSONArray("accessors")

        val binStream = ByteArrayOutputStream()
        if (!compactMode) {
            binStream.write(doc.binChunk)
        }

        fun padBinTo4() {
            while (binStream.size() % 4 != 0) {
                binStream.write(0)
            }
        }

        fun ensureArray(key: String): JSONArray {
            return json.optJSONArray(key) ?: JSONArray().also { json.put(key, it) }
        }

        val bufferViews = if (compactMode) JSONArray().also { json.put("bufferViews", it) } else ensureArray("bufferViews")
        val accessors = if (compactMode) JSONArray().also { json.put("accessors", it) } else ensureArray("accessors")

        fun writeFloatBuffer(data: FloatArray, type: String, count: Int, withBounds: Boolean = false): Int {
            padBinTo4()
            val offset = binStream.size()
            val bb = ByteBuffer.allocate(data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
            if (withBounds) {
                var vi = 0
                while (vi + 2 < data.size) {
                    val x = data[vi]; val y = data[vi + 1]; val z = data[vi + 2]
                    if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                    if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
                    bb.putFloat(x); bb.putFloat(y); bb.putFloat(z)
                    vi += 3
                }
            } else {
                for (f in data) bb.putFloat(f)
            }
            binStream.write(bb.array())
            val bvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", offset); put("byteLength", data.size * 4)
            })
            val accIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", bvIdx)
                put("componentType", 5126)
                put("count", count)
                put("type", type)
                if (withBounds && count > 0 && minX.isFinite() && maxX.isFinite()) {
                    put("min", JSONArray().apply { put(minX.toDouble()); put(minY.toDouble()); put(minZ.toDouble()) })
                    put("max", JSONArray().apply { put(maxX.toDouble()); put(maxY.toDouble()); put(maxZ.toDouble()) })
                }
            })
            return accIdx
        }

        fun writeUvBuffer(uvs: FloatArray, count: Int): Int {
            if (quantize) {
                var allInUnit = true
                for (i in 0 until count * 2) {
                    val v = uvs[i]
                    if (!v.isFinite() || v < 0f || v > 1f) {
                        allInUnit = false
                        break
                    }
                }
                if (allInUnit) {
                    padBinTo4()
                    val offset = binStream.size()
                    val byteLen = count * 4
                    val bb = ByteBuffer.allocate(byteLen).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until count * 2) {
                        val q = (uvs[i].coerceIn(0f, 1f) * 65535f + 0.5f).toInt().coerceIn(0, 65535)
                        bb.putShort(q.toShort())
                    }
                    binStream.write(bb.array())
                    val bvIdx = bufferViews.length()
                    bufferViews.put(JSONObject().apply {
                        put("buffer", 0); put("byteOffset", offset); put("byteLength", byteLen)
                    })
                    val accIdx = accessors.length()
                    accessors.put(JSONObject().apply {
                        put("bufferView", bvIdx)
                        put("componentType", 5123)
                        put("normalized", true)
                        put("count", count)
                        put("type", "VEC2")
                    })
                    return accIdx
                }
            }
            return writeFloatBuffer(uvs, "VEC2", count)
        }

        fun writeColorBuffer(cols: FloatArray, count: Int): Int {
            if (quantize) {
                padBinTo4()
                val offset = binStream.size()
                val byteLen = count * 4
                val out = ByteArray(byteLen)
                for (v in 0 until count) {
                    val s3 = v * 3
                    val d4 = v * 4
                    out[d4] = (cols[s3].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    out[d4 + 1] = (cols[s3 + 1].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    out[d4 + 2] = (cols[s3 + 2].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    out[d4 + 3] = 255.toByte()
                }
                binStream.write(out)
                val bvIdx = bufferViews.length()
                bufferViews.put(JSONObject().apply {
                    put("buffer", 0); put("byteOffset", offset); put("byteLength", byteLen)
                })
                val accIdx = accessors.length()
                accessors.put(JSONObject().apply {
                    put("bufferView", bvIdx)
                    put("componentType", 5121)
                    put("normalized", true)
                    put("count", count)
                    put("type", "VEC4")
                })
                return accIdx
            }
            return writeFloatBuffer(cols, "VEC3", count)
        }

        fun writeIndicesBuffer(indices: IntArray): Int {
            padBinTo4()
            val offset = binStream.size()
            val maxIndex = indices.maxOrNull() ?: 0
            val useU32 = maxIndex > 65535
            val byteLen = indices.size * if (useU32) 4 else 2
            val bb = ByteBuffer.allocate(byteLen).order(ByteOrder.LITTLE_ENDIAN)
            if (useU32) indices.forEach { bb.putInt(it) } else indices.forEach { bb.putShort(it.toShort()) }
            binStream.write(bb.array())
            val bvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", offset); put("byteLength", byteLen)
            })
            val accIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", bvIdx)
                put("componentType", if (useU32) 5125 else 5123)
                put("count", indices.size)
                put("type", "SCALAR")
            })
            return accIdx
        }

        fun writeJointsAndWeights(prim: GltfPrimitive, attrs: JSONObject) {
            val joints = prim.joints ?: return
            val weights = prim.weights ?: return

            padBinTo4()
            val jOffset = binStream.size()
            val maxJoint = joints.maxOrNull() ?: 0
            val useU8Joints = quantize && maxJoint <= 255
            val jByteLen = if (useU8Joints) joints.size else joints.size * 2
            if (useU8Joints) {
                val jBytes = ByteArray(joints.size) { i -> joints[i].coerceIn(0, 255).toByte() }
                binStream.write(jBytes)
            } else {
                val jBuf = ByteBuffer.allocate(jByteLen).order(ByteOrder.LITTLE_ENDIAN)
                joints.forEach { jBuf.putShort(it.toShort()) }
                binStream.write(jBuf.array())
            }
            val jBvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", jOffset); put("byteLength", jByteLen)
            })
            val jAccIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", jBvIdx)
                put("componentType", if (useU8Joints) 5121 else 5123)
                put("count", prim.vertexCount)
                put("type", "VEC4")
            })
            attrs.put("JOINTS_0", jAccIdx)

            if (quantize) {
                padBinTo4()
                val wOffset = binStream.size()
                val wBytes = ByteArray(prim.vertexCount * 4)
                for (v in 0 until prim.vertexCount) {
                    val b = v * 4
                    var maxSlot = 0
                    var sumQ = 0
                    val q = IntArray(4)
                    for (k in 0 until 4) {
                        val w = weights.getOrElse(b + k) { 0f }.coerceIn(0f, 1f)
                        q[k] = (w * 255f + 0.5f).toInt().coerceIn(0, 255)
                        sumQ += q[k]
                        if (q[k] > q[maxSlot]) maxSlot = k
                    }
                    val diff = 255 - sumQ
                    if (sumQ > 0 && diff != 0) {
                        q[maxSlot] = (q[maxSlot] + diff).coerceIn(0, 255)
                    }
                    for (k in 0 until 4) wBytes[b + k] = q[k].toByte()
                }
                binStream.write(wBytes)
                val wBvIdx = bufferViews.length()
                bufferViews.put(JSONObject().apply {
                    put("buffer", 0); put("byteOffset", wOffset); put("byteLength", wBytes.size)
                })
                val wAccIdx = accessors.length()
                accessors.put(JSONObject().apply {
                    put("bufferView", wBvIdx)
                    put("componentType", 5121)
                    put("normalized", true)
                    put("count", prim.vertexCount)
                    put("type", "VEC4")
                })
                attrs.put("WEIGHTS_0", wAccIdx)
            } else {
                attrs.put("WEIGHTS_0", writeFloatBuffer(weights, "VEC4", prim.vertexCount))
            }
        }

        // 1. Update scenes
        val scenes = ensureArray("scenes")
        val sceneIdx = json.optInt("scene", 0)
        if (scenes.length() == 0) {
            scenes.put(JSONObject())
        }
        val sceneObj = scenes.getJSONObject(sceneIdx.coerceIn(0, scenes.length() - 1))
        val rootArr = JSONArray()
        doc.sceneRoots.forEach { rootArr.put(it) }
        sceneObj.put("nodes", rootArr)
        json.put("scene", sceneIdx.coerceIn(0, scenes.length() - 1))

        // 2. Update nodes (TRS + children + mesh + skin)
        val nodesArr = JSONArray()
        for (node in doc.nodes) {
            val existing = json.optJSONArray("nodes")?.optJSONObject(node.index)
            val nodeObj = if (existing != null) JSONObject(existing.toString()) else JSONObject()
            nodeObj.remove("matrix")
            nodeObj.put("name", node.name)
            nodeObj.put(
                "translation",
                JSONArray().apply {
                    put(node.translation.x.toDouble())
                    put(node.translation.y.toDouble())
                    put(node.translation.z.toDouble())
                }
            )
            nodeObj.put(
                "rotation",
                JSONArray().apply {
                    put(node.rotation.x.toDouble())
                    put(node.rotation.y.toDouble())
                    put(node.rotation.z.toDouble())
                    put(node.rotation.w.toDouble())
                }
            )
            nodeObj.put(
                "scale",
                JSONArray().apply {
                    put(node.scale.x.toDouble())
                    put(node.scale.y.toDouble())
                    put(node.scale.z.toDouble())
                }
            )
            if (node.children.isNotEmpty()) {
                val cArr = JSONArray()
                node.children.forEach { cArr.put(it) }
                nodeObj.put("children", cArr)
            } else {
                nodeObj.remove("children")
            }
            if (node.meshIndex >= 0) {
                nodeObj.put("mesh", node.meshIndex)
            } else {
                nodeObj.remove("mesh")
            }
            if (node.skinIndex >= 0) {
                nodeObj.put("skin", node.skinIndex)
            } else {
                nodeObj.remove("skin")
            }
            nodesArr.put(nodeObj)
        }
        json.put("nodes", nodesArr)

        // 3. Serialize meshes (compact full rebuild when compactMode, or incremental append otherwise)
        if (compactMode || doc.autoRigAdded || doc.weightsModified) {
            val meshesArr = json.optJSONArray("meshes")
            if (meshesArr != null) {
                for (mesh in doc.meshes) {
                    val meshObj = meshesArr.optJSONObject(mesh.index) ?: continue
                    val primsArr = meshObj.optJSONArray("primitives") ?: continue
                    for (prim in mesh.primitives) {
                        val primObj = primsArr.optJSONObject(prim.primitiveIndex) ?: continue
                        val attrs = primObj.optJSONObject("attributes") ?: JSONObject().also { primObj.put("attributes", it) }

                        if (compactMode) {
                            val newAttrs = JSONObject()
                            newAttrs.put("POSITION", writeFloatBuffer(prim.positions, "VEC3", prim.vertexCount, withBounds = true))
                            newAttrs.put("NORMAL", writeFloatBuffer(prim.normals, "VEC3", prim.vertexCount))
                            prim.texCoords?.let { uvs ->
                                if (uvs.size >= prim.vertexCount * 2) {
                                    newAttrs.put("TEXCOORD_0", writeUvBuffer(uvs, prim.vertexCount))
                                }
                            }
                            prim.colors?.let { cols ->
                                if (cols.size >= prim.vertexCount * 3) {
                                    newAttrs.put("COLOR_0", writeColorBuffer(cols, prim.vertexCount))
                                }
                            }
                            writeJointsAndWeights(prim, newAttrs)
                            primObj.put("attributes", newAttrs)
                            primObj.remove("targets")
                            primObj.put("indices", writeIndicesBuffer(prim.indices))
                        } else if (doc.autoRigAdded || doc.weightsModified) {
                            writeJointsAndWeights(prim, attrs)
                        }
                    }
                }
            }
            if (compactMode) {
                val mats = json.optJSONArray("materials")
                if (mats != null) {
                    for (mIdx in 0 until mats.length()) {
                        val matObj = mats.optJSONObject(mIdx) ?: continue
                        matObj.optJSONObject("pbrMetallicRoughness")?.optJSONObject("baseColorTexture")?.remove("texCoord")
                        matObj.optJSONObject("extensions")?.optJSONObject("KHR_materials_pbrSpecularGlossiness")
                            ?.optJSONObject("diffuseTexture")?.remove("texCoord")
                    }
                }
            }
        }

        // 3b. When compacting, also copy animation samplers and images cleanly into the new BIN chunk
        if (compactMode) {
            val copiedAccMap = HashMap<Int, Int>()
            fun copyOldAccessor(oldAccIdx: Int): Int {
                copiedAccMap[oldAccIdx]?.let { return it }
                val oldAcc = origAccessors?.optJSONObject(oldAccIdx) ?: return -1
                val newAccObj = JSONObject(oldAcc.toString())
                val oldBvIdx = oldAcc.optInt("bufferView", -1)
                if (oldBvIdx >= 0 && origBufferViews != null) {
                    val oldBv = origBufferViews.optJSONObject(oldBvIdx)
                    if (oldBv != null) {
                        val count = oldAcc.optInt("count", 0)
                        val compCount = when (oldAcc.optString("type", "SCALAR")) {
                            "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT2" -> 4; "MAT3" -> 9; "MAT4" -> 16; else -> 1
                        }
                        val compSize = when (oldAcc.optInt("componentType", 5126)) {
                            5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4
                        }
                        val elemBytes = compCount * compSize
                        val bvOff = oldBv.optInt("byteOffset", 0)
                        val accOff = oldAcc.optInt("byteOffset", 0)
                        val stride = maxOf(elemBytes, oldBv.optInt("byteStride", elemBytes))
                        padBinTo4()
                        val newOff = binStream.size()
                        var written = 0
                        if (stride == elemBytes) {
                            val totalBytes = count * elemBytes
                            val start = bvOff + accOff
                            if (start >= 0 && start + totalBytes <= doc.binChunk.size) {
                                binStream.write(doc.binChunk, start, totalBytes)
                                written = totalBytes
                            }
                        } else {
                            for (i in 0 until count) {
                                val start = bvOff + accOff + i * stride
                                if (start >= 0 && start + elemBytes <= doc.binChunk.size) {
                                    binStream.write(doc.binChunk, start, elemBytes)
                                    written += elemBytes
                                }
                            }
                        }
                        val newBvIdx = bufferViews.length()
                        bufferViews.put(JSONObject().apply {
                            put("buffer", 0); put("byteOffset", newOff); put("byteLength", written)
                        })
                        newAccObj.put("bufferView", newBvIdx)
                        newAccObj.remove("byteOffset")
                    }
                }
                val newIdx = accessors.length()
                accessors.put(newAccObj)
                copiedAccMap[oldAccIdx] = newIdx
                return newIdx
            }

            fun writeScalarTimesBuffer(times: FloatArray): Int {
                padBinTo4()
                val offset = binStream.size()
                val bb = ByteBuffer.allocate(times.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                var minT = Float.POSITIVE_INFINITY
                var maxT = Float.NEGATIVE_INFINITY
                for (t in times) {
                    if (t < minT) minT = t
                    if (t > maxT) maxT = t
                    bb.putFloat(t)
                }
                binStream.write(bb.array())
                val bvIdx = bufferViews.length()
                bufferViews.put(JSONObject().apply {
                    put("buffer", 0); put("byteOffset", offset); put("byteLength", times.size * 4)
                })
                val accIdx = accessors.length()
                accessors.put(JSONObject().apply {
                    put("bufferView", bvIdx)
                    put("componentType", 5126)
                    put("count", times.size)
                    put("type", "SCALAR")
                    if (times.isNotEmpty() && minT.isFinite() && maxT.isFinite()) {
                        put("min", JSONArray().apply { put(minT.toDouble()) })
                        put("max", JSONArray().apply { put(maxT.toDouble()) })
                    }
                })
                return accIdx
            }

            if (doc.animations.isEmpty()) {
                json.remove("animations")
            } else {
                val outAnims = JSONArray()
                for (anim in doc.animations) {
                    val samplersArr = JSONArray()
                    val channelsArr = JSONArray()
                    for (ch in anim.channels) {
                        if (ch.times.isEmpty()) continue
                        val accType = if (ch.path == "rotation") "VEC4" else "VEC3"
                        val compCount = if (ch.path == "rotation") 4 else 3
                        val expectedSize = ch.times.size * compCount
                        val vals = if (ch.values.size >= expectedSize) {
                            if (ch.values.size == expectedSize) ch.values else ch.values.copyOf(expectedSize)
                        } else {
                            FloatArray(expectedSize).also { dst ->
                                ch.values.copyInto(dst)
                            }
                        }
                        val inAcc = writeScalarTimesBuffer(ch.times)
                        val outAcc = writeFloatBuffer(vals, accType, ch.times.size, withBounds = false)
                        val samplerIdx = samplersArr.length()
                        samplersArr.put(JSONObject().apply {
                            put("input", inAcc)
                            put("output", outAcc)
                            put("interpolation", ch.interpolation.ifBlank { "LINEAR" })
                        })
                        channelsArr.put(JSONObject().apply {
                            put("sampler", samplerIdx)
                            put("target", JSONObject().apply {
                                put("node", ch.targetNode)
                                put("path", ch.path)
                            })
                        })
                    }
                    if (channelsArr.length() > 0) {
                        outAnims.put(JSONObject().apply {
                            put("name", anim.name)
                            put("samplers", samplersArr)
                            put("channels", channelsArr)
                        })
                    }
                }
                if (outAnims.length() > 0) json.put("animations", outAnims) else json.remove("animations")
            }

            val imagesArr = json.optJSONArray("images")
            if (imagesArr != null) {
                val texBySource = HashMap<Int, GltfTextureImage>()
                for (t in doc.textures) {
                    if (t.sourceImageIndex >= 0 && !texBySource.containsKey(t.sourceImageIndex)) {
                        texBySource[t.sourceImageIndex] = t
                    }
                }
                for (imgIdx in 0 until imagesArr.length()) {
                    val imgObj = imagesArr.optJSONObject(imgIdx) ?: continue
                    val editedTex = texBySource[imgIdx]
                    if (editedTex != null && editedTex.imageBytes.isNotEmpty()) {
                        padBinTo4()
                        val off = binStream.size()
                        binStream.write(editedTex.imageBytes)
                        val newBvIdx = bufferViews.length()
                        bufferViews.put(JSONObject().apply {
                            put("buffer", 0); put("byteOffset", off); put("byteLength", editedTex.imageBytes.size)
                        })
                        imgObj.put("bufferView", newBvIdx)
                        imgObj.put("mimeType", editedTex.mimeType)
                        imgObj.remove("uri")
                    } else if (imgObj.has("bufferView") && origBufferViews != null) {
                        val oldBv = origBufferViews.optJSONObject(imgObj.optInt("bufferView", -1))
                        if (oldBv != null) {
                            val off = oldBv.optInt("byteOffset", 0)
                            val len = oldBv.optInt("byteLength", 0)
                            if (off >= 0 && len > 0 && off + len <= doc.binChunk.size) {
                                padBinTo4()
                                val newOff = binStream.size()
                                binStream.write(doc.binChunk, off, len)
                                val newBvIdx = bufferViews.length()
                                bufferViews.put(JSONObject().apply {
                                    put("buffer", 0); put("byteOffset", newOff); put("byteLength", len)
                                })
                                imgObj.put("bufferView", newBvIdx)
                            }
                        }
                    }
                }
            }
        }

        // 4. Update skins & write updated inverseBindMatrices
        if (doc.skins.isNotEmpty()) {
            val skinsArr = JSONArray()
            for (skin in doc.skins) {
                val skinObj = JSONObject().apply {
                    put("name", skin.name)
                    if (skin.skeletonNodeIndex >= 0) {
                        put("skeleton", skin.skeletonNodeIndex)
                    }
                    val jArr = JSONArray()
                    skin.joints.forEach { jArr.put(it) }
                    put("joints", jArr)
                }

                if (skin.inverseBindMatrices.isNotEmpty()) {
                    padBinTo4()
                    val ibmOffset = binStream.size()
                    val ibmByteLen = skin.inverseBindMatrices.size * 16 * 4
                    val bb = ByteBuffer.allocate(ibmByteLen).order(ByteOrder.LITTLE_ENDIAN)
                    for (mat in skin.inverseBindMatrices) {
                        for (f in mat.m) {
                            bb.putFloat(f)
                        }
                    }
                    binStream.write(bb.array())

                    val bvIdx = bufferViews.length()
                    bufferViews.put(
                        JSONObject().apply {
                            put("buffer", 0)
                            put("byteOffset", ibmOffset)
                            put("byteLength", ibmByteLen)
                        }
                    )

                    val accIdx = accessors.length()
                    accessors.put(
                        JSONObject().apply {
                            put("bufferView", bvIdx)
                            put("componentType", 5126) // FLOAT
                            put("count", skin.inverseBindMatrices.size)
                            put("type", "MAT4")
                        }
                    )
                    skinObj.put("inverseBindMatrices", accIdx)
                }
                skinsArr.put(skinObj)
            }
            json.put("skins", skinsArr)
        }

        // 5. Update buffers[0].byteLength for BIN chunk
        padBinTo4()
        val finalBin = binStream.toByteArray()
        val buffersArr = ensureArray("buffers")
        if (buffersArr.length() == 0) {
            buffersArr.put(JSONObject().apply { put("byteLength", finalBin.size) })
        } else {
            val b0 = buffersArr.getJSONObject(0)
            b0.remove("uri")
            b0.put("byteLength", finalBin.size)
        }

        // 6. Encode JSON chunk padded with spaces (0x20) to 4-byte boundary
        val rawJsonBytes = json.toString().toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (rawJsonBytes.size % 4)) % 4
        val paddedJsonLen = rawJsonBytes.size + jsonPad
        val jsonChunk = ByteArray(paddedJsonLen) { i ->
            if (i < rawJsonBytes.size) rawJsonBytes[i] else 0x20.toByte()
        }

        val hasBin = finalBin.isNotEmpty()
        val totalLength = 12 + 8 + paddedJsonLen + if (hasBin) (8 + finalBin.size) else 0

        val out = ByteBuffer.allocate(totalLength).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(GLB_MAGIC)
        out.putInt(2)
        out.putInt(totalLength)

        out.putInt(paddedJsonLen)
        out.putInt(CHUNK_JSON)
        out.put(jsonChunk)

        if (hasBin) {
            out.putInt(finalBin.size)
            out.putInt(CHUNK_BIN)
            out.put(finalBin)
        }

        return out.array()
    }
}
