package com.datecloak.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.SelectedItem
import com.datecloak.app.ui.components.BottomActionBar
import com.datecloak.app.ui.components.LocalDateTimeSheet
import com.datecloak.app.ui.components.PrimaryActionButton
import com.datecloak.app.ui.components.TargetSummaryCard
import com.datecloak.app.ui.components.Thumbnail
import com.datecloak.app.ui.formatBytes
import com.datecloak.app.ui.formatDuration
import com.datecloak.app.ui.formatEpochMillis
import com.datecloak.app.ui.friendlyKind
import com.datecloak.app.ui.localDisplay
import com.datecloak.app.ui.mediaTypeLabel
import com.datecloak.engine.model.TargetMoment

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatesScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onReview: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val selected = state.selectedItems.values.toList()
    val commonTarget = state.selectedTargets.values.firstOrNull() ?: TargetMoment.now()
    var perFile by rememberSaveable { mutableStateOf(true) }
    val dateTimeSheet = LocalDateTimeSheet.current

    LaunchedEffect(Unit) { vm.prepareDatesForSelection() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Set dates") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            BottomActionBar {
                Text(
                    if (perFile) "${selected.size} files · each with its own date"
                    else "${selected.size} files · same date for all",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrimaryActionButton(
                    text = "Review changes",
                    onClick = {
                        vm.scanSelected()
                        onReview()
                    },
                    enabled = selected.isNotEmpty() && !state.scanning,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = perFile,
                        onClick = { perFile = true },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        label = { Text("Per file") },
                    )
                    SegmentedButton(
                        selected = !perFile,
                        onClick = {
                            if (perFile) {
                                perFile = false
                                vm.applyCommonTarget(TargetMoment.now())
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        label = { Text("Same for all") },
                    )
                }
            }
            item {
                Text(
                    if (perFile) "Each file keeps its own date. Tap a file to change its date and time."
                    else "Every selected file will get the same date and time. Tap the card to change it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!perFile) {
                item {
                    TargetSummaryCard(
                        localText = commonTarget.localDisplay(),
                        eyebrow = "Date for all ${selected.size} files",
                        supporting = "Tap to change",
                        onClick = {
                            dateTimeSheet.show(
                                title = "Date for all files",
                                subtitle = "${selected.size} files will get this date and time",
                                initial = commonTarget,
                                onSave = { vm.applyCommonTarget(it) },
                            )
                        },
                    )
                }
            }
            if (selected.isEmpty()) {
                item {
                    Text(
                        "No files selected. Go back and choose some photos or files.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                item {
                    Text(
                        if (perFile) "Files (${selected.size})" else "Files included (${selected.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(selected, key = { it.path }) { item ->
                    val target = state.selectedTargets[item.path] ?: TargetMoment.now()
                    DateFileRow(
                        vm = vm,
                        item = item,
                        target = target,
                        editable = perFile,
                        onClick = {
                            if (perFile) {
                                dateTimeSheet.show(
                                    title = "Set date and time",
                                    subtitle = item.name,
                                    initial = target,
                                    onSave = { vm.setTargetFor(item.path, it) },
                                )
                            } else {
                                dateTimeSheet.show(
                                    title = "Date for all files",
                                    subtitle = "${selected.size} files will get this date and time",
                                    initial = commonTarget,
                                    onSave = { vm.applyCommonTarget(it) },
                                )
                            }
                        },
                    )
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun DateFileRow(
    vm: AppViewModel,
    item: SelectedItem,
    target: TargetMoment,
    editable: Boolean,
    onClick: () -> Unit,
) {
    val fallback = when {
        item.isDir -> Icons.Default.Folder
        item.mediaType == "video" -> Icons.Default.PlayArrow
        item.mediaType == "audio" -> Icons.Default.MusicNote
        item.mediaType == "image" -> Icons.Default.Image
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
    val metaParts = buildList {
        if (item.isDir) add("Folder")
        else add(item.mediaType?.let { mediaTypeLabel(it) } ?: friendlyKind(item.kind))
        if (!item.isDir) add(formatBytes(item.size))
        if (item.durationMs > 0) add(formatDuration(item.durationMs))
        if (item.dateMillis > 0) add("Was ${formatEpochMillis(item.dateMillis)}")
    }
    Card(
        onClick = onClick,
        enabled = editable,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Thumbnail(
                vm = vm,
                path = item.path,
                modifier = Modifier.size(56.dp),
                fallbackIcon = fallback,
                loadImage = !item.isDir && item.mediaType != "audio" && item.mediaType != null,
                maxSize = 144,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Icon(
                        Icons.Default.DateRange,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        target.localDisplay(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (editable) {
                IconButton(onClick = onClick) {
                    Icon(Icons.Default.Edit, contentDescription = "Change date for ${item.name}")
                }
            } else {
                Icon(
                    Icons.Default.DateRange,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 4.dp).size(20.dp),
                )
            }
        }
    }
}
