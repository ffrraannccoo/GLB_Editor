package com.example.ui

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.glb.BrushAction
import com.example.glb.DemoGlbGenerator
import com.example.glb.DocumentSnapshot
import com.example.glb.GlbDocument
import com.example.glb.GlbExporter
import com.example.glb.GlbParser
import com.example.glb.GltfNode
import com.example.glb.GltfSkin
import com.example.glb.MeshSimplifier
import com.example.glb.ModelTransformEngine
import com.example.glb.SampleModel
import com.example.glb.SkeletonTemplateEngine
import com.example.glb.SkeletonTemplateType
import com.example.glb.WeightPaintEngine
import com.example.math.Mat4
import com.example.math.Quat
import com.example.math.Vec3
import com.example.render.ViewportConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.exp
import kotlin.math.max

enum class EditMode(val label: String) {
    ROTATE_POSE("Rotar Pose"),
    MOVE_POSE("Mover Pose"),
    EDIT_PIVOT("Editar Pivote"),
    PAINT_WEIGHTS("Pintar Pesos")
}

enum class StudioTab(val label: String) {
    JOINT("Articulación"),
    SKELETON("Esqueleto"),
    MODEL("Modelo")
}

data class JointInspectorInfo(
    val nodeIndex: Int,
    val name: String,
    val parentName: String?,
    val childCount: Int,
    val localTranslation: Vec3,
    val worldPosition: Vec3,
    val eulerDeg: Vec3,
    val scale: Vec3,
    val isSkinJoint: Boolean,
    val skinSlotIndex: Int
)

