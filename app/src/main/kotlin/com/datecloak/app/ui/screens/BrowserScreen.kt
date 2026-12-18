package com.datecloak.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.service.ShizukuState
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.EmptyState
import com.datecloak.app.ui.components.SelectionBottomBar
import com.datecloak.app.ui.components.Thumbnail
import com.datecloak.app.ui.formatBytes
import com.datecloak.app.ui.friendlyKind
import com.datecloak.app.ui.components.thumbnailLoadable
import com.datecloak.engine.model.BridgeDirEntry

private const val STORAGE_ROOT = "/storage/emulated/0"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onOpenGate: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ready = state.shizuku is ShizukuState.Ready
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (ready && state.browserEntries.isEmpty() && state.browserError == null) vm.browse(state.browserPath)
    }

    val atRoot = state.browserPath.trimEnd('/') == STORAGE_ROOT
    BackHandler { if (atRoot) onBack() else vm.goUp() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Browse folders") },
                navigationIcon = {
                    IconButton(onClick = { if (atRoot) onBack() else vm.goUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.browse(state.browserPath) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Select all files here") },
                                onClick = {
                                    menuOpen = false
                                    vm.selectAllVisible()
                                },
                            )
                            if (state.selectedCount > 0) {
                                DropdownMenuItem(
                                    text = { Text("Clear selection") },
                                    onClick = {
                                        menuOpen = false
                                        vm.clearSelection()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (ready) {
                SelectionBottomBar(
                    count = state.selectedCount,
                    totalBytes = state.selectedTotalBytes,
                    actionLabel = "Continue",
                    onAction = onContinue,
                    onClear = { vm.clearSelection() },
                    enabled = state.selectedCount > 0,
                )
            }
        },
    ) { padding ->
        if (!ready) {
            Column(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                EmptyState(
                    icon = Icons.Default.Security,
                    title = "Shizuku isn't ready",
                    body = "Connect Shizuku to browse folders on this device.",
                    action = { Button(onClick = onOpenGate) { Text("Open Shizuku setup") } },
                )
            }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.browserLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Breadcrumbs(state.browserPath) { vm.browse(it) }

            if (atRoot) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("DCIM", "Pictures", "Download", "Movies", "Music", "Documents").forEach { folder ->
                        FilterChip(
                            selected = false,
                            onClick = { vm.browse("$STORAGE_ROOT/$folder") },
                            label = { Text(folder) },
                            leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            }

            if (state.browserError != null) {
                ListItem(
                    headlineContent = { Text("Couldn't open this folder") },
                    supportingContent = { Text(state.browserError ?: "") },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.errorContainer),
                )
            }

            if (state.browserEntries.isEmpty() && !state.browserLoading && state.browserError == null) {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EmptyState(Icons.Default.FolderOpen, "This folder is empty", "There are no files or folders here.")
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(state.browserEntries, key = { state.browserPath + "/" + it.name }) { entry ->
                        val full = state.browserPath.trimEnd('/') + "/" + entry.name
                        val selected = full in state.selectedItems
                        BrowserRow(
                            vm = vm,
                            entry = entry,
                            fullPath = full,
                            selected = selected,
                            onRowClick = {
                                when {
                                    entry.isSymlink -> Unit
                                    entry.isDir -> vm.openEntry(entry)
                                    else -> vm.toggleBrowserSelect(full, entry)
                                }
                            },
                            onToggle = { if (!entry.isSymlink) vm.toggleBrowserSelect(full, entry) },
                        )
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(path: String, onNavigate: (String) -> Unit) {
    val relative = path.removePrefix(STORAGE_ROOT).trim('/')
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = relative.isEmpty(),
            onClick = { onNavigate(STORAGE_ROOT) },
            label = { Text("Internal storage") },
        )
        if (relative.isNotEmpty()) {
            val parts = relative.split('/')
            var built = STORAGE_ROOT
            parts.forEachIndexed { index, part ->
                built = "$built/$part"
                val target = built
                val last = index == parts.lastIndex
                FilterChip(
                    selected = last,
                    onClick = { onNavigate(target) },
                    label = { Text(part, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
private fun BrowserRow(
    vm: AppViewModel,
    entry: BridgeDirEntry,
    fullPath: String,
    selected: Boolean,
    onRowClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val fallback = iconForEntry(entry)
    val meta = when {
        entry.isSymlink -> "Skipped"
        entry.isDir -> if (selected) "Folder selected — all files inside" else "Folder"
        entry.hidden -> "Hidden · ${formatBytes(entry.size)}"
        else -> "${friendlyKind(entry.kind)} · ${formatBytes(entry.size)}"
    }
    ListItem(
        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            if (entry.isDir) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            } else {
                Thumbnail(
                    vm = vm,
                    path = fullPath,
                    modifier = Modifier.size(44.dp),
                    fallbackIcon = fallback,
                    loadImage = entry.kind?.thumbnailLoadable == true,
                    maxSize = 120,
                )
            }
        },
        trailingContent = {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggle() },
                enabled = !entry.isSymlink,
            )
        },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f) else Color.Transparent,
        ),
        modifier = Modifier.clickable(enabled = !entry.isSymlink, onClick = onRowClick),
    )
}

private fun iconForEntry(entry: BridgeDirEntry): ImageVector = when {
    entry.isDir -> Icons.Default.Folder
    entry.kind == com.datecloak.engine.model.FileKind.IMAGE || entry.kind == com.datecloak.engine.model.FileKind.RAW -> Icons.Default.Image
    entry.kind == com.datecloak.engine.model.FileKind.VIDEO -> Icons.Default.Movie
    entry.kind == com.datecloak.engine.model.FileKind.AUDIO -> Icons.Default.AudioFile
    entry.kind == com.datecloak.engine.model.FileKind.DOCUMENT -> Icons.Default.PictureAsPdf
    entry.kind == com.datecloak.engine.model.FileKind.ARCHIVE -> Icons.Default.SwapVert
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
}
