package com.datecloak.app.ui

import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobState
import com.datecloak.engine.model.TargetMoment
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

fun TargetMoment.localDisplay(): String {
    val fmt = DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm:ss", Locale.getDefault())
    val zoneShort = TimeZone.getTimeZone(zoneId).getDisplayName(false, TimeZone.SHORT)
    return "${fmt.format(localDateTime())} $zoneShort"
}

fun TargetMoment.shortDisplay(): String =
    DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.getDefault()).format(localDateTime()) + " " + zoneId

fun TargetMoment.dateOnlyDisplay(): String =
    DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.getDefault()).format(localDateTime())

fun TargetMoment.timeOnlyDisplay(): String =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).format(localDateTime())

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return ""
    val totalSeconds = ms / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun formatEpochMillis(millis: Long): String {
    if (millis <= 0) return ""
    val dt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime()
    return DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm", Locale.getDefault()).format(dt)
}

fun friendlyKind(kind: FileKind?): String = when (kind) {
    FileKind.IMAGE -> "Photo"
    FileKind.RAW -> "RAW photo"
    FileKind.SVG -> "Vector image"
    FileKind.VIDEO -> "Video"
    FileKind.AUDIO -> "Audio"
    FileKind.DOCUMENT -> "Document"
    FileKind.ARCHIVE -> "Archive"
    FileKind.OTHER, null -> "File"
}

fun mediaTypeLabel(mediaType: String?): String = when (mediaType) {
    "image" -> "Photo"
    "video" -> "Video"
    "audio" -> "Audio"
    else -> "File"
}

fun jobStateDisplay(state: JobState): String = when (state) {
    JobState.DRAFT -> "Draft"
    JobState.PREVIEWED -> "Prepared"
    JobState.RUNNING -> "Running"
    JobState.COMPLETED -> "Completed"
    JobState.FAILED -> "Failed"
    JobState.CANCELLED -> "Cancelled"
    JobState.ROLLED_BACK -> "Rolled back"
}

fun fileStatusDisplay(status: FileStatus): String = when (status) {
    FileStatus.PENDING -> "Pending"
    FileStatus.READY -> "Ready"
    FileStatus.SKIPPED -> "Skipped"
    FileStatus.SUCCEEDED -> "Done"
    FileStatus.WARNING -> "Attention"
    FileStatus.FAILED -> "Failed"
    FileStatus.ROLLED_BACK -> "Rolled back"
}
