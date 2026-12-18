package com.datecloak.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.data.JobItemEntity
import com.datecloak.app.data.JobRepository
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.ConfirmDialog
import com.datecloak.app.ui.components.EmptyState
import com.datecloak.app.ui.components.FieldDiffRow
import com.datecloak.app.ui.components.PillTone
import com.datecloak.app.ui.components.SectionHeader
import com.datecloak.app.ui.components.StatusPill
import com.datecloak.app.ui.components.WarningCard
import com.datecloak.app.ui.fileStatusDisplay
import com.datecloak.app.ui.formatEpochMillis
import com.datecloak.app.ui.localDisplay
import com.datecloak.app.ui.userVisible
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobState
import com.datecloak.engine.model.TargetMoment

private enum class ActivityFilter(val label: String) { ALL("All"), SUCCESS("Completed"), FAILED("Issues") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(vm: AppViewModel) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf(ActivityFilter.ALL) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDelete by remember { mutableStateOf<Set<String>?>(null) }
    val shown = jobs.filter { j ->
        when (filter) {
            ActivityFilter.ALL -> true
            ActivityFilter.SUCCESS -> j.state == JobState.COMPLETED && j.failed == 0
            ActivityFilter.FAILED -> j.state == JobState.FAILED || j.state == JobState.CANCELLED || j.failed > 0
        }
    }

    fun exitSelection() {
        selecting = false
        selectedIds = emptySet()
    }

    LaunchedEffect(jobs) {
        if (selectedIds.isNotEmpty()) {
            val existing = jobs.mapTo(HashSet()) { it.id }
            val pruned = selectedIds.filterTo(LinkedHashSet()) { it in existing }
            if (pruned != selectedIds) selectedIds = pruned
        }
    }
    LaunchedEffect(selecting, shown.isEmpty()) {
        if (selecting && shown.isEmpty()) exitSelection()
    }
    BackHandler(enabled = selecting) { exitSelection() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (selecting) {
                        Text(if (selectedIds.isEmpty()) "Select entries" else "${selectedIds.size} selected")
                    } else {
                        Text("Activity")
                    }
                },
                navigationIcon = {
                    if (selecting) {
                        IconButton(onClick = { exitSelection() }) {
                            Icon(Icons.Default.Close, contentDescription = "Exit selection")
                        }
                    }
                },
                actions = {
                    if (selecting) {
                        IconButton(
                            onClick = { pendingDelete = selectedIds },
                            enabled = selectedIds.isNotEmpty(),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete selected entries")
                        }
                    } else if (shown.isNotEmpty()) {
                        TextButton(onClick = {
                            selectedId = null
                            selectedIds = emptySet()
                            selecting = true
                        }) {
                            Text("Select")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActivityFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        enabled = !selecting,
                        onClick = { filter = f },
                        label = { Text(f.label) },
                    )
                }
            }
            if (shown.isEmpty()) {
                EmptyState(Icons.Default.History, "No jobs here", "When you update dates, every job — completed or with issues — appears here with its details.")
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shown, key = { it.id }) { job ->
                        JobSummaryCard(
                            job = job,
                            onClick = {
                                if (selecting) {
                                    selectedIds = if (job.id in selectedIds) selectedIds - job.id else selectedIds + job.id
                                } else {
                                    selectedId = job.id
                                }
                            },
                            selectionMode = selecting,
                            selected = job.id in selectedIds,
                        )
                    }
                }
            }
        }
    }
    val sel = selectedId
    if (sel != null) {
        val items by vm.observeItems(sel).collectAsStateWithLifecycle(emptyList())
        val job = jobs.firstOrNull { it.id == sel }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { selectedId = null }, sheetState = sheetState) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Job details", style = MaterialTheme.typography.titleLarge)
                if (job != null) {
                    Text(
                        if (job.mixedTargets) "Each file has its own date" else TargetMoment(job.targetEpoch, job.zoneId).localDisplay(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${job.succeeded} updated · ${job.failed} failed · ${job.total} total",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Created ${formatEpochMillis(job.createdAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!job.message.isNullOrBlank()) Text(job.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                SectionHeader("Files (${items.size})")
                LazyColumn(Modifier.fillMaxWidth().height(420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items, key = { it.id }) { item ->
                        HistoryItem(item)
                    }
                }
                Spacer(Modifier.height(15.dp))
            }
        }
    }
    val toDelete = pendingDelete
    if (toDelete != null) {
        val count = toDelete.size
        ConfirmDialog(
            title = if (count == 1) "Delete this entry?" else "Delete $count entries?",
            body = if (count == 1) "This removes the entry from Activity only. Your files and their dates are not changed."
            else "This removes the selected entries from Activity only. Your files and their dates are not changed.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                pendingDelete = null
                vm.deleteJobs(toDelete)
                if (selectedId in toDelete) selectedId = null
                exitSelection()
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun HistoryItem(item: JobItemEntity) {
    var open by remember(item.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (item.targetEpoch > 0L && item.zoneId.isNotBlank()) {
                    Text(
                        TargetMoment(item.targetEpoch, item.zoneId).localDisplay(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
                Text(
                    item.path.substringBeforeLast('/', ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                fileStatusDisplay(item.status),
                when (item.status) {
                    FileStatus.SUCCEEDED -> PillTone.GOOD
                    FileStatus.FAILED -> PillTone.BAD
                    FileStatus.WARNING -> PillTone.WARN
                    else -> PillTone.NEUTRAL
                },
            )
        }
        if (!item.message.isNullOrBlank()) Text(item.message!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (open) {
            JobRepository.fieldsFrom(item.fieldsJson).forEach { FieldDiffRow(it) }
            JobRepository.warningsFrom(item.warningsJson).userVisible().forEach { WarningCard(it) }
            val verify = JobRepository.verifyFrom(item.verifyJson)
            if (verify != null) {
                Text(
                    if (verify.remainingOldValues == 0) "Verified — no old dates remain" else "Verified — ${verify.remainingOldValues} old dates remain",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (verify.remainingOldValues == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        } else {
            Text("Tap for details", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
