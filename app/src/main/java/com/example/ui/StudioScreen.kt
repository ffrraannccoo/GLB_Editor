package com.example.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Adjust
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Grid4x4
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.render.GlbViewportView
import com.example.render.ViewportConfig
import com.example.ui.components.AddJointDialog
import com.example.ui.components.JointInspectorPanel
import com.example.ui.components.ModelOverviewPanel
import com.example.ui.components.RenameJointDialog
import com.example.ui.components.SamplePickerDialog
import com.example.ui.components.SkeletonHierarchyPanel
import com.example.ui.components.SkeletonTemplateDialog
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.MintTertiary
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch

@Composable
fun StudioScreen(viewModel: StudioViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showSampleDialog by remember { mutableStateOf(false) }
    var showTemplateDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var addChildTargetNode by remember { mutableIntStateOf(-1) }

    val openGlbLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.openGlbFromUri(uri)
        }
    }

    val exportGlbLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("model/gltf-binary")
    ) { uri ->
        if (uri != null) {
            viewModel.exportGlbToUri(uri)
        }
    }

    val exportWebZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportWebAppZipToUri(uri)
        }
    }

    val launchOpenPicker = {
        openGlbLauncher.launch(arrayOf("model/gltf-binary", "application/octet-stream", "*/*"))
    }

    val launchExportPicker = {
        val base = state.document?.sourceName?.substringBeforeLast(".")?.ifBlank { "modelo" } ?: "modelo"
        exportGlbLauncher.launch("${base}_editado.glb")
    }

    val launchWebZipPicker = {
        exportWebZipLauncher.launch("RigCraft3D-Web-PWA.zip")
    }

    val launchShare = {
        scope.launch {
            val file = viewModel.createShareFile()
            if (file != null) {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "model/gltf-binary"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Compartir archivo .GLB"))
            }
        }
    }

    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val msg = state.errorMessage ?: state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessages()
        }
    }

    BackHandler(enabled = state.activeTab != StudioTab.JOINT) {
        viewModel.setActiveTab(StudioTab.JOINT)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWide = maxWidth >= 720.dp

            Column(modifier = Modifier.fillMaxSize()) {
                StudioTopBar(
                    fileName = state.document?.sourceName ?: "Sin modelo",
                    hasUnsavedChanges = state.hasUnsavedChanges,
                    canUndo = state.canUndo,
                    canRedo = state.canRedo,
                    onOpenClicked = { showSampleDialog = true },
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onExportClicked = launchExportPicker
                )

                if (isWide) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        // Left Skeleton Tree Pane
                        Surface(
                            color = StudioSurface,
                            modifier = Modifier
                                .width(265.dp)
                                .fillMaxHeight()
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                PaneHeader(
                                    title = "Esqueleto",
                                    badge = "${state.document?.totalJointCount() ?: 0} huesos"
                                )
                                SkeletonHierarchyPanel(
                                    document = state.document,
                                    selectedNodeIndex = state.selectedNodeIndex,
                                    selectedNodeIndices = state.selectedNodeIndices,
                                    multiSelectMode = state.multiSelectMode,
                                    onSelectJoint = viewModel::selectJoint,
                                    onToggleMultiSelect = viewModel::toggleMultiSelectMode,
                                    onSelectWholeSkeleton = viewModel::selectWholeSkeleton,
                                    onSelectBranch = { viewModel.selectJointBranch() },
                                    onAddChildToNode = { addChildTargetNode = it },
                                    onOpenSkeletonTemplates = { showTemplateDialog = true },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        VerticalDivider(color = StudioOutline)

                        // Center 3D Viewport
                        ViewportContainer(
                            state = state,
                            viewModel = viewModel,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )

                        VerticalDivider(color = StudioOutline)

                        // Right Inspector & Model Pane
                        Surface(
                            color = StudioSurface,
                            modifier = Modifier
                                .width(320.dp)
                                .fillMaxHeight()
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                StudioTabBar(
                                    tabs = listOf(StudioTab.JOINT, StudioTab.MODEL),
                                    activeTab = if (state.activeTab == StudioTab.MODEL) StudioTab.MODEL else StudioTab.JOINT,
                                    onSelectTab = viewModel::setActiveTab
                                )
                                if (state.activeTab == StudioTab.MODEL) {
                                    ModelOverviewPanel(
                                        document = state.document,
                                        isPlayingAnimation = state.isPlayingAnimation,
                                        activeAnimationIndex = state.activeAnimationIndex,
                                        onSelectAnimation = { idx -> viewModel.selectAnimation(idx, autoPlay = true) },
                                        onToggleAnimation = viewModel::toggleAnimationPlayback,
                                        onResetAllPose = viewModel::resetAllPose,
                                        onRotateModel180Y = viewModel::rotateModel180Y,
                                        onRotateModelY = viewModel::rotateModelY,
                                        onRotateModelX = viewModel::rotateModelX,
                                        onMirrorModelZ = viewModel::mirrorModelZ,
                                        onMirrorModelX = viewModel::mirrorModelX,
                                        onInvertFaces = viewModel::invertModelFaces,
                                        onCenterOnFloor = viewModel::centerModelOnFloor,
                                        onScaleModel = viewModel::scaleModel,
                                        onSimplifyModel = viewModel::simplifyModel,
                                        onOpenSkeletonTemplates = { showTemplateDialog = true },
                                        onOpenFile = { showSampleDialog = true },
                                        onExportFile = launchExportPicker,
                                        onShareFile = { launchShare() },
                                        onExportWebPwa = launchWebZipPicker,
                                        modifier = Modifier.weight(1f)
                                    )
                                } else {
                                    val jointPairs = remember(state.document, state.revision) {
                                        state.document?.nodes?.filter { it.isJoint }?.map { it.index to it.name } ?: emptyList()
                                    }
                                    JointInspectorPanel(
                                        jointInfo = state.selectedJointInfo,
                                        hasSkin = state.document?.skins?.isNotEmpty() == true,
                                        modelRadius = state.document?.boundingBox?.radius ?: 1f,
                                        jointList = jointPairs,
                                        selectedCount = state.selectedNodeIndices.size,
                                        multiSelectMode = state.multiSelectMode,
                                        editMode = state.editMode,
                                        brushAction = state.brushAction,
                                        brushRadiusRatio = state.brushRadiusRatio,
                                        brushStrength = state.brushStrength,
                                        onEditModeChange = viewModel::setEditMode,
                                        onSelectJoint = viewModel::selectJoint,
                                        onSelectAdjacentJoint = viewModel::selectAdjacentJoint,
                                        onSelectWholeSkeleton = viewModel::selectWholeSkeleton,
                                        onSelectBranch = { viewModel.selectJointBranch() },
                                        onClearMultiSelection = viewModel::clearMultiSelection,
                                        onBrushActionChange = viewModel::setBrushAction,
                                        onBrushRadiusChange = viewModel::setBrushRadiusRatio,
                                        onBrushStrengthChange = viewModel::setBrushStrength,
                                        onApplySphereWeight = viewModel::applySphereWeightAtPivot,
                                        onRecomputeAllWeights = viewModel::recomputeAllAutoWeights,
                                        onClearSelectedNodeWeights = viewModel::clearSelectedNodeWeights,
                                        onClearAllWeights = viewModel::clearAllSkeletonWeights,
                                        onBeginDrag = viewModel::beginContinuousEdit,
                                        onEndDrag = viewModel::endContinuousEdit,
                                        onRotationChanged = { p, y, r -> viewModel.updateJointRotationEuler(p, y, r) },
                                        onTranslationChanged = { x, y, z -> viewModel.updateJointTranslation(x, y, z) },
                                        onResetJoint = viewModel::resetSelectedJoint,
                                        onOpenRenameDialog = { showRenameDialog = true },
                                        onOpenAddChildDialog = {
                                            if (state.selectedNodeIndex >= 0) addChildTargetNode = state.selectedNodeIndex
                                        },
                                        onDeleteJoint = {
                                            if (state.selectedNodeIndex >= 0) viewModel.deleteJoint(state.selectedNodeIndex)
                                        },
                                        onOpenSkeletonTemplates = { showTemplateDialog = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Compact Portrait Studio Layout
                    ViewportContainer(
                        state = state,
                        viewModel = viewModel,
                        modifier = Modifier
                            .weight(1.12f)
                            .fillMaxWidth()
                    )

                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .navigationBarsPadding()
                        ) {
                            StudioTabBar(
                                tabs = StudioTab.entries,
                                activeTab = state.activeTab,
                                onSelectTab = viewModel::setActiveTab
                            )
                            HorizontalDivider(color = StudioOutline.copy(alpha = 0.6f))
                            when (state.activeTab) {
                                StudioTab.JOINT -> {
                                    val jointPairs = remember(state.document, state.revision) {
                                        state.document?.nodes?.filter { it.isJoint }?.map { it.index to it.name } ?: emptyList()
                                    }
                                    JointInspectorPanel(
                                        jointInfo = state.selectedJointInfo,
                                        hasSkin = state.document?.skins?.isNotEmpty() == true,
                                        modelRadius = state.document?.boundingBox?.radius ?: 1f,
                                        jointList = jointPairs,
                                        selectedCount = state.selectedNodeIndices.size,
                                        multiSelectMode = state.multiSelectMode,
                                        editMode = state.editMode,
                                        brushAction = state.brushAction,
                                        brushRadiusRatio = state.brushRadiusRatio,
                                        brushStrength = state.brushStrength,
                                        onEditModeChange = viewModel::setEditMode,
                                        onSelectJoint = viewModel::selectJoint,
                                        onSelectAdjacentJoint = viewModel::selectAdjacentJoint,
                                        onSelectWholeSkeleton = viewModel::selectWholeSkeleton,
                                        onSelectBranch = { viewModel.selectJointBranch() },
                                        onClearMultiSelection = viewModel::clearMultiSelection,
                                        onBrushActionChange = viewModel::setBrushAction,
                                        onBrushRadiusChange = viewModel::setBrushRadiusRatio,
                                        onBrushStrengthChange = viewModel::setBrushStrength,
                                        onApplySphereWeight = viewModel::applySphereWeightAtPivot,
                                        onRecomputeAllWeights = viewModel::recomputeAllAutoWeights,
                                        onClearSelectedNodeWeights = viewModel::clearSelectedNodeWeights,
                                        onClearAllWeights = viewModel::clearAllSkeletonWeights,
                                        onBeginDrag = viewModel::beginContinuousEdit,
                                        onEndDrag = viewModel::endContinuousEdit,
                                        onRotationChanged = { p, y, r -> viewModel.updateJointRotationEuler(p, y, r) },
                                        onTranslationChanged = { x, y, z -> viewModel.updateJointTranslation(x, y, z) },
                                        onResetJoint = viewModel::resetSelectedJoint,
                                        onOpenRenameDialog = { showRenameDialog = true },
                                        onOpenAddChildDialog = {
                                            if (state.selectedNodeIndex >= 0) addChildTargetNode = state.selectedNodeIndex
                                        },
                                        onDeleteJoint = {
                                            if (state.selectedNodeIndex >= 0) viewModel.deleteJoint(state.selectedNodeIndex)
                                        },
                                        onOpenSkeletonTemplates = { showTemplateDialog = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                StudioTab.SKELETON -> SkeletonHierarchyPanel(
                                    document = state.document,
                                    selectedNodeIndex = state.selectedNodeIndex,
                                    selectedNodeIndices = state.selectedNodeIndices,
                                    multiSelectMode = state.multiSelectMode,
                                    onSelectJoint = { idx ->
                                        viewModel.selectJoint(idx)
                                    },
                                    onToggleMultiSelect = viewModel::toggleMultiSelectMode,
                                    onSelectWholeSkeleton = viewModel::selectWholeSkeleton,
                                    onSelectBranch = { viewModel.selectJointBranch() },
                                    onAddChildToNode = { addChildTargetNode = it },
                                    onOpenSkeletonTemplates = { showTemplateDialog = true },
                                    modifier = Modifier.weight(1f)
                                )
                                StudioTab.MODEL -> ModelOverviewPanel(
                                    document = state.document,
                                    isPlayingAnimation = state.isPlayingAnimation,
                                    activeAnimationIndex = state.activeAnimationIndex,
                                    onSelectAnimation = { idx -> viewModel.selectAnimation(idx, autoPlay = true) },
                                    onToggleAnimation = viewModel::toggleAnimationPlayback,
                                    onResetAllPose = viewModel::resetAllPose,
                                    onRotateModel180Y = viewModel::rotateModel180Y,
                                    onRotateModelY = viewModel::rotateModelY,
                                    onRotateModelX = viewModel::rotateModelX,
                                    onMirrorModelZ = viewModel::mirrorModelZ,
                                    onMirrorModelX = viewModel::mirrorModelX,
                                    onInvertFaces = viewModel::invertModelFaces,
                                    onCenterOnFloor = viewModel::centerModelOnFloor,
                                    onScaleModel = viewModel::scaleModel,
                                    onSimplifyModel = viewModel::simplifyModel,
                                    onOpenSkeletonTemplates = { showTemplateDialog = true },
                                    onOpenFile = { showSampleDialog = true },
                                    onExportFile = launchExportPicker,
                                    onShareFile = { launchShare() },
                                    onExportWebPwa = launchWebZipPicker,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.isLoading,
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color = StudioSurfaceElevated.copy(alpha = 0.94f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = CyanPrimary,
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(state.loadingMessage, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp, start = 16.dp, end = 16.dp)
        )
    }

    if (showSampleDialog) {
        SamplePickerDialog(
            onDismiss = { showSampleDialog = false },
            onSelectSample = viewModel::loadSampleModel,
            onOpenDeviceGlb = launchOpenPicker
        )
    }

    if (showRenameDialog && state.selectedJointInfo != null) {
        RenameJointDialog(
            initialName = state.selectedJointInfo!!.name,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                viewModel.renameJoint(state.selectedNodeIndex, newName)
                showRenameDialog = false
            }
        )
    }

    if (addChildTargetNode >= 0) {
        val parentName = state.document?.nodes?.getOrNull(addChildTargetNode)?.name ?: "Hueso"
        val defaultChildName = viewModel.defaultChildJointName(addChildTargetNode)
        AddJointDialog(
            parentName = parentName,
            defaultName = defaultChildName,
            onDismiss = { addChildTargetNode = -1 },
            onConfirm = { name ->
                viewModel.addChildJoint(addChildTargetNode, name)
                addChildTargetNode = -1
            }
        )
    }

    if (showTemplateDialog) {
        SkeletonTemplateDialog(
            hasExistingSkin = state.document?.skins?.isNotEmpty() == true,
            onDismiss = { showTemplateDialog = false },
            onSelectTemplate = viewModel::insertSkeletonTemplate
        )
    }
}

@Composable
private fun StudioTopBar(
    fileName: String,
    hasUnsavedChanges: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onOpenClicked: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExportClicked: () -> Unit
) {
    Surface(
        color = StudioSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = CyanPrimary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "RC3D",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }

                Spacer(Modifier.width(8.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = fileName,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (hasUnsavedChanges) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(AmberSecondary)
                            )
                        }
                    }
                    Text(
                        text = "Editor de Esqueleto GLB",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }

                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("undo_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Deshacer",
                        tint = if (canUndo) TextPrimary else TextMuted.copy(alpha = 0.4f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("redo_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = "Rehacer",
                        tint = if (canRedo) TextPrimary else TextMuted.copy(alpha = 0.4f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onOpenClicked,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("top_open_glb_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = "Abrir GLB o modelos",
                        tint = CyanPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                }

                IconButton(
                    onClick = onExportClicked,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("top_export_glb_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SaveAlt,
                        contentDescription = "Exportar GLB",
                        tint = AmberSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
            HorizontalDivider(color = StudioOutline)
        }
    }
}

@Composable
private fun ViewportContainer(
    state: StudioUiState,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    var showSpherePopover by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        GlbViewportView(
            document = state.document,
            selectedNodeIndex = state.selectedNodeIndex,
            selectedNodeIndices = state.selectedNodeIndices,
            viewportConfig = state.viewportConfig,
            isPaintMode = state.editMode == EditMode.PAINT_WEIGHTS,
            brushRadiusWorld = state.brushRadiusWorld,
            revision = state.revision,
            cameraResetSignal = state.cameraResetSignal,
            onJointTapped = viewModel::selectJoint,
            onDirectJointDragStart = viewModel::beginContinuousEdit,
            onDirectJointDragDelta = viewModel::applyDirectViewportDrag,
            onDirectJointDragEnd = viewModel::endContinuousEdit,
            onPaintStart = viewModel::beginContinuousEdit,
            onPaintAtWorld = viewModel::paintAtWorldPoint,
            onPaintEnd = viewModel::endContinuousEdit,
            modifier = Modifier
                .fillMaxSize()
                .testTag("glb_3d_viewport")
        )

        // Top-left active joint HUD chip
        state.selectedJointInfo?.let { info ->
            val hudLabel = if (state.selectedNodeIndices.size > 1) {
                "${state.selectedNodeIndices.size} huesos • ${state.editMode.label}"
            } else {
                "${info.name} • ${state.editMode.label}"
            }
            Surface(
                color = StudioSurface.copy(alpha = 0.86f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (state.selectedNodeIndices.size > 1) MintTertiary else AmberSecondary)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = hudLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                }
            }
        }

        // Right vertical viewport tools rail
        ViewportToolRail(
            config = state.viewportConfig,
            spheresPopoverOpen = showSpherePopover,
            onToggleSpheresPopover = { showSpherePopover = !showSpherePopover },
            onToggleXRay = viewModel::toggleXRay,
            onToggleWireframe = viewModel::toggleWireframe,
            onToggleWeights = viewModel::toggleWeightHeatmap,
            onToggleGrid = viewModel::toggleGrid,
            onToggleSkeleton = viewModel::toggleSkeleton,
            onResetCamera = viewModel::resetCamera,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp)
        )

        // Floating Sphere Size & Opacity popover
        AnimatedVisibility(
            visible = showSpherePopover,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 62.dp)
        ) {
            Surface(
                color = StudioSurface.copy(alpha = 0.94f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.width(220.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Esferas de huesos",
                            style = MaterialTheme.typography.labelLarge,
                            color = AmberSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { showSpherePopover = false },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(32.dp)
                                .testTag("close_spheres_popover_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cerrar ajustes de esferas",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Tamaño",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            Text(
                                text = "${(state.viewportConfig.jointScale * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanPrimary
                            )
                        }
                        Slider(
                            value = state.viewportConfig.jointScale,
                            onValueChange = viewModel::setJointScale,
                            valueRange = 0.25f..1.60f,
                            colors = SliderDefaults.colors(
                                thumbColor = CyanPrimary,
                                activeTrackColor = CyanPrimary
                            ),
                            modifier = Modifier.testTag("joint_scale_slider")
                        )
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Opacidad",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            Text(
                                text = "${(state.viewportConfig.jointAlpha * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberSecondary
                            )
                        }
                        Slider(
                            value = state.viewportConfig.jointAlpha,
                            onValueChange = viewModel::setJointAlpha,
                            valueRange = 0.15f..1.00f,
                            colors = SliderDefaults.colors(
                                thumbColor = AmberSecondary,
                                activeTrackColor = AmberSecondary
                            ),
                            modifier = Modifier.testTag("joint_alpha_slider")
                        )
                    }
                }
            }
        }

        // Subtle bottom gesture hint
        val gestureHint = if (state.editMode == EditMode.PAINT_WEIGHTS) {
            "Arrastra en malla: pintar • Toca esfera: cambiar hueso • Fuera: orbitar"
        } else {
            "Orbita: 1 dedo • Zoom/Pan: 2 dedos • Toca/Arrastra un hueso"
        }
        Surface(
            color = StudioSurface.copy(alpha = 0.72f),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 10.dp, bottom = 10.dp)
        ) {
            Text(
                text = gestureHint,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ViewportToolRail(
    config: ViewportConfig,
    spheresPopoverOpen: Boolean,
    onToggleSpheresPopover: () -> Unit,
    onToggleXRay: () -> Unit,
    onToggleWireframe: () -> Unit,
    onToggleWeights: () -> Unit,
    onToggleGrid: () -> Unit,
    onToggleSkeleton: () -> Unit,
    onResetCamera: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioSurface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, StudioOutline),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ViewportRailButton(
                icon = Icons.Rounded.Layers,
                label = "Esqueleto",
                active = config.showSkeleton,
                accent = CyanPrimary,
                testTag = "toggle_skeleton_btn",
                onClick = onToggleSkeleton
            )
            ViewportRailButton(
                icon = Icons.Rounded.Adjust,
                label = "Esferas",
                active = spheresPopoverOpen,
                accent = AmberSecondary,
                testTag = "toggle_spheres_popover_btn",
                onClick = onToggleSpheresPopover
            )
            ViewportRailButton(
                icon = Icons.Rounded.Visibility,
                label = "Rayos X",
                active = config.xRaySkeleton,
                accent = CyanPrimary,
                testTag = "toggle_xray_btn",
                onClick = onToggleXRay
            )
            ViewportRailButton(
                icon = Icons.Rounded.GridOn,
                label = "Malla",
                active = config.wireframe,
                accent = MintTertiary,
                testTag = "toggle_wireframe_btn",
                onClick = onToggleWireframe
            )
            ViewportRailButton(
                icon = Icons.Rounded.Palette,
                label = "Pesos",
                active = config.weightHeatmap,
                accent = AmberSecondary,
                testTag = "toggle_weights_btn",
                onClick = onToggleWeights
            )
            ViewportRailButton(
                icon = Icons.Rounded.Grid4x4,
                label = "Rejilla",
                active = config.showGrid,
                accent = CyanPrimary,
                testTag = "toggle_grid_btn",
                onClick = onToggleGrid
            )
            ViewportRailButton(
                icon = Icons.Rounded.CenterFocusStrong,
                label = "Centrar",
                active = false,
                accent = TextPrimary,
                testTag = "reset_camera_btn",
                onClick = onResetCamera
            )
        }
    }
}

@Composable
private fun ViewportRailButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accent: Color,
    testTag: String,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) accent.copy(alpha = 0.18f) else Color.Transparent)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) accent else TextSecondary,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun StudioTabBar(
    tabs: List<StudioTab>,
    activeTab: StudioTab,
    onSelectTab: (StudioTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tabs.forEach { tab ->
            val selected = tab == activeTab
            val icon = when (tab) {
                StudioTab.JOINT -> Icons.Rounded.Tune
                StudioTab.SKELETON -> Icons.Rounded.AccountTree
                StudioTab.MODEL -> Icons.Rounded.Info
            }
            Surface(
                color = if (selected) CyanPrimary.copy(alpha = 0.16f) else StudioSurfaceVariant,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (selected) CyanPrimary else StudioOutline.copy(alpha = 0.7f)),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectTab(tab) }
                    .testTag("tab_${tab.name.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) CyanPrimary else TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) CyanPrimary else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(title: String, badge: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Surface(
            color = StudioSurfaceVariant,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, StudioOutline)
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = CyanPrimary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
    HorizontalDivider(color = StudioOutline)
}
