// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.feature.settings

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.scrollback.R
import app.scrollback.core.crash.CrashEntry
import app.scrollback.core.crash.CrashLogStore
import app.scrollback.ui.LocalContainer
import app.scrollback.ui.components.ConfirmDialog
import app.scrollback.ui.components.GlassScreen
import app.scrollback.ui.components.LargeTitle
import app.scrollback.ui.components.RowDivider
import app.scrollback.ui.components.SectionCard
import app.scrollback.ui.components.SettingsRow
import app.scrollback.ui.components.collapsedState
import app.scrollback.ui.components.rememberHaptics
import app.scrollback.ui.theme.SbColors
import app.scrollback.ui.theme.SbSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val EXPORT_FILE_NAME = "scrollback-crash-log.txt"

/** Settings → About → Crash log. Local-only crash viewer with system share sheet export. */
@Composable
fun CrashLogScreen(onBack: () -> Unit) {
    val store = LocalContainer.current.crashLog
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val list = rememberLazyListState()
    val collapsed by list.collapsedState()

    var entries by remember { mutableStateOf<List<CrashEntry>>(emptyList()) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var expandedBody by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }

    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch(Dispatchers.IO) { File(ctx.cacheDir, EXPORT_FILE_NAME).delete() }
    }

    LaunchedEffect(Unit) { entries = withContext(Dispatchers.IO) { store.listEntries() } }
    LaunchedEffect(expandedId) {
        expandedBody = expandedId?.let { id -> withContext(Dispatchers.IO) { store.readEntry(id).orEmpty() } }.orEmpty()
    }

    val shareChooserTitle = stringResource(R.string.crash_log_share_chooser)
    val shareSubject = stringResource(R.string.crash_log_share_subject)
    val shareFailedText = stringResource(R.string.crash_log_share_failed)

    GlassScreen(title = stringResource(R.string.crash_log_title), collapsed = collapsed, onBack = onBack) { mod ->
        LazyColumn(
            modifier = mod,
            state = list,
            contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 48.dp),
        ) {
            item { LargeTitle(stringResource(R.string.crash_log_title), stringResource(R.string.crash_log_intro)) }
            item {
                SectionCard(title = stringResource(R.string.crash_log_actions_section)) {
                    SettingsRow(
                        title = stringResource(R.string.crash_log_share_button),
                        subtitle = stringResource(if (entries.isEmpty()) R.string.crash_log_share_empty_subtitle else R.string.crash_log_share_subtitle),
                        icon = Icons.Outlined.Share,
                        enabled = entries.isNotEmpty(),
                        onClick = {
                            haptics.tick()
                            scope.launch {
                                val file = withContext(Dispatchers.IO) { store.exportToFile(File(ctx.cacheDir, EXPORT_FILE_NAME)) }
                                val ok = file != null && runCatching {
                                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    shareLauncher.launch(Intent.createChooser(send, shareChooserTitle))
                                }.isSuccess
                                if (!ok) {
                                    withContext(Dispatchers.IO) { file?.delete() }
                                    Toast.makeText(ctx, shareFailedText, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                    RowDivider()
                    SettingsRow(
                        title = stringResource(R.string.crash_log_clear_button),
                        subtitle = stringResource(R.string.crash_log_clear_subtitle),
                        icon = Icons.Outlined.DeleteOutline,
                        enabled = entries.isNotEmpty(),
                        onClick = { confirmClear = true },
                    )
                }
            }
            if (entries.isEmpty()) {
                item {
                    SectionCard(title = stringResource(R.string.crash_log_entries_section)) {
                        SettingsRow(
                            title = stringResource(R.string.crash_log_empty_title),
                            subtitle = stringResource(R.string.crash_log_empty_subtitle),
                            icon = Icons.Outlined.BugReport,
                        )
                    }
                }
            } else {
                item {
                    Text(
                        stringResource(R.string.crash_log_entries_section).uppercase(Locale.getDefault()),
                        style = MaterialTheme.typography.labelSmall,
                        color = SbColors.TextTertiary,
                        modifier = Modifier.padding(start = SbSpace.xl, top = SbSpace.l, bottom = SbSpace.s),
                    )
                }
                items(entries, key = { it.id }) { entry ->
                    val expanded = expandedId == entry.id
                    SectionCard {
                        SettingsRow(
                            title = entry.headline,
                            subtitle = CrashLogStore.formatUtc(entry.timestampMillis),
                            icon = Icons.Outlined.BugReport,
                            onClick = { haptics.tick(); expandedId = if (expanded) null else entry.id },
                        )
                        if (expanded && expandedBody.isNotEmpty()) {
                            RowDivider()
                            SelectionContainer {
                                Text(
                                    text = expandedBody,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = SbColors.TextSecondary,
                                    modifier = Modifier.padding(horizontal = SbSpace.l, vertical = SbSpace.m),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.crash_log_clear_confirm_title),
            body = stringResource(R.string.crash_log_clear_confirm_body),
            confirmLabel = stringResource(R.string.crash_log_clear_confirm_action),
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        store.clear()
                        File(ctx.cacheDir, EXPORT_FILE_NAME).delete()
                    }
                    expandedId = null
                    expandedBody = ""
                    entries = emptyList()
                }
            },
            onDismiss = { confirmClear = false },
            destructive = true,
        )
    }
}
