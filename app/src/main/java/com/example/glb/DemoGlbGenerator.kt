package com.example.glb

import com.example.math.Mat4
import com.example.math.Vec3
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class SampleModel(val displayName: String, val fileName: String, val subtitle: String) {
    HUMANOID("Humanoide Articulado", "humanoide_rig.glb", "15 articulaciones • Rig bípedo"),
    ROBOT_ARM("Brazo Robótico 6-DOF", "brazo_mecanico.glb", "7 articulaciones • Pivotes industriales")
}

object DemoGlbGenerator {

    private class MeshBuilder {
        val positions = mutableListOf<Float>()
        val normals = mutableListOf<Float>()
        val colors = mutableListOf<Float>()
        val joints = mutableListOf<Int>()
        val weights = mutableListOf<Float>()
        val indices = mutableListOf<Int>()

        fun addTaperedLimb(
            p0: Vec3,
            p1: Vec3,
            r0: Float,
            r1: Float,
            joint0: Int,
            joint1: Int,
            color: FloatArray,
            sides: Int = 10
        ) {
            val dir = (p1 - p0)
            val len = dir.length()
            if (len < 1e-5f) return
            val axis = dir / len
            val up = if (kotlin.math.abs(axis.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
            val tangent = axis.cross(up).normalized()
            val bitangent = axis.cross(tangent).normalized()

            val baseIdx = positions.size / 3
            val rings = 5 // smooth blend across limb
            for (ring in 0..rings) {
                val t = ring.toFloat() / rings
                val center = p0.lerp(p1, t)
                val rad = r0 + (r1 - r0) * t
                val w1 = t
                val w0 = 1f - t

                for (s in 0 until sides) {
                    val angle = (2.0 * Math.PI * s / sides).toFloat()
                    val nx = kotlin.math.cos(angle)
                    val nz = kotlin.math.sin(angle)
                    val radial = (tangent * nx + bitangent * nz)
                    val pos = center + radial * rad
                    val nrm = radial.normalized()

                    positions.add(pos.x); positions.add(pos.y); positions.add(pos.z)
                    normals.add(nrm.x); normals.add(nrm.y); normals.add(nrm.z)
                    colors.add(color[0]); colors.add(color[1]); colors.add(color[2])
                    joints.add(joint0); joints.add(joint1); joints.add(0); joints.add(0)
                    weights.add(w0); weights.add(w1); weights.add(0f); weights.add(0f)
                }
            }

            for (ring in 0 until rings) {
                for (s in 0 until sides) {
                    val next = (s + 1) % sides
                    val a = baseIdx + ring * sides + s
                    val b = baseIdx + ring * sides + next
                    val c = baseIdx + (ring + 1) * sides + s
                    val d = baseIdx + (ring + 1) * sides + next
                    indices.add(a); indices.add(c); indices.add(b)
                    indices.add(b); indices.add(c); indices.add(d)
                }
            }

            // End caps
            val bottomCenterIdx = positions.size / 3
            positions.add(p0.x); positions.add(p0.y); positions.add(p0.z)
            normals.add(-axis.x); normals.add(-axis.y); normals.add(-axis.z)
            colors.add(color[0]); colors.add(color[1]); colors.add(color[2])
            joints.add(joint0); joints.add(0); joints.add(0); joints.add(0)
            weights.add(1f); weights.add(0f); weights.add(0f); weights.add(0f)

            for (s in 0 until sides) {
                val next = (s + 1) % sides
                indices.add(bottomCenterIdx)
                indices.add(baseIdx + s)
                indices.add(baseIdx + next)
            }

            val topCenterIdx = positions.size / 3
            positions.add(p1.x); positions.add(p1.y); positions.add(p1.z)
            normals.add(axis.x); normals.add(axis.y); normals.add(axis.z)
            colors.add(color[0]); colors.add(color[1]); colors.add(color[2])
            joints.add(joint1); joints.add(0); joints.add(0); joints.add(0)
            weights.add(1f); weights.add(0f); weights.add(0f); weights.add(0f)

            val topRing = baseIdx + rings * sides
            for (s in 0 until sides) {
                val next = (s + 1) % sides
                indices.add(topCenterIdx)
                indices.add(topRing + next)
                indices.add(topRing + s)
            }
        }

        fun addBox(
            center: Vec3,
            halfExtents: Vec3,
            jointIdx: Int,
            color: FloatArray
        ) {
            val cx = center.x; val cy = center.y; val cz = center.z
            val hx = halfExtents.x; val hy = halfExtents.y; val hz = halfExtents.z
            val faces = listOf(
                Triple(Vec3(0f, 0f, 1f), arrayOf(Vec3(-hx, -hy, hz), Vec3(hx, -hy, hz), Vec3(hx, hy, hz), Vec3(-hx, hy, hz)), color),
                Triple(Vec3(0f, 0f, -1f), arrayOf(Vec3(hx, -hy, -hz), Vec3(-hx, -hy, -hz), Vec3(-hx, hy, -hz), Vec3(hx, hy, -hz)), color),
                Triple(Vec3(1f, 0f, 0f), arrayOf(Vec3(hx, -hy, hz), Vec3(hx, -hy, -hz), Vec3(hx, hy, -hz), Vec3(hx, hy, hz)), color),
                Triple(Vec3(-1f, 0f, 0f), arrayOf(Vec3(-hx, -hy, -hz), Vec3(-hx, -hy, hz), Vec3(-hx, hy, hz), Vec3(-hx, hy, -hz)), color),
                Triple(Vec3(0f, 1f, 0f), arrayOf(Vec3(-hx, hy, hz), Vec3(hx, hy, hz), Vec3(hx, hy, -hz), Vec3(-hx, hy, -hz)), color),
                Triple(Vec3(0f, -1f, 0f), arrayOf(Vec3(-hx, -hy, -hz), Vec3(hx, -hy, -hz), Vec3(hx, -hy, hz), Vec3(-hx, -hy, hz)), color)
            )
            for ((nrm, verts, col) in faces) {
                val base = positions.size / 3
                for (v in verts) {
                    positions.add(cx + v.x); positions.add(cy + v.y); positions.add(cz + v.z)
                    normals.add(nrm.x); normals.add(nrm.y); normals.add(nrm.z)
                    colors.add(col[0]); colors.add(col[1]); colors.add(col[2])
                    joints.add(jointIdx); joints.add(0); joints.add(0); joints.add(0)
                    weights.add(1f); weights.add(0f); weights.add(0f); weights.add(0f)
                }
                indices.add(base); indices.add(base + 1); indices.add(base + 2)
                indices.add(base); indices.add(base + 2); indices.add(base + 3)
            }
        }
    }

    private data class JointSpec(
        val name: String,
        val parent: Int,
        val worldPos: Vec3
    )

    fun generateSampleBytes(sample: SampleModel): ByteArray {
        return when (sample) {
            SampleModel.HUMANOID -> buildHumanoidGlb()
            SampleModel.ROBOT_ARM -> buildRobotArmGlb()
        }
    }

    private fun buildHumanoidGlb(): ByteArray {
        // Joint indices 0..14 (node indices 1..15, node 0 is mesh node)
        val specs = listOf(
            JointSpec("Pelvis", -1, Vec3(0f, 0.95f, 0f)),         // 0
            JointSpec("Columna", 0, Vec3(0f, 1.18f, 0f)),         // 1
            JointSpec("Torso", 1, Vec3(0f, 1.44f, 0f)),           // 2
            JointSpec("Cuello", 2, Vec3(0f, 1.58f, 0f)),          // 3
            JointSpec("Cabeza", 3, Vec3(0f, 1.74f, 0f)),          // 4
            JointSpec("Hombro_Izq", 2, Vec3(-0.26f, 1.46f, 0f)),  // 5
            JointSpec("Codo_Izq", 5, Vec3(-0.46f, 1.22f, 0f)),    // 6
            JointSpec("Mano_Izq", 6, Vec3(-0.58f, 0.96f, 0f)),    // 7
            JointSpec("Hombro_Der", 2, Vec3(0.26f, 1.46f, 0f)),   // 8
            JointSpec("Codo_Der", 8, Vec3(0.46f, 1.22f, 0f)),     // 9
            JointSpec("Mano_Der", 9, Vec3(0.58f, 0.96f, 0f)),     // 10
            JointSpec("Cadera_Izq", 0, Vec3(-0.14f, 0.88f, 0f)),  // 11
            JointSpec("Rodilla_Izq", 11, Vec3(-0.16f, 0.48f, 0f)),// 12
            JointSpec("Cadera_Der", 0, Vec3(0.14f, 0.88f, 0f)),   // 13
            JointSpec("Rodilla_Der", 13, Vec3(0.16f, 0.48f, 0f))  // 14
        )

        val slate = floatArrayOf(0.56f, 0.65f, 0.78f)
        val armor = floatArrayOf(0.26f, 0.58f, 0.84f)
        val accent = floatArrayOf(0.95f, 0.58f, 0.24f)
        val dark = floatArrayOf(0.24f, 0.29f, 0.38f)

        val mb = MeshBuilder()
        // Pelvis & Spine & Torso
        mb.addBox(Vec3(0f, 0.94f, 0f), Vec3(0.17f, 0.08f, 0.11f), 0, dark)
        mb.addTaperedLimb(specs[0].worldPos, specs[1].worldPos, 0.12f, 0.11f, 0, 1, slate)
        mb.addTaperedLimb(specs[1].worldPos, specs[2].worldPos, 0.14f, 0.19f, 1, 2, armor)
        mb.addBox(Vec3(0f, 1.41f, 0.01f), Vec3(0.20f, 0.11f, 0.12f), 2, armor)
        mb.addTaperedLimb(specs[2].worldPos, specs[3].worldPos, 0.065f, 0.055f, 2, 3, dark)
        mb.addTaperedLimb(specs[3].worldPos, specs[4].worldPos, 0.055f, 0.07f, 3, 4, slate)
        // Head & visor
        mb.addBox(Vec3(0f, 1.77f, 0f), Vec3(0.11f, 0.12f, 0.12f), 4, slate)
        mb.addBox(Vec3(0f, 1.78f, 0.115f), Vec3(0.085f, 0.032f, 0.02f), 4, accent)

        // Left arm
        mb.addTaperedLimb(specs[2].worldPos, specs[5].worldPos, 0.08f, 0.065f, 2, 5, dark)
        mb.addTaperedLimb(specs[5].worldPos, specs[6].worldPos, 0.068f, 0.052f, 5, 6, slate)
        mb.addTaperedLimb(specs[6].worldPos, specs[7].worldPos, 0.052f, 0.042f, 6, 7, armor)
        mb.addBox(specs[7].worldPos + Vec3(0f, -0.05f, 0f), Vec3(0.045f, 0.06f, 0.035f), 7, accent)

        // Right arm
        mb.addTaperedLimb(specs[2].worldPos, specs[8].worldPos, 0.08f, 0.065f, 2, 8, dark)
        mb.addTaperedLimb(specs[8].worldPos, specs[9].worldPos, 0.068f, 0.052f, 8, 9, slate)
        mb.addTaperedLimb(specs[9].worldPos, specs[10].worldPos, 0.052f, 0.042f, 9, 10, armor)
        mb.addBox(specs[10].worldPos + Vec3(0f, -0.05f, 0f), Vec3(0.045f, 0.06f, 0.035f), 10, accent)

        // Left leg + foot
        mb.addTaperedLimb(specs[0].worldPos, specs[11].worldPos, 0.09f, 0.085f, 0, 11, dark)
        mb.addTaperedLimb(specs[11].worldPos, specs[12].worldPos, 0.095f, 0.072f, 11, 12, slate)
        mb.addTaperedLimb(specs[12].worldPos, Vec3(-0.16f, 0.06f, 0f), 0.072f, 0.055f, 12, 12, armor)
        mb.addBox(Vec3(-0.16f, 0.035f, 0.045f), Vec3(0.065f, 0.035f, 0.11f), 12, dark)

        // Right leg + foot
        mb.addTaperedLimb(specs[0].worldPos, specs[13].worldPos, 0.09f, 0.085f, 0, 13, dark)
        mb.addTaperedLimb(specs[13].worldPos, specs[14].worldPos, 0.095f, 0.072f, 13, 14, slate)
        mb.addTaperedLimb(specs[14].worldPos, Vec3(0.16f, 0.06f, 0f), 0.072f, 0.055f, 14, 14, armor)
        mb.addBox(Vec3(0.16f, 0.035f, 0.045f), Vec3(0.065f, 0.035f, 0.11f), 14, dark)

        return packRiggedGlb("Humanoide_Rig", specs, mb)
    }

    private fun buildRobotArmGlb(): ByteArray {
        val specs = listOf(
            JointSpec("Base", -1, Vec3(0f, 0.08f, 0f)),           // 0
            JointSpec("Torreta", 0, Vec3(0f, 0.30f, 0f)),         // 1
            JointSpec("Brazo_Inf", 1, Vec3(0f, 0.50f, 0f)),       // 2
            JointSpec("Codo", 2, Vec3(0f, 1.08f, 0.08f)),         // 3
            JointSpec("Antebrazo", 3, Vec3(0f, 1.38f, 0.52f)),    // 4
            JointSpec("Muneca", 4, Vec3(0f, 1.36f, 0.86f)),       // 5
            JointSpec("Pinza", 5, Vec3(0f, 1.24f, 0.98f))         // 6
        )

        val steel = floatArrayOf(0.55f, 0.62f, 0.72f)
        val industrialOrange = floatArrayOf(0.95f, 0.52f, 0.18f)
        val darkMetal = floatArrayOf(0.22f, 0.27f, 0.35f)
        val cyanGlow = floatArrayOf(0.22f, 0.76f, 0.95f)

        val mb = MeshBuilder()
        mb.addBox(Vec3(0f, 0.07f, 0f), Vec3(0.32f, 0.07f, 0.32f), 0, darkMetal)
        mb.addTaperedLimb(specs[0].worldPos, specs[1].worldPos, 0.22f, 0.18f, 0, 1, steel, 12)
        mb.addTaperedLimb(specs[1].worldPos, specs[2].worldPos, 0.16f, 0.13f, 1, 2, industrialOrange, 12)
        mb.addTaperedLimb(specs[2].worldPos, specs[3].worldPos, 0.11f, 0.09f, 2, 3, industrialOrange, 10)
        mb.addTaperedLimb(specs[3].worldPos, specs[4].worldPos, 0.095f, 0.075f, 3, 4, steel, 10)
        mb.addTaperedLimb(specs[4].worldPos, specs[5].worldPos, 0.075f, 0.06f, 4, 5, darkMetal, 10)
        mb.addTaperedLimb(specs[5].worldPos, specs[6].worldPos, 0.055f, 0.04f, 5, 6, cyanGlow, 8)
        mb.addBox(specs[6].worldPos + Vec3(-0.06f, -0.08f, 0.03f), Vec3(0.018f, 0.08f, 0.03f), 6, steel)
        mb.addBox(specs[6].worldPos + Vec3(0.06f, -0.08f, 0.03f), Vec3(0.018f, 0.08f, 0.03f), 6, steel)

        return packRiggedGlb("Brazo_Mecanico", specs, mb)
    }

    private fun packRiggedGlb(
        modelName: String,
        jointsSpec: List<JointSpec>,
        mb: MeshBuilder
    ): ByteArray {
        val bin = ByteArrayOutputStream()
        fun pad4() { while (bin.size() % 4 != 0) bin.write(0) }

        val bufferViews = JSONArray()
        val accessors = JSONArray()

        fun addFloatAccessor(data: List<Float>, type: String, compPerElem: Int, computeMinMax: Boolean = false): Int {
            pad4()
            val offset = bin.size()
            val bb = ByteBuffer.allocate(data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            data.forEach { bb.putFloat(it) }
            bin.write(bb.array())

            val bvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0)
                put("byteOffset", offset)
                put("byteLength", data.size * 4)
            })

            val accIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", bvIdx)
                put("componentType", 5126) // FLOAT
                put("count", data.size / compPerElem)
                put("type", type)
                if (computeMinMax && compPerElem == 3 && data.isNotEmpty()) {
                    var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
                    var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
                    for (i in data.indices step 3) {
                        minX = minOf(minX, data[i]); minY = minOf(minY, data[i + 1]); minZ = minOf(minZ, data[i + 2])
                        maxX = maxOf(maxX, data[i]); maxY = maxOf(maxY, data[i + 1]); maxZ = maxOf(maxZ, data[i + 2])
                    }
                    put("min", JSONArray().apply { put(minX); put(minY); put(minZ) })
                    put("max", JSONArray().apply { put(maxX); put(maxY); put(maxZ) })
                }
            })
            return accIdx
        }

        fun addUShortVec4Accessor(data: List<Int>): Int {
            pad4()
            val offset = bin.size()
            val bb = ByteBuffer.allocate(data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            data.forEach { bb.putShort(it.toShort()) }
            bin.write(bb.array())
            val bvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0)
                put("byteOffset", offset)
                put("byteLength", data.size * 2)
            })
            val accIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", bvIdx)
                put("componentType", 5123) // UNSIGNED_SHORT
                put("count", data.size / 4)
                put("type", "VEC4")
            })
            return accIdx
        }

        fun addIndicesAccessor(data: List<Int>): Int {
            pad4()
            val offset = bin.size()
            val bb = ByteBuffer.allocate(data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            data.forEach { bb.putShort(it.toShort()) }
            bin.write(bb.array())
            val bvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0)
                put("byteOffset", offset)
                put("byteLength", data.size * 2)
            })
            val accIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", bvIdx)
                put("componentType", 5123)
                put("count", data.size)
                put("type", "SCALAR")
            })
            return accIdx
        }

        val posAcc = addFloatAccessor(mb.positions, "VEC3", 3, true)
        val normAcc = addFloatAccessor(mb.normals, "VEC3", 3)
        val colAcc = addFloatAccessor(mb.colors, "VEC3", 3)
        val jointsAcc = addUShortVec4Accessor(mb.joints)
        val weightsAcc = addFloatAccessor(mb.weights, "VEC4", 4)
        val idxAcc = addIndicesAccessor(mb.indices)

        // Inverse bind matrices (world rest translation inverted)
        val ibmFloats = mutableListOf<Float>()
        for (spec in jointsSpec) {
            val inv = Mat4.translation(spec.worldPos).inverted()
            inv.m.forEach { ibmFloats.add(it) }
        }
        val ibmAcc = addFloatAccessor(ibmFloats, "MAT4", 16)

        pad4()
        val binBytes = bin.toByteArray()

        // Node 0 = Skinned Mesh, Nodes 1..N = Skeleton Joints
        val nodesArr = JSONArray()
        nodesArr.put(JSONObject().apply {
            put("name", "${modelName}_Malla")
            put("mesh", 0)
            put("skin", 0)
        })

        val childrenMap = mutableMapOf<Int, MutableList<Int>>()
        jointsSpec.forEachIndexed { idx, spec ->
            if (spec.parent >= 0) {
                childrenMap.getOrPut(spec.parent) { mutableListOf() }.add(idx + 1)
            }
        }

        jointsSpec.forEachIndexed { idx, spec ->
            val parentPos = if (spec.parent >= 0) jointsSpec[spec.parent].worldPos else Vec3.ZERO
            val localPos = spec.worldPos - parentPos
            nodesArr.put(JSONObject().apply {
                put("name", spec.name)
                put("translation", JSONArray().apply {
                    put(localPos.x.toDouble()); put(localPos.y.toDouble()); put(localPos.z.toDouble())
                })
                put("rotation", JSONArray().apply { put(0.0); put(0.0); put(0.0); put(1.0) })
                put("scale", JSONArray().apply { put(1.0); put(1.0); put(1.0) })
                val kids = childrenMap[idx]
                if (!kids.isNullOrEmpty()) {
                    val arr = JSONArray()
                    kids.forEach { arr.put(it) }
                    put("children", arr)
                }
            })
        }

        val skinJoints = JSONArray()
        for (i in jointsSpec.indices) skinJoints.put(i + 1)

        val rootJson = JSONObject().apply {
            put("asset", JSONObject().apply {
                put("version", "2.0")
                put("generator", "RigCraft 3D")
            })
            put("scene", 0)
            put("scenes", JSONArray().apply {
                put(JSONObject().apply {
                    put("name", modelName)
                    put("nodes", JSONArray().apply { put(0); put(1) })
                })
            })
            put("nodes", nodesArr)
            put("skins", JSONArray().apply {
                put(JSONObject().apply {
                    put("name", "Esqueleto_Principal")
                    put("skeleton", 1)
                    put("joints", skinJoints)
                    put("inverseBindMatrices", ibmAcc)
                })
            })
            put("materials", JSONArray().apply {
                put(JSONObject().apply {
                    put("name", "Material_Estudio")
                    put("pbrMetallicRoughness", JSONObject().apply {
                        put("baseColorFactor", JSONArray().apply { put(1.0); put(1.0); put(1.0); put(1.0) })
                        put("metallicFactor", 0.25)
                        put("roughnessFactor", 0.55)
                    })
                })
            })
            put("meshes", JSONArray().apply {
                put(JSONObject().apply {
                    put("name", modelName)
                    put("primitives", JSONArray().apply {
                        put(JSONObject().apply {
                            put("attributes", JSONObject().apply {
                                put("POSITION", posAcc)
                                put("NORMAL", normAcc)
                                put("COLOR_0", colAcc)
                                put("JOINTS_0", jointsAcc)
                                put("WEIGHTS_0", weightsAcc)
                            })
                            put("indices", idxAcc)
                            put("material", 0)
                        })
                    })
                })
            })
            put("buffers", JSONArray().apply {
                put(JSONObject().apply { put("byteLength", binBytes.size) })
            })
            put("bufferViews", bufferViews)
            put("accessors", accessors)
        }

        val rawJson = rootJson.toString().toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (rawJson.size % 4)) % 4
        val paddedJson = ByteArray(rawJson.size + jsonPad) { i ->
            if (i < rawJson.size) rawJson[i] else 0x20.toByte()
        }

        val totalLen = 12 + 8 + paddedJson.size + 8 + binBytes.size
        val out = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67)
        out.putInt(2)
        out.putInt(totalLen)
        out.putInt(paddedJson.size)
        out.putInt(0x4E4F534A)
        out.put(paddedJson)
        out.putInt(binBytes.size)
        out.putInt(0x004E4942)
        out.put(binBytes)
        return out.array()
    }
}
