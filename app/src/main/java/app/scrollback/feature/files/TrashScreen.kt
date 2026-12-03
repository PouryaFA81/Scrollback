// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.feature.files

import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.scrollback.data.db.TrashEntity
import app.scrollback.files.NodeKind
import app.scrollback.files.Trash
import app.scrollback.ui.LocalContainer
import app.scrollback.ui.components.ConfirmDialog
import app.scrollback.ui.components.EmptyState
import app.scrollback.ui.components.Fmt
import app.scrollback.ui.components.GlassScreen
import app.scrollback.ui.components.LargeTitle
import app.scrollback.ui.components.RowDivider
import app.scrollback.ui.components.SectionCard
import app.scrollback.ui.components.SettingsRow
import app.scrollback.ui.components.collapsedState
import app.scrollback.ui.theme.SbColors
import kotlinx.coroutines.launch

/** Files → Tools → Trash: restore or delete local files deleted in the last 30 days. */
@Composable
fun TrashScreen(onBack: () -> Unit) {
    val trash = LocalContainer.current.trash
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val collapsed by list.collapsedState()
    val entries by trash.entries().collectAsState(initial = null)
    var forever by remember { mutableStateOf<List<TrashEntity>?>(null) }

    GlassScreen(title = "Trash", collapsed = collapsed, onBack = onBack) { mod ->
        LazyColumn(
            modifier = mod,
            state = list,
            contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 48.dp),
        ) {
            item { LargeTitle("Trash", "Deleted files on this device stay here for ${Trash.KEEP_DAYS} days, then they are deleted for good. Files deleted on a server are not kept.") }
            val all = entries.orEmpty()
            if (entries != null && all.isEmpty()) {
                item { EmptyState(Icons.Outlined.DeleteOutline, "Trash is empty", "Files you delete in Scrollback show up here.") }
            }
            if (all.isNotEmpty()) {
                item {
                    SectionCard {
                        SettingsRow("Empty Trash", subtitle = if (all.size == 1) "Delete the 1 item now" else "Delete all ${all.size} items now", icon = Icons.Outlined.DeleteForever, onClick = { forever = all })
                    }
                }
                item {
                    SectionCard(title = "Deleted") {
                        all.forEachIndexed { i, e ->
                            if (i > 0) RowDivider()
                            val now = System.currentTimeMillis()
                            SettingsRow(
                                title = e.name,
                                subtitle = listOfNotNull(
                                    "From ${folderLabel(e)}",
                                    if (e.isDir) null else Fmt.size(ctx, e.size),
                                    Trash.daysLeft(e.deletedAt, now).let { if (it == 1) "1 day left" else "$it days left" },
                                ).joinToString(" · "),
                                icon = if (e.isDir) Icons.Outlined.Folder else Icons.Outlined.InsertDriveFile,
                                trailing = {
                                    Row {
                                        IconButton(onClick = {
                                            scope.launch {
                                                val ok = trash.restore(e)
                                                Toast.makeText(ctx, if (ok) "Restored ${e.name}" else "Couldn't restore ${e.name}", Toast.LENGTH_SHORT).show()
                                            }
                                        }) { Icon(Icons.Outlined.RestoreFromTrash, "Restore", tint = SbColors.TextPrimary) }
                                        IconButton(onClick = { forever = listOf(e) }) { Icon(Icons.Outlined.DeleteForever, "Delete forever", tint = SbColors.Danger) }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    forever?.let { items ->
        ConfirmDialog(
            if (items.size == 1) "Delete “${items.single().name}” forever?" else "Empty the Trash?",
            "This can't be undone.",
            "Delete",
            destructive = true,
            onConfirm = { scope.launch { items.forEach { trash.deleteForever(it) } } },
            onDismiss = { forever = null },
        )
    }
}

/** "Internal storage/Movies/Clips" for display; SAF ids look like "primary:Movies/Clips". */
private fun folderLabel(e: TrashEntity): String =
    if (e.kind == NodeKind.RAW.name) e.originalParent.replace(Regex("^/storage/emulated/0"), "Internal storage")
    else e.originalParent.substringAfter(':').ifBlank { "the folder's top level" }
