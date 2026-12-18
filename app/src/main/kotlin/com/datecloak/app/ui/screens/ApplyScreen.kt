package com.datecloak.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.service.ShizukuState
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.ConfirmDialog
import com.datecloak.app.ui.components.PillTone
import com.datecloak.app.ui.components.SectionHeader
import com.datecloak.app.ui.components.StatusPill
import com.datecloak.app.ui.fileStatusDisplay
import com.datecloak.app.ui.formatBytes
import com.datecloak.app.ui.localDisplay
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobState
import com.datecloak.engine.model.TargetMoment
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApplyScreen(
    vm: AppViewModel,
    jobId: String,
    onFinished: (String) -> Unit,
    onLeave: () -> Unit,
) {
    val job by vm.observeJob(jobId).collectAsStateWithLifecycle(null)
    val items by vm.observeItems(jobId).collectAsStateWithLifecycle(emptyList())
    val state by vm.state.collectAsStateWithLifecycle()
    var showLeave by remember { mutableStateOf(false) }
    var showCancel by remember { mutableStateOf(false) }
    LaunchedEffect(jobId) { vm.setCurrentJob(jobId) }
    val terminal = job?.state == JobState.COMPLETED || job?.state == JobState.FAILED ||
        job?.state == JobState.CANCELLED || job?.state == JobState.ROLLED_BACK
    LaunchedEffect(job?.state) {
        if (terminal) {
            delay(450)
            onFinished(jobId)
        }
    }
    BackHandler { showLeave = true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Applying") },
                navigationIcon = {
                    IconButton(onClick = { if (terminal) { vm.setCurrentJob(null); onLeave() } else showLeave = true }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                },
            )
        },
    ) { padding ->
        val total = job?.total ?: items.size
        val done = job?.done ?: items.count { it.status == FileStatus.SUCCEEDED || it.status == FileStatus.FAILED }
        val fraction = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
        val running = job?.state == JobState.RUNNING || job?.state == JobState.PREVIEWED || job == null
        val current = items.firstOrNull { it.status == FileStatus.PENDING || it.status == FileStatus.READY || it.status == FileStatus.WARNING }
        LazyColumn(
            Modifier.fillMaxSize().navigationBarsPadding().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (running) CircularProgressIndicator(Modifier.size(40.dp), strokeWidth = 3.dp)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    when (job?.state) {
                                        JobState.RUNNING, JobState.PREVIEWED, null -> "Updating dates"
                                        JobState.COMPLETED -> "Finishing up"
                                        JobState.FAILED -> "Finished with issues"
                                        JobState.CANCELLED -> "Cancelled"
                                        else -> "Working"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Text(
                                    if (state.shizuku is ShizukuState.Ready) "Working securely on this device"
                                    else "Connecting to Shizuku…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                job?.let { j ->
                                    Text(
                                        if (j.mixedTargets) "Each file has its own date" else TargetMoment(j.targetEpoch, j.zoneId).localDisplay(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            StatusPill("$done/$total", if (fraction >= 1f) PillTone.GOOD else PillTone.INFO)
                        }
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(6.dp))
                        if (current?.name != null) {
                            Text(
                                "Now: ${current.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            StatusPill("${job?.succeeded ?: 0} updated", PillTone.GOOD)
                            StatusPill("${job?.failed ?: 0} issues", if ((job?.failed ?: 0) > 0) PillTone.BAD else PillTone.NEUTRAL)
                        }
                        if (running) {
                            Text(
                                "You can leave this screen — the job keeps working in the background and stays saved in Activity.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = { showCancel = true }, modifier = Modifier.fillMaxWidth()) { Text("Cancel job") }
                        }
                    }
                }
            }
            item { SectionHeader("Files") }
            items(items, key = { it.id }) { item ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                item.path.substringBeforeLast('/', ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        StatusPill(
                            fileStatusDisplay(item.status),
                            when (item.status) {
                                FileStatus.SUCCEEDED -> PillTone.GOOD
                                FileStatus.FAILED -> PillTone.BAD
                                FileStatus.WARNING -> PillTone.WARN
                                FileStatus.READY -> PillTone.INFO
                                else -> PillTone.NEUTRAL
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCancel) {
        ConfirmDialog(
            title = "Cancel this job?",
            body = "DateCloak stops after the current file. Files already updated stay updated; the rest are skipped.",
            confirmLabel = "Cancel job",
            dismissLabel = "Keep working",
            destructive = true,
            onConfirm = { showCancel = false; vm.cancelCurrentJob(jobId) },
            onDismiss = { showCancel = false },
        )
    }
    if (showLeave) {
        ConfirmDialog(
            title = if (terminal) "Leave this screen?" else "Job is still running",
            body = if (terminal) "The result stays in Activity."
            else "The job keeps working in the background if you leave. You can reopen it from Activity, and a notification stays visible.",
            confirmLabel = "Leave",
            dismissLabel = "Stay",
            onConfirm = { showLeave = false; if (terminal) vm.setCurrentJob(null); onLeave() },
            onDismiss = { showLeave = false },
        )
    }
}


