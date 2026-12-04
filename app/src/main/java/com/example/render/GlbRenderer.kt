package com.example.render

import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import com.example.glb.BoundingBox
import com.example.glb.GlbDocument
import com.example.glb.GltfTextureImage
import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Ray3D
import com.example.math.Vec3
import com.example.math.projectToScreen
import com.example.math.rayTriangleIntersect
import com.example.math.unprojectScreenRay
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class ViewportConfig(
    val showMesh: Boolean = true,
    val showSkeleton: Boolean = true,
    val xRaySkeleton: Boolean = true,
    val wireframe: Boolean = false,
    val weightHeatmap: Boolean = false,
    val showGrid: Boolean = true,
    val jointScale: Float = 0.58f,
    val jointAlpha: Float = 0.58f
)

class GlbRenderer : GLSurfaceView.Renderer {

    @Volatile
    private var document: GlbDocument? = null

    @Volatile
    private var selectedNodeIndex: Int = -1

    @Volatile
    private var selectedNodeIndices: Set<Int> = emptySet()

    @Volatile
    private var config: ViewportConfig = ViewportConfig()

    @Volatile
    private var sceneDirty: Boolean = true

    @Volatile
    var isPaintMode: Boolean = false

    @Volatile
    var brushRadiusWorld: Float = 0.25f

    @Volatile
    var brushHoverPoint: Vec3? = null

    // Camera state
    @Volatile var cameraYawDeg: Float = 28f
    @Volatile var cameraPitchDeg: Float = 18f
    @Volatile var cameraDistance: Float = 3.2f
    @Volatile var cameraTarget: Vec3 = Vec3(0f, 0.9f, 0f)

    @Volatile private var viewportWidth: Int = 1
    @Volatile private var viewportHeight: Int = 1
    @Volatile private var lastViewProj: Mat4 = Mat4.IDENTITY
    @Volatile private var lastWorldMatrices: Array<Mat4> = emptyArray()
    @Volatile private var modelRadius: Float = 1f

    // Shader programs
    private var litProgram = 0
    private var lineProgram = 0

    // Attribute/uniform locations for litProgram
    private var aPos = 0
    private var aNormal = 0
    private var aColor = 0
    private var aTexCoord = 0
    private var uMvp = 0
    private var uModel = 0
    private var uLightDir = 0
    private var uAmbient = 0
    private var uUnlit = 0
    private var uHasTexture = 0
    private var uBaseColorTex = 0
    private var uAlpha = 0

    // Attribute/uniform locations for lineProgram
    private var lPos = 0
    private var lColor = 0
    private var lMvp = 0

    private var supportsUintIndices = false
    private var cachedDocRef: GlbDocument? = null
    private var cachedGeomVersion = -1
    private var cachedTexVersion = -1
    private val textureCache = HashMap<Int, Int>()

    // Reusable procedural geometries for joints & bones
    private lateinit var sphereVertexBuffer: FloatBuffer
    private lateinit var sphereIndexBuffer: ShortBuffer
    private var sphereIndexCount = 0

    private lateinit var boneVertexBuffer: FloatBuffer
    private lateinit var boneIndexBuffer: ShortBuffer
    private var boneIndexCount = 0

    private var gridVertexBuffer: FloatBuffer? = null
    private var gridVertexCount = 0
    private var lastGridExtent = -1f
    private var lastGridY = Float.NaN

    // Cached skinned mesh buffers per primitive key
    private class RenderPrimBuffer(
        var posNormColUvBuffer: FloatBuffer,
        var indexBuffer: Buffer,
        var indexType: Int,
        var wireIndexBuffer: Buffer,
        var wireIndexType: Int,
        val indexCount: Int,
        val wireIndexCount: Int,
        var latestFloats: FloatArray = FloatArray(0),
        var latestIndices: IntArray = IntArray(0)
    )

    private val primCache = HashMap<Long, RenderPrimBuffer>()

    fun setDocument(doc: GlbDocument?, resetCam: Boolean = false) {
        this.document = doc
        this.sceneDirty = true
        if (doc != null) {
            modelRadius = doc.boundingBox.radius.coerceAtLeast(0.25f)
            if (resetCam) {
                resetCamera(doc.boundingBox)
            }
        }
    }

    fun setSelectedNode(nodeIndex: Int) {
        setSelectedNodes(nodeIndex, if (nodeIndex >= 0) setOf(nodeIndex) else emptySet())
    }

    fun setSelectedNodes(primary: Int, indices: Set<Int>) {
        if (selectedNodeIndex != primary || selectedNodeIndices != indices) {
            selectedNodeIndex = primary
            selectedNodeIndices = indices
            sceneDirty = true
        }
    }

    fun setViewportConfig(cfg: ViewportConfig) {
        if (config != cfg) {
            config = cfg
            sceneDirty = true
        }
    }

    fun markDirty() {
        sceneDirty = true
    }

    fun resetCamera(bbox: BoundingBox? = document?.boundingBox) {
        val box = bbox ?: BoundingBox(Vec3(-1f, 0f, -1f), Vec3(1f, 2f, 1f))
        modelRadius = box.radius.coerceAtLeast(0.25f)
        cameraTarget = box.center
        cameraDistance = max(modelRadius * 2.55f, 0.8f)
        cameraYawDeg = 28f
        cameraPitchDeg = 16f
    }

    fun orbit(deltaX: Float, deltaY: Float) {
        cameraYawDeg = (cameraYawDeg - deltaX * 0.38f) % 360f
        cameraPitchDeg = (cameraPitchDeg + deltaY * 0.35f).coerceIn(-82f, 82f)
    }

    fun zoom(scaleFactor: Float) {
        val minDist = modelRadius * 0.45f
        val maxDist = modelRadius * 12f
        cameraDistance = (cameraDistance / scaleFactor).coerceIn(minDist, maxDist)
    }