data class StudioUiState(
    val document: GlbDocument? = null,
    val isLoading: Boolean = false,
    val loadingMessage: String = "Procesando GLB...",
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val selectedNodeIndex: Int = -1,
    val selectedNodeIndices: Set<Int> = emptySet(),
    val multiSelectMode: Boolean = false,
    val selectedJointInfo: JointInspectorInfo? = null,
    val editMode: EditMode = EditMode.ROTATE_POSE,
    val activeTab: StudioTab = StudioTab.JOINT,
    val viewportConfig: ViewportConfig = ViewportConfig(),
    val revision: Long = 0L,
    val cameraResetSignal: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isPlayingAnimation: Boolean = false,
    val activeAnimationIndex: Int = 0,
    val hasUnsavedChanges: Boolean = false,
    val brushAction: BrushAction = BrushAction.ADD,
    val brushRadiusRatio: Float = 0.22f,
    val brushStrength: Float = 0.75f
) {
    val brushRadiusWorld: Float
        get() = ((document?.boundingBox?.radius ?: 1f) * brushRadiusRatio).coerceAtLeast(0.03f)
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<DocumentSnapshot>()
    private val redoStack = ArrayDeque<DocumentSnapshot>()
    private var dragSnapshotPending: DocumentSnapshot? = null
    private var animJob: Job? = null

    init {
        loadSampleModel(SampleModel.HUMANOID)
    }

    fun loadSampleModel(sample: SampleModel) {
        stopAnimation()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val doc = withContext(Dispatchers.Default) {
                    val bytes = DemoGlbGenerator.generateSampleBytes(sample)
                    GlbParser.parse(bytes, sample.fileName)
                }
                setLoadedDocument(doc, status = "Cargado: ${sample.displayName}")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Error al generar modelo")
                }
            }
        }
    }

    fun openGlbFromUri(uri: Uri) {
        stopAnimation()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val resolver = getApplication<Application>().contentResolver
                val fileName = resolveFileName(resolver, uri) ?: "modelo.glb"
                val bytes = withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado.")
                }
                val doc = withContext(Dispatchers.Default) {
                    GlbParser.parse(bytes, fileName)
                }
                setLoadedDocument(doc, status = "Abierto: $fileName")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "No se pudo leer el archivo GLB."
                    )
                }
            }
        }
    }

    fun exportGlbToUri(uri: Uri) {
        val doc = _uiState.value.document ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val bytes = withContext(Dispatchers.Default) {
                    GlbExporter.exportToBytes(doc)
                }
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: throw IllegalStateException("No se pudo escribir el archivo destino.")
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasUnsavedChanges = false,
                        statusMessage = "GLB exportado correctamente (${formatBytes(bytes.size)})"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Error al exportar GLB")
                }
            }
        }
    }

    suspend fun createShareFile(): File? {
        val doc = _uiState.value.document ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = GlbExporter.exportToBytes(doc)
            val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
            val cleanName = doc.sourceName.substringBeforeLast(".").ifBlank { "modelo_editado" }
            val outFile = File(dir, "${cleanName}_rigcraft.glb")
            outFile.writeBytes(bytes)
            outFile
        }
    }

    fun exportWebAppZipToUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val app = getApplication<Application>()
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.use { os ->
                        java.util.zip.ZipOutputStream(os).use { zos ->
                            fun addAssetDir(assetPath: String, zipPrefix: String) {
                                val children = app.assets.list(assetPath) ?: return
                                for (child in children) {
                                    val fullAsset = "$assetPath/$child"
                                    val fullZip = if (zipPrefix.isEmpty()) child else "$zipPrefix/$child"
                                    val grandChildren = app.assets.list(fullAsset)
                                    if (!grandChildren.isNullOrEmpty()) {
                                        addAssetDir(fullAsset, fullZip)
                                    } else {
                                        zos.putNextEntry(java.util.zip.ZipEntry(fullZip))
                                        app.assets.open(fullAsset).use { it.copyTo(zos) }
                                        zos.closeEntry()
                                    }
                                }
                            }
                            addAssetDir("web", "RigCraft3D-Web")
                        }
                    } ?: throw IllegalStateException("No se pudo crear el archivo ZIP.")
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "Sitio Web PWA (PC) exportado en ZIP"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Error al exportar sitio web")
                }
            }
        }
    }

    private fun setLoadedDocument(doc: GlbDocument, status: String) {
        undoStack.clear()
        redoStack.clear()
        val firstJoint = doc.skins.firstOrNull()?.joints?.firstOrNull()
            ?: doc.nodes.firstOrNull { it.isJoint }?.index
            ?: doc.nodes.firstOrNull()?.index
            ?: -1

        val worlds = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                document = doc,
                isLoading = false,
                loadingMessage = "Procesando GLB...",
                errorMessage = null,
                statusMessage = status,
                selectedNodeIndex = firstJoint,
                selectedNodeIndices = if (firstJoint >= 0) setOf(firstJoint) else emptySet(),
                multiSelectMode = false,
                selectedJointInfo = buildInspectorInfo(doc, firstJoint, worlds),
                activeAnimationIndex = 0,
                isPlayingAnimation = false,
                revision = it.revision + 1,
                cameraResetSignal = it.cameraResetSignal + 1,
                canUndo = false,
                canRedo = false,
                hasUnsavedChanges = false
            )
        }
    }

    fun selectJoint(nodeIndex: Int) {
        val state = _uiState.value
        val doc = state.document ?: return
        if (nodeIndex !in doc.nodes.indices) return
        val worlds = doc.computeWorldMatrices()
        if (state.multiSelectMode && state.editMode != EditMode.PAINT_WEIGHTS) {
            val nextSet = state.selectedNodeIndices.toMutableSet()
            var nextPrimary = nodeIndex
            if (nextSet.contains(nodeIndex)) {
                if (nextSet.size > 1) {
                    nextSet.remove(nodeIndex)
                    if (state.selectedNodeIndex == nodeIndex) {
                        nextPrimary = nextSet.first()
                    } else {
                        nextPrimary = state.selectedNodeIndex.takeIf { it in nextSet } ?: nextSet.first()
                    }
                }
            } else {
                nextSet.add(nodeIndex)
                nextPrimary = nodeIndex
            }
            _uiState.update {
                it.copy(
                    selectedNodeIndex = nextPrimary,
                    selectedNodeIndices = nextSet,
                    selectedJointInfo = buildInspectorInfo(doc, nextPrimary, worlds)
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    selectedNodeIndex = nodeIndex,
                    selectedNodeIndices = setOf(nodeIndex),
                    selectedJointInfo = buildInspectorInfo(doc, nodeIndex, worlds)
                )
            }
        }
    }

    fun toggleMultiSelectMode() {
        _uiState.update { s ->
            val nextMode = !s.multiSelectMode
            val nextSet = if (nextMode) {
                if (s.selectedNodeIndices.isNotEmpty()) s.selectedNodeIndices
                else if (s.selectedNodeIndex >= 0) setOf(s.selectedNodeIndex) else emptySet()
            } else {
                if (s.selectedNodeIndex >= 0) setOf(s.selectedNodeIndex) else emptySet()
            }
            s.copy(multiSelectMode = nextMode, selectedNodeIndices = nextSet)
        }
    }

    fun selectWholeSkeleton() {
        val doc = _uiState.value.document ?: return
        val allJoints = doc.nodes.filter { it.isJoint }.map { it.index }.toSet()
        if (allJoints.isEmpty()) return
        val primary = allJoints.firstOrNull { doc.nodes[it].parentIndex !in allJoints } ?: allJoints.first()
        val worlds = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                multiSelectMode = allJoints.size > 1,
                selectedNodeIndex = primary,
                selectedNodeIndices = allJoints,
                selectedJointInfo = buildInspectorInfo(doc, primary, worlds),
                statusMessage = "Esqueleto completo seleccionado (${allJoints.size} huesos)"
            )
        }
    }

    fun selectJointBranch(rootNodeIndex: Int = _uiState.value.selectedNodeIndex) {
        val doc = _uiState.value.document ?: return
        if (rootNodeIndex !in doc.nodes.indices) return
        val branch = linkedSetOf<Int>()
        fun dfs(idx: Int) {
            if (idx !in doc.nodes.indices || !branch.add(idx)) return
            doc.nodes[idx].children.forEach { dfs(it) }
        }
        dfs(rootNodeIndex)
        val worlds = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                multiSelectMode = branch.size > 1,
                selectedNodeIndex = rootNodeIndex,
                selectedNodeIndices = branch,
                selectedJointInfo = buildInspectorInfo(doc, rootNodeIndex, worlds),
                statusMessage = "Rama seleccionada (${branch.size} nodos)"
            )
        }
    }

    fun clearMultiSelection() {
        val doc = _uiState.value.document ?: return
        val primary = _uiState.value.selectedNodeIndex
        val nextSet = if (primary in doc.nodes.indices) setOf(primary) else emptySet()
        _uiState.update {
            it.copy(multiSelectMode = false, selectedNodeIndices = nextSet)
        }
    }

    fun setEditMode(mode: EditMode) {
        _uiState.update { state ->
            val cfg = if (mode == EditMode.PAINT_WEIGHTS && !state.viewportConfig.weightHeatmap) {
                state.viewportConfig.copy(weightHeatmap = true)
            } else state.viewportConfig
            state.copy(editMode = mode, viewportConfig = cfg)
        }
    }

    fun setBrushAction(action: BrushAction) {
        _uiState.update { it.copy(brushAction = action) }
    }

    fun setBrushRadiusRatio(ratio: Float) {
        _uiState.update { it.copy(brushRadiusRatio = ratio.coerceIn(0.05f, 0.70f)) }
    }

    fun setBrushStrength(strength: Float) {
        _uiState.update { it.copy(brushStrength = strength.coerceIn(0.1f, 1.0f)) }
    }

    fun paintAtWorldPoint(worldPoint: Vec3) {
        val state = _uiState.value
        val doc = state.document ?: return
        val idx = state.selectedNodeIndex
        if (idx !in doc.nodes.indices) return
        val count = WeightPaintEngine.paintWeightsInSphere(
            doc = doc,
            targetNodeIndex = idx,
            centerWorld = worldPoint,
            radiusWorld = state.brushRadiusWorld,
            strength = state.brushStrength,
            action = state.brushAction,
            rigid = state.brushAction == BrushAction.SET_FULL
        )
        if (count > 0) {
            refreshAfterDocEdit(doc)
        }
    }

    fun applySphereWeightAtPivot(rigid: Boolean) {
        val state = _uiState.value
        val doc = state.document ?: return
        val targets = effectiveSelectedSet(state, doc)
        if (targets.isEmpty() || doc.skins.isEmpty()) return
        pushUndoSnapshot(doc)
        val worlds = doc.computeWorldMatrices()
        var totalCount = 0
        for (idx in targets) {
            val pivotPos = worlds[idx].extractTranslation()
            totalCount += WeightPaintEngine.paintWeightsInSphere(
                doc = doc,
                targetNodeIndex = idx,
                centerWorld = pivotPos,
                radiusWorld = state.brushRadiusWorld,
                strength = if (rigid) 1f else state.brushStrength,
                action = if (rigid) BrushAction.SET_FULL else state.brushAction,
                rigid = rigid
            )
        }
        refreshAfterDocEdit(
            doc,
            status = if (totalCount > 0) "Pesos aplicados a $totalCount vértices" else "Ningún vértice dentro del radio"
        )
    }

    fun recomputeAllAutoWeights() {
        val doc = _uiState.value.document ?: return
        if (doc.skins.isEmpty()) return
        pushUndoSnapshot(doc)
        val count = WeightPaintEngine.recomputeAllAutoWeights(doc)
        refreshAfterDocEdit(doc, status = "Pesos recalculados automáticamente ($count vértices)")
    }

    fun clearSelectedNodeWeights() {
        val state = _uiState.value
        val doc = state.document ?: return
        val idx = state.selectedNodeIndex
        if (idx !in doc.nodes.indices || doc.skins.isEmpty()) return
        pushUndoSnapshot(doc)
        val count = WeightPaintEngine.clearNodeWeights(doc, idx)
        val name = doc.nodes[idx].name
        if (count > 0) {
            refreshAfterDocEdit(doc, status = "Peso blanqueado en \"$name\" ($count vértices)")
        } else {
            if (undoStack.isNotEmpty()) undoStack.removeLast()
            _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), statusMessage = "\"$name\" no tenía peso asignado") }
        }
    }

    fun clearAllSkeletonWeights() {
        val doc = _uiState.value.document ?: return
        if (doc.skins.isEmpty()) return
        pushUndoSnapshot(doc)
        val count = WeightPaintEngine.clearAllWeights(doc)
        if (count > 0) {
            refreshAfterDocEdit(doc, status = "Todos los pesos eliminados (0%) • Listo para pintar desde cero")
        } else {
            if (undoStack.isNotEmpty()) undoStack.removeLast()
        }
    }

    fun selectAdjacentJoint(delta: Int) {
        val state = _uiState.value
        val doc = state.document ?: return
        val joints = doc.nodes.filter { it.isJoint }
        if (joints.isEmpty()) return
        val curPos = joints.indexOfFirst { it.index == state.selectedNodeIndex }
        val nextPos = if (curPos < 0) 0 else Math.floorMod(curPos + delta, joints.size)
        selectJoint(joints[nextPos].index)
    }

    fun setActiveTab(tab: StudioTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleXRay() = updateConfig { it.copy(xRaySkeleton = !it.xRaySkeleton) }
    fun toggleWireframe() = updateConfig { it.copy(wireframe = !it.wireframe) }
    fun toggleWeightHeatmap() = updateConfig { it.copy(weightHeatmap = !it.weightHeatmap) }
    fun toggleGrid() = updateConfig { it.copy(showGrid = !it.showGrid) }
    fun toggleSkeleton() = updateConfig { it.copy(showSkeleton = !it.showSkeleton) }
    fun toggleMesh() = updateConfig { it.copy(showMesh = !it.showMesh) }
    fun setJointScale(scale: Float) = updateConfig { it.copy(jointScale = scale.coerceIn(0.25f, 1.60f)) }
    fun setJointAlpha(alpha: Float) = updateConfig { it.copy(jointAlpha = alpha.coerceIn(0.15f, 1.00f)) }

    fun resetCamera() {
        _uiState.update { it.copy(cameraResetSignal = it.cameraResetSignal + 1) }
    }

    private fun updateConfig(transform: (ViewportConfig) -> ViewportConfig) {
        _uiState.update { it.copy(viewportConfig = transform(it.viewportConfig)) }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    private fun pushUndoSnapshot(
        doc: GlbDocument,
        includeGeometry: Boolean = doc.geometryModified || doc.texturesModified
    ) {
        if (undoStack.size >= 40) undoStack.removeFirst()
        undoStack.addLast(doc.snapshotState(includeGeometry = includeGeometry))
        redoStack.clear()
    }

    fun beginContinuousEdit() {
        val doc = _uiState.value.document ?: return
        if (dragSnapshotPending == null) {
            dragSnapshotPending = doc.snapshotState()
        }
    }

    fun endContinuousEdit() {
        val snap = dragSnapshotPending ?: return
        dragSnapshotPending = null
        if (undoStack.size >= 40) undoStack.removeFirst()
        undoStack.addLast(snap)
        redoStack.clear()
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = false) }
    }

    private fun effectiveSelectedSet(state: StudioUiState, doc: GlbDocument): Set<Int> {
        val valid = state.selectedNodeIndices.filterTo(linkedSetOf()) { it in doc.nodes.indices }
        if (valid.isNotEmpty()) return valid
        return if (state.selectedNodeIndex in doc.nodes.indices) setOf(state.selectedNodeIndex) else emptySet()
    }

    private fun topMostSelectedNodes(doc: GlbDocument, selected: Set<Int>): List<Int> {
        return selected.filter { idx ->
            val pIdx = doc.nodes[idx].parentIndex
            pIdx !in selected
        }
    }

    fun updateJointRotationEuler(pitchDeg: Float, yawDeg: Float, rollDeg: Float, recordUndo: Boolean = false) {
        val state = _uiState.value
        val doc = state.document ?: return
        val idx = state.selectedNodeIndex
        if (idx !in doc.nodes.indices) return
        if (recordUndo) pushUndoSnapshot(doc)

        val selected = effectiveSelectedSet(state, doc)
        val newPrimaryRot = Quat.fromEulerDeg(pitchDeg, yawDeg, rollDeg)
        if (selected.size <= 1) {
            doc.nodes[idx].rotation = newPrimaryRot
        } else {
            val worlds = doc.computeWorldMatrices()
            val pIdx = doc.nodes[idx].parentIndex
            val pWorldRot = if (pIdx in worlds.indices) worlds[pIdx].decomposeTRS().second else Quat.IDENTITY
            val oldWorldRot = pWorldRot * doc.nodes[idx].rotation
            val newWorldRot = pWorldRot * newPrimaryRot
            val deltaWorld = (newWorldRot * oldWorldRot.conjugate()).normalized()
            for (topIdx in topMostSelectedNodes(doc, selected)) {
                val top = doc.nodes[topIdx]
                val topParentRot = if (top.parentIndex in worlds.indices) worlds[top.parentIndex].decomposeTRS().second else Quat.IDENTITY
                val localDelta = topParentRot.conjugate() * deltaWorld * topParentRot
                top.rotation = (localDelta * top.rotation).normalized()
            }
        }
        refreshAfterDocEdit(doc)
    }

    fun updateJointTranslation(x: Float, y: Float, z: Float, recordUndo: Boolean = false) {
        val state = _uiState.value
        val doc = state.document ?: return
        val idx = state.selectedNodeIndex
        if (idx !in doc.nodes.indices) return
        if (recordUndo) pushUndoSnapshot(doc)

        val newPos = Vec3(x, y, z)
        val selected = effectiveSelectedSet(state, doc)
        if (selected.size <= 1) {
            if (state.editMode == EditMode.EDIT_PIVOT) {
                applyPivotEdit(doc, idx, newPos)
            } else {
                doc.nodes[idx].translation = newPos
            }
        } else {
            val worlds = doc.computeWorldMatrices()
            val primary = doc.nodes[idx]
            val pRot = if (primary.parentIndex in worlds.indices) worlds[primary.parentIndex].decomposeTRS().second else Quat.IDENTITY
            val worldDelta = pRot.rotate(newPos - primary.translation)
            if (state.editMode == EditMode.EDIT_PIVOT) {
                applyMultiPivotShift(doc, selected, worldDelta)
            } else {
                for (topIdx in topMostSelectedNodes(doc, selected)) {
                    val top = doc.nodes[topIdx]
                    val topParentRot = if (top.parentIndex in worlds.indices) worlds[top.parentIndex].decomposeTRS().second else Quat.IDENTITY
                    top.translation = top.translation + topParentRot.conjugate().rotate(worldDelta)
                }
            }
        }
        refreshAfterDocEdit(doc)
    }

    fun updateJointScale(sx: Float, sy: Float, sz: Float, recordUndo: Boolean = true) {
        val doc = _uiState.value.document ?: return
        val idx = _uiState.value.selectedNodeIndex
        if (idx !in doc.nodes.indices) return
        if (recordUndo) pushUndoSnapshot(doc)

        doc.nodes[idx].scale = Vec3(sx.coerceIn(0.05f, 5f), sy.coerceIn(0.05f, 5f), sz.coerceIn(0.05f, 5f))
        refreshAfterDocEdit(doc)
    }

    fun applyDirectViewportDrag(worldDelta: Vec3, screenDx: Float, screenDy: Float) {
        val state = _uiState.value
        val doc = state.document ?: return
        val selected = effectiveSelectedSet(state, doc)
        if (selected.isEmpty()) return

        when (state.editMode) {
            EditMode.ROTATE_POSE -> {
                val deltaQuat = Quat.fromEulerDeg(screenDy * 0.45f, screenDx * 0.45f, 0f)
                val targets = if (selected.size <= 1) selected.toList() else topMostSelectedNodes(doc, selected)
                for (tIdx in targets) {
                    val node = doc.nodes[tIdx]
                    node.rotation = (node.rotation * deltaQuat).normalized()
                }
            }
            EditMode.MOVE_POSE -> {
                val worlds = doc.computeWorldMatrices()
                val targets = if (selected.size <= 1) selected.toList() else topMostSelectedNodes(doc, selected)
                for (tIdx in targets) {
                    val node = doc.nodes[tIdx]
                    val parentWorld = if (node.parentIndex in worlds.indices) worlds[node.parentIndex] else Mat4.IDENTITY
                    val (_, parentRot, _) = parentWorld.decomposeTRS()
                    val localDelta = parentRot.conjugate().rotate(worldDelta)
                    node.translation = node.translation + localDelta
                }
            }
            EditMode.EDIT_PIVOT -> {
                if (selected.size <= 1) {
                    val idx = selected.first()
                    val node = doc.nodes[idx]
                    val parentWorld = if (node.parentIndex in doc.nodes.indices) {
                        doc.computeWorldMatrices()[node.parentIndex]
                    } else Mat4.IDENTITY
                    val (_, parentRot, _) = parentWorld.decomposeTRS()
                    val localDelta = parentRot.conjugate().rotate(worldDelta)
                    applyPivotEdit(doc, idx, node.translation + localDelta)
                } else {
                    applyMultiPivotShift(doc, selected, worldDelta)
                }
            }
            EditMode.PAINT_WEIGHTS -> Unit
        }
        refreshAfterDocEdit(doc)
    }

    /**
     * Moves a joint's articulation pivot in bind space without moving child joints or mesh vertices,
     * updating child local offsets and skin inverseBindMatrices so rotations pivot around the new point.
     */
    private fun applyPivotEdit(doc: GlbDocument, nodeIdx: Int, newLocalTranslation: Vec3) {
        val worldsBefore = doc.computeWorldMatrices()
        val node = doc.nodes[nodeIdx]
        node.translation = newLocalTranslation
        node.restTranslation = newLocalTranslation

        val parentWorld = if (node.parentIndex in doc.nodes.indices) {
            worldsBefore[node.parentIndex]
        } else Mat4.IDENTITY
        val newNodeWorld = parentWorld * node.localMatrix()
        val newNodeWorldInv = newNodeWorld.inverted()

        // Keep direct children stationary in world space by compensating their local TRS
        for (childIdx in node.children) {
            if (childIdx !in doc.nodes.indices) continue
            val child = doc.nodes[childIdx]
            val childLocal = newNodeWorldInv * worldsBefore[childIdx]
            val (ct, cr, cs) = childLocal.decomposeTRS()
            child.translation = ct
            child.rotation = cr
            child.scale = cs
            child.restTranslation = ct
            child.restRotation = cr
            child.restScale = cs
        }

        val worldsAfter = doc.computeWorldMatrices()
        for (skin in doc.skins) {
            for ((slot, jNode) in skin.joints.withIndex()) {
                if (jNode == nodeIdx || jNode in node.children) {
                    if (slot < skin.inverseBindMatrices.size && jNode in worldsAfter.indices) {
                        skin.inverseBindMatrices[slot] = worldsAfter[jNode].inverted()
                    }
                }
            }
        }
    }

    /**
     * Shifts all joints in [selectedSet] together in bind space (without deforming the mesh),
     * keeping unselected child joints anchored and updating inverseBindMatrices for all moved joints.
     */
    private fun applyMultiPivotShift(doc: GlbDocument, selectedSet: Set<Int>, worldDelta: Vec3) {
        val worldsBefore = doc.computeWorldMatrices()
        val topMost = topMostSelectedNodes(doc, selectedSet)

        for (topIdx in topMost) {
            val node = doc.nodes[topIdx]
            val pRot = if (node.parentIndex in worldsBefore.indices) {
                worldsBefore[node.parentIndex].decomposeTRS().second
            } else Quat.IDENTITY
            val localDelta = pRot.conjugate().rotate(worldDelta)
            node.translation = node.translation + localDelta
            node.restTranslation = node.translation
        }

        // Compute intermediate world matrices after moving top-most nodes to compensate unselected direct children
        val worldsMid = doc.computeWorldMatrices()
        for (selIdx in selectedSet) {
            val selParentWorldInv = worldsMid[selIdx].inverted()
            for (childIdx in doc.nodes[selIdx].children) {
                if (childIdx in selectedSet || childIdx !in doc.nodes.indices) continue
                val child = doc.nodes[childIdx]
                val childLocal = selParentWorldInv * worldsBefore[childIdx]
                val (ct, cr, cs) = childLocal.decomposeTRS()
                child.translation = ct; child.rotation = cr; child.scale = cs
                child.restTranslation = ct; child.restRotation = cr; child.restScale = cs
            }
        }

        val worldsAfter = doc.computeWorldMatrices()
        fun hasSelectedAncestor(nIdx: Int): Boolean {
            var cur = nIdx
            var steps = 0
            while (cur in doc.nodes.indices && steps++ < doc.nodes.size) {
                if (cur in selectedSet) return true
                cur = doc.nodes[cur].parentIndex
            }
            return false
        }
        for (skin in doc.skins) {
            for ((slot, jNode) in skin.joints.withIndex()) {
                if (slot < skin.inverseBindMatrices.size && jNode in worldsAfter.indices && hasSelectedAncestor(jNode)) {
                    skin.inverseBindMatrices[slot] = worldsAfter[jNode].inverted()
                }
            }
        }
    }

    fun renameJoint(nodeIndex: Int, newName: String) {
        val doc = _uiState.value.document ?: return
        val clean = newName.trim()
        if (clean.isEmpty() || nodeIndex !in doc.nodes.indices) return
        pushUndoSnapshot(doc)
        doc.nodes[nodeIndex].name = clean
        refreshAfterDocEdit(doc, status = "Renombrado a \"$clean\"")
    }

    fun defaultChildJointName(parentNodeIndex: Int, docOverride: GlbDocument? = null): String {
        val doc = docOverride ?: _uiState.value.document ?: return "Hueso_Hijo"
        val parentName = doc.nodes.getOrNull(parentNodeIndex)?.name?.trim()?.ifBlank { "Hueso" } ?: "Hueso"
        val existing = doc.nodes.mapTo(HashSet()) { it.name.trim() }
        val base = "${parentName}_Hijo"
        if (base !in existing) return base
        var k = 2
        while ("${base}_$k" in existing) k++
        return "${base}_$k"
    }

    fun addChildJoint(parentNodeIndex: Int, name: String) {
        val doc = _uiState.value.document ?: return
        if (parentNodeIndex !in doc.nodes.indices) return
        val cleanName = name.trim().ifBlank { defaultChildJointName(parentNodeIndex, doc) }
        pushUndoSnapshot(doc)

        val offsetY = (doc.boundingBox.radius * 0.22f).coerceIn(0.08f, 0.5f)
        val newIdx = doc.nodes.size
        val newNode = GltfNode(
            index = newIdx,
            name = cleanName,
            parentIndex = parentNodeIndex,
            translation = Vec3(0f, offsetY, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3.ONE,
            isJoint = true,
            restTranslation = Vec3(0f, offsetY, 0f)
        )
        doc.nodes.add(newNode)
        doc.nodes[parentNodeIndex].children.add(newIdx)

        val worlds = doc.computeWorldMatrices()
        val skin = doc.skins.firstOrNull()
        if (skin != null) {
            skin.joints.add(newIdx)
            skin.inverseBindMatrices.add(worlds[newIdx].inverted())
        }

        val worldsUpdated = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                selectedNodeIndex = newIdx,
                selectedNodeIndices = setOf(newIdx),
                multiSelectMode = false,
                selectedJointInfo = buildInspectorInfo(doc, newIdx, worldsUpdated),
                revision = it.revision + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
                hasUnsavedChanges = true,
                statusMessage = "Añadida articulación \"$cleanName\""
            )
        }
    }

    fun deleteJoint(nodeIndex: Int) {
        val doc = _uiState.value.document ?: return
        if (nodeIndex !in doc.nodes.indices) return
        val node = doc.nodes[nodeIndex]
        if (!node.isJoint) return

        // Avoid deleting the sole root joint when there are children or skin relies on it
        val skin = doc.skins.firstOrNull()
        val totalJoints = doc.nodes.count { it.isJoint }
        if (totalJoints <= 1) {
            _uiState.update { it.copy(errorMessage = "Debe permanecer al menos una articulación en el esqueleto.") }
            return
        }

        pushUndoSnapshot(doc)
        val worlds = doc.computeWorldMatrices()
        val parentIdx = node.parentIndex

        // Reparent children to deleted node's parent (or scene root)
        val newParentWorldInv = if (parentIdx in doc.nodes.indices) worlds[parentIdx].inverted() else Mat4.IDENTITY
        for (childIdx in node.children.toList()) {
            if (childIdx !in doc.nodes.indices) continue
            val child = doc.nodes[childIdx]
            val localMat = newParentWorldInv * worlds[childIdx]
            val (ct, cr, cs) = localMat.decomposeTRS()
            child.translation = ct; child.rotation = cr; child.scale = cs
            child.restTranslation = ct; child.restRotation = cr; child.restScale = cs
            child.parentIndex = parentIdx
            if (parentIdx in doc.nodes.indices) {
                doc.nodes[parentIdx].children.add(childIdx)
            } else if (!doc.sceneRoots.contains(childIdx)) {
                doc.sceneRoots.add(childIdx)
            }
        }
        node.children.clear()

        if (parentIdx in doc.nodes.indices) {
            doc.nodes[parentIdx].children.remove(nodeIndex)
        }
        doc.sceneRoots.remove(nodeIndex)
        node.isJoint = false

        // Safely remap vertex skin weights referencing this joint slot to parent joint slot
        if (skin != null) {
            val deletedSlot = skin.joints.indexOf(nodeIndex)
            if (deletedSlot >= 0) {
                val fallbackSlot = if (parentIdx >= 0) skin.joints.indexOf(parentIdx).coerceAtLeast(0) else 0
                for (mesh in doc.meshes) {
                    for (prim in mesh.primitives) {
                        val jts = prim.joints ?: continue
                        for (k in jts.indices) {
                            val slot = jts[k]
                            if (slot == deletedSlot) {
                                jts[k] = if (fallbackSlot > deletedSlot) fallbackSlot - 1 else fallbackSlot
                            } else if (slot > deletedSlot) {
                                jts[k] = slot - 1
                            }
                        }
                    }
                }
                skin.joints.removeAt(deletedSlot)
                if (deletedSlot < skin.inverseBindMatrices.size) {
                    skin.inverseBindMatrices.removeAt(deletedSlot)
                }
                if (skin.skeletonNodeIndex == nodeIndex) {
                    skin.skeletonNodeIndex = skin.joints.firstOrNull() ?: -1
                }
            }
        }

        val nextSelection = when {
            parentIdx in doc.nodes.indices -> parentIdx
            else -> doc.nodes.firstOrNull { it.isJoint }?.index ?: -1
        }
        val worldsAfter = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                selectedNodeIndex = nextSelection,
                selectedNodeIndices = if (nextSelection >= 0) setOf(nextSelection) else emptySet(),
                multiSelectMode = false,
                selectedJointInfo = buildInspectorInfo(doc, nextSelection, worldsAfter),
                revision = it.revision + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
                hasUnsavedChanges = true,
                statusMessage = "Articulación eliminada"
            )
        }
    }

    /**
     * Inserts a bounding-box-fitted skeleton template (Humanoide, Brazo, Oso gordo de peluche)
     * onto the loaded GLB model, replacing any prior rig cleanly with full Undo support.
     */
    fun insertSkeletonTemplate(type: SkeletonTemplateType) {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        val firstJoint = SkeletonTemplateEngine.insertTemplateSkeleton(doc, type)
        if (firstJoint < 0) {
            if (undoStack.isNotEmpty()) undoStack.removeLast()
            _uiState.update { it.copy(errorMessage = "El modelo no tiene mallas para asociar el esqueleto.") }
            return
        }
        val worldsAfter = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                selectedNodeIndex = firstJoint,
                selectedNodeIndices = if (firstJoint >= 0) setOf(firstJoint) else emptySet(),
                multiSelectMode = false,
                selectedJointInfo = buildInspectorInfo(doc, firstJoint, worldsAfter),
                activeAnimationIndex = 0,
                isPlayingAnimation = false,
                revision = it.revision + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
                hasUnsavedChanges = true,
                statusMessage = "Plantilla \"${type.displayName}\" (${doc.totalJointCount()} huesos, ${doc.animations.size} anims) ajustada al modelo"
            )
        }
    }

    fun createAutoSkeletonForStaticMesh() = insertSkeletonTemplate(SkeletonTemplateType.HUMANOID)

    fun resetSelectedJoint() {
        val state = _uiState.value
        val doc = state.document ?: return
        val targets = effectiveSelectedSet(state, doc)
        if (targets.isEmpty()) return
        pushUndoSnapshot(doc)
        for (idx in targets) {
            val n = doc.nodes[idx]
            n.translation = n.restTranslation
            n.rotation = n.restRotation
            n.scale = n.restScale
        }
        refreshAfterDocEdit(
            doc,
            status = if (targets.size > 1) "${targets.size} articulaciones restauradas" else "Articulación restaurada"
        )
    }

    fun resetAllPose() {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc)
        for (n in doc.nodes) {
            n.translation = n.restTranslation
            n.rotation = n.restRotation
            n.scale = n.restScale
        }
        refreshAfterDocEdit(doc, status = "Pose completa restaurada")
    }

    fun rotateModel180Y() {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.rotateModel180Y(doc)
        refreshAfterDocEdit(doc, status = "Modelo girado 180° (Frente ↔ Dorso)")
    }

    fun rotateModelY(angleDeg: Float) {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.rotateModelY(doc, angleDeg)
        val sign = if (angleDeg >= 0f) "+${angleDeg.toInt()}" else "${angleDeg.toInt()}"
        refreshAfterDocEdit(doc, status = "Modelo girado $sign° en Y")
    }

    fun rotateModelX(angleDeg: Float) {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.rotateModelX(doc, angleDeg)
        val sign = if (angleDeg >= 0f) "+${angleDeg.toInt()}" else "${angleDeg.toInt()}"
        refreshAfterDocEdit(doc, status = "Modelo inclinado $sign° en X")
    }

    fun mirrorModelZ() {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.mirrorModelZ(doc)
        refreshAfterDocEdit(doc, status = "Espejo Frente ↔ Dorso (Z) aplicado")
    }

    fun mirrorModelX() {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.mirrorModelX(doc)
        refreshAfterDocEdit(doc, status = "Espejo Izquierda ↔ Derecha (X) aplicado")
    }

    fun invertModelFaces() {
        val doc = _uiState.value.document ?: return
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.invertFaceWindingAndNormals(doc)
        refreshAfterDocEdit(doc, status = "Caras y normales invertidas")
    }

    fun centerModelOnFloor() {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.centerModelOnFloor(doc)
        refreshAfterDocEdit(doc, status = "Modelo centrado sobre el suelo (Y=0)")
    }

    fun scaleModel(scaleFactor: Float) {
        val doc = _uiState.value.document ?: return
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        val s = scaleFactor.coerceIn(0.01f, 100f)
        if (kotlin.math.abs(s - 1f) < 1e-4f) return
        stopAnimation()
        pushUndoSnapshot(doc, includeGeometry = true)
        ModelTransformEngine.scaleModel(doc, s)
        val h = doc.boundingBox.size.y
        if (s <= 0.35f || s >= 3.0f) {
            resetCamera()
        }
        refreshAfterDocEdit(
            doc,
            status = String.format(java.util.Locale.US, "Modelo escalado ×%.2f (alto: %.2f m)", s, h)
        )
    }

    fun simplifyModel(
        targetRatio: Float,
        maxTextureSize: Int = 0,
        convertOpaqueToJpeg: Boolean = false,
        quantizeAttributes: Boolean = false,
        stripRedundantColors: Boolean = false,
        deduplicateVertices: Boolean = false
    ) {
        val doc = _uiState.value.document ?: return
        stopAnimation()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    loadingMessage = "Simplificando malla y optimizando GLB...",
                    errorMessage = null
                )
            }
            try {
                val snap = withContext(Dispatchers.Default) {
                    doc.snapshotState(includeGeometry = true)
                }
                val result = withContext(Dispatchers.Default) {
                    MeshSimplifier.simplifyDocument(
                        doc = doc,
                        targetRatio = targetRatio,
                        maxTextureSize = maxTextureSize,
                        convertOpaqueToJpeg = convertOpaqueToJpeg,
                        quantizeAttributes = quantizeAttributes,
                        stripRedundantColors = stripRedundantColors,
                        deduplicateVertices = deduplicateVertices
                    )
                }
                val changed = result.afterTriangles < result.beforeTriangles ||
                    result.afterVertices < result.beforeVertices ||
                    result.texturesResized > 0 ||
                    result.colorsStripped > 0 ||
                    result.quantizedApplied
                if (changed) {
                    if (undoStack.size >= 40) undoStack.removeFirst()
                    undoStack.addLast(snap)
                    redoStack.clear()
                    val pct = if (result.beforeTriangles > 0) {
                        ((1f - result.afterTriangles.toFloat() / result.beforeTriangles.toFloat()) * 100f)
                            .toInt().coerceIn(0, 99)
                    } else 0
                    val extras = buildList {
                        if (result.texturesResized > 0) add("${result.texturesResized} tex")
                        if (result.quantizedApplied) add("cuantizado 8/16b")
                        if (result.colorsStripped > 0) add("sin COLOR_0")
                    }.joinToString(" • ")
                    val extraSuffix = if (extras.isNotEmpty()) " • $extras" else ""
                    val worlds = doc.computeWorldMatrices()
                    val sel = _uiState.value.selectedNodeIndex
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadingMessage = "Procesando GLB...",
                            selectedJointInfo = buildInspectorInfo(doc, sel, worlds),
                            revision = it.revision + 1,
                            canUndo = undoStack.isNotEmpty(),
                            canRedo = false,
                            hasUnsavedChanges = true,
                            statusMessage = if (pct > 0) {
                                "Simplificado (−$pct%): ${result.beforeTriangles} → ${result.afterTriangles} triángulos$extraSuffix"
                            } else {
                                "GLB optimizado: ${result.beforeVertices} → ${result.afterVertices} vértices$extraSuffix"
                            }
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadingMessage = "Procesando GLB...",
                            statusMessage = "El modelo ya está en ese nivel de optimización."
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        loadingMessage = "Procesando GLB...",
                        errorMessage = e.message ?: "Error al simplificar la malla"
                    )
                }
            }
        }
    }

    fun undo() {
        val doc = _uiState.value.document ?: return
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        redoStack.addLast(doc.snapshotState(includeGeometry = prev.hasGeometry || doc.geometryModified || doc.texturesModified))
        doc.restoreSnapshot(prev)
        val sel = _uiState.value.selectedNodeIndex.takeIf { it in doc.nodes.indices }
            ?: doc.nodes.firstOrNull { it.isJoint }?.index ?: -1
        val worlds = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                selectedNodeIndex = sel,
                selectedJointInfo = buildInspectorInfo(doc, sel, worlds),
                revision = it.revision + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = true
            )
        }
    }

    fun redo() {
        val doc = _uiState.value.document ?: return
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(doc.snapshotState(includeGeometry = next.hasGeometry || doc.geometryModified || doc.texturesModified))
        doc.restoreSnapshot(next)
        val sel = _uiState.value.selectedNodeIndex.takeIf { it in doc.nodes.indices }
            ?: doc.nodes.firstOrNull { it.isJoint }?.index ?: -1
        val worlds = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                selectedNodeIndex = sel,
                selectedJointInfo = buildInspectorInfo(doc, sel, worlds),
                revision = it.revision + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = true
            )
        }
    }

    fun selectAnimation(index: Int, autoPlay: Boolean = true) {
        val doc = _uiState.value.document ?: return
        if (index !in doc.animations.indices) return
        val wasPlaying = _uiState.value.isPlayingAnimation
        stopAnimation()
        for (n in doc.nodes) {
            n.translation = n.restTranslation
            n.rotation = n.restRotation
            n.scale = n.restScale
        }
        _uiState.update { it.copy(activeAnimationIndex = index) }
        refreshAfterDocEdit(doc, markUnsaved = false)
        if (autoPlay || wasPlaying) {
            startAnimation()
        }
    }

    fun toggleAnimationPlayback() {
        if (_uiState.value.isPlayingAnimation) {
            stopAnimation()
        } else {
            startAnimation()
        }
    }

    private fun startAnimation() {
        val doc = _uiState.value.document ?: return
        val safeIdx = _uiState.value.activeAnimationIndex.coerceIn(0, (doc.animations.size - 1).coerceAtLeast(0))
        val anim = doc.animations.getOrNull(safeIdx) ?: return
        animJob?.cancel()
        _uiState.update { it.copy(isPlayingAnimation = true, activeAnimationIndex = safeIdx) }
        animJob = viewModelScope.launch {
            var time = 0f
            val dt = 0.033f
            while (isActive) {
                time = (time + dt) % anim.duration.coerceAtLeast(0.1f)
                for (ch in anim.channels) {
                    if (ch.targetNode !in doc.nodes.indices) continue
                    val node = doc.nodes[ch.targetNode]
                    val idx = findKeyframeIndex(ch.times, time)
                    val nextIdx = (idx + 1).coerceAtMost(ch.times.lastIndex)
                    val t0 = ch.times[idx]
                    val t1 = ch.times[nextIdx]
                    val alpha = if (t1 > t0) ((time - t0) / (t1 - t0)).coerceIn(0f, 1f) else 0f

                    when (ch.path) {
                        "translation" -> {
                            val v0 = Vec3(ch.values[idx * 3], ch.values[idx * 3 + 1], ch.values[idx * 3 + 2])
                            val v1 = Vec3(ch.values[nextIdx * 3], ch.values[nextIdx * 3 + 1], ch.values[nextIdx * 3 + 2])
                            node.translation = v0.lerp(v1, alpha)
                        }
                        "rotation" -> {
                            val q0 = Quat(ch.values[idx * 4], ch.values[idx * 4 + 1], ch.values[idx * 4 + 2], ch.values[idx * 4 + 3])
                            val q1 = Quat(ch.values[nextIdx * 4], ch.values[nextIdx * 4 + 1], ch.values[nextIdx * 4 + 2], ch.values[nextIdx * 4 + 3])
                            node.rotation = q0.slerp(q1, alpha)
                        }
                        "scale" -> {
                            val v0 = Vec3(ch.values[idx * 3], ch.values[idx * 3 + 1], ch.values[idx * 3 + 2])
                            val v1 = Vec3(ch.values[nextIdx * 3], ch.values[nextIdx * 3 + 1], ch.values[nextIdx * 3 + 2])
                            node.scale = v0.lerp(v1, alpha)
                        }
                    }
                }
                refreshAfterDocEdit(doc, markUnsaved = false)
                delay(33L)
            }
        }
    }

    private fun stopAnimation() {
        animJob?.cancel()
        animJob = null
        _uiState.update { it.copy(isPlayingAnimation = false) }
    }

    private fun findKeyframeIndex(times: FloatArray, time: Float): Int {
        for (i in 0 until times.size - 1) {
            if (time < times[i + 1]) return i
        }
        return (times.size - 1).coerceAtLeast(0)
    }

    private fun refreshAfterDocEdit(
        doc: GlbDocument,
        status: String? = null,
        markUnsaved: Boolean = true
    ) {
        val sel = _uiState.value.selectedNodeIndex
        val worlds = doc.computeWorldMatrices()
        _uiState.update {
            it.copy(
                selectedJointInfo = buildInspectorInfo(doc, sel, worlds),
                revision = it.revision + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                hasUnsavedChanges = it.hasUnsavedChanges || markUnsaved,
                statusMessage = status ?: it.statusMessage
            )
        }
    }

    private fun buildInspectorInfo(
        doc: GlbDocument,
        nodeIndex: Int,
        worlds: Array<Mat4>
    ): JointInspectorInfo? {
        if (nodeIndex !in doc.nodes.indices) return null
        val node = doc.nodes[nodeIndex]
        val parentName = if (node.parentIndex in doc.nodes.indices) doc.nodes[node.parentIndex].name else null
        val worldPos = if (nodeIndex in worlds.indices) worlds[nodeIndex].extractTranslation() else node.translation
        val slot = doc.skins.firstOrNull()?.joints?.indexOf(nodeIndex) ?: -1
        return JointInspectorInfo(
            nodeIndex = nodeIndex,
            name = node.name,
            parentName = parentName,
            childCount = node.children.size,
            localTranslation = node.translation,
            worldPosition = worldPos,
            eulerDeg = node.rotation.toEulerDeg(),
            scale = node.scale,
            isSkinJoint = node.isJoint,
            skinSlotIndex = slot
        )
    }

    private fun resolveFileName(resolver: ContentResolver, uri: Uri): String? {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun formatBytes(bytes: Int): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format("%.2f MB", bytes / (1024f * 1024f))
        }
    }
}
