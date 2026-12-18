package com.datecloak.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.service.ShizukuState
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.EmptyState
import com.datecloak.app.ui.components.SelectionBottomBar
import com.datecloak.app.ui.components.Thumbnail
import com.datecloak.app.ui.formatBytes
import com.datecloak.app.ui.formatDuration
import com.datecloak.engine.model.MediaEntry

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onBrowseFolders: () -> Unit,
    onOpenGate: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ready = state.shizuku is ShizukuState.Ready
    val gridState = rememberLazyGridState()
    var showAlbums by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }

    LaunchedEffect(ready) {
        if (ready && state.mediaItems.isEmpty() && !state.mediaLoading) vm.loadMedia(reset = true)
    }
    BackHandler(onBack = onBack)

    val allTypes = setOf("image", "video", "audio")
    val activeAlbumName = state.mediaAlbums.firstOrNull { it.key == state.mediaAlbumKey }?.name
    val sortLabel = when (state.mediaSort) {
        "oldest" -> "Oldest first"
        "name" -> "Name (A–Z)"
        "largest" -> "Largest first"
        else -> "Newest first"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Photos & files")
                        if (ready && !state.mediaLoading && state.mediaError == null) {
                            Text(
                                "${state.mediaTotal} items",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = onBrowseFolders) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Browse folders")
                    }
                    IconButton(onClick = { if (ready) vm.loadMedia(reset = true) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh library")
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
                    body = "Connect Shizuku to browse your photos, videos and audio.",
                    action = { Button(onClick = onOpenGate) { Text("Open Shizuku setup") } },
                )
            }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MediaTypeChip("All", state.mediaTypes == allTypes) { vm.setMediaTypes(allTypes) }
                MediaTypeChip("Photos", state.mediaTypes == setOf("image")) { vm.setMediaTypes(setOf("image")) }
                MediaTypeChip("Videos", state.mediaTypes == setOf("video")) { vm.setMediaTypes(setOf("video")) }
                MediaTypeChip("Audio", state.mediaTypes == setOf("audio")) { vm.setMediaTypes(setOf("audio")) }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = state.mediaAlbumKey != null,
                    onClick = { showAlbums = true },
                    label = {
                        Text(
                            activeAlbumName?.let { "Folder: $it" } ?: "All folders",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                )
                FilterChip(
                    selected = false,
                    onClick = { showSort = true },
                    label = { Text(sortLabel) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                )
            }

            when {
                state.mediaLoading && state.mediaItems.isEmpty() -> {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Text(
                            "Loading your library…",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        Text(
                            "Photos, videos and audio on this device",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                state.mediaError != null && state.mediaItems.isEmpty() -> {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EmptyState(
                            icon = Icons.Default.ErrorOutline,
                            title = "Couldn't load your library",
                            body = state.mediaError ?: "Something went wrong.",
                            action = { Button(onClick = { vm.loadMedia(reset = true) }) { Text("Try again") } },
                        )
                    }
                }
                state.mediaItems.isEmpty() && !state.mediaLoading -> {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EmptyState(
                            icon = Icons.Default.PhotoLibrary,
                            title = "No media here",
                            body = if (state.mediaAlbumKey != null) "This folder has no media matching the current filter." else "No media matches the current filter.",
                        )
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(state.mediaItems, key = { _, item -> "${item.mediaType}:${item.path}" }) { index, entry ->
                            MediaTile(
                                vm = vm,
                                entry = entry,
                                selected = entry.path in state.selectedItems,
                                onClick = { vm.toggleMediaSelection(entry) },
                            )
                            if (index >= state.mediaItems.lastIndex - 11 && state.mediaHasMore && !state.mediaLoadingMore) {
                                LaunchedEffect(state.mediaItems.size) { vm.loadMoreMedia() }
                            }
                        }
                        if (state.mediaLoadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAlbums) {
        SelectSheet(
            title = "Choose a folder",
            onDismiss = { showAlbums = false },
            header = {
                SelectRow(
                    title = "All folders",
                    subtitle = "Show every folder",
                    selected = state.mediaAlbumKey == null,
                    leading = Icons.Default.PhotoLibrary,
                    onClick = { vm.setMediaAlbum(null); showAlbums = false },
                )
            },
        ) {
            items(state.mediaAlbums, key = { it.key }) { bucket ->
                SelectRow(
                    title = bucket.name,
                    subtitle = "${bucket.path.trimEnd('/')} · ${bucket.count} items",
                    selected = state.mediaAlbumKey == bucket.key,
                    leading = Icons.Default.Folder,
                    onClick = { vm.setMediaAlbum(bucket.key); showAlbums = false },
                )
            }
        }
    }

    if (showSort) {
        SelectSheet(title = "Sort by", onDismiss = { showSort = false }) {
            items(listOf("newest" to "Newest first", "oldest" to "Oldest first", "name" to "Name (A–Z)", "largest" to "Largest first")) { (key, label) ->
                SelectRow(
                    title = label,
                    selected = state.mediaSort == key,
                    leading = Icons.AutoMirrored.Filled.Sort,
                    onClick = { vm.setMediaSort(key); showSort = false },
                )
            }
        }
    }
}

@Composable
private fun MediaTypeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) ({ Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
    )
}

@Composable
private fun MediaTile(vm: AppViewModel, entry: MediaEntry, selected: Boolean, onClick: () -> Unit) {
    val fallback = when (entry.mediaType) {
        "video" -> Icons.Default.PlayArrow
        "audio" -> Icons.Default.MusicNote
        else -> Icons.Default.Image
    }
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Thumbnail(
            vm = vm,
            path = entry.path,
            modifier = Modifier.fillMaxSize(),
            fallbackIcon = fallback,
            loadImage = entry.mediaType != "audio",
            maxSize = 240,
        )
        if (entry.mediaType == "video" && entry.durationMs > 0) {
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
            ) {
                Text(
                    formatDuration(entry.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        if (entry.mediaType == "audio" && entry.durationMs > 0) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
            ) {
                Text(
                    formatDuration(entry.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        if (selected) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                    .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)),
            )
            Surface(
                color = MaterialTheme.colorScheme.primary,
                shape = CircleShape,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            ) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(3.dp).size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectSheet(
    title: String,
    onDismiss: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            header?.invoke()
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) { content() }
        }
    }
}

@Composable
private fun SelectRow(
    title: String,
    selected: Boolean,
    leading: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    ListItem(
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        leadingContent = { Icon(leading, contentDescription = null) },
        trailingContent = if (selected) ({ Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary) }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
