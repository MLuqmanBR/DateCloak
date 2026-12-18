package com.datecloak.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.BottomActionBar
import com.datecloak.app.ui.components.EmptyState
import com.datecloak.app.ui.components.FieldDiffRow
import com.datecloak.app.ui.components.InfoRow
import com.datecloak.app.ui.components.PrimaryActionButton
import com.datecloak.app.ui.components.Thumbnail
import com.datecloak.app.ui.components.WarningCard
import com.datecloak.app.ui.components.thumbnailLoadable
import com.datecloak.app.ui.formatBytes
import com.datecloak.app.ui.friendlyKind
import com.datecloak.app.ui.localDisplay
import com.datecloak.app.ui.userVisible
import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.FilePlan
import com.datecloak.engine.model.TargetMoment

private enum class PlanTab(val label: String) { READY("Ready"), ATTENTION("Needs attention"), UNSUPPORTED("Can't change") }

private fun tabOf(plan: FilePlan): PlanTab {
    val warnings = plan.warnings.userVisible()
    return when {
        !plan.supported || warnings.any { it.blocking } -> PlanTab.UNSUPPORTED
        warnings.isNotEmpty() -> PlanTab.ATTENTION
        else -> PlanTab.READY
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onStarted: (String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val plans = state.plans
    val readyPlans = plans.filter { tabOf(it) == PlanTab.READY }
    val attentionPlans = plans.filter { tabOf(it) == PlanTab.ATTENTION }
    val unsupportedPlans = plans.filter { tabOf(it) == PlanTab.UNSUPPORTED }
    var tab by remember { mutableStateOf(PlanTab.READY) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var pendingStart by remember { mutableStateOf(false) }

    LaunchedEffect(tab, readyPlans.size, attentionPlans.size, unsupportedPlans.size) {
        val currentEmpty = when (tab) {
            PlanTab.READY -> readyPlans.isEmpty()
            PlanTab.ATTENTION -> attentionPlans.isEmpty()
            PlanTab.UNSUPPORTED -> unsupportedPlans.isEmpty()
        }
        if (currentEmpty) {
            tab = when {
                readyPlans.isNotEmpty() -> PlanTab.READY
                attentionPlans.isNotEmpty() -> PlanTab.ATTENTION
                unsupportedPlans.isNotEmpty() -> PlanTab.UNSUPPORTED
                else -> PlanTab.READY
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingStart = true
    }
    val start: () -> Unit = { vm.startApply { jobId -> onStarted(jobId) } }
    LaunchedEffect(pendingStart) {
        if (pendingStart) {
            pendingStart = false
            start()
        }
    }

    val eligible = plans.filter { it.path !in state.previewExcluded && it.supported && it.warnings.userVisible().none { w -> w.blocking } }
    val shown = when (tab) {
        PlanTab.READY -> readyPlans
        PlanTab.ATTENTION -> attentionPlans
        PlanTab.UNSUPPORTED -> unsupportedPlans
    }
    val distinctTargets = eligible.map { it.target ?: TargetMoment.now() }.distinct()
    val targetSummary = when {
        eligible.isEmpty() -> "No files selected"
        distinctTargets.size == 1 -> distinctTargets.first().localDisplay()
        else -> "Each file has its own date"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Review") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (!state.scanning) TextButton(onClick = { vm.rescan() }) { Text("Rescan") }
                },
            )
        },
        bottomBar = {
            BottomActionBar {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${eligible.size} files to update", style = MaterialTheme.typography.titleSmall)
                    Text(formatBytes(eligible.sumOf { it.size }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PrimaryActionButton(
                    text = "Apply new dates",
                    onClick = {
                        val needPermission = Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        if (needPermission) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else start()
                    },
                    enabled = eligible.isNotEmpty() && !state.scanning,
                )
            }
        },
    ) { padding ->
        if (state.scanning) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Preparing your files…", style = MaterialTheme.typography.titleMedium)
                if (state.scanProgress.isNotBlank()) {
                    Text(
                        state.scanProgress,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.scanError != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Something went wrong", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(state.scanError ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
            if (plans.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("New date", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(targetSummary, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${plans.size} files · ${formatBytes(plans.sumOf { it.size })}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (plans.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Info,
                        title = "Nothing to review yet",
                        body = "Go back and choose files to review.",
                        action = { TextButton(onClick = { vm.rescan() }) { Text("Try again") } },
                    )
                }
            } else {
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    ) {
                        FilterChip(
                            selected = tab == PlanTab.READY,
                            onClick = { tab = PlanTab.READY },
                            label = { Text("Ready ${readyPlans.size}") },
                            leadingIcon = if (tab == PlanTab.READY) ({ Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                        )
                        if (attentionPlans.isNotEmpty()) {
                            FilterChip(
                                selected = tab == PlanTab.ATTENTION,
                                onClick = { tab = PlanTab.ATTENTION },
                                label = { Text("Needs attention ${attentionPlans.size}") },
                                leadingIcon = if (tab == PlanTab.ATTENTION) ({ Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                            )
                        }
                        if (unsupportedPlans.isNotEmpty()) {
                            FilterChip(
                                selected = tab == PlanTab.UNSUPPORTED,
                                onClick = { tab = PlanTab.UNSUPPORTED },
                                label = { Text("Can't change ${unsupportedPlans.size}") },
                            )
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item {
                        EmptyState(
                            icon = Icons.Default.CheckCircle,
                            title = "Nothing here",
                            body = "No files in this group.",
                        )
                    }
                } else {
                    items(shown, key = { it.path }) { plan ->
                        PlanCard(
                            vm = vm,
                            plan = plan,
                            target = plan.target ?: state.selectedTargets[plan.path] ?: TargetMoment.now(),
                            included = plan.path !in state.previewExcluded,
                            expanded = plan.path in expanded,
                            onToggleExpand = { expanded = if (plan.path in expanded) expanded - plan.path else expanded + plan.path },
                            onToggleIncluded = { vm.togglePlanExcluded(plan.path) },
                        )
                    }
                }
            }
            item {
                InfoRow(
                    icon = Icons.Default.Info,
                    text = "Android's Gallery \"Date added\" stays as it is. Capture dates, file dates and other embedded dates will show the new date.",
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun PlanCard(
    vm: AppViewModel,
    plan: FilePlan,
    target: com.datecloak.engine.model.TargetMoment,
    included: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleIncluded: () -> Unit,
) {
    val warnings = plan.warnings.userVisible()
    val eligible = plan.supported && warnings.none { it.blocking }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (eligible) {
                    Checkbox(checked = included, onCheckedChange = { onToggleIncluded() })
                }
                Thumbnail(
                    vm = vm,
                    path = plan.path,
                    modifier = Modifier.size(48.dp),
                    fallbackIcon = iconForKind(plan.kind),
                    loadImage = plan.kind.thumbnailLoadable,
                    maxSize = 128,
                )
                Column(
                    Modifier.weight(1f).clickable(onClick = onToggleExpand),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        plan.path.substringAfterLast('/'),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${friendlyKind(plan.kind)} · ${formatBytes(plan.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        Icon(Icons.Default.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                        Text(
                            target.localDisplay(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onToggleExpand) {
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = if (expanded) "Collapse details" else "Show details")
                }
            }
            if (warnings.isNotEmpty() && tabOf(plan) != PlanTab.READY) {
                warnings.forEach { WarningCard(it) }
            }
            if (expanded) {
                if (plan.fields.isNotEmpty()) {
                    Text("What will change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    plan.fields.forEach { FieldDiffRow(it) }
                }
                if (!eligible) {
                    Text(
                        "This file can't be changed with the current settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

private fun iconForKind(kind: FileKind?): ImageVector = when (kind) {
    FileKind.IMAGE, FileKind.RAW, FileKind.SVG -> Icons.Default.Image
    FileKind.VIDEO -> Icons.Default.Movie
    FileKind.AUDIO -> Icons.Default.MusicNote
    FileKind.DOCUMENT -> Icons.Default.PictureAsPdf
    FileKind.ARCHIVE -> Icons.Default.Archive
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
}
