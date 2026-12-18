package com.datecloak.engine.model

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Format constants and conversions shared by every engine. */
object DateFormats {
    const val QUICKTIME_OFFSET_SECONDS = 2_082_844_800L
    const val MKV_EPOCH_SECONDS = 978_307_200L
    const val FILETIME_EPOCH_DIFF_SECONDS = 11_644_473_600L
    const val NANOS_PER_SECOND = 1_000_000_000L
    const val DOS_MIN_YEAR = 1980
    const val DOS_MAX_YEAR = 2107

    val LOCAL_ISO_OFFSET: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
    val UTC_ISO: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
    val EXIF_LOCAL: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
    val PDF_DATE: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    val DMY_DATE: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun pdfDate(epochSeconds: Long, zone: ZoneId): String {
        val zdt = OffsetDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), zone)
        val offset = zdt.offset
        val suffix = if (offset == ZoneOffset.UTC) {
            "Z"
        } else {
            offset.id.replace(":", "'") + "'"
        }
        return "D:" + PDF_DATE.format(zdt.toLocalDateTime()) + suffix
    }

    /**
     * ZIP stores a local DOS timestamp with 2-second granularity. We floor the
     * instant to an even second (matching ZIP semantics) and keep the exact
     * epoch for the extended timestamp extra field.
     */
    fun zipDos(epochSeconds: Long, zone: ZoneId): Pair<LocalDateTime, Long> {
        val floored = epochSeconds - Math.floorMod(epochSeconds, 2L)
        val local = LocalDateTime.ofInstant(Instant.ofEpochSecond(floored), zone)
        require(local.year in DOS_MIN_YEAR..DOS_MAX_YEAR) {
            "Target year ${local.year} is outside the ZIP DOS range $DOS_MIN_YEAR..$DOS_MAX_YEAR"
        }
        return local to epochSeconds
    }

    /** Encode a local date/time as the 16-bit DOS date and 16-bit DOS time words. */
    fun dosDateWords(local: LocalDateTime): Pair<Int, Int> {
        require(local.year in DOS_MIN_YEAR..DOS_MAX_YEAR) {
            "Year ${local.year} outside ZIP DOS range"
        }
        val date = ((local.year - DOS_MIN_YEAR) shl 9) or
            (local.monthValue shl 5) or local.dayOfMonth
        val time = (local.hour shl 11) or
            (local.minute shl 5) or (local.second / 2)
        return date to time
    }
}
