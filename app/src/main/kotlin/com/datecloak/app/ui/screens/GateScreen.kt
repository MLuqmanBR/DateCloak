package com.datecloak.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.service.ShizukuState
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.InfoRow
import com.datecloak.app.ui.components.IconBadge
import com.datecloak.app.ui.components.PillTone
import com.datecloak.app.ui.components.PrimaryActionButton
import com.datecloak.app.ui.components.StatusPill

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GateScreen(vm: AppViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state.shizuku

    val title = when (s) {
        ShizukuState.NotInstalled -> "Shizuku isn't installed"
        ShizukuState.NotRunning -> "Shizuku isn't running"
        ShizukuState.PermissionNeeded -> "Allow Shizuku access"
        ShizukuState.Connecting -> "Connecting to Shizuku…"
        is ShizukuState.Ready -> "Shizuku is connected"
        is ShizukuState.Error -> "Couldn't connect to Shizuku"
    }
    val body = when (s) {
        ShizukuState.NotInstalled -> "Install Shizuku and start it, then come back here. DateCloak uses Shizuku to update file dates reliably on this device."
        ShizukuState.NotRunning -> "Open Shizuku and start it (using wireless debugging or ADB), then tap Retry. If you don't have Shizuku yet, install it first."
        ShizukuState.PermissionNeeded -> "DateCloak needs your permission to work with Shizuku. Tap below — Shizuku will ask you to allow access."
        ShizukuState.Connecting -> "This usually takes a moment."
        is ShizukuState.Ready -> "You're all set. DateCloak can now update file dates on this device."
        is ShizukuState.Error -> "Make sure Shizuku is running, then try again."
    }
    val tone = when (s) {
        is ShizukuState.Ready -> PillTone.GOOD
        ShizukuState.PermissionNeeded, ShizukuState.NotRunning -> PillTone.WARN
        ShizukuState.NotInstalled, is ShizukuState.Error -> PillTone.BAD
        else -> PillTone.NEUTRAL
    }
    val pillText = when (tone) {
        PillTone.GOOD -> "Connected"
        PillTone.WARN -> "Action needed"
        PillTone.BAD -> "Unavailable"
        else -> "Connecting"
    }
    val icon = when (s) {
        is ShizukuState.Ready -> Icons.Default.CheckCircle
        ShizukuState.NotInstalled, ShizukuState.NotRunning -> Icons.Default.CloudOff
        ShizukuState.PermissionNeeded -> Icons.Default.Security
        else -> Icons.Default.Refresh
    }
    val container = when (tone) {
        PillTone.GOOD -> MaterialTheme.colorScheme.primaryContainer
        PillTone.WARN -> MaterialTheme.colorScheme.tertiaryContainer
        PillTone.BAD -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val content = when (tone) {
        PillTone.GOOD -> MaterialTheme.colorScheme.onPrimaryContainer
        PillTone.WARN -> MaterialTheme.colorScheme.onTertiaryContainer
        PillTone.BAD -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Shizuku") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            IconBadge(icon = icon, container = container, content = content)
            StatusPill(pillText, tone)
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            when (s) {
                ShizukuState.PermissionNeeded -> PrimaryActionButton("Allow access", onClick = { vm.requestShizukuPermission() })
                ShizukuState.NotRunning, ShizukuState.NotInstalled, is ShizukuState.Error -> PrimaryActionButton("Retry", onClick = { vm.refreshShizuku() })
                ShizukuState.Connecting -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is ShizukuState.Ready -> PrimaryActionButton("Continue", onClick = onBack)
                else -> Unit
            }

            if (s is ShizukuState.NotRunning) {
                InfoRow(
                    icon = Icons.Default.Security,
                    text = "Wireless debugging: turn it on in Developer options, then start Shizuku from its app. ADB: connect by USB and start Shizuku from its app.",
                )
            }
            if (s is ShizukuState.NotInstalled) {
                InfoRow(
                    icon = Icons.Default.Security,
                    text = "Shizuku is a separate app. DateCloak never opens the permission dialog by itself — you stay in control.",
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
