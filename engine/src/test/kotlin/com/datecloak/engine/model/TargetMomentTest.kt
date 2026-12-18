package com.datecloak.engine.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class TargetMomentTest {
    private val kolkata = "Asia/Kolkata"
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), kolkata)

    @Test
    fun goldenEpochAndIsoValues() {
        assertEquals(1797519899L, target.epochSeconds)
        assertEquals("2026-12-17T20:34:59+05:30", target.localIsoOffset())
        assertEquals("2026-12-17T15:04:59Z", target.utcIso())
    }

    @Test
    fun goldenExifAndDateOnly() {
        assertEquals("2026:12:17 20:34:59", target.exifLocal())
        assertEquals("2026:12:17 15:04:59", target.exifUtc())
        assertEquals("2026-12-17", target.dateOnly())
    }

    @Test
    fun goldenQuickTimeMkvFileTimeAmf() {
        assertEquals(3_880_364_699L, target.quickTime())
        assertEquals(819_212_699_000_000_000L, target.mkvNs())
        assertEquals(134_419_934_990_000_000L, target.fileTime())
        assertEquals(1_797_519_899_000.0, target.amfMillis(), 0.0)
    }

    @Test
    fun goldenPdfDateAndZipDos() {
        assertEquals("D:20261217203459+05'30'", target.pdfDate())
        val (dos, utEpoch) = target.zipDos()
        assertEquals(LocalDateTime.parse("2026-12-17T20:34:58"), dos)
        assertEquals(1797519899L, utEpoch)
    }

    @Test
    fun zipDosFloorsOddSecondsAndKeepsEvenSeconds() {
        val odd = TargetMoment(1_700_000_001L, "UTC")
        assertEquals("2023-11-14T22:13:20", odd.zipDos().first.toString())
        assertEquals(1_700_000_001L, odd.zipDos().second)

        val even = TargetMoment(1_700_000_000L, "UTC")
        assertEquals("2023-11-14T22:13:20", even.zipDos().first.toString())
        assertEquals(1_700_000_000L, even.zipDos().second)
    }

    @Test
    fun dstZoneFormatsCorrectOffsets() {
        val summer = TargetMoment.fromLocal(LocalDateTime.parse("2026-07-01T12:00:00"), "America/New_York")
        assertEquals("2026-07-01T12:00:00-04:00", summer.localIsoOffset())
        val winter = TargetMoment.fromLocal(LocalDateTime.parse("2026-01-01T12:00:00"), "America/New_York")
        assertEquals("2026-01-01T12:00:00-05:00", winter.localIsoOffset())
    }

    @Test
    fun dstSpringForwardGapIsHandledByZoneRules() {
        val before = TargetMoment.fromLocal(LocalDateTime.parse("2026-03-08T01:59:59"), "America/New_York")
        val after = TargetMoment.fromLocal(LocalDateTime.parse("2026-03-08T03:00:00"), "America/New_York")
        assertEquals(1L, after.epochSeconds - before.epochSeconds)
        assertEquals("2026-03-08T01:59:59-05:00", before.localIsoOffset())
        assertEquals("2026-03-08T03:00:00-04:00", after.localIsoOffset())
    }

    @Test
    fun negativeOffsetPdfDate() {
        val ny = TargetMoment.fromLocal(LocalDateTime.parse("2026-07-04T09:00:00"), "America/New_York")
        assertEquals("D:20260704090000-04'00'", ny.pdfDate())
    }

    @Test
    fun utcZonePdfDateUsesZ() {
        val utc = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T15:04:59"), "UTC")
        assertEquals("D:20261217150459Z", utc.pdfDate())
        assertEquals("2026-12-17T15:04:59Z", utc.localIsoOffset())
    }

    @Test
    fun fromUtcMatchesEpoch() {
        val fromUtc = TargetMoment.fromUtc(LocalDateTime.parse("2026-12-17T15:04:59"))
        assertEquals(target.epochSeconds, fromUtc.epochSeconds)
        assertEquals("UTC", fromUtc.zoneId)
    }

    @Test
    fun nonIstTargetRoundTrips() {
        val moment = TargetMoment.fromLocal(LocalDateTime.parse("2031-02-28T23:59:59"), "Asia/Tokyo")
        assertEquals("2031-02-28T23:59:59+09:00", moment.localIsoOffset())
        assertEquals("2031-02-28T14:59:59Z", moment.utcIso())
        assertEquals("2031-02-28", moment.dateOnly())
        assertEquals(moment.epochSeconds, moment.localDateTime().atZone(ZoneId.of("Asia/Tokyo")).toEpochSecond())
    }

    @Test
    fun instantAndZoneAreConsistent() {
        val instant = target.instant()
        assertEquals(ZoneOffset.ofHoursMinutes(5, 30), instant.atZone(ZoneId.of(kolkata)).offset)
        assertTrue(target.localDateTime().year == 2026)
        assertEquals("2026-12-17", DateFormats.DMY_DATE.format(target.localDateTime().toLocalDate()))
    }

    @Test
    fun nowUsesDeviceClockAndCurrentZone() {
        val before = Instant.now().epochSecond
        val now = TargetMoment.now()
        val after = Instant.now().epochSecond
        assertTrue(now.epochSeconds in before..after)
        assertEquals(ZoneId.systemDefault().id, now.zoneId)
    }
}
