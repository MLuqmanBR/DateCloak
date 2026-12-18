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
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.data.JobEntity
import com.datecloak.app.service.ShizukuState
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.EmptyState
import com.datecloak.app.ui.components.InfoRow
import com.datecloak.app.ui.components.PillTone
import com.datecloak.app.ui.components.PrimaryActionButton
import com.datecloak.app.ui.components.SectionHeader
import com.datecloak.app.ui.components.StatusPill
import com.datecloak.app.ui.jobStateDisplay
import com.datecloak.app.ui.localDisplay
import com.datecloak.engine.model.TargetMoment

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: AppViewModel,
    onChooseMedia: () -> Unit,
    onChooseFolder: () -> Unit,
    onOpenGate: () -> Unit,
    onOpenJob: (String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val ready = state.shizuku is ShizukuState.Ready
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("DateCloak") },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Set the date your photos and files should show",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            "Pick from your gallery or browse folders. Each file can have its own date.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                        Spacer(Modifier.height(4.dp))
                        PrimaryActionButton(
                            text = "Choose photos & files",
                            onClick = {
                                if (ready) {
                                    vm.beginSelection()
                                    onChooseMedia()
                                } else onOpenGate()
                            },
                        )
                        FilledTonalButton(
                            onClick = {
                                if (ready) {
                                    vm.beginSelection()
                                    onChooseFolder()
                                } else onOpenGate()
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Browse folders")
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Advanced",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }

            item { ShizukuStatusCard(state.shizuku, onOpenGate) }

            item { SectionHeader("Recent activity") }
            if (jobs.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Schedule,
                        title = "No changes yet",
                        body = "When you update dates, each job and its verification result will appear here.",
                    )
                }
            } else {
                items(jobs.take(3), key = { it.id }) { job ->
                    JobSummaryCard(job, onClick = { onOpenJob(job.id) })
                }
            }

            item {
                InfoRow(
                    icon = Icons.Default.Lock,
                    text = "Everything happens on this device. No accounts, no uploads, and your files never leave your phone.",
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
fun ShizukuStatusCard(state: ShizukuState, onOpenGate: () -> Unit) {
    val (title, body, tone, icon) = when (state) {
        is ShizukuState.Ready -> StatusInfo("Shizuku connected", "Ready to update dates on this device", PillTone.GOOD, Icons.Default.CloudDone)
        ShizukuState.PermissionNeeded -> StatusInfo("Shizuku access needed", "Tap to allow DateCloak to use Shizuku", PillTone.WARN, Icons.Default.CloudOff)
        ShizukuState.NotRunning -> StatusInfo("Shizuku isn't running", "Start Shizuku, then tap here", PillTone.WARN, Icons.Default.CloudOff)
        ShizukuState.NotInstalled -> StatusInfo("Shizuku isn't installed", "Install and start Shizuku to continue", PillTone.BAD, Icons.Default.CloudOff)
        ShizukuState.Connecting -> StatusInfo("Connecting to Shizuku…", "Just a moment", PillTone.NEUTRAL, Icons.Default.CloudDone)
        is ShizukuState.Error -> StatusInfo("Couldn't connect to Shizuku", "Make sure Shizuku is running, then tap here", PillTone.BAD, Icons.Default.CloudOff)
    }
    val good = state is ShizukuState.Ready
    Card(
        onClick = onOpenGate,
        colors = CardDefaults.cardColors(
            containerColor = if (good) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.tertiaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(16.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(24.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (good) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (good) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                )
            }
            if (good) StatusPill("Active", PillTone.GOOD) else StatusPill("Set up", PillTone.WARN)
        }
    }
}

private data class StatusInfo(val title: String, val body: String, val tone: PillTone, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
fun JobSummaryCard(
    job: JobEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selected: Boolean = false,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selectionMode && selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = modifier.fillMaxWidth().then(
            if (selectionMode) {
                Modifier.semantics {
                    stateDescription = if (selected) "Selected" else "Not selected"
                }
            } else Modifier,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = null)
                }
                Text(
                    jobStateDisplay(job.state),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = "${job.succeeded}/${job.total} done",
                    tone = when (job.state) {
                        com.datecloak.engine.model.JobState.COMPLETED -> PillTone.GOOD
                        com.datecloak.engine.model.JobState.FAILED -> PillTone.BAD
                        com.datecloak.engine.model.JobState.RUNNING -> PillTone.INFO
                        else -> PillTone.NEUTRAL
                    },
                )
            }
            Text(
                if (job.mixedTargets) "Each file has its own date" else TargetMoment(job.targetEpoch, job.zoneId).localDisplay(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!job.message.isNullOrBlank()) {
                Text(
                    job.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
