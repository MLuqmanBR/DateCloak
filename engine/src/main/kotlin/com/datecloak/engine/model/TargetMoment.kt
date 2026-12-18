package com.datecloak.engine.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * A single requested timestamp instant plus the time zone used for every
 * representation that has a local-time component (EXIF, PDF, ZIP DOS, etc.).
 */
@Serializable
data class TargetMoment(
    val epochSeconds: Long,
    val zoneId: String,
) {
    val zone: ZoneId get() = ZoneId.of(zoneId)

    fun instant(): Instant = Instant.ofEpochSecond(epochSeconds)

    fun localDateTime(): LocalDateTime = LocalDateTime.ofInstant(instant(), zone)

    /** 2026-12-17T20:34:59+05:30 */
    fun localIsoOffset(): String =
        DateFormats.LOCAL_ISO_OFFSET.format(OffsetDateTime.ofInstant(instant(), zone))

    /** 2026-12-17T15:04:59Z */
    fun utcIso(): String =
        DateFormats.UTC_ISO.format(LocalDateTime.ofInstant(instant(), ZoneOffset.UTC))

    /** 2026:12:17 20:34:59 */
    fun exifLocal(): String = DateFormats.EXIF_LOCAL.format(localDateTime())

    /** 2026:12:17 15:04:59 */
    fun exifUtc(): String =
        DateFormats.EXIF_LOCAL.format(LocalDateTime.ofInstant(instant(), ZoneOffset.UTC))

    /** 2026-12-17 (local zone) */
    fun dateOnly(): String = localDateTime().toLocalDate().toString()

    /** Seconds since the QuickTime/MP4 1904-01-01 epoch. */
    fun quickTime(): Long = epochSeconds + DateFormats.QUICKTIME_OFFSET_SECONDS

    /** Nanoseconds since the Matroska date epoch (2001-01-01T00:00:00Z). */
    fun mkvNs(): Long =
        Math.multiplyExact(epochSeconds - DateFormats.MKV_EPOCH_SECONDS, DateFormats.NANOS_PER_SECOND)

    /** 100 ns intervals since the Windows FILETIME epoch (1601-01-01T00:00:00Z). */
    fun fileTime(): Long =
        Math.multiplyExact(epochSeconds + DateFormats.FILETIME_EPOCH_DIFF_SECONDS, 10_000_000L)

    /** Milliseconds since Unix epoch as an AMF0 number. */
    fun amfMillis(): Double = epochSeconds * 1000.0

    /** D:20261217203459+05'30' */
    fun pdfDate(): String = DateFormats.pdfDate(epochSeconds, zone)

    /**
     * ZIP DOS local date/time (2-second resolution, floored) plus the exact
     * Unix epoch second stored in the 0x5455 UT extra field.
     */
    fun zipDos(): Pair<LocalDateTime, Long> = DateFormats.zipDos(epochSeconds, zone)

    companion object {
        /** The device's current instant in its current time zone. */
        fun now(): TargetMoment =
            TargetMoment(Instant.now().epochSecond, ZoneId.systemDefault().id)

        fun fromLocal(local: LocalDateTime, zoneId: String): TargetMoment =
            TargetMoment(local.atZone(ZoneId.of(zoneId)).toEpochSecond(), zoneId)

        fun fromUtc(localUtc: LocalDateTime): TargetMoment =
            TargetMoment(localUtc.toEpochSecond(ZoneOffset.UTC), "UTC")
    }
}
