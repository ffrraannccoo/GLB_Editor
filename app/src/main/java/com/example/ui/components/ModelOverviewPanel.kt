package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.glb.GlbDocument
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.MintTertiary
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelOverviewPanel(
    document: GlbDocument?,
    isPlayingAnimation: Boolean,
    activeAnimationIndex: Int,
    onSelectAnimation: (Int) -> Unit,
    onToggleAnimation: () -> Unit,
    onResetAllPose: () -> Unit,
    onRotateModel180Y: () -> Unit,
    onRotateModelY: (Float) -> Unit,
    onRotateModelX: (Float) -> Unit,
    onMirrorModelZ: () -> Unit,
    onMirrorModelX: () -> Unit,
    onInvertFaces: () -> Unit,
    onCenterOnFloor: () -> Unit,
    onScaleModel: (Float) -> Unit,
    onSimplifyModel: (Float, Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onOpenSkeletonTemplates: () -> Unit,
    onOpenFile: () -> Unit,
    onExportFile: () -> Unit,
    onShareFile: () -> Unit,
    onExportWebPwa: () -> Unit,
    modifier: Modifier = Modifier
) {
    var targetRatio by remember { mutableFloatStateOf(0.50f) }
    var maxTextureSize by remember { mutableIntStateOf(0) }
    var convertToJpeg by remember { mutableStateOf(true) }
    var quantizeAttrs by remember { mutableStateOf(true) }
    var dedupVerts by remember { mutableStateOf(true) }
    var stripColors by remember { mutableStateOf(false) }
    var scaleFactor by remember { mutableFloatStateOf(1.00f) }
    val curDims = document?.boundingBox?.size
    var targetHeightText by remember { mutableStateOf("") }
    LaunchedEffect(document?.sourceName, document?.geometryVersion) {
        val h = document?.boundingBox?.size?.y
        if (h != null && h > 0.001f) {
            targetHeightText = String.format(java.util.Locale.US, "%.2f", h)
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (document != null) {
            Surface(
                color = StudioSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = document.sourceName,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "~${formatCompactBytes(document.estimatedDataBytes())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MintTertiary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatBadge("Vértices", "${document.totalVertexCount()}", Modifier.weight(1f))
                        StatBadge("Triángulos", "${document.totalTriangleCount()}", Modifier.weight(1f))
                        StatBadge("Huesos", "${document.totalJointCount()}", Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatBadge("Mallas", "${document.meshes.size}", Modifier.weight(1f))
                        StatBadge("Texturas", "${document.textures.size}", Modifier.weight(1f))
                        StatBadge("Anims", "${document.animations.size}", Modifier.weight(1f))
                    }
                    val boxSize = document.boundingBox.size
                    Text(
                        text = String.format(
                            java.util.Locale.US,
                            "Dimensiones: %.2f × %.2f × %.2f m (An × Al × Pr)",
                            boxSize.x, boxSize.y, boxSize.z
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }
            }

            // Skeleton Template Insertion Card
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Esqueleto de Plantilla",
                        style = MaterialTheme.typography.titleSmall,
                        color = CyanPrimary
                    )
                    Text(
                        text = "Inserta un rig Humanoide, Brazo u Oso de peluche ajustado al tamaño actual del modelo.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Button(
                        onClick = onOpenSkeletonTemplates,
                        colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("model_insert_template_button")
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Insertar Esqueleto de Plantilla",
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (document.animations.isNotEmpty()) {
                val safeAnimIdx = activeAnimationIndex.coerceIn(0, document.animations.lastIndex)
                val activeAnim = document.animations[safeAnimIdx]
                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pruebas de Animación",
                                style = MaterialTheme.typography.titleSmall,
                                color = CyanPrimary
                            )
                            Text(
                                text = "${document.animations.size} clips",
                                style = MaterialTheme.typography.labelMedium,
                                color = MintTertiary
                            )
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            document.animations.forEachIndexed { idx, anim ->
                                val selected = idx == safeAnimIdx
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (selected && isPlayingAnimation) {
                                            onToggleAnimation()
                                        } else {
                                            onSelectAnimation(idx)
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = anim.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CyanPrimary.copy(alpha = 0.22f),
                                        selectedLabelColor = CyanPrimary
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("anim_chip_$idx")
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeAnim.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = String.format("Duración: %.2f s", activeAnim.duration),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                            IconButton(
                                onClick = onResetAllPose,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("anim_reset_pose_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RestartAlt,
                                    contentDescription = "Restaurar pose",
                                    tint = MintTertiary
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Button(
                                onClick = onToggleAnimation,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("toggle_animation_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isPlayingAnimation) AmberSecondary else CyanPrimary
                                )
                            ) {
                                Icon(
                                    imageVector = if (isPlayingAnimation) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isPlayingAnimation) "Pausar" else "Reproducir",
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                }
            }

            // Mesh Simplification / Optimization Card
            val curVerts = document.totalVertexCount()
            val curTris = document.totalTriangleCount()
            val pctInt = (targetRatio * 100f).roundToInt()
            val estTris = maxOf(4, (curTris * targetRatio).roundToInt())
            val estVerts = maxOf(4, (curVerts * targetRatio).roundToInt())
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MintTertiary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Optimizar y Simplificar Malla",
                            style = MaterialTheme.typography.titleSmall,
                            color = MintTertiary
                        )
                        Text(
                            text = if (pctInt >= 100) "100% (compactar)" else "$pctInt% detalle",
                            style = MaterialTheme.typography.labelLarge,
                            color = CyanPrimary
                        )
                    }
                    Text(
                        text = "Reduce vértices, triángulos y peso del GLB preservando texturas y pesos del esqueleto.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    Slider(
                        value = targetRatio,
                        onValueChange = { targetRatio = it },
                        valueRange = 0.10f..1.00f,
                        colors = SliderDefaults.colors(
                            thumbColor = MintTertiary,
                            activeTrackColor = MintTertiary,
                            inactiveTrackColor = StudioOutline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("simplify_ratio_slider")
                    )

                    Text(
                        text = if (targetRatio >= 0.995f) {
                            "Sin diezmado: solo optimización de vértices/atributos/texturas"
                        } else {
                            "Meta estimada: ~$estTris triángulos • ~$estVerts vértices"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            1.00f to "100%",
                            0.75f to "75%",
                            0.50f to "50%",
                            0.25f to "25%",
                            0.10f to "10%"
                        ).forEach { (r, lbl) ->
                            val selected = kotlin.math.abs(targetRatio - r) < 0.03f
                            FilterChip(
                                selected = selected,
                                onClick = { targetRatio = r },
                                label = { Text(lbl, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MintTertiary.copy(alpha = 0.2f),
                                    selectedLabelColor = MintTertiary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("simplify_preset_${lbl.removeSuffix("%")}")
                            )
                        }
                    }

                    if (document.textures.isNotEmpty()) {
                        Text(
                            text = "Resolución máxima de texturas:",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(0 to "Orig", 1024 to "1024", 512 to "512", 256 to "256").forEach { (px, lbl) ->
                                FilterChip(
                                    selected = maxTextureSize == px,
                                    onClick = { maxTextureSize = px },
                                    label = { Text(lbl, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CyanPrimary.copy(alpha = 0.2f),
                                        selectedLabelColor = CyanPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("simplify_tex_$px")
                                )
                            }
                        }
                    }

                    Text(
                        text = "Compresión adicional GLB (compatible Three.js):",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    CompactOptionRow(
                        label = "Soldar vértices duplicados (sin pérdida)",
                        checked = dedupVerts,
                        onCheckedChange = { dedupVerts = it },
                        testTag = "opt_dedup_verts"
                    )
                    CompactOptionRow(
                        label = "Cuantizar pesos, UVs y huesos (8/16 bits)",
                        checked = quantizeAttrs,
                        onCheckedChange = { quantizeAttrs = it },
                        testTag = "opt_quantize_attrs"
                    )
                    if (document.textures.isNotEmpty()) {
                        CompactOptionRow(
                            label = "Convertir PNG opacos a JPEG (82%)",
                            checked = convertToJpeg,
                            onCheckedChange = { convertToJpeg = it },
                            testTag = "opt_convert_jpeg"
                        )
                        CompactOptionRow(
                            label = "Quitar COLOR_0 redundante (si usa textura)",
                            checked = stripColors,
                            onCheckedChange = { stripColors = it },
                            testTag = "opt_strip_colors"
                        )
                    }

                    Button(
                        onClick = {
                            onSimplifyModel(
                                targetRatio,
                                maxTextureSize,
                                convertToJpeg && document.textures.isNotEmpty(),
                                quantizeAttrs,
                                stripColors && document.textures.isNotEmpty(),
                                dedupVerts
                            )
                        },
                        enabled = curTris >= 6 || document.textures.isNotEmpty() || quantizeAttrs || dedupVerts,
                        colors = ButtonDefaults.buttonColors(containerColor = MintTertiary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("model_simplify_button")
                    ) {
                        Icon(Icons.Rounded.Compress, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (targetRatio >= 0.995f) "Optimizar Tamaño GLB" else "Simplificar Modelo",
                            color = MaterialTheme.colorScheme.onTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Model Scaling & Size Tools
            val modelSize = curDims ?: document.boundingBox.size
            val previewW = modelSize.x * scaleFactor
            val previewH = modelSize.y * scaleFactor
            val previewD = modelSize.z * scaleFactor
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, AmberSecondary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Tamaño y Escala del Modelo",
                            style = MaterialTheme.typography.titleSmall,
                            color = AmberSecondary
                        )
                        Text(
                            text = String.format(java.util.Locale.US, "×%.2f", scaleFactor),
                            style = MaterialTheme.typography.labelLarge,
                            color = CyanPrimary
                        )
                    }
                    Text(
                        text = String.format(
                            java.util.Locale.US,
                            "Nuevo tamaño: %.2f × %.2f × %.2f m (mantiene la base en su lugar)",
                            previewW, previewH, previewD
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                    Slider(
                        value = scaleFactor,
                        onValueChange = {
                            scaleFactor = ((it * 20f).roundToInt() / 20f).coerceIn(0.10f, 4.00f)
                        },
                        valueRange = 0.10f..4.00f,
                        colors = SliderDefaults.colors(
                            thumbColor = AmberSecondary,
                            activeTrackColor = AmberSecondary,
                            inactiveTrackColor = StudioOutline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("model_scale_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            0.25f to "×0.25",
                            0.50f to "×0.5",
                            0.75f to "×0.75",
                            1.50f to "×1.5",
                            2.00f to "×2"
                        ).forEach { (preset, lbl) ->
                            val selected = kotlin.math.abs(scaleFactor - preset) < 0.03f
                            FilterChip(
                                selected = selected,
                                onClick = { scaleFactor = preset },
                                label = { Text(lbl, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberSecondary.copy(alpha = 0.22f),
                                    selectedLabelColor = AmberSecondary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("model_scale_preset_${lbl.removePrefix("×")}")
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val applyVal = scaleFactor
                            scaleFactor = 1.00f
                            onScaleModel(applyVal)
                        },
                        enabled = kotlin.math.abs(scaleFactor - 1f) >= 0.01f,
                        colors = ButtonDefaults.buttonColors(containerColor = AmberSecondary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("model_apply_scale_button")
                    ) {
                        Icon(Icons.Rounded.OpenInFull, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = String.format(java.util.Locale.US, "Aplicar Escala (×%.2f)", scaleFactor),
                            color = MaterialTheme.colorScheme.onSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val parsedTargetH = targetHeightText.replace(',', '.').toFloatOrNull()
                    val curH = modelSize.y.coerceAtLeast(0.001f)
                    val canApplyHeight = parsedTargetH != null &&
                        parsedTargetH >= 0.05f &&
                        parsedTargetH <= 500f &&
                        kotlin.math.abs(parsedTargetH - curH) >= 0.005f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = targetHeightText,
                            onValueChange = { targetHeightText = it },
                            label = { Text("Alto objetivo (m)", maxLines = 1) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = CyanPrimary,
                                unfocusedBorderColor = StudioOutline,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("model_target_height_input")
                        )
                        OutlinedButton(
                            onClick = {
                                if (parsedTargetH != null && parsedTargetH > 0f) {
                                    val factor = (parsedTargetH / curH).coerceIn(0.01f, 100f)
                                    scaleFactor = 1.00f
                                    onScaleModel(factor)
                                }
                            },
                            enabled = canApplyHeight,
                            border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("model_target_height_button")
                        ) {
                            Icon(Icons.Rounded.Straighten, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Ajustar", color = CyanPrimary, maxLines = 1)
                        }
                    }
                }
            }

            // Basic Model Geometry & Orientation Tools
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, AmberSecondary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Orientación y Edición del Modelo",
                        style = MaterialTheme.typography.titleSmall,
                        color = AmberSecondary
                    )
                    Text(
                        text = "Convención Three.js / glTF: la flecha azul (+Z) del suelo indica el FRENTE y −Z el dorso.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    Button(
                        onClick = onRotateModel180Y,
                        colors = ButtonDefaults.buttonColors(containerColor = AmberSecondary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("model_rotate_180y_button")
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Invertir Frente ↔ Dorso (180° Y)",
                            color = MaterialTheme.colorScheme.onSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModelEditActionButton(
                            label = "Girar −90° Y",
                            icon = Icons.AutoMirrored.Rounded.RotateLeft,
                            testTag = "model_rotate_m90y_button",
                            onClick = { onRotateModelY(-90f) },
                            modifier = Modifier.weight(1f)
                        )
                        ModelEditActionButton(
                            label = "Girar +90° Y",
                            icon = Icons.AutoMirrored.Rounded.RotateRight,
                            testTag = "model_rotate_p90y_button",
                            onClick = { onRotateModelY(90f) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModelEditActionButton(
                            label = "Inclinar −90° X",
                            icon = Icons.Rounded.SwapVert,
                            testTag = "model_rotate_m90x_button",
                            onClick = { onRotateModelX(-90f) },
                            modifier = Modifier.weight(1f)
                        )
                        ModelEditActionButton(
                            label = "Inclinar +90° X",
                            icon = Icons.Rounded.SwapVert,
                            testTag = "model_rotate_p90x_button",
                            onClick = { onRotateModelX(90f) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModelEditActionButton(
                            label = "Espejo Frente/Dorso",
                            icon = Icons.Rounded.Flip,
                            testTag = "model_mirror_z_button",
                            onClick = onMirrorModelZ,
                            modifier = Modifier.weight(1f)
                        )
                        ModelEditActionButton(
                            label = "Espejo Izq/Der",
                            icon = Icons.Rounded.Flip,
                            testTag = "model_mirror_x_button",
                            onClick = onMirrorModelX,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModelEditActionButton(
                            label = "Invertir Caras",
                            icon = Icons.Rounded.RestartAlt,
                            testTag = "model_invert_faces_button",
                            onClick = onInvertFaces,
                            modifier = Modifier.weight(1f)
                        )
                        ModelEditActionButton(
                            label = "Centrar Suelo",
                            icon = Icons.Rounded.VerticalAlignBottom,
                            testTag = "model_center_floor_button",
                            onClick = onCenterOnFloor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onOpenFile,
                modifier = Modifier
                    .weight(1f)
                    .testTag("panel_open_glb_button"),
                border = BorderStroke(1.dp, StudioOutline)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Abrir GLB", color = TextPrimary)
            }

            OutlinedButton(
                onClick = onResetAllPose,
                modifier = Modifier
                    .weight(1f)
                    .testTag("reset_all_pose_button"),
                border = BorderStroke(1.dp, StudioOutline)
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = MintTertiary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restaurar pose", color = TextPrimary)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onExportFile,
                modifier = Modifier
                    .weight(1f)
                    .testTag("panel_export_glb_button"),
                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary)
            ) {
                Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Guardar .GLB", color = MaterialTheme.colorScheme.onPrimary)
            }

            OutlinedButton(
                onClick = onShareFile,
                modifier = Modifier
                    .weight(1f)
                    .testTag("panel_share_glb_button"),
                border = BorderStroke(1.dp, AmberSecondary.copy(alpha = 0.6f))
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null, tint = AmberSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Compartir", color = AmberSecondary)
            }
        }

        OutlinedButton(
            onClick = onExportWebPwa,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("export_web_pwa_button"),
            border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.55f))
        ) {
            Icon(Icons.Rounded.Language, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Descargar Sitio Web PC (PWA .ZIP)", color = CyanPrimary)
        }
    }
}

@Composable
private fun ModelEditActionButton(
    label: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        border = BorderStroke(1.dp, StudioOutline),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Icon(icon, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = TextPrimary,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatBadge(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, StudioOutline.copy(alpha = 0.6f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(text = value, style = MaterialTheme.typography.titleMedium, color = CyanPrimary)
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

private fun formatCompactBytes(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.2f MB", bytes / (1024f * 1024f))
}

@Composable
private fun CompactOptionRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(
                checkedColor = MintTertiary,
                uncheckedColor = TextSecondary
            ),
            modifier = Modifier.testTag(testTag)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}
