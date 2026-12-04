package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.glb.GlbDocument
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.MintTertiary
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private data class TreeRow(
    val nodeIndex: Int,
    val name: String,
    val depth: Int,
    val isJoint: Boolean,
    val hasMesh: Boolean,
    val childCount: Int
)

@Composable
fun SkeletonHierarchyPanel(
    document: GlbDocument?,
    selectedNodeIndex: Int,
    selectedNodeIndices: Set<Int> = emptySet(),
    multiSelectMode: Boolean = false,
    onSelectJoint: (Int) -> Unit,
    onToggleMultiSelect: () -> Unit = {},
    onSelectWholeSkeleton: () -> Unit = {},
    onSelectBranch: () -> Unit = {},
    onAddChildToNode: (Int) -> Unit,
    onOpenSkeletonTemplates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rows = remember(document, document?.nodes?.size, document?.revisionKey()) {
        buildHierarchyRows(document)
    }

    Column(modifier = modifier) {
        if (document != null) {
            OutlinedButton(
                onClick = onOpenSkeletonTemplates,
                border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("skeleton_insert_template_btn")
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Insertar plantilla",
                    color = CyanPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = multiSelectMode,
                    onClick = onToggleMultiSelect,
                    label = {
                        Text(
                            text = if (selectedNodeIndices.size > 1) "Multi (${selectedNodeIndices.size})" else "Multi",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MintTertiary.copy(alpha = 0.22f),
                        selectedLabelColor = MintTertiary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("skeleton_multiselect_btn")
                )
                FilterChip(
                    selected = false,
                    onClick = onSelectWholeSkeleton,
                    label = { Text("Todo", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier
                        .weight(0.85f)
                        .minimumInteractiveComponentSize()
                        .testTag("skeleton_select_all_btn")
                )
                FilterChip(
                    selected = false,
                    onClick = onSelectBranch,
                    label = { Text("Rama", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier
                        .weight(0.85f)
                        .minimumInteractiveComponentSize()
                        .testTag("skeleton_select_branch_btn")
                )
            }
        }

        if (rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Sin nodos en el modelo actual.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
            return
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            items(rows, key = { it.nodeIndex }) { row ->
            val isPrimary = row.nodeIndex == selectedNodeIndex
            val isMulti = !isPrimary && row.nodeIndex in selectedNodeIndices
            val borderColor = when {
                isPrimary -> AmberSecondary
                isMulti -> MintTertiary
                else -> StudioOutline.copy(alpha = 0.6f)
            }
            val bgColor = when {
                isPrimary -> AmberSecondary.copy(alpha = 0.16f)
                isMulti -> MintTertiary.copy(alpha = 0.14f)
                else -> StudioSurface
            }
            val titleColor = when {
                isPrimary -> AmberSecondary
                isMulti -> MintTertiary
                else -> TextPrimary
            }
            val dotColor = when {
                isPrimary -> AmberSecondary
                isMulti -> MintTertiary
                else -> CyanPrimary
            }
            Surface(
                color = bgColor,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectJoint(row.nodeIndex) }
                    .testTag("tree_node_${row.nodeIndex}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = (10 + row.depth * 14).dp,
                            end = 6.dp,
                            top = 6.dp,
                            bottom = 6.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (row.depth > 0) {
                        Box(
                            modifier = Modifier
                                .width(8.dp)
                                .padding(end = 4.dp)
                        ) {
                            Text("└", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                        }
                    }

                    if (row.isJoint) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    } else {
                        Icon(
                            imageVector = if (row.hasMesh) Icons.Rounded.ViewInAr else Icons.Rounded.AccountTree,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = row.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = buildString {
                            append(if (row.isJoint) "Articulación" else if (row.hasMesh) "Malla 3D" else "Transformación")
                            if (row.childCount > 0) append(" • ${row.childCount} hijos")
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }

                    if (row.isJoint) {
                        IconButton(
                            onClick = { onAddChildToNode(row.nodeIndex) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Añadir hueso hijo",
                                tint = CyanPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

private fun GlbDocument.revisionKey(): Int = geometryVersion * 31 + nodes.size * 7 + skins.size

private fun buildHierarchyRows(doc: GlbDocument?): List<TreeRow> {
    if (doc == null) return emptyList()
    val rows = mutableListOf<TreeRow>()
    val visited = BooleanArray(doc.nodes.size)

    fun visit(idx: Int, depth: Int) {
        if (idx !in doc.nodes.indices || visited[idx]) return
        visited[idx] = true
        val n = doc.nodes[idx]
        rows.add(
            TreeRow(
                nodeIndex = n.index,
                name = n.name,
                depth = depth.coerceAtMost(8),
                isJoint = n.isJoint,
                hasMesh = n.meshIndex >= 0,
                childCount = n.children.size
            )
        )
        for (c in n.children) {
            visit(c, depth + 1)
        }
    }

    for (root in doc.sceneRoots) {
        visit(root, 0)
    }
    for (i in doc.nodes.indices) {
        if (!visited[i]) visit(i, 0)
    }
    return rows
}
