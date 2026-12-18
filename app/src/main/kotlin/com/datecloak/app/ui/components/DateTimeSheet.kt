package com.datecloak.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.datecloak.app.ui.localDisplay
import com.datecloak.engine.model.TargetMoment
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class DateTimeSheetRequest(
    val title: String,
    val subtitle: String?,
    val initial: TargetMoment,
    val saveLabel: String,
    val onDismiss: () -> Unit,
    val onSave: (TargetMoment) -> Unit,
)

/**
 * Holds the currently open date/time sheet. The sheet is hosted inside the activity window
 * (see [DateTimeSheetHost]) instead of a separate dialog window so keyboard insets are applied
 * by the same window that owns the focused text fields.
 */
class DateTimeSheetController {
    var request by mutableStateOf<DateTimeSheetRequest?>(null)
        private set

    fun show(
        title: String,
        subtitle: String? = null,
        initial: TargetMoment,
        saveLabel: String = "Save date",
        onDismiss: () -> Unit = {},
        onSave: (TargetMoment) -> Unit,
    ) {
        request = DateTimeSheetRequest(
            title = title,
            subtitle = subtitle,
            initial = initial,
            saveLabel = saveLabel,
            onDismiss = onDismiss,
            onSave = onSave,
        )
    }

    fun dismiss() {
        val current = request ?: return
        request = null
        current.onDismiss()
    }

    internal fun save(target: TargetMoment) {
        val current = request ?: return
        request = null
        current.onSave(target)
    }
}

val LocalDateTimeSheet = staticCompositionLocalOf<DateTimeSheetController> {
    error("DateTimeSheetController not provided")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeSheetHost(controller: DateTimeSheetController) {
    val request = controller.request ?: return
    BackHandler { controller.dismiss() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .matchParentSize()
                .background(BottomSheetDefaults.ScrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { controller.dismiss() },
        )
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)),
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .pointerInput(Unit) { detectTapGestures { } },
                shape = BottomSheetDefaults.ExpandedShape,
                color = BottomSheetDefaults.ContainerColor,
                tonalElevation = BottomSheetDefaults.Elevation,
                shadowElevation = BottomSheetDefaults.Elevation,
            ) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    BottomSheetDefaults.DragHandle()
                    DateTimeSheetContent(
                        title = request.title,
                        subtitle = request.subtitle,
                        initial = request.initial,
                        saveLabel = request.saveLabel,
                        onDismiss = controller::dismiss,
                        onSave = controller::save,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimeSheetContent(
    title: String,
    subtitle: String?,
    initial: TargetMoment,
    saveLabel: String,
    onDismiss: () -> Unit,
    onSave: (TargetMoment) -> Unit,
) {
    val start = remember(initial) { initial.localDateTime() }
    var date by remember(initial) { mutableStateOf(start.toLocalDate()) }
    var hour by remember(initial) { mutableStateOf("%02d".format(start.hour)) }
    var minute by remember(initial) { mutableStateOf("%02d".format(start.minute)) }
    var second by remember(initial) { mutableStateOf("%02d".format(start.second)) }
    var zone by remember(initial) { mutableStateOf(initial.zoneId) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showZonePicker by remember { mutableStateOf(false) }

    val h = hour.toIntOrNull()
    val m = minute.toIntOrNull()
    val s = second.toIntOrNull()
    val validZone = remember(zone) { try { ZoneId.of(zone); true } catch (_: Exception) { false } }
    val valid = h != null && h in 0..23 && m != null && m in 0..59 && s != null && s in 0..59 && validZone
    val local = if (valid) LocalDateTime.of(date, LocalTime.of(h!!, m!!, s!!)) else null
    val target = local?.let { TargetMoment.fromLocal(it, zone) }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(
                onClick = {
                    val now = LocalDateTime.now(ZoneId.of(zone)).withNano(0)
                    date = now.toLocalDate()
                    hour = "%02d".format(now.hour)
                    minute = "%02d".format(now.minute)
                    second = "%02d".format(now.second)
                },
                label = { Text("Now") },
            )
            AssistChip(
                onClick = {
                    val nowZone = try { ZoneId.of(zone) } catch (_: Exception) { ZoneId.systemDefault() }
                    date = LocalDate.now(nowZone).minusDays(1)
                },
                label = { Text("Yesterday") },
            )
        }

        FilledTonalButton(onClick = { showDatePicker = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault()).format(date))
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Time", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField("Hour", hour, Modifier.weight(1f)) { hour = it.filter(Char::isDigit).take(2) }
                TimeField("Minute", minute, Modifier.weight(1f)) { minute = it.filter(Char::isDigit).take(2) }
                TimeField("Second", second, Modifier.weight(1f)) { second = it.filter(Char::isDigit).take(2) }
            }
        }

        FilledTonalButton(onClick = { showZonePicker = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(zone, fontFamily = FontFamily.Monospace)
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("New date and time", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (target != null) {
                    Text(target.localDisplay(), style = MaterialTheme.typography.titleMedium)
                } else {
                    Text("Enter a valid time.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(
                onClick = { target?.let(onSave) },
                enabled = target != null,
                modifier = Modifier.weight(1.4f).height(48.dp),
            ) { Text(saveLabel) }
        }
        Spacer(Modifier.height(4.dp))
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = date.toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { ms ->
                        date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } },
        ) { DatePicker(state = pickerState) }
    }

    if (showZonePicker) {
        TimeZoneDialog(current = zone, onPick = { zone = it; showZonePicker = false }, onDismiss = { showZonePicker = false })
    }
}

@Composable
private fun TimeField(label: String, value: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = modifier,
    )
}

@Composable
fun TimeZoneDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val allZones = remember { ZoneId.getAvailableZoneIds().sorted() }
    val filtered = remember(query) {
        if (query.isBlank()) allZones else allZones.filter { it.contains(query.trim(), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Time zone") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search time zones") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.fillMaxWidth().height(320.dp)) {
                    items(filtered, key = { it }) { z ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(z) }.padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(z, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                            if (z == current) Icon(Icons.Default.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
