package com.datecloak.app.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.BuildConfig
import com.datecloak.app.data.ThemeMode
import com.datecloak.app.service.ShizukuState
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.components.InfoRow
import com.datecloak.app.ui.components.PillTone
import com.datecloak.app.ui.components.PrimaryActionButton
import com.datecloak.app.ui.components.SectionHeader
import com.datecloak.app.ui.components.StatusPill
import com.datecloak.app.ui.theme.PaletteGenerator
import com.datecloak.app.ui.theme.PaletteMath
import com.datecloak.app.ui.theme.Palettes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, onOpenGate: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state.settings
    val selected = Palettes.byId(s.accentPreset) ?: Palettes.all.first()
    var hue by remember { mutableStateOf(PaletteMath.hsl((s.customSeed?.toInt() ?: selected.primary.toInt()))[0]) }
    var sat by remember { mutableStateOf(PaletteMath.hsl((s.customSeed?.toInt() ?: selected.primary.toInt()))[1]) }
    var light by remember { mutableStateOf(PaletteMath.hsl((s.customSeed?.toInt() ?: selected.primary.toInt()))[2]) }
    var hexText by remember { mutableStateOf("#%06X".format((s.customSeed?.toInt() ?: selected.primary.toInt()) and 0xFFFFFF)) }
    var customOpen by remember { mutableStateOf(false) }
    val preview = PaletteGenerator.customSeed(hue.toInt(), sat.toInt(), light.toInt())
    val dynamicSupported = Build.VERSION.SDK_INT >= 31

    Scaffold(
        topBar = { TopAppBar(title = { Text("Settings") }) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader("Appearance")
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = s.themeMode == mode,
                                onClick = { vm.setThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = ThemeMode.entries.size),
                                label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            )
                        }
                    }
                    SettingSwitch(
                        title = "Match my wallpaper",
                        subtitle = if (dynamicSupported) "Use Material You colors from your wallpaper" else "Available on Android 12 and newer",
                        checked = s.dynamicColor && dynamicSupported,
                        enabled = dynamicSupported,
                        onChange = { vm.setDynamicColor(it) },
                    )
                }
            }

            val dynamicActive = s.dynamicColor && dynamicSupported
            SectionHeader("Accent colors")
            if (dynamicActive) {
                InfoRow(
                    Icons.Default.ColorLens,
                    "Using colors from your wallpaper. Turn off Match my wallpaper to choose an accent color.",
                )
            } else {
                Palettes.all.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { p ->
                            val active = s.customSeed == null && s.accentPreset == p.id
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .border(
                                        width = if (active) 2.dp else 1.dp,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(16.dp),
                                    )
                                    .clickable {
                                        vm.selectPreset(p.id)
                                        val hsl = PaletteMath.hsl(p.primary.toInt())
                                        hue = hsl[0]; sat = hsl[1]; light = hsl[2]
                                        hexText = "#%06X".format(p.primary.toInt() and 0xFFFFFF)
                                    },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(Modifier.size(20.dp).background(Color(p.primary), CircleShape))
                                        Box(Modifier.size(14.dp).background(Color(p.secondary), CircleShape))
                                        if (active) {
                                            Icon(Icons.Default.Check, contentDescription = "Selected", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    Text(p.name, style = MaterialTheme.typography.titleSmall)
                                    Text(p.motif, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text("Custom color") },
                            supportingContent = { Text("Pick any accent color you like") },
                            leadingContent = { Icon(Icons.Default.Palette, contentDescription = null) },
                            trailingContent = { Icon(if (customOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { customOpen = !customOpen },
                        )
                        if (customOpen) {
                            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(Modifier.size(32.dp).background(Color(preview), CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                                    Text("Preview", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                SliderRow("Hue", hue, 0f..360f) {
                                    hue = it
                                    hexText = "#%06X".format(PaletteGenerator.customSeed(hue.toInt(), sat.toInt(), light.toInt()) and 0xFFFFFF)
                                }
                                SliderRow("Saturation", sat, 20f..90f) {
                                    sat = it
                                    hexText = "#%06X".format(PaletteGenerator.customSeed(hue.toInt(), sat.toInt(), light.toInt()) and 0xFFFFFF)
                                }
                                SliderRow("Lightness", light, 25f..70f) {
                                    light = it
                                    hexText = "#%06X".format(PaletteGenerator.customSeed(hue.toInt(), sat.toInt(), light.toInt()) and 0xFFFFFF)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = hexText,
                                        onValueChange = { hexText = it.uppercase().take(7) },
                                        label = { Text("Hex color") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = {
                                        val clean = hexText.removePrefix("#")
                                        if (clean.length == 6) {
                                            clean.toLongOrNull(16)?.let { rgb ->
                                                val argb = (0xFF000000L or rgb).toInt()
                                                val hsl = PaletteMath.hsl(argb)
                                                hue = hsl[0]; sat = hsl[1]; light = hsl[2]
                                            }
                                        }
                                    }) { Text("Load") }
                                }
                                PrimaryActionButton("Use this color", onClick = {
                                    val clean = hexText.removePrefix("#")
                                    val parsed = if (clean.length == 6) clean.toLongOrNull(16) else null
                                    val argb = if (parsed != null) (0xFF000000L or parsed).toInt() else preview
                                    vm.setCustomSeed(argb.toLong() and 0xFFFFFFFFL)
                                })
                                TextButton(
                                    onClick = {
                                        vm.selectPreset(selected.id)
                                        val hsl = PaletteMath.hsl(selected.primary.toInt())
                                        hue = hsl[0]; sat = hsl[1]; light = hsl[2]
                                        hexText = "#%06X".format(selected.primary.toInt() and 0xFFFFFF)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Back to preset color") }
                            }
                        }
                    }
                }
            }

            SectionHeader("Shizuku")
            ShizukuSettingsCard(state.shizuku, onOpenGate)

            SectionHeader("Behaviour")
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    SettingSwitch(
                        title = "Update Gallery after changes",
                        subtitle = "Refresh Android's media gallery so the new dates appear.",
                        checked = s.refreshMediaStore,
                        onChange = { vm.setRefreshMediaStore(it) },
                        padding = false,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitch(
                        title = "Keep a backup copy",
                        subtitle = "Leave a hidden backup next to each changed file.",
                        checked = s.keepBackup,
                        onChange = { vm.setKeepBackup(it) },
                        padding = false,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitch(
                        title = "Change files in place (advanced)",
                        subtitle = "Faster for supported files, but an interrupted change is riskier.",
                        checked = s.keepInode,
                        onChange = { vm.setKeepInode(it) },
                        padding = false,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitch(
                        title = "Allow signed SVG edits",
                        subtitle = "Signed vector images are skipped by default because editing removes their signature.",
                        checked = s.allowC2paEdit,
                        onChange = { vm.setAllowC2pa(it) },
                        padding = false,
                    )
                }
            }

            SectionHeader("About")
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("DateCloak ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall)
                    InfoRow(
                        Icons.Default.Lock,
                        "Works offline. No accounts, no analytics, and your files never leave this device.",
                    )
                    InfoRow(
                        Icons.Default.Info,
                        "Some dates are controlled by Android and can't be changed: when a file was first added to the gallery, and low-level file creation or change times. Archive contents stay as they are — only the archive's own dates change.",
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ShizukuSettingsCard(state: ShizukuState, onOpenGate: () -> Unit) {
    val connected = state is ShizukuState.Ready
    val title = when (state) {
        is ShizukuState.Ready -> "Connected"
        ShizukuState.PermissionNeeded -> "Permission needed"
        ShizukuState.NotRunning -> "Not running"
        ShizukuState.NotInstalled -> "Not installed"
        ShizukuState.Connecting -> "Connecting…"
        is ShizukuState.Error -> "Not available"
    }
    val body = when (state) {
        is ShizukuState.Ready -> "Shizuku is ready to update dates on this device"
        else -> "Tap to set up or check Shizuku"
    }
    val tone = when (state) {
        is ShizukuState.Ready -> PillTone.GOOD
        ShizukuState.PermissionNeeded, ShizukuState.NotRunning -> PillTone.WARN
        ShizukuState.NotInstalled, is ShizukuState.Error -> PillTone.BAD
        else -> PillTone.NEUTRAL
    }
    Card(
        onClick = onOpenGate,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(16.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                if (connected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                contentDescription = null,
                tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(if (connected) "Active" else "Set up", tone)
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    padding: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) },
    )
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text("${value.toInt()}", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.fillMaxWidth())
    }
}
