package com.example

import com.example.glb.BoundingBox
import com.example.glb.BrushAction
import com.example.glb.GltfMesh
import com.example.glb.GltfNode
import com.example.glb.GltfPrimitive
import com.example.glb.GltfSkin
import com.example.glb.MeshSimplifier
import com.example.glb.ModelTransformEngine
import com.example.glb.SkeletonTemplateEngine
import com.example.glb.SkeletonTemplateType
import com.example.glb.TemplateAnimationBuilder
import com.example.glb.WeightPaintEngine
import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Ray3D
import com.example.math.Vec3
import com.example.math.rayPointDistance
import com.example.math.rayTriangleIntersect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlbPipelineTest {

    @Test
    fun eulerQuaternionRoundTrip() {
        val original = Vec3(25f, -40f, 15f)
        val q = Quat.fromEulerDeg(original.x, original.y, original.z)
        val roundTrip = q.toEulerDeg()
        assertEquals(original.x, roundTrip.x, 0.1f)
        assertEquals(original.y, roundTrip.y, 0.1f)
        assertEquals(original.z, roundTrip.z, 0.1f)
    }

    @Test
    fun matrixInverseAndDecompose() {
        val t = Vec3(1.2f, -0.5f, 3.4f)
        val r = Quat.fromEulerDeg(18f, 52f, -12f)
        val s = Vec3(1f, 1f, 1f)
        val m = Mat4.trs(t, r, s)
        val inv = m.inverted()
        val prod = m * inv
        assertEquals(1f, prod.m[0], 1e-4f)
        assertEquals(1f, prod.m[5], 1e-4f)
        assertEquals(1f, prod.m[10], 1e-4f)
        assertEquals(1f, prod.m[15], 1e-4f)

        val (dt, dr, ds) = m.decomposeTRS()
        assertEquals(t.x, dt.x, 1e-4f)
        assertEquals(t.y, dt.y, 1e-4f)
        assertEquals(t.z, dt.z, 1e-4f)
        assertEquals(s.x, ds.x, 1e-4f)
        val v = Vec3(0.3f, 1.1f, -0.7f)
        val v1 = r.rotate(v)
        val v2 = dr.rotate(v)
        assertEquals(v1.x, v2.x, 1e-3f)
        assertEquals(v1.y, v2.y, 1e-3f)
        assertEquals(v1.z, v2.z, 1e-3f)
    }

    @Test
    fun pivotBindMatrixKeepsRestVertexStationary() {
        val vertexBind = Vec3(0.1f, 1.5f, 0f)
        val newPivotWorld = Mat4.translation(Vec3(0.2f, 1.3f, 0f))
        val newIbm = newPivotWorld.inverted()

        val restSkinned = (newPivotWorld * newIbm).transformPoint(vertexBind)
        assertEquals(vertexBind.x, restSkinned.x, 1e-5f)
        assertEquals(vertexBind.y, restSkinned.y, 1e-5f)
        assertEquals(vertexBind.z, restSkinned.z, 1e-5f)

        val rotatedWorld = Mat4.trs(
            Vec3(0.2f, 1.3f, 0f),
            Quat.fromEulerDeg(0f, 0f, 90f),
            Vec3.ONE
        )
        val posed = (rotatedWorld * newIbm).transformPoint(vertexBind)
        assertEquals(0.0f, posed.x, 1e-4f)
        assertEquals(1.2f, posed.y, 1e-4f)
        assertEquals(0.0f, posed.z, 1e-4f)
    }

    @Test
    fun rayPointDistanceCalculatesClosestApproach() {
        val ray = Ray3D(Vec3(0f, 0f, 5f), Vec3(0f, 0f, -1f))
        val d = rayPointDistance(ray, Vec3(0.3f, 0.4f, 1f))
        assertEquals(0.5f, d, 1e-5f)
    }

    @Test
    fun rayTriangleIntersectHitsAndMissesProperly() {
        val ray = Ray3D(Vec3(0.2f, 0.2f, 3f), Vec3(0f, 0f, -1f))
        val v0 = Vec3(0f, 0f, 0f)
        val v1 = Vec3(1f, 0f, 0f)
        val v2 = Vec3(0f, 1f, 0f)
        val hit = rayTriangleIntersect(ray, v0, v1, v2)
        assertNotNull(hit)
        assertEquals(3.0f, hit!!, 1e-5f)

        val missRay = Ray3D(Vec3(1.5f, 1.5f, 3f), Vec3(0f, 0f, -1f))
        assertNull(rayTriangleIntersect(missRay, v0, v1, v2))
    }

    @Test
    fun vertexWeightBrushAddSubtractAndSetFullNormalizeToOne() {
        val jts = intArrayOf(0, 1, 2, 0)
        val wts = floatArrayOf(0.8f, 0.2f, 0.0f, 0.0f)

        // Paint slot 3 onto vertex: should replace a 0-weight slot and preserve sum == 1.0
        WeightPaintEngine.applyVertexWeight(jts, wts, 0, targetSlot = 3, fallbackSlot = 1, factor = 0.5f, action = BrushAction.ADD)
        assertEquals(1.0f, wts.sum(), 1e-4f)
        val slot3Pos = jts.indexOfFirst { it == 3 }
        assertEquals(0.5f, wts[slot3Pos], 1e-4f)

        // Subtract partial weight from slot 3
        WeightPaintEngine.applyVertexWeight(jts, wts, 0, targetSlot = 3, fallbackSlot = 1, factor = 0.5f, action = BrushAction.SUBTRACT)
        assertEquals(1.0f, wts.sum(), 1e-4f)
        assertEquals(0.25f, wts[slot3Pos], 1e-4f)

        // Lock 100% onto slot 3
        WeightPaintEngine.applyVertexWeight(jts, wts, 0, targetSlot = 3, fallbackSlot = 1, factor = 1.0f, action = BrushAction.SET_FULL)
        assertEquals(3, jts[0])
        assertEquals(1.0f, wts[0], 1e-5f)
        assertEquals(1.0f, wts.sum(), 1e-5f)
    }

    @Test
    fun reflectionConjugationPreservesPositiveScaleAndBindPose() {
        val mirrorZ = Mat4(
            floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, -1f, 0f,
                0f, 0f, 0f, 1f
            )
        )
        val local = Mat4.trs(Vec3(0.2f, 1.1f, 0.3f), Quat.fromEulerDeg(25f, 15f, -10f), Vec3.ONE)
        val conjugated = mirrorZ * local * mirrorZ
        val (t, r, s) = conjugated.decomposeTRS()
        assertEquals(0.2f, t.x, 1e-4f)
        assertEquals(1.1f, t.y, 1e-4f)
        assertEquals(-0.3f, t.z, 1e-4f)
        assertEquals(1.0f, s.x, 1e-4f)
        assertEquals(1.0f, s.y, 1e-4f)
        assertEquals(1.0f, s.z, 1e-4f)

        val pt = Vec3(0.5f, 0.8f, 0.4f)
        val expected = mirrorZ.transformPoint(local.transformPoint(pt))
        val actual = Mat4.trs(t, r, s).transformPoint(mirrorZ.transformPoint(pt))
        assertEquals(expected.x, actual.x, 1e-4f)
        assertEquals(expected.y, actual.y, 1e-4f)
        assertEquals(expected.z, actual.z, 1e-4f)
    }

    @Test
    fun meshSimplificationReducesGeometryWhilePreservingUvsAndWeights() {
        val n = 20
        val vCount = (n + 1) * (n + 1)
        val pos = FloatArray(vCount * 3)
        val nrm = FloatArray(vCount * 3)
        val uv = FloatArray(vCount * 2)
        val jts = IntArray(vCount * 4)
        val wts = FloatArray(vCount * 4)
        var ptr = 0
        for (y in 0..n) {
            for (x in 0..n) {
                val u = x.toFloat() / n
                val v = y.toFloat() / n
                pos[ptr * 3] = u
                pos[ptr * 3 + 1] = v
                pos[ptr * 3 + 2] = 0.05f * kotlin.math.sin(u * 6f)
                nrm[ptr * 3 + 2] = 1f
                uv[ptr * 2] = u
                uv[ptr * 2 + 1] = v
                jts[ptr * 4] = 0
                jts[ptr * 4 + 1] = 1
                wts[ptr * 4] = 1f - v
                wts[ptr * 4 + 1] = v
                ptr++
            }
        }
        val idx = IntArray(n * n * 6)
        var k = 0
        for (y in 0 until n) {
            for (x in 0 until n) {
                val a = y * (n + 1) + x
                val b = a + 1
                val c = a + n + 1
                val d = c + 1
                idx[k++] = a; idx[k++] = b; idx[k++] = c
                idx[k++] = b; idx[k++] = d; idx[k++] = c
            }
        }
        val prim = GltfPrimitive(
            meshIndex = 0,
            primitiveIndex = 0,
            positions = pos,
            normals = nrm,
            colors = null,
            texCoords = uv,
            joints = jts,
            weights = wts,
            indices = idx,
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            baseColorTextureIndex = 0,
            doubleSided = false,
            metallic = 0f,
            roughness = 0.6f,
            vertexCount = vCount
        )

        val changed = MeshSimplifier.simplifyPrimitive(prim, 0.25f)
        assertTrue(changed)
        assertTrue("Vertices should drop from $vCount, got ${prim.vertexCount}", prim.vertexCount < vCount)
        assertTrue("Triangles should drop from 800, got ${prim.indices.size / 3}", prim.indices.size / 3 < 400)
        assertNotNull(prim.texCoords)
        assertNotNull(prim.joints)
        assertNotNull(prim.weights)
        for (v in 0 until prim.vertexCount) {
            val wSum = prim.weights!![v * 4] + prim.weights!![v * 4 + 1] + prim.weights!![v * 4 + 2] + prim.weights!![v * 4 + 3]
            assertEquals(1.0f, wSum, 1e-4f)
            val uVal = prim.texCoords!![v * 2]
            val vVal = prim.texCoords!![v * 2 + 1]
            assertTrue(uVal in -0.01f..1.01f && vVal in -0.01f..1.01f)
        }
    }

    @Test
    fun meshSimplificationKeepsUvSeamsWatertightWithZeroCracks() {
        // 12x12 curved mesh split into two disjoint UV charts along x=0.5 (u<=0.40 left, u>=0.60 right)
        val rows = 12
        val halfCols = 6
        val pos = ArrayList<Float>()
        val nrm = ArrayList<Float>()
        val uv = ArrayList<Float>()
        val idx = ArrayList<Int>()

        fun addVert(x: Float, y: Float, z: Float, u: Float, v: Float): Int {
            val id = pos.size / 3
            pos.add(x); pos.add(y); pos.add(z)
            nrm.add(0f); nrm.add(0f); nrm.add(1f)
            uv.add(u); uv.add(v)
            return id
        }

        val leftGrid = Array(rows + 1) { y ->
            IntArray(halfCols + 1) { x ->
                val xf = x.toFloat() / (halfCols * 2)
                val yf = y.toFloat() / rows
                val zf = 0.08f * kotlin.math.sin(xf * 6f) + 0.04f * kotlin.math.cos(yf * 5f)
                addVert(xf, yf, zf, 0.05f + 0.35f * (x.toFloat() / halfCols), yf)
            }
        }
        val rightGrid = Array(rows + 1) { y ->
            IntArray(halfCols + 1) { x ->
                val xf = (x + halfCols).toFloat() / (halfCols * 2)
                val yf = y.toFloat() / rows
                val zf = 0.08f * kotlin.math.sin(xf * 6f) + 0.04f * kotlin.math.cos(yf * 5f)
                addVert(xf, yf, zf, 0.60f + 0.35f * (x.toFloat() / halfCols), yf)
            }
        }
        for (grid in arrayOf(leftGrid, rightGrid)) {
            for (y in 0 until rows) {
                for (x in 0 until halfCols) {
                    val a = grid[y][x]; val b = grid[y][x + 1]
                    val c = grid[y + 1][x]; val d = grid[y + 1][x + 1]
                    idx.add(a); idx.add(b); idx.add(c)
                    idx.add(b); idx.add(d); idx.add(c)
                }
            }
        }

        val prim = GltfPrimitive(
            meshIndex = 0,
            primitiveIndex = 0,
            positions = pos.toFloatArray(),
            normals = nrm.toFloatArray(),
            colors = null,
            texCoords = uv.toFloatArray(),
            joints = null,
            weights = null,
            indices = idx.toIntArray(),
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            baseColorTextureIndex = 0,
            doubleSided = false,
            metallic = 0f,
            roughness = 0.6f,
            vertexCount = pos.size / 3
        )

        val changed = MeshSimplifier.simplifyPrimitive(prim, 0.30f)
        assertTrue(changed)
        assertTrue("Expected significant reduction from 288 tris, got ${prim.indices.size / 3}", prim.indices.size / 3 < 150)

        // Every interior spatial edge (including across the UV seam at x=0.5) must have degree == 2 (zero cracks)
        fun ptKey(v: Int): String {
            val p3 = v * 3
            return "${kotlin.math.round(prim.positions[p3] * 10000)},${kotlin.math.round(prim.positions[p3 + 1] * 10000)},${kotlin.math.round(prim.positions[p3 + 2] * 10000)}"
        }
        val edgeCounts = HashMap<String, Int>()
        val edgeMidX = HashMap<String, Float>()
        val edgeMidY = HashMap<String, Float>()
        val outUv = prim.texCoords!!
        var i = 0
        while (i + 2 < prim.indices.size) {
            val vs = intArrayOf(prim.indices[i], prim.indices[i + 1], prim.indices[i + 2])
            // Ensure no triangle bridges across the disjoint UV chart gap (0.40 .. 0.60)
            val us = vs.map { outUv[it * 2] }
            assertTrue("Triangle spans disjoint UV charts: $us", (us.max() - us.min()) < 0.25f)

            for (e in 0..2) {
                val va = vs[e]; val vb = vs[(e + 1) % 3]
                val ka = ptKey(va); val kb = ptKey(vb)
                val eKey = if (ka < kb) "$ka|$kb" else "$kb|$ka"
                edgeCounts[eKey] = (edgeCounts[eKey] ?: 0) + 1
                edgeMidX[eKey] = 0.5f * (prim.positions[va * 3] + prim.positions[vb * 3])
                edgeMidY[eKey] = 0.5f * (prim.positions[va * 3 + 1] + prim.positions[vb * 3 + 1])
            }
            i += 3
        }
        var openInteriorEdges = 0
        for ((eKey, cnt) in edgeCounts) {
            val mx = edgeMidX[eKey]!!
            val my = edgeMidY[eKey]!!
            val onOuterBorder = mx < 0.001f || mx > 0.999f || my < 0.001f || my > 0.999f
            if (!onOuterBorder && cnt != 2) openInteriorEdges++
        }
        assertEquals("Mesh must stay 100% watertight across UV seam (zero cracks)", 0, openInteriorEdges)
    }

    @Test
    fun skeletonTemplatesFitModelBoundingBoxProportionallyAndBindNormalizedWeights() {
        val box = BoundingBox(Vec3(8f, 2f, -4f), Vec3(12f, 8f, 0f)) // width=4, height=6, depth=4, center=(10, 5, -2)

        val hum = SkeletonTemplateEngine.fitTemplateJoints(SkeletonTemplateType.HUMANOID, box)
        assertEquals(17, hum.size)
        assertTrue(hum.all { j ->
            j.worldPos.x in box.min.x..box.max.x &&
                j.worldPos.y in box.min.y..box.max.y &&
                j.worldPos.z in box.min.z..box.max.z
        })

        val plush = SkeletonTemplateEngine.fitTemplateJoints(SkeletonTemplateType.PLUSH_BEAR, box)
        assertEquals(14, plush.size)
        val snout = plush.first { it.name == "Hocico" }
        val head = plush.first { it.name == "Cabeza" }
        assertTrue("Plush snout should protrude forward (+Z) from head", snout.worldPos.z > head.worldPos.z)
        assertTrue("Plush joints fit inside model bounds", plush.all { j ->
            j.worldPos.x in box.min.x..box.max.x &&
                j.worldPos.y in box.min.y..box.max.y &&
                j.worldPos.z in box.min.z..box.max.z
        })

        // Horizontal arm along X axis adapts automatically
        val horizBox = BoundingBox(Vec3(0f, 0f, 0f), Vec3(5f, 1f, 1f))
        val horizArm = SkeletonTemplateEngine.fitTemplateJoints(SkeletonTemplateType.ARM, horizBox)
        assertEquals(7, horizArm.size)
        assertTrue("Horizontal X arm spans across X", horizArm.last().worldPos.x > horizArm.first().worldPos.x + 2.5f)

        // Segment-aware weight assignment normalizes weights to 1.0 and binds snout vertex strongly to Hocico
        val snoutIdx = plush.indexOfFirst { it.name == "Hocico" }
        val footIdx = plush.indexOfFirst { it.name == "Pata_Izq" }
        val testPrim = GltfPrimitive(
            meshIndex = 0,
            primitiveIndex = 0,
            positions = floatArrayOf(
                snout.worldPos.x, snout.worldPos.y, snout.worldPos.z,
                plush[footIdx].worldPos.x, plush[footIdx].worldPos.y, plush[footIdx].worldPos.z
            ),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 1f, 0f),
            colors = null,
            texCoords = null,
            joints = null,
            weights = null,
            indices = intArrayOf(0, 1, 0),
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            baseColorTextureIndex = -1,
            doubleSided = false,
            metallic = 0f,
            roughness = 0.6f,
            vertexCount = 2
        )
        SkeletonTemplateEngine.assignTemplateWeights(listOf(GltfMesh(0, "Plush", mutableListOf(testPrim))), plush, box)
        val w = testPrim.weights!!
        val j = testPrim.joints!!
        assertEquals(1f, w[0] + w[1] + w[2] + w[3], 1e-4f)
        assertEquals(1f, w[4] + w[5] + w[6] + w[7], 1e-4f)
        assertEquals(snoutIdx, j[0])
        assertEquals(footIdx, j[4])
    }

    @Test
    fun deduplicatePrimitiveVerticesWeldsIdenticalVerticesWithoutDroppingTriangles() {
        // Two triangles forming a quad, initially stored with 6 unshared vertices (2 duplicate seam vertices)
        val pos = floatArrayOf(
            0f, 0f, 0f,
            1f, 0f, 0f,
            0f, 1f, 0f,
            1f, 0f, 0f, // duplicate of 1
            1f, 1f, 0f,
            0f, 1f, 0f  // duplicate of 2
        )
        val nrm = FloatArray(18) { i -> if (i % 3 == 2) 1f else 0f }
        val uv = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 0f,
            1f, 1f,
            0f, 1f
        )
        val col = FloatArray(18) { 0.8f }
        val jts = IntArray(24) { 0 }
        val wts = FloatArray(24) { i -> if (i % 4 == 0) 1f else 0f }
        val idx = intArrayOf(0, 1, 2, 3, 4, 5)

        val prim = GltfPrimitive(
            meshIndex = 0,
            primitiveIndex = 0,
            positions = pos,
            normals = nrm,
            colors = col,
            texCoords = uv,
            joints = jts,
            weights = wts,
            indices = idx,
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            baseColorTextureIndex = -1,
            doubleSided = false,
            metallic = 0f,
            roughness = 0.5f,
            vertexCount = 6
        )

        val changed = MeshSimplifier.deduplicatePrimitiveVertices(prim)
        assertTrue(changed)
        assertEquals(4, prim.vertexCount)
        assertEquals(6, prim.indices.size)
        assertNotNull(prim.colors)
        assertNotNull(prim.texCoords)
        assertEquals(1.0f, prim.weights!![0] + prim.weights!![1] + prim.weights!![2] + prim.weights!![3], 1e-4f)
    }

    @Test
    fun simplifyPrimitivePreservesVertexColorsAndNormalizedWeights() {
        val n = 10
        val vCount = (n + 1) * (n + 1)
        val pos = FloatArray(vCount * 3)
        val nrm = FloatArray(vCount * 3)
        val col = FloatArray(vCount * 3)
        val jts = IntArray(vCount * 4)
        val wts = FloatArray(vCount * 4)
        var p = 0
        for (y in 0..n) {
            for (x in 0..n) {
                val u = x.toFloat() / n
                val v = y.toFloat() / n
                pos[p * 3] = u
                pos[p * 3 + 1] = v
                pos[p * 3 + 2] = 0.04f * kotlin.math.cos(v * 5f)
                nrm[p * 3 + 2] = 1f
                col[p * 3] = u
                col[p * 3 + 1] = v
                col[p * 3 + 2] = 0.5f
                jts[p * 4] = 0
                jts[p * 4 + 1] = 1
                wts[p * 4] = 0.7f
                wts[p * 4 + 1] = 0.3f
                p++
            }
        }
        val idx = IntArray(n * n * 6)
        var k = 0
        for (y in 0 until n) {
            for (x in 0 until n) {
                val a = y * (n + 1) + x
                val b = a + 1
                val c = a + n + 1
                val d = c + 1
                idx[k++] = a; idx[k++] = b; idx[k++] = c
                idx[k++] = b; idx[k++] = d; idx[k++] = c
            }
        }
        val prim = GltfPrimitive(
            meshIndex = 0,
            primitiveIndex = 0,
            positions = pos,
            normals = nrm,
            colors = col,
            texCoords = null,
            joints = jts,
            weights = wts,
            indices = idx,
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            baseColorTextureIndex = -1,
            doubleSided = false,
            metallic = 0f,
            roughness = 0.6f,
            vertexCount = vCount
        )

        assertTrue(MeshSimplifier.simplifyPrimitive(prim, 0.5f))
        assertNotNull(prim.colors)
        assertEquals(prim.vertexCount * 3, prim.colors!!.size)
        for (v in 0 until prim.vertexCount) {
            val wSum = prim.weights!![v * 4] + prim.weights!![v * 4 + 1] + prim.weights!![v * 4 + 2] + prim.weights!![v * 4 + 3]
            assertEquals(1.0f, wSum, 1e-4f)
        }
    }

    @Test
    fun vertexWeightBrushFromZeroAndSubtractSoleBoneNeverInjectsFallback() {
        val jts = intArrayOf(0, 0, 0, 0)
        val wts = floatArrayOf(0f, 0f, 0f, 0f)

        // Painting slot 2 onto an unweighted (0%) vertex gives partial weight ONLY to slot 2
        WeightPaintEngine.applyVertexWeight(jts, wts, 0, targetSlot = 2, fallbackSlot = 1, factor = 0.5f, action = BrushAction.ADD)
        assertEquals(0.5f, wts.sum(), 1e-4f)
        for (k in 0..3) {
            if (wts[k] > 1e-5f) {
                assertEquals(2, jts[k])
                assertEquals(0.5f, wts[k], 1e-4f)
            }
        }

        // Subtracting from sole bound bone reduces toward 0 without creating fallback weight on slot 1
        WeightPaintEngine.applyVertexWeight(jts, wts, 0, targetSlot = 2, fallbackSlot = 1, factor = 0.8f, action = BrushAction.SUBTRACT)
        assertEquals(0.1f, wts.sum(), 1e-4f)
        for (k in 0..3) {
            if (wts[k] > 1e-5f) {
                assertEquals(2, jts[k])
            }
        }
    }

    @Test
    fun skeletonTemplatesGenerateAllSixAnimationsAndPunchMovesForward() {
        val box = BoundingBox(Vec3(-0.4f, 0f, -0.3f), Vec3(0.4f, 1.8f, 0.3f))
        val expectedNames = listOf("Caminata", "Correr", "Baile", "Golpear", "Patada", "Salto")

        for (type in SkeletonTemplateType.entries) {
            val fitted = SkeletonTemplateEngine.fitTemplateJoints(type, box)
            val nodes = mutableListOf<GltfNode>()
            for (i in fitted.indices) {
                val fj = fitted[i]
                val parentPos = if (fj.parentLocalIndex >= 0) fitted[fj.parentLocalIndex].worldPos else Vec3.ZERO
                val localPos = fj.worldPos - parentPos
                nodes.add(
                    GltfNode(
                        index = i,
                        name = fj.name,
                        parentIndex = fj.parentLocalIndex,
                        translation = localPos,
                        rotation = Quat.IDENTITY,
                        scale = Vec3.ONE,
                        isJoint = true,
                        restTranslation = localPos,
                        restRotation = Quat.IDENTITY,
                        restScale = Vec3.ONE
                    )
                )
            }

            val anims = TemplateAnimationBuilder.buildAnimationsForNodes(type, nodes, 0, box)
            assertEquals(expectedNames, anims.map { it.name })

            for (anim in anims) {
                assertTrue("${type.name} ${anim.name} duration > 0.5", anim.duration > 0.5f)
                assertTrue("${type.name} ${anim.name} has >= 4 channels", anim.channels.size >= 4)
                for (ch in anim.channels) {
                    assertTrue(ch.targetNode in nodes.indices)
                    assertTrue(ch.times.size >= 3)
                    if (ch.path == "rotation") {
                        for (k in ch.times.indices) {
                            val o = k * 4
                            val q = Quat(ch.values[o], ch.values[o + 1], ch.values[o + 2], ch.values[o + 3])
                            val norm = kotlin.math.sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
                            assertEquals(1.0f, norm, 1e-3f)
                        }
                    } else {
                        for (v in ch.values) {
                            assertTrue(v.isFinite())
                        }
                    }
                }
            }

            // Verify peak right-hand punch moves Mano_Der strongly forward (+Z) relative to rest pose
            if (type == SkeletonTemplateType.HUMANOID) {
                val punch = anims.first { it.name == "Golpear" }
                val handIdx = nodes.indexOfFirst { it.name == "Mano_Der" }

                fun worldZ(idx: Int): Float {
                    fun worldMat(nIdx: Int): Mat4 {
                        val n = nodes[nIdx]
                        val local = Mat4.trs(n.translation, n.rotation, n.scale)
                        return if (n.parentIndex >= 0) worldMat(n.parentIndex) * local else local
                    }
                    return worldMat(idx).extractTranslation().z
                }

                val restZ = worldZ(handIdx)
                for (ch in punch.channels) {
                    val n = nodes[ch.targetNode]
                    if (ch.path == "translation") {
                        n.translation = Vec3(ch.values[2 * 3], ch.values[2 * 3 + 1], ch.values[2 * 3 + 2])
                    } else if (ch.path == "rotation") {
                        n.rotation = Quat(ch.values[2 * 4], ch.values[2 * 4 + 1], ch.values[2 * 4 + 2], ch.values[2 * 4 + 3])
                    }
                }
                val punchZ = worldZ(handIdx)
                assertTrue("Right hand should punch forward (+Z): restZ=$restZ punchZ=$punchZ", punchZ > restZ + 0.15f)
            }
        }
    }

    @Test
    fun scaleSceneDataResizesGeometryJointsIbmAndAnimationsKeepingFloorAnchored() {
        val origBox = BoundingBox(Vec3(-0.4f, 0.5f, -0.3f), Vec3(0.4f, 2.3f, 0.3f))
        val fitted = SkeletonTemplateEngine.fitTemplateJoints(SkeletonTemplateType.HUMANOID, origBox)
        val nodes = mutableListOf<GltfNode>()
        for (i in fitted.indices) {
            val fj = fitted[i]
            val parentPos = if (fj.parentLocalIndex >= 0) fitted[fj.parentLocalIndex].worldPos else Vec3.ZERO
            val localPos = fj.worldPos - parentPos
            nodes.add(
                GltfNode(
                    index = i,
                    name = fj.name,
                    parentIndex = fj.parentLocalIndex,
                    translation = localPos,
                    rotation = Quat.IDENTITY,
                    scale = Vec3.ONE,
                    isJoint = true,
                    restTranslation = localPos,
                    restRotation = Quat.IDENTITY,
                    restScale = Vec3.ONE
                )
            )
        }
        for (i in fitted.indices) {
            val p = fitted[i].parentLocalIndex
            if (p >= 0) nodes[p].children.add(i)
        }

        val meshNodeIdx = nodes.size
        nodes.add(
            GltfNode(
                index = meshNodeIdx,
                name = "BodyMesh",
                parentIndex = -1,
                meshIndex = 0,
                skinIndex = 0,
                isJoint = false
            )
        )

        val pos = floatArrayOf(
            -0.4f, 0.5f, -0.3f,
            0.4f, 0.5f, -0.3f,
            0.0f, 2.3f, 0.3f
        )
        val nrm = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val jts = IntArray(12) { 0 }
        val wts = FloatArray(12) { i -> if (i % 4 == 0) 1f else 0f }
        val prim = GltfPrimitive(
            meshIndex = 0,
            primitiveIndex = 0,
            positions = pos,
            normals = nrm,
            colors = null,
            texCoords = null,
            joints = jts,
            weights = wts,
            indices = intArrayOf(0, 1, 2),
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            baseColorTextureIndex = -1,
            doubleSided = false,
            metallic = 0f,
            roughness = 0.5f,
            vertexCount = 3
        )
        val meshes = listOf(GltfMesh(0, "Body", mutableListOf(prim)))

        fun worldMat(idx: Int): Mat4 {
            val n = nodes[idx]
            val local = n.localMatrix()
            return if (n.parentIndex >= 0) worldMat(n.parentIndex) * local else local
        }

        val skin = GltfSkin(
            index = 0,
            name = "HumSkin",
            skeletonNodeIndex = 0,
            joints = fitted.indices.toMutableList(),
            inverseBindMatrices = fitted.indices.map { worldMat(it).inverted() }.toMutableList()
        )
        val anims = TemplateAnimationBuilder.buildAnimationsForNodes(SkeletonTemplateType.HUMANOID, nodes, 0, origBox)
        val jumpCh = anims.first { it.name == "Salto" }.channels.first { it.targetNode == 0 && it.path == "translation" }
        var origMinY = Float.POSITIVE_INFINITY
        var origMaxY = Float.NEGATIVE_INFINITY
        for (i in 1 until jumpCh.values.size step 3) {
            origMinY = minOf(origMinY, jumpCh.values[i])
            origMaxY = maxOf(origMaxY, jumpCh.values[i])
        }
        val origJumpSpan = origMaxY - origMinY

        val scaledBox = ModelTransformEngine.scaleSceneData(
            nodes = nodes,
            skins = listOf(skin),
            meshes = meshes,
            animations = anims,
            sceneRoots = listOf(0, meshNodeIdx),
            boundingBox = origBox,
            scaleFactor = 2.5f
        )

        assertEquals(origBox.size.x * 2.5f, scaledBox.size.x, 1e-3f)
        assertEquals(origBox.size.y * 2.5f, scaledBox.size.y, 1e-3f)
        assertEquals(origBox.size.z * 2.5f, scaledBox.size.z, 1e-3f)
        assertEquals(origBox.min.y, scaledBox.min.y, 1e-3f)

        val headIdx = nodes.indexOfFirst { it.name == "Cabeza" }
        val headSkinMat = worldMat(headIdx) * skin.inverseBindMatrices[headIdx]
        assertEquals(1f, headSkinMat.m[0], 1e-3f)
        assertEquals(1f, headSkinMat.m[5], 1e-3f)
        assertEquals(1f, headSkinMat.m[10], 1e-3f)
        assertEquals(0f, headSkinMat.extractTranslation().length(), 1e-3f)

        var newMinY = Float.POSITIVE_INFINITY
        var newMaxY = Float.NEGATIVE_INFINITY
        for (i in 1 until jumpCh.values.size step 3) {
            newMinY = minOf(newMinY, jumpCh.values[i])
            newMaxY = maxOf(newMaxY, jumpCh.values[i])
        }
        assertEquals(origJumpSpan * 2.5f, newMaxY - newMinY, 1e-3f)

        val shrunkBox = ModelTransformEngine.scaleSceneData(
            nodes = nodes,
            skins = listOf(skin),
            meshes = meshes,
            animations = anims,
            sceneRoots = listOf(0, meshNodeIdx),
            boundingBox = scaledBox,
            scaleFactor = 0.4f
        )
        assertEquals(origBox.size.y, shrunkBox.size.y, 1e-3f)
        assertEquals(origBox.min.y, shrunkBox.min.y, 1e-3f)
    }
}