    fun pan(deltaX: Float, deltaY: Float) {
        val (right, up, _) = cameraBasisVectors()
        val speed = cameraDistance * 0.0014f
        cameraTarget = cameraTarget - right * (deltaX * speed) + up * (deltaY * speed)
    }

    fun cameraBasisVectors(): Triple<Vec3, Vec3, Vec3> {
        val yaw = cameraYawDeg * (PI.toFloat() / 180f)
        val pitch = cameraPitchDeg * (PI.toFloat() / 180f)
        val dirToCam = Vec3(
            cos(pitch) * sin(yaw),
            sin(pitch),
            cos(pitch) * cos(yaw)
        ).normalized()
        val forward = -dirToCam
        val worldUp = Vec3(0f, 1f, 0f)
        val right = forward.cross(worldUp).normalized()
        val up = right.cross(forward).normalized()
        return Triple(right, up, forward)
    }

    fun screenDeltaToWorldDelta(dx: Float, dy: Float): Vec3 {
        val (right, up, _) = cameraBasisVectors()
        val factor = cameraDistance / max(viewportHeight.toFloat(), 400f) * 1.15f
        return right * (dx * factor) - up * (dy * factor)
    }

    fun pickJointAt(touchX: Float, touchY: Float, maxPixelRadius: Float): Int {
        val doc = document ?: return -1
        val worlds = lastWorldMatrices
        if (worlds.size != doc.nodes.size) return -1

        var bestNode = -1
        var bestDist = maxPixelRadius

        val jointCandidates = doc.nodes.filter { it.isJoint }
        for (node in jointCandidates) {
            val pos = worlds[node.index].extractTranslation()
            val projected = projectToScreen(pos, lastViewProj, viewportWidth.toFloat(), viewportHeight.toFloat())
                ?: continue
            val dx = projected.first - touchX
            val dy = projected.second - touchY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist < bestDist) {
                bestDist = dist
                bestNode = node.index
            }
        }
        return bestNode
    }

    fun isTouchNearSelectedJoint(touchX: Float, touchY: Float, maxPixelRadius: Float): Boolean {
        val doc = document ?: return false
        val candidates = if (selectedNodeIndices.isNotEmpty()) selectedNodeIndices else setOf(selectedNodeIndex)
        for (idx in candidates) {
            if (idx !in doc.nodes.indices || idx !in lastWorldMatrices.indices) continue
            val pos = lastWorldMatrices[idx].extractTranslation()
            val projected = projectToScreen(pos, lastViewProj, viewportWidth.toFloat(), viewportHeight.toFloat())
                ?: continue
            val dx = projected.first - touchX
            val dy = projected.second - touchY
            if (sqrt(dx * dx + dy * dy) <= maxPixelRadius) return true
        }
        return false
    }

    fun hitTestMesh(touchX: Float, touchY: Float): Vec3? {
        if (primCache.isEmpty()) return null
        val ray: Ray3D = unprojectScreenRay(
            touchX, touchY,
            viewportWidth.toFloat(), viewportHeight.toFloat(),
            lastViewProj
        )
        var bestT = Float.POSITIVE_INFINITY
        for (buf in primCache.values) {
            val f = buf.latestFloats
            val idxs = buf.latestIndices
            if (f.isEmpty() || idxs.isEmpty()) continue
            var i = 0
            while (i + 2 < idxs.size) {
                val a = idxs[i] * 11
                val b = idxs[i + 1] * 11
                val c = idxs[i + 2] * 11
                if (a + 2 < f.size && b + 2 < f.size && c + 2 < f.size) {
                    val v0 = Vec3(f[a], f[a + 1], f[a + 2])
                    val v1 = Vec3(f[b], f[b + 1], f[b + 2])
                    val v2 = Vec3(f[c], f[c + 1], f[c + 2])
                    val t = rayTriangleIntersect(ray, v0, v1, v2)
                    if (t != null && t < bestT) {
                        bestT = t
                    }
                }
                i += 3
            }
        }
        return if (bestT < Float.POSITIVE_INFINITY) ray.origin + ray.direction * bestT else null
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.043f, 0.059f, 0.090f, 1f) // #0B0F17 Obsidian CAD
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        supportsUintIndices = GLES20.glGetString(GLES20.GL_EXTENSIONS)
            ?.contains("GL_OES_element_index_uint") == true

        litProgram = createProgram(LIT_VERT_SHADER, LIT_FRAG_SHADER)
        aPos = GLES20.glGetAttribLocation(litProgram, "aPosition")
        aNormal = GLES20.glGetAttribLocation(litProgram, "aNormal")
        aColor = GLES20.glGetAttribLocation(litProgram, "aColor")
        aTexCoord = GLES20.glGetAttribLocation(litProgram, "aTexCoord")
        uMvp = GLES20.glGetUniformLocation(litProgram, "uMvpMatrix")
        uModel = GLES20.glGetUniformLocation(litProgram, "uModelMatrix")
        uLightDir = GLES20.glGetUniformLocation(litProgram, "uLightDir")
        uAmbient = GLES20.glGetUniformLocation(litProgram, "uAmbient")
        uUnlit = GLES20.glGetUniformLocation(litProgram, "uUnlit")
        uHasTexture = GLES20.glGetUniformLocation(litProgram, "uHasTexture")
        uBaseColorTex = GLES20.glGetUniformLocation(litProgram, "uBaseColorTex")
        uAlpha = GLES20.glGetUniformLocation(litProgram, "uAlpha")

        lineProgram = createProgram(LINE_VERT_SHADER, LINE_FRAG_SHADER)
        lPos = GLES20.glGetAttribLocation(lineProgram, "aPosition")
        lColor = GLES20.glGetAttribLocation(lineProgram, "aColor")
        lMvp = GLES20.glGetUniformLocation(lineProgram, "uMvpMatrix")

        buildSphereGeometry()
        buildBoneGeometry()
        primCache.clear()
        textureCache.clear()
        cachedDocRef = null
        cachedGeomVersion = -1
        cachedTexVersion = -1
        sceneDirty = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = max(1, width)
        viewportHeight = max(1, height)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        val aspect = viewportWidth.toFloat() / max(1, viewportHeight).toFloat()
        val near = max(0.02f, modelRadius * 0.03f)
        val far = max(100f, modelRadius * 40f)
        val proj = Mat4.perspective(44f, aspect, near, far)

        val yaw = cameraYawDeg * (PI.toFloat() / 180f)
        val pitch = cameraPitchDeg * (PI.toFloat() / 180f)
        val eye = cameraTarget + Vec3(
            cos(pitch) * sin(yaw),
            sin(pitch),
            cos(pitch) * cos(yaw)
        ) * cameraDistance
        val view = Mat4.lookAt(eye, cameraTarget, Vec3(0f, 1f, 0f))
        val viewProj = proj * view
        lastViewProj = viewProj

        val cfg = config
        if (cfg.showGrid) {
            drawFloorGrid(viewProj)
        }

        val doc = document ?: return
        if (doc !== cachedDocRef) {
            if (textureCache.isNotEmpty()) {
                val handles = textureCache.values.toIntArray()
                GLES20.glDeleteTextures(handles.size, handles, 0)
                textureCache.clear()
            }
            primCache.clear()
            cachedDocRef = doc
            cachedGeomVersion = doc.geometryVersion
            cachedTexVersion = doc.texturesVersion
            sceneDirty = true
        } else {
            if (cachedGeomVersion != doc.geometryVersion) {
                primCache.clear()
                cachedGeomVersion = doc.geometryVersion
                modelRadius = doc.boundingBox.radius.coerceAtLeast(0.25f)
                sceneDirty = true
            }
            if (cachedTexVersion != doc.texturesVersion) {
                if (textureCache.isNotEmpty()) {
                    val handles = textureCache.values.toIntArray()
                    GLES20.glDeleteTextures(handles.size, handles, 0)
                    textureCache.clear()
                }
                cachedTexVersion = doc.texturesVersion
                sceneDirty = true
            }
        }

        val worlds = doc.computeWorldMatrices()
        lastWorldMatrices = worlds

        // 1. Render 3D Mesh
        if (cfg.showMesh) {
            renderMeshes(doc, worlds, viewProj, cfg)
        }

        // 2. Render Skeleton & Pivot Gizmos
        if (cfg.showSkeleton) {
            if (cfg.xRaySkeleton) {
                GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            }
            renderSkeleton(doc, worlds, viewProj, cfg, eye)
        }

        // 3. Render 3D Weight Brush Preview Circle/Sphere in Paint Mode
        if (isPaintMode) {
            val center = brushHoverPoint ?: run {
                if (selectedNodeIndex in worlds.indices) worlds[selectedNodeIndex].extractTranslation() else null
            }
            if (center != null) {
                renderBrushPreview(center, brushRadiusWorld, viewProj)
            }
        }
    }

    private fun renderMeshes(
        doc: GlbDocument,
        worlds: Array<Mat4>,
        viewProj: Mat4,
        cfg: ViewportConfig
    ) {
        GLES20.glUseProgram(litProgram)
        GLES20.glUniform3f(uLightDir, 0.55f, 0.85f, 0.65f)
        GLES20.glUniform1f(uAmbient, 0.34f)
        GLES20.glUniform1i(uUnlit, if (cfg.weightHeatmap) 1 else 0)
        GLES20.glUniform1f(uAlpha, 1.0f)

        for (node in doc.nodes) {
            if (node.meshIndex !in doc.meshes.indices) continue
            val mesh = doc.meshes[node.meshIndex]
            val skin = if (node.skinIndex in doc.skins.indices) doc.skins[node.skinIndex] else null

            val jointMatrices: Array<Mat4>? = if (skin != null && skin.joints.isNotEmpty()) {
                Array(skin.joints.size) { j ->
                    val jNode = skin.joints[j]
                    val w = if (jNode in worlds.indices) worlds[jNode] else Mat4.IDENTITY
                    val ibm = skin.inverseBindMatrices.getOrElse(j) { Mat4.IDENTITY }
                    w * ibm
                }
            } else null

            val selectedSkinSlot = skin?.joints?.indexOf(selectedNodeIndex) ?: -1
            val modelMatrix = if (jointMatrices != null) Mat4.IDENTITY else worlds[node.index]
            val mvp = viewProj * modelMatrix

            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp.m, 0)
            GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix.m, 0)

            for (prim in mesh.primitives) {
                val key = (node.index.toLong() shl 20) or (prim.meshIndex.toLong() shl 8) or prim.primitiveIndex.toLong()
                val buf = getOrUpdatePrimBuffer(key, prim, jointMatrices, cfg.weightHeatmap, selectedSkinSlot)

                val hasUv = prim.texCoords != null && prim.baseColorTextureIndex in doc.textures.indices
                val glTex = if (hasUv && !cfg.weightHeatmap) {
                    getOrUploadTexture(doc.textures[prim.baseColorTextureIndex])
                } else 0
                if (glTex != 0) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTex)
                    GLES20.glUniform1i(uBaseColorTex, 0)
                    GLES20.glUniform1i(uHasTexture, 1)
                } else {
                    GLES20.glUniform1i(uHasTexture, 0)
                }

                val stride = 11 * 4
                buf.posNormColUvBuffer.position(0)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, buf.posNormColUvBuffer)

                buf.posNormColUvBuffer.position(3)
                GLES20.glEnableVertexAttribArray(aNormal)
                GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, buf.posNormColUvBuffer)

                buf.posNormColUvBuffer.position(6)
                GLES20.glEnableVertexAttribArray(aColor)
                GLES20.glVertexAttribPointer(aColor, 3, GLES20.GL_FLOAT, false, stride, buf.posNormColUvBuffer)

                buf.posNormColUvBuffer.position(9)
                GLES20.glEnableVertexAttribArray(aTexCoord)
                GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, stride, buf.posNormColUvBuffer)

                if (!cfg.wireframe) {
                    buf.indexBuffer.position(0)
                    GLES20.glDrawElements(GLES20.GL_TRIANGLES, buf.indexCount, buf.indexType, buf.indexBuffer)
                } else {
                    // Draw subtle shaded body + bright wireframe edges
                    GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
                    GLES20.glPolygonOffset(1f, 1f)
                    buf.indexBuffer.position(0)
                    GLES20.glDrawElements(GLES20.GL_TRIANGLES, buf.indexCount, buf.indexType, buf.indexBuffer)
                    GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)

                    GLES20.glUseProgram(lineProgram)
                    GLES20.glUniformMatrix4fv(lMvp, 1, false, mvp.m, 0)
                    GLES20.glLineWidth(1.5f)

                    val wireStride = 11 * 4
                    buf.posNormColUvBuffer.position(0)
                    GLES20.glEnableVertexAttribArray(lPos)
                    GLES20.glVertexAttribPointer(lPos, 3, GLES20.GL_FLOAT, false, wireStride, buf.posNormColUvBuffer)
                    GLES20.glDisableVertexAttribArray(lColor)
                    GLES20.glVertexAttrib4f(lColor, 0.22f, 0.74f, 0.97f, 0.65f)

                    buf.wireIndexBuffer.position(0)
                    GLES20.glDrawElements(GLES20.GL_LINES, buf.wireIndexCount, buf.wireIndexType, buf.wireIndexBuffer)

                    GLES20.glUseProgram(litProgram)
                }
            }
        }
        sceneDirty = false
    }

    private fun getOrUploadTexture(tex: GltfTextureImage): Int {
        textureCache[tex.index]?.let { return it }
        if (tex.imageBytes.isEmpty()) {
            textureCache[tex.index] = 0
            return 0
        }
        val bitmap = BitmapFactory.decodeByteArray(tex.imageBytes, 0, tex.imageBytes.size)
        if (bitmap == null) {
            textureCache[tex.index] = 0
            return 0
        }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)

        val isPot = isPowerOfTwo(bitmap.width) && isPowerOfTwo(bitmap.height)
        val wrapS = if (isPot) glWrapMode(tex.wrapS) else GLES20.GL_CLAMP_TO_EDGE
        val wrapT = if (isPot) glWrapMode(tex.wrapT) else GLES20.GL_CLAMP_TO_EDGE
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapS)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapT)
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (isPot) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)

        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        if (isPot) {
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        }
        bitmap.recycle()
        textureCache[tex.index] = texId
        return texId
    }

    private fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0

    private fun glWrapMode(gltfWrap: Int): Int = when (gltfWrap) {
        33071 -> GLES20.GL_CLAMP_TO_EDGE
        33648 -> GLES20.GL_MIRRORED_REPEAT
        else -> GLES20.GL_REPEAT
    }

    private fun getOrUpdatePrimBuffer(
        key: Long,
        prim: com.example.glb.GltfPrimitive,
        jointMatrices: Array<Mat4>?,
        heatmap: Boolean,
        selectedSkinSlot: Int
    ): RenderPrimBuffer {
        var existing = primCache[key]
        val vCount = prim.vertexCount

        if (existing == null) {
            val vBuf = ByteBuffer.allocateDirect(vCount * 11 * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val maxVertexIdx = prim.indices.maxOrNull() ?: 0
            val useUint = maxVertexIdx > 65535 && supportsUintIndices
            val idxCount = prim.indices.size
            val iType = if (useUint) GLES20.GL_UNSIGNED_INT else GLES20.GL_UNSIGNED_SHORT
            val iBuf: Buffer = if (useUint) {
                ByteBuffer.allocateDirect(idxCount * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().apply {
                    for (i in 0 until idxCount) put(prim.indices[i])
                    flip()
                }
            } else {
                ByteBuffer.allocateDirect(idxCount * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().apply {
                    for (i in 0 until idxCount) put(prim.indices[i].coerceIn(0, 65535).toShort())
                    flip()
                }
            }

            // Wireframe line indices (each triangle -> 3 edges = 6 indices)
            val triCount = idxCount / 3
            val wireCount = triCount * 6
            val wBuf: Buffer = if (useUint) {
                ByteBuffer.allocateDirect(wireCount * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().apply {
                    for (t in 0 until triCount) {
                        val a = prim.indices[t * 3]
                        val b = prim.indices[t * 3 + 1]
                        val c = prim.indices[t * 3 + 2]
                        put(a); put(b); put(b); put(c); put(c); put(a)
                    }
                    flip()
                }
            } else {
                ByteBuffer.allocateDirect(wireCount * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().apply {
                    for (t in 0 until triCount) {
                        val a = prim.indices[t * 3].coerceIn(0, 65535).toShort()
                        val b = prim.indices[t * 3 + 1].coerceIn(0, 65535).toShort()
                        val c = prim.indices[t * 3 + 2].coerceIn(0, 65535).toShort()
                        put(a); put(b); put(b); put(c); put(c); put(a)
                    }
                    flip()
                }
            }

            existing = RenderPrimBuffer(vBuf, iBuf, iType, wBuf, iType, idxCount, wireCount)
            primCache[key] = existing
            sceneDirty = true
        }

        if (!sceneDirty) return existing

        val floats = FloatArray(vCount * 11)
        val pos = prim.positions
        val nrm = prim.normals
        val col = prim.colors
        val uv = prim.texCoords
        val jts = prim.joints
        val wts = prim.weights
        val base = prim.baseColor

        for (v in 0 until vCount) {
            val p3 = v * 3
            val p2 = v * 2
            val px = pos[p3]; val py = pos[p3 + 1]; val pz = pos[p3 + 2]
            val nx = nrm.getOrElse(p3) { 0f }
            val ny = nrm.getOrElse(p3 + 1) { 1f }
            val nz = nrm.getOrElse(p3 + 2) { 0f }

            var outPx = px; var outPy = py; var outPz = pz
            var outNx = nx; var outNy = ny; var outNz = nz

            if (jointMatrices != null && jts != null && wts != null) {
                val j4 = v * 4
                var sx = 0f; var sy = 0f; var sz = 0f
                var snx = 0f; var sny = 0f; var snz = 0f
                var totalW = 0f

                for (k in 0..3) {
                    val w = wts[j4 + k]
                    if (w <= 1e-5f) continue
                    val jIdx = jts[j4 + k]
                    if (jIdx !in jointMatrices.indices) continue
                    val m = jointMatrices[jIdx].m
                    sx += (m[0] * px + m[4] * py + m[8] * pz + m[12]) * w
                    sy += (m[1] * px + m[5] * py + m[9] * pz + m[13]) * w
                    sz += (m[2] * px + m[6] * py + m[10] * pz + m[14]) * w

                    snx += (m[0] * nx + m[4] * ny + m[8] * nz) * w
                    sny += (m[1] * nx + m[5] * ny + m[9] * nz) * w
                    snz += (m[2] * nx + m[6] * ny + m[10] * nz) * w
                    totalW += w
                }
                if (totalW > 1e-4f) {
                    val unalloc = (1f - totalW).coerceAtLeast(0f)
                    outPx = sx + px * unalloc
                    outPy = sy + py * unalloc
                    outPz = sz + pz * unalloc
                    snx += nx * unalloc; sny += ny * unalloc; snz += nz * unalloc
                    val nLen = sqrt(snx * snx + sny * sny + snz * snz)
                    if (nLen > 1e-5f) {
                        outNx = snx / nLen; outNy = sny / nLen; outNz = snz / nLen
                    }
                }
            }

            var r = (col?.getOrElse(p3) { 1f } ?: 1f) * base[0]
            var g = (col?.getOrElse(p3 + 1) { 1f } ?: 1f) * base[1]
            var b = (col?.getOrElse(p3 + 2) { 1f } ?: 1f) * base[2]

            if (heatmap && selectedSkinSlot >= 0 && jts != null && wts != null) {
                val j4 = v * 4
                var targetW = 0f
                for (k in 0..3) {
                    if (jts[j4 + k] == selectedSkinSlot) {
                        targetW += wts[j4 + k]
                    }
                }
                val heat = weightHeatmapColor(targetW.coerceIn(0f, 1f))
                val light = (outNy * 0.25f + 0.75f).coerceIn(0.45f, 1.05f)
                r = heat[0] * light
                g = heat[1] * light
                b = heat[2] * light
            }

            val o = v * 11
            floats[o] = outPx; floats[o + 1] = outPy; floats[o + 2] = outPz
            floats[o + 3] = outNx; floats[o + 4] = outNy; floats[o + 5] = outNz
            floats[o + 6] = r; floats[o + 7] = g; floats[o + 8] = b
            floats[o + 9] = uv?.getOrElse(p2) { 0f } ?: 0f
            floats[o + 10] = uv?.getOrElse(p2 + 1) { 0f } ?: 0f
        }

        existing.latestFloats = floats
        existing.latestIndices = prim.indices
        existing.posNormColUvBuffer.clear()
        existing.posNormColUvBuffer.put(floats)
        existing.posNormColUvBuffer.flip()
        return existing
    }

    private fun renderBrushPreview(center: Vec3, radius: Float, viewProj: Mat4) {
        val r = radius.coerceAtLeast(0.02f)
        val segs = 32
        val verts = mutableListOf<Float>()
        fun addRing(plane: Int) {
            for (i in 0 until segs) {
                val a0 = (2.0 * PI * i / segs).toFloat()
                val a1 = (2.0 * PI * ((i + 1) % segs) / segs).toFloat()
                val (p0, p1) = when (plane) {
                    0 -> Vec3(cos(a0) * r, sin(a0) * r, 0f) to Vec3(cos(a1) * r, sin(a1) * r, 0f)
                    1 -> Vec3(cos(a0) * r, 0f, sin(a0) * r) to Vec3(cos(a1) * r, 0f, sin(a1) * r)
                    else -> Vec3(0f, cos(a0) * r, sin(a0) * r) to Vec3(0f, cos(a1) * r, sin(a1) * r)
                }
                val q0 = center + p0
                val q1 = center + p1
                verts.add(q0.x); verts.add(q0.y); verts.add(q0.z); verts.add(0.98f); verts.add(0.58f); verts.add(0.24f); verts.add(0.92f)
                verts.add(q1.x); verts.add(q1.y); verts.add(q1.z); verts.add(0.98f); verts.add(0.58f); verts.add(0.24f); verts.add(0.92f)
            }
        }
        addRing(0); addRing(1); addRing(2)
        val arr = verts.toFloatArray()
        val buf = ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer().apply { put(arr); flip() }

        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(lMvp, 1, false, viewProj.m, 0)
        GLES20.glLineWidth(2.5f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(lPos)
        GLES20.glVertexAttribPointer(lPos, 3, GLES20.GL_FLOAT, false, 7 * 4, buf)
        buf.position(3)
        GLES20.glEnableVertexAttribArray(lColor)
        GLES20.glVertexAttribPointer(lColor, 4, GLES20.GL_FLOAT, false, 7 * 4, buf)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, arr.size / 7)
    }

    private fun weightHeatmapColor(w: Float): FloatArray {
        return when {
            w <= 0.001f -> floatArrayOf(0.16f, 0.21f, 0.30f)
            w < 0.25f -> {
                val t = w / 0.25f
                floatArrayOf(0.16f + 0.06f * t, 0.21f + 0.45f * t, 0.30f + 0.65f * t)
            }
            w < 0.5f -> {
                val t = (w - 0.25f) / 0.25f
                floatArrayOf(0.22f * (1f - t) + 0.20f * t, 0.66f + 0.20f * t, 0.95f * (1f - t) + 0.50f * t)
            }
            w < 0.75f -> {
                val t = (w - 0.5f) / 0.25f
                floatArrayOf(0.20f + 0.76f * t, 0.86f - 0.20f * t, 0.50f * (1f - t) + 0.12f * t)
            }
            else -> {
                val t = (w - 0.75f) / 0.25f
                floatArrayOf(0.96f, 0.66f * (1f - t) + 0.22f * t, 0.12f + 0.10f * t)
            }
        }
    }

    private fun renderSkeleton(
        doc: GlbDocument,
        worlds: Array<Mat4>,
        viewProj: Mat4,
        cfg: ViewportConfig,
        cameraEye: Vec3
    ) {
        val baseJointRadius = (modelRadius * 0.024f * cfg.jointScale.coerceIn(0.20f, 1.80f)).coerceIn(0.004f, 0.28f)
        val jointAlpha = cfg.jointAlpha.coerceIn(0.10f, 1.0f)
        val boneAlpha = (jointAlpha * 0.92f).coerceIn(0.10f, 1.0f)

        // 1. Draw bones (parent joint -> child joint)
        GLES20.glUseProgram(litProgram)
        GLES20.glUniform3f(uLightDir, 0.4f, 0.9f, 0.5f)
        GLES20.glUniform1f(uAmbient, 0.55f)
        GLES20.glUniform1i(uUnlit, 0)
        GLES20.glUniform1i(uHasTexture, 0)
        GLES20.glDisableVertexAttribArray(aTexCoord)
        GLES20.glVertexAttrib2f(aTexCoord, 0f, 0f)

        val transparentPass = jointAlpha < 0.99f
        if (transparentPass) {
            GLES20.glDepthMask(false)
        }
        GLES20.glUniform1f(uAlpha, boneAlpha)

        for (node in doc.nodes) {
            if (!node.isJoint) continue
            val pIdx = node.parentIndex
            if (pIdx !in doc.nodes.indices || !doc.nodes[pIdx].isJoint) continue

            val startPos = worlds[pIdx].extractTranslation()
            val endPos = worlds[node.index].extractTranslation()
            val diff = endPos - startPos
            val len = diff.length()
            if (len < 1e-4f) continue

            val dir = diff / len
            val up = Vec3(0f, 1f, 0f)
            val dot = up.dot(dir).coerceIn(-1f, 1f)
            val rotQuat = when {
                dot > 0.9999f -> Quat.IDENTITY
                dot < -0.9999f -> Quat.fromAxisAngle(Vec3(1f, 0f, 0f), 180f)
                else -> {
                    val axis = up.cross(dir).normalized()
                    val angleDeg = kotlin.math.acos(dot) * (180f / PI.toFloat())
                    Quat.fromAxisAngle(axis, angleDeg)
                }
            }
            val boneWidth = (len * 0.13f).coerceIn(baseJointRadius * 0.45f, baseJointRadius * 1.4f)
            val model = Mat4.trs(startPos, rotQuat, Vec3(boneWidth, len, boneWidth))
            val mvp = viewProj * model
            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp.m, 0)
            GLES20.glUniformMatrix4fv(uModel, 1, false, model.m, 0)

            val isPrimaryBone = (node.index == selectedNodeIndex || pIdx == selectedNodeIndex)
            val isMultiBone = (node.index in selectedNodeIndices || pIdx in selectedNodeIndices)
            val boneColor = when {
                isPrimaryBone -> floatArrayOf(0.98f, 0.58f, 0.24f) // Warm Amber
                isMultiBone -> floatArrayOf(0.20f, 0.92f, 0.68f)   // Mint Green
                else -> floatArrayOf(0.22f, 0.74f, 0.97f)          // Electric Cyan
            }
            drawColoredMesh(boneVertexBuffer, boneIndexBuffer, boneIndexCount, boneColor)
        }

        // 2. Draw joint pivot spheres (sorted back-to-front when semitransparent)
        GLES20.glUniform1f(uAlpha, jointAlpha)
        val jointNodes = doc.nodes.filter { it.isJoint }.let { list ->
            if (transparentPass) {
                list.sortedByDescending { n -> (worlds[n.index].extractTranslation() - cameraEye).lengthSquared() }
            } else list
        }
        for (node in jointNodes) {
            val pos = worlds[node.index].extractTranslation()
            val isPrimary = node.index == selectedNodeIndex
            val isMulti = !isPrimary && node.index in selectedNodeIndices
            val r = when {
                isPrimary -> baseJointRadius * 1.45f
                isMulti -> baseJointRadius * 1.30f
                else -> baseJointRadius
            }
            val model = Mat4.trs(pos, Quat.IDENTITY, Vec3(r, r, r))
            val mvp = viewProj * model

            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp.m, 0)
            GLES20.glUniformMatrix4fv(uModel, 1, false, model.m, 0)

            val col = when {
                isPrimary -> floatArrayOf(1.0f, 0.60f, 0.20f) // Bright Amber
                isMulti -> floatArrayOf(0.20f, 0.92f, 0.68f)  // Mint Green
                else -> floatArrayOf(0.73f, 0.90f, 0.99f)     // Light Cyan
            }
            drawColoredMesh(sphereVertexBuffer, sphereIndexBuffer, sphereIndexCount, col)
        }

        if (transparentPass) {
            GLES20.glDepthMask(true)
        }
        GLES20.glUniform1f(uAlpha, 1.0f)

        // 3. Draw 3D Pivot Axis Gizmo (RGB XYZ) on selected joint
        if (selectedNodeIndex in doc.nodes.indices) {
            val selWorld = worlds[selectedNodeIndex]
            val origin = selWorld.extractTranslation()
            val (_, rot, _) = selWorld.decomposeTRS()
            val axisLen = max(baseJointRadius * 5.2f, modelRadius * 0.08f)

            val xEnd = origin + rot.rotate(Vec3(axisLen, 0f, 0f))
            val yEnd = origin + rot.rotate(Vec3(0f, axisLen, 0f))
            val zEnd = origin + rot.rotate(Vec3(0f, 0f, axisLen))

            val axisVerts = floatArrayOf(
                origin.x, origin.y, origin.z, 0.96f, 0.26f, 0.26f, 1f,
                xEnd.x, xEnd.y, xEnd.z, 0.96f, 0.26f, 0.26f, 1f,

                origin.x, origin.y, origin.z, 0.22f, 0.85f, 0.42f, 1f,
                yEnd.x, yEnd.y, yEnd.z, 0.22f, 0.85f, 0.42f, 1f,

                origin.x, origin.y, origin.z, 0.28f, 0.56f, 0.98f, 1f,
                zEnd.x, zEnd.y, zEnd.z, 0.28f, 0.56f, 0.98f, 1f
            )
            val ab = ByteBuffer.allocateDirect(axisVerts.size * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            ab.put(axisVerts); ab.flip()

            GLES20.glUseProgram(lineProgram)
            GLES20.glUniformMatrix4fv(lMvp, 1, false, viewProj.m, 0)
            GLES20.glLineWidth(5f)

            ab.position(0)
            GLES20.glEnableVertexAttribArray(lPos)
            GLES20.glVertexAttribPointer(lPos, 3, GLES20.GL_FLOAT, false, 7 * 4, ab)

            ab.position(3)
            GLES20.glEnableVertexAttribArray(lColor)
            GLES20.glVertexAttribPointer(lColor, 4, GLES20.GL_FLOAT, false, 7 * 4, ab)

            GLES20.glDrawArrays(GLES20.GL_LINES, 0, 6)
        }
    }

    private fun drawColoredMesh(vBuf: FloatBuffer, iBuf: ShortBuffer, iCount: Int, rgb: FloatArray) {
        val stride = 6 * 4
        vBuf.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, vBuf)

        vBuf.position(3)
        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, vBuf)

        GLES20.glDisableVertexAttribArray(aColor)
        GLES20.glVertexAttrib3f(aColor, rgb[0], rgb[1], rgb[2])

        iBuf.position(0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, iCount, GLES20.GL_UNSIGNED_SHORT, iBuf)
    }

    private fun drawFloorGrid(viewProj: Mat4) {
        val extent = (modelRadius * 2.2f).coerceIn(1.5f, 40f)
        val y = (document?.boundingBox?.min?.y ?: 0f) - 0.005f
        if (gridVertexBuffer == null || abs(extent - lastGridExtent) > 0.2f || lastGridY.isNaN() || abs(y - lastGridY) > 0.002f) {
            lastGridExtent = extent
            lastGridY = y
            val step = extent / 6f
            val lines = mutableListOf<Float>()
            fun pushVert(px: Float, py: Float, pz: Float, r: Float, g: Float, b: Float, a: Float) {
                lines.add(px); lines.add(py); lines.add(pz)
                lines.add(r); lines.add(g); lines.add(b); lines.add(a)
            }
            for (i in -6..6) {
                val c = i * step
                val isAxis = (i == 0)
                if (isAxis) {
                    pushVert(-extent, y, 0f, 0.85f, 0.28f, 0.28f, 0.55f)
                    pushVert(extent, y, 0f, 0.85f, 0.28f, 0.28f, 0.55f)
                    pushVert(0f, y, -extent, 0.24f, 0.42f, 0.72f, 0.40f)
                    pushVert(0f, y, extent, 0.22f, 0.74f, 0.98f, 0.90f)
                } else {
                    pushVert(-extent, y, c, 0.28f, 0.35f, 0.46f, 0.35f)
                    pushVert(extent, y, c, 0.28f, 0.35f, 0.46f, 0.35f)
                    pushVert(c, y, -extent, 0.28f, 0.35f, 0.46f, 0.35f)
                    pushVert(c, y, extent, 0.28f, 0.35f, 0.46f, 0.35f)
                }
            }
            // Bright cyan/blue "+Z Frente" chevron arrow at +Z edge (Three.js / glTF forward)
            val tipZ = extent + step * 0.55f
            val wingZ = extent - step * 0.35f
            val wingX = step * 0.50f
            pushVert(0f, y, extent, 0.22f, 0.82f, 1.0f, 0.98f)
            pushVert(0f, y, tipZ, 0.22f, 0.82f, 1.0f, 0.98f)
            pushVert(0f, y, tipZ, 0.22f, 0.82f, 1.0f, 0.98f)
            pushVert(-wingX, y, wingZ, 0.22f, 0.82f, 1.0f, 0.98f)
            pushVert(0f, y, tipZ, 0.22f, 0.82f, 1.0f, 0.98f)
            pushVert(wingX, y, wingZ, 0.22f, 0.82f, 1.0f, 0.98f)

            val arr = lines.toFloatArray()
            gridVertexCount = arr.size / 7
            gridVertexBuffer = ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                .asFloatBuffer().apply { put(arr); flip() }
        }

        val buf = gridVertexBuffer ?: return
        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(lMvp, 1, false, viewProj.m, 0)
        GLES20.glLineWidth(1.5f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(lPos)
        GLES20.glVertexAttribPointer(lPos, 3, GLES20.GL_FLOAT, false, 7 * 4, buf)
        buf.position(3)
        GLES20.glEnableVertexAttribArray(lColor)
        GLES20.glVertexAttribPointer(lColor, 4, GLES20.GL_FLOAT, false, 7 * 4, buf)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount)
    }

    private fun buildSphereGeometry() {
        val stacks = 10
        val slices = 14
        val verts = mutableListOf<Float>()
        val idx = mutableListOf<Short>()

        for (i in 0..stacks) {
            val v = i.toFloat() / stacks
            val phi = v * PI.toFloat()
            for (j in 0..slices) {
                val u = j.toFloat() / slices
                val theta = u * 2f * PI.toFloat()
                val x = cos(theta) * sin(phi)
                val y = cos(phi)
                val z = sin(theta) * sin(phi)
                verts.add(x); verts.add(y); verts.add(z)
                verts.add(x); verts.add(y); verts.add(z)
            }
        }
        val ring = slices + 1
        for (i in 0 until stacks) {
            for (j in 0 until slices) {
                val a = (i * ring + j).toShort()
                val b = ((i + 1) * ring + j).toShort()
                val c = ((i + 1) * ring + j + 1).toShort()
                val d = (i * ring + j + 1).toShort()
                idx.add(a); idx.add(b); idx.add(d)
                idx.add(d); idx.add(b); idx.add(c)
            }
        }
        sphereIndexCount = idx.size
        sphereVertexBuffer = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer().apply { put(verts.toFloatArray()); flip() }
        sphereIndexBuffer = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer().apply { put(idx.toShortArray()); flip() }
    }

    private fun buildBoneGeometry() {
        // Tapered octahedron from y=0 to y=1
        val midY = 0.22f
        val pts = arrayOf(
            Vec3(0f, 0f, 0f),     // 0 bottom
            Vec3(0.5f, midY, 0.5f),   // 1
            Vec3(-0.5f, midY, 0.5f),  // 2
            Vec3(-0.5f, midY, -0.5f), // 3
            Vec3(0.5f, midY, -0.5f),  // 4
            Vec3(0f, 1f, 0f)      // 5 tip
        )
        val tris = arrayOf(
            intArrayOf(0, 2, 1), intArrayOf(0, 3, 2), intArrayOf(0, 4, 3), intArrayOf(0, 1, 4),
            intArrayOf(5, 1, 2), intArrayOf(5, 2, 3), intArrayOf(5, 3, 4), intArrayOf(5, 4, 1)
        )
        val verts = mutableListOf<Float>()
        val idx = mutableListOf<Short>()
        var c = 0
        for (t in tris) {
            val p0 = pts[t[0]]; val p1 = pts[t[1]]; val p2 = pts[t[2]]
            val n = (p1 - p0).cross(p2 - p0).normalized()
            for (p in arrayOf(p0, p1, p2)) {
                verts.add(p.x); verts.add(p.y); verts.add(p.z)
                verts.add(n.x); verts.add(n.y); verts.add(n.z)
                idx.add(c.toShort())
                c++
            }
        }
        boneIndexCount = idx.size
        boneVertexBuffer = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer().apply { put(verts.toFloatArray()); flip() }
        boneIndexBuffer = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer().apply { put(idx.toShortArray()); flip() }
    }

    private fun createProgram(vertSrc: String, fragSrc: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertSrc)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vShader)
        GLES20.glAttachShader(prog, fShader)
        GLES20.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val LIT_VERT_SHADER = """
            uniform mat4 uMvpMatrix;
            uniform mat4 uModelMatrix;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            attribute vec3 aColor;
            attribute vec2 aTexCoord;
            varying vec3 vNormal;
            varying vec3 vColor;
            varying vec2 vTexCoord;
            void main() {
                vNormal = normalize(mat3(uModelMatrix) * aNormal);
                vColor = aColor;
                vTexCoord = aTexCoord;
                gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            }
        """

        private const val LIT_FRAG_SHADER = """
            precision mediump float;
            uniform vec3 uLightDir;
            uniform float uAmbient;
            uniform int uUnlit;
            uniform int uHasTexture;
            uniform sampler2D uBaseColorTex;
            uniform float uAlpha;
            varying vec3 vNormal;
            varying vec3 vColor;
            varying vec2 vTexCoord;
            void main() {
                if (uUnlit == 1) {
                    gl_FragColor = vec4(vColor, uAlpha);
                    return;
                }
                vec3 baseCol = vColor;
                if (uHasTexture == 1) {
                    baseCol *= texture2D(uBaseColorTex, vTexCoord).rgb;
                }
                vec3 n = normalize(vNormal);
                vec3 l1 = normalize(uLightDir);
                vec3 l2 = normalize(vec3(-0.6, 0.3, -0.7));
                float diff1 = max(dot(n, l1), 0.0);
                float diff2 = max(dot(n, l2), 0.0) * 0.35;
                float hemi = 0.5 + 0.5 * n.y;
                vec3 lit = baseCol * (uAmbient * (0.7 + 0.3 * hemi) + diff1 * 0.72 + diff2);
                gl_FragColor = vec4(clamp(lit, 0.0, 1.0), uAlpha);
            }
        """

        private const val LINE_VERT_SHADER = """
            uniform mat4 uMvpMatrix;
            attribute vec3 aPosition;
            attribute vec4 aColor;
            varying vec4 vColor;
            void main() {
                vColor = aColor;
                gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            }
        """

        private const val LINE_FRAG_SHADER = """
            precision mediump float;
            varying vec4 vColor;
            void main() {
                gl_FragColor = vColor;
            }
        """
    }
}
