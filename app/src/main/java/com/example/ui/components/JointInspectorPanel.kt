package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatColorReset
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PivotTableChart
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.glb.BrushAction
import com.example.ui.EditMode
import com.example.ui.JointInspectorInfo
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.AxisXColor
import com.example.ui.theme.AxisYColor
import com.example.ui.theme.AxisZColor
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.MintTertiary
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun JointInspectorPanel(
    jointInfo: JointInspectorInfo?,
    hasSkin: Boolean,
    modelRadius: Float,
    jointList: List<Pair<Int, String>> = emptyList(),
    selectedCount: Int = 1,
    multiSelectMode: Boolean = false,
    editMode: EditMode,
    brushAction: BrushAction,
    brushRadiusRatio: Float,
    brushStrength: Float,
    onEditModeChange: (EditMode) -> Unit,
    onSelectJoint: (Int) -> Unit = {},
    onSelectAdjacentJoint: (Int) -> Unit = {},
    onSelectWholeSkeleton: () -> Unit = {},
    onSelectBranch: () -> Unit = {},
    onClearMultiSelection: () -> Unit = {},
    onBrushActionChange: (BrushAction) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onBrushStrengthChange: (Float) -> Unit,
    onApplySphereWeight: (Boolean) -> Unit,
    onRecomputeAllWeights: () -> Unit,
    onClearSelectedNodeWeights: () -> Unit = {},
    onClearAllWeights: () -> Unit = {},
    onBeginDrag: () -> Unit,
    onEndDrag: () -> Unit,
    onRotationChanged: (Float, Float, Float) -> Unit,
    onTranslationChanged: (Float, Float, Float) -> Unit,
    onResetJoint: () -> Unit,
    onOpenRenameDialog: () -> Unit,
    onOpenAddChildDialog: () -> Unit,
    onDeleteJoint: () -> Unit,
    onOpenSkeletonTemplates: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!hasSkin) {
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Modelo GLB sin esqueleto",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyanPrimary
                    )
                    Text(
                        text = "Este archivo no contiene articulaciones. Inserta una plantilla (Humanoide, Brazo u Oso de peluche) ajustada al tamaño del modelo.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Button(
                        onClick = onOpenSkeletonTemplates,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("auto_rig_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary)
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Insertar esqueleto de plantilla", color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
        }

        if (jointInfo == null) {
            Surface(
                color = StudioSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Toca una esfera en el visor 3D o selecciona un hueso en la pestaña Esqueleto.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(16.dp)
                )
            }
            return
        }

        // Selected joint header & quick structural actions
        Surface(
            color = StudioSurfaceVariant,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, StudioOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (jointInfo.isSkinJoint) AmberSecondary else CyanPrimary)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = jointInfo.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildString {
                        append(if (jointInfo.parentName != null) "Padre: ${jointInfo.parentName}" else "Raíz")
                        if (jointInfo.skinSlotIndex >= 0) append(" • #${jointInfo.skinSlotIndex}")
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onOpenRenameDialog,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("rename_joint_button")
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Renombrar hueso", tint = TextSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onOpenAddChildDialog,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("add_child_joint_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Añadir hueso hijo", tint = CyanPrimary, modifier = Modifier.size(20.dp))
                }
                IconButton(
                    onClick = onResetJoint,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("reset_joint_button")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Restaurar articulación", tint = MintTertiary, modifier = Modifier.size(18.dp))
                }
                    if (jointInfo.isSkinJoint) {
                        IconButton(
                            onClick = onDeleteJoint,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("delete_joint_button")
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Eliminar hueso", tint = ErrorRed, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Quick multi-joint / whole-skeleton selection strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedCount > 1,
                    onClick = onSelectWholeSkeleton,
                    label = { Text("Esqueleto completo", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MintTertiary.copy(alpha = 0.2f),
                        selectedLabelColor = MintTertiary
                    ),
                    modifier = Modifier
                        .weight(1.25f)
                        .minimumInteractiveComponentSize()
                        .testTag("joint_select_whole_skeleton_btn")
                )
                FilterChip(
                    selected = false,
                    onClick = onSelectBranch,
                    label = { Text("Rama", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier
                        .weight(0.8f)
                        .minimumInteractiveComponentSize()
                        .testTag("joint_select_branch_btn")
                )
                if (selectedCount > 1 || multiSelectMode) {
                    FilterChip(
                        selected = true,
                        onClick = onClearMultiSelection,
                        label = { Text("Solo 1 ($selectedCount)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AmberSecondary.copy(alpha = 0.2f),
                            selectedLabelColor = AmberSecondary
                        ),
                        modifier = Modifier
                            .weight(0.95f)
                            .minimumInteractiveComponentSize()
                            .testTag("joint_clear_multiselect_btn")
                    )
                }
            }

            if (hasSkin && jointInfo.isSkinJoint) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = onClearSelectedNodeWeights,
                        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("quick_clear_node_weights_btn")
                    ) {
                        Icon(
                            Icons.Rounded.FormatColorReset,
                            contentDescription = null,
                            tint = ErrorRed,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "Blanquear peso",
                            color = ErrorRed,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onClearAllWeights,
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("quick_clear_all_weights_btn")
                    ) {
                        Icon(
                            Icons.Rounded.ClearAll,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "Vaciar todo (0%)",
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

        // Transform mode selector (2x2 clean grid)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EditModeChip(
                    label = "Rotar Pose",
                    icon = Icons.AutoMirrored.Rounded.RotateRight,
                    selected = editMode == EditMode.ROTATE_POSE,
                    accent = CyanPrimary,
                    testTag = "mode_rotate_pose",
                    onClick = { onEditModeChange(EditMode.ROTATE_POSE) },
                    modifier = Modifier.weight(1f)
                )
                EditModeChip(
                    label = "Mover Pose",
                    icon = Icons.Rounded.OpenWith,
                    selected = editMode == EditMode.MOVE_POSE,
                    accent = MintTertiary,
                    testTag = "mode_move_pose",
                    onClick = { onEditModeChange(EditMode.MOVE_POSE) },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EditModeChip(
                    label = "Editar Pivote",
                    icon = Icons.Rounded.PivotTableChart,
                    selected = editMode == EditMode.EDIT_PIVOT,
                    accent = AmberSecondary,
                    testTag = "mode_edit_pivot",
                    onClick = { onEditModeChange(EditMode.EDIT_PIVOT) },
                    modifier = Modifier.weight(1f)
                )
                EditModeChip(
                    label = "Pintar Pesos",
                    icon = Icons.Rounded.Brush,
                    selected = editMode == EditMode.PAINT_WEIGHTS,
                    accent = ErrorRed,
                    testTag = "mode_paint_weights",
                    onClick = { onEditModeChange(EditMode.PAINT_WEIGHTS) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (editMode == EditMode.EDIT_PIVOT) {
            Surface(
                color = AmberSecondary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AmberSecondary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Modo Pivote: mueve el punto exacto de articulación sin desplazar la malla y recalcula las matrices inversas de enlace del GLB.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AmberSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }

        // Controls per mode
        if (editMode == EditMode.PAINT_WEIGHTS) {
            WeightBrushControls(
                hasSkin = hasSkin,
                modelRadius = modelRadius,
                selectedNodeIndex = jointInfo.nodeIndex,
                selectedNodeName = jointInfo.name,
                jointList = jointList,
                brushAction = brushAction,
                brushRadiusRatio = brushRadiusRatio,
                brushStrength = brushStrength,
                onSelectJoint = onSelectJoint,
                onSelectAdjacentJoint = onSelectAdjacentJoint,
                onBrushActionChange = onBrushActionChange,
                onBrushRadiusChange = onBrushRadiusChange,
                onBrushStrengthChange = onBrushStrengthChange,
                onApplySphereWeight = onApplySphereWeight,
                onRecomputeAllWeights = onRecomputeAllWeights,
                onClearSelectedNodeWeights = onClearSelectedNodeWeights,
                onClearAllWeights = onClearAllWeights
            )
        } else if (editMode == EditMode.ROTATE_POSE) {
            val euler = jointInfo.eulerDeg
            AxisTransformSlider(
                axisLabel = "X",
                axisName = "Inclinación (Pitch)",
                value = euler.x,
                valueSuffix = "°",
                range = -180f..180f,
                step = 5f,
                accentColor = AxisXColor,
                onBeginDrag = onBeginDrag,
                onEndDrag = onEndDrag,
                onValueChange = { nx -> onRotationChanged(nx, euler.y, euler.z) }
            )
            AxisTransformSlider(
                axisLabel = "Y",
                axisName = "Giro (Yaw)",
                value = euler.y,
                valueSuffix = "°",
                range = -180f..180f,
                step = 5f,
                accentColor = AxisYColor,
                onBeginDrag = onBeginDrag,
                onEndDrag = onEndDrag,
                onValueChange = { ny -> onRotationChanged(euler.x, ny, euler.z) }
            )
            AxisTransformSlider(
                axisLabel = "Z",
                axisName = "Alabeo (Roll)",
                value = euler.z,
                valueSuffix = "°",
                range = -180f..180f,
                step = 5f,
                accentColor = AxisZColor,
                onBeginDrag = onBeginDrag,
                onEndDrag = onEndDrag,
                onValueChange = { nz -> onRotationChanged(euler.x, euler.y, nz) }
            )
        } else {
            val t = jointInfo.localTranslation
            val span = (modelRadius * 1.2f).coerceAtLeast(0.8f)
            val step = (span * 0.03f).coerceAtLeast(0.01f)
            AxisTransformSlider(
                axisLabel = "X",
                axisName = if (editMode == EditMode.EDIT_PIVOT) "Pivote X" else "Posición X",
                value = t.x,
                valueSuffix = "m",
                range = (t.x - span).coerceAtLeast(-span * 3)..(t.x + span).coerceAtMost(span * 3),
                step = step,
                accentColor = AxisXColor,
                onBeginDrag = onBeginDrag,
                onEndDrag = onEndDrag,
                onValueChange = { nx -> onTranslationChanged(nx, t.y, t.z) }
            )
            AxisTransformSlider(
                axisLabel = "Y",
                axisName = if (editMode == EditMode.EDIT_PIVOT) "Pivote Y" else "Posición Y",
                value = t.y,
                valueSuffix = "m",
                range = (t.y - span).coerceAtLeast(-span * 3)..(t.y + span).coerceAtMost(span * 3),
                step = step,
                accentColor = AxisYColor,
                onBeginDrag = onBeginDrag,
                onEndDrag = onEndDrag,
                onValueChange = { ny -> onTranslationChanged(t.x, ny, t.z) }
            )
            AxisTransformSlider(
                axisLabel = "Z",
                axisName = if (editMode == EditMode.EDIT_PIVOT) "Pivote Z" else "Posición Z",
                value = t.z,
                valueSuffix = "m",
                range = (t.z - span).coerceAtLeast(-span * 3)..(t.z + span).coerceAtMost(span * 3),
                step = step,
                accentColor = AxisZColor,
                onBeginDrag = onBeginDrag,
                onEndDrag = onEndDrag,
                onValueChange = { nz -> onTranslationChanged(t.x, t.y, nz) }
            )
        }

        // World coordinate readout footer
        val wp = jointInfo.worldPosition
        Text(
            text = String.format(
                Locale.US,
                "Mundo XYZ: (%.3f, %.3f, %.3f)",
                wp.x, wp.y, wp.z
            ),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
        )
    }
}

@Composable
private fun EditModeChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.18f) else StudioSurfaceVariant,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) accent else StudioOutline),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accent else TextSecondary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) accent else TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AxisTransformSlider(
    axisLabel: String,
    axisName: String,
    value: Float,
    valueSuffix: String,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    accentColor: Color,
    onBeginDrag: () -> Unit,
    onEndDrag: () -> Unit,
    onValueChange: (Float) -> Unit
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioOutline.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(accentColor.copy(alpha = 0.2f))
                ) {
                    Text(
                        text = axisLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = axisName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (valueSuffix == "°") {
                        String.format(Locale.US, "%+.1f°", value)
                    } else {
                        String.format(Locale.US, "%+.3f %s", value, valueSuffix)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = {
                        onBeginDrag()
                        onValueChange((value - step).coerceIn(range.start, range.endInclusive))
                        onEndDrag()
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "Reducir $axisName", tint = TextSecondary, modifier = Modifier.size(16.dp))
                }

                Slider(
                    value = value.coerceIn(range.start, range.endInclusive),
                    onValueChange = {
                        onBeginDrag()
                        onValueChange(it)
                    },
                    onValueChangeFinished = onEndDrag,
                    valueRange = range,
                    colors = SliderDefaults.colors(
                        thumbColor = accentColor,
                        activeTrackColor = accentColor,
                        inactiveTrackColor = StudioSurfaceElevated
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                )

                IconButton(
                    onClick = {
                        onBeginDrag()
                        onValueChange((value + step).coerceIn(range.start, range.endInclusive))
                        onEndDrag()
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Aumentar $axisName", tint = TextSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun WeightBrushControls(
    hasSkin: Boolean,
    modelRadius: Float,
    selectedNodeIndex: Int,
    selectedNodeName: String,
    jointList: List<Pair<Int, String>>,
    brushAction: BrushAction,
    brushRadiusRatio: Float,
    brushStrength: Float,
    onSelectJoint: (Int) -> Unit,
    onSelectAdjacentJoint: (Int) -> Unit,
    onBrushActionChange: (BrushAction) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onBrushStrengthChange: (Float) -> Unit,
    onApplySphereWeight: (Boolean) -> Unit,
    onRecomputeAllWeights: () -> Unit,
    onClearSelectedNodeWeights: () -> Unit,
    onClearAllWeights: () -> Unit
) {
    if (jointList.isNotEmpty()) {
        Surface(
            color = StudioSurface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Hueso a pintar",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { onSelectAdjacentJoint(-1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(36.dp)
                            .testTag("paint_prev_joint_btn")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Hueso anterior",
                            tint = CyanPrimary
                        )
                    }
                    Surface(
                        color = AmberSecondary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, AmberSecondary.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = selectedNodeName,
                            style = MaterialTheme.typography.labelMedium,
                            color = AmberSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    IconButton(
                        onClick = { onSelectAdjacentJoint(1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(36.dp)
                            .testTag("paint_next_joint_btn")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Siguiente hueso",
                            tint = CyanPrimary
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    jointList.forEach { (idx, name) ->
                        val active = idx == selectedNodeIndex
                        FilterChip(
                            selected = active,
                            onClick = { onSelectJoint(idx) },
                            label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmberSecondary.copy(alpha = 0.22f),
                                selectedLabelColor = AmberSecondary
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("paint_joint_chip_$idx")
                        )
                    }
                }
            }
        }
    }

    Surface(
        color = ErrorRed.copy(alpha = 0.10f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "Arrastra sobre la malla para pintar (rojo = 100%, azul = 0%). Toca una esfera o elige arriba para cambiar de hueso sin salir.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }

    // Brush action selector
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        BrushAction.entries.forEach { act ->
            val selected = act == brushAction
            val accent = when (act) {
                BrushAction.ADD -> AmberSecondary
                BrushAction.SUBTRACT -> CyanPrimary
                BrushAction.SET_FULL -> ErrorRed
            }
            Surface(
                color = if (selected) accent.copy(alpha = 0.2f) else StudioSurfaceVariant,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (selected) accent else StudioOutline),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onBrushActionChange(act) }
                    .testTag("brush_action_${act.name.lowercase()}")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = act.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) accent else TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }

    // Brush Radius slider
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioOutline.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Radio del pincel / esfera", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Text(
                    String.format(Locale.US, "%.2f m", modelRadius * brushRadiusRatio),
                    style = MaterialTheme.typography.labelMedium,
                    color = AmberSecondary
                )
            }
            Slider(
                value = brushRadiusRatio,
                onValueChange = onBrushRadiusChange,
                valueRange = 0.05f..0.70f,
                colors = SliderDefaults.colors(
                    thumbColor = AmberSecondary,
                    activeTrackColor = AmberSecondary,
                    inactiveTrackColor = StudioSurfaceElevated
                )
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Intensidad", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Text(
                    "${(brushStrength * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanPrimary
                )
            }
            Slider(
                value = brushStrength,
                onValueChange = onBrushStrengthChange,
                valueRange = 0.10f..1.0f,
                colors = SliderDefaults.colors(
                    thumbColor = CyanPrimary,
                    activeTrackColor = CyanPrimary,
                    inactiveTrackColor = StudioSurfaceElevated
                )
            )
        }
    }

    if (hasSkin) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onApplySphereWeight(brushAction == BrushAction.SET_FULL) },
                colors = ButtonDefaults.buttonColors(containerColor = AmberSecondary),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("apply_sphere_weight_btn")
            ) {
                Icon(Icons.Rounded.RadioButtonChecked, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Aplicar al radio", color = MaterialTheme.colorScheme.onSecondary, maxLines = 1)
            }
            OutlinedButton(
                onClick = onRecomputeAllWeights,
                border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.5f)),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("auto_reweight_all_btn")
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Auto-pesar", color = CyanPrimary, maxLines = 1)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onClearSelectedNodeWeights,
                border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.55f)),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("clear_node_weights_btn")
            ) {
                Icon(Icons.Rounded.FormatColorReset, contentDescription = null, tint = ErrorRed, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Blanquear nodo", color = ErrorRed, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onClearAllWeights,
                border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.35f)),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("clear_all_weights_btn")
            ) {
                Icon(Icons.Rounded.ClearAll, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Vaciar todo (0%)", color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
