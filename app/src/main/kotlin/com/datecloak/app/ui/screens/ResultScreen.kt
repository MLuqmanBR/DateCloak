package com.datecloak.app.ui.screens

import android.content.Intent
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.data.JobItemEntity
import com.datecloak.app.data.JobRepository
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.FieldDiffRow
import com.datecloak.app.ui.components.IconBadge
import com.datecloak.app.ui.components.PillTone
import com.datecloak.app.ui.components.PrimaryActionButton
import com.datecloak.app.ui.components.SectionHeader
import com.datecloak.app.ui.components.StatusPill
import com.datecloak.app.ui.components.WarningCard
import com.datecloak.app.ui.localDisplay
import com.datecloak.app.ui.userVisible
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobState
import com.datecloak.engine.model.TargetMoment

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultScreen(
    vm: AppViewModel,
    jobId: String,
    onDone: () -> Unit,
) {
    val job by vm.observeJob(jobId).collectAsStateWithLifecycle(null)
    val items by vm.observeItems(jobId).collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    var details by remember { mutableStateOf(false) }
    val oldRemaining = items.sumOf { JobRepository.verifyFrom(it.verifyJson)?.remainingOldValues ?: 0 }
    val succeeded = job?.succeeded ?: items.count { it.status == FileStatus.SUCCEEDED }
    val failed = job?.failed ?: items.count { it.status == FileStatus.FAILED }
    val total = job?.total ?: items.size
    val state = job?.state ?: JobState.PREVIEWED
    val ok = state == JobState.COMPLETED && failed == 0
    val verifyText = when {
        oldRemaining > 0 -> "$oldRemaining old dates still remain"
        ok && oldRemaining == 0 -> "All changes verified"
        state == JobState.CANCELLED -> "Stopped before finishing"
        else -> "Some files need attention"
    }
    val verifyBad = oldRemaining > 0 || (!ok && state != JobState.CANCELLED && failed > 0)

    Scaffold(
        topBar = { TopAppBar(title = { Text("Result") }) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                    PrimaryActionButton("Done", onClick = {
                        vm.setCurrentJob(null)
                        vm.resetFlow()
                        onDone()
                    })
                }
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IconBadge(
                        icon = when {
                            ok -> Icons.Default.CheckCircle
                            state == JobState.CANCELLED -> Icons.Default.Warning
                            else -> Icons.Default.ErrorOutline
                        },
                        container = when {
                            ok -> MaterialTheme.colorScheme.primaryContainer
                            state == JobState.CANCELLED -> MaterialTheme.colorScheme.surfaceContainerHighest
                            else -> MaterialTheme.colorScheme.errorContainer
                        },
                        content = when {
                            ok -> MaterialTheme.colorScheme.onPrimaryContainer
                            state == JobState.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onErrorContainer
                        },
                    )
                    Text(
                        when {
                            ok -> "Dates updated"
                            state == JobState.CANCELLED -> "Job cancelled"
                            else -> "Finished with issues"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    job?.let { j ->
                        Text(
                            if (j.mixedTargets) "Each file has its own date" else TargetMoment(j.targetEpoch, j.zoneId).localDisplay(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!job?.message.isNullOrBlank()) {
                        Text(job!!.message!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    }
                }
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Stat("Total", total.toString())
                        Stat("Updated", succeeded.toString())
                        Stat("Issues", failed.toString())
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Verification", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            verifyText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (verifyBad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Every changed file is checked after writing. If a full replacement could not be verified, it is reported as an issue.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            val failures = items.filter { it.status == FileStatus.FAILED || it.status == FileStatus.SKIPPED }
            if (failures.isNotEmpty()) {
                item { SectionHeader("Issues") }
                items(failures, key = { "issue-${it.id}" }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.message ?: "Failed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { details = !details }, modifier = Modifier.weight(1f)) {
                        Text(if (details) "Hide details" else "View details")
                    }
                    OutlinedButton(onClick = { shareReport(context, job, items, oldRemaining) }, modifier = Modifier.weight(1f)) {
                        Text("Share report")
                    }
                }
            }
            if (details) {
                item { SectionHeader("Files") }
                items(items, key = { "detail-${it.id}" }) { item ->
                    var open by remember(item.id) { mutableStateOf(false) }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (item.targetEpoch > 0L && item.zoneId.isNotBlank()) {
                                        Text(
                                            TargetMoment(item.targetEpoch, item.zoneId).localDisplay(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(item.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                StatusPill(
                                    fileStatusLabel(item.status),
                                    when (item.status) {
                                        FileStatus.SUCCEEDED -> PillTone.GOOD
                                        FileStatus.FAILED -> PillTone.BAD
                                        FileStatus.WARNING -> PillTone.WARN
                                        else -> PillTone.NEUTRAL
                                    },
                                )
                            }
                            TextButton(onClick = { open = !open }) { Text(if (open) "Hide fields" else "Fields") }
                            if (open) {
                                JobRepository.fieldsFrom(item.fieldsJson).forEach { FieldDiffRow(it) }
                                JobRepository.warningsFrom(item.warningsJson).userVisible().forEach {
                                    WarningCard(it)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun fileStatusLabel(status: FileStatus): String = when (status) {
    FileStatus.SUCCEEDED -> "Succeeded"
    FileStatus.FAILED -> "Failed"
    FileStatus.SKIPPED -> "Skipped"
    FileStatus.WARNING -> "Warning"
    else -> status.name.lowercase().replaceFirstChar { it.uppercase() }
}

private fun shareReport(context: android.content.Context, job: com.datecloak.app.data.JobEntity?, items: List<JobItemEntity>, oldRemaining: Int) {
    val sb = StringBuilder()
    sb.appendLine("DateCloak report")
    job?.let { sb.appendLine("Target: ${TargetMoment(it.targetEpoch, it.zoneId).localIsoOffset()} (${TargetMoment(it.targetEpoch, it.zoneId).localDisplay()})") }
    sb.appendLine("State: ${job?.state ?: "unknown"}")
    sb.appendLine("Files: ${items.size} · ${items.count { it.status == FileStatus.SUCCEEDED }} succeeded · ${items.count { it.status == FileStatus.FAILED }} failed · ${items.count { it.status == FileStatus.SKIPPED }} skipped")
    sb.appendLine("Old dates remaining: $oldRemaining")
    val issues = items.filter { it.status == FileStatus.FAILED || it.status == FileStatus.SKIPPED }
    if (issues.isNotEmpty()) {
        sb.appendLine("Issues:")
        issues.forEach { sb.appendLine("- ${it.name}: ${it.message ?: it.status.name}") }
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "DateCloak report")
        putExtra(Intent.EXTRA_TEXT, sb.toString())
    }
    context.startActivity(Intent.createChooser(send, "Share report"))
}
