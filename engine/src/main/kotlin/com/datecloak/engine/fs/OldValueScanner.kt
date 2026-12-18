package com.datecloak.engine.fs

import com.datecloak.engine.model.DateFormats
import com.datecloak.engine.util.Magic
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.zip.Inflater
import java.util.zip.ZipFile

enum class OldValueKind {
    EXIF_LOCAL,
    ISO_DATETIME,
    ISO_DATE,
    COMPACT_DATE,
    PDF_DATE,
    RTF_DATE,
    ZIP_DOS,
    QUICKTIME,
    ZIP_UT_EPOCH,
    FILETIME,
    FLV_AMF_MS,
    MKV_NS,
}

data class OldValueMatch(
    val kind: OldValueKind,
    val offset: Long,
    val raw: String,
    val location: String = "raw",
    val parsedEpochSeconds: Long? = null,
)

/**
 * Finds date-like tokens for preview/reporting and for the generated old-value
 * verification gate. Binary epochs are only recognised in their structural
 * containers (ZIP headers, BMFF boxes, FLV metadata, ASF File Properties,
 * Matroska DateUTC) so random bytes do not produce false positives.
 */
class OldValueScanner {
    companion object {
        /** Sentinel epoch used by the proof corpus (2001-02-03 04:05:06 UTC), plus its IST instant. */
        val LEGACY_EPOCHS: List<Long> = listOf(981_173_106L, 981_153_306L)

        /** Sentinel date strings from the proof corpus (UTC/IST variants). */
        val LEGACY_ASCII_TOKENS: List<String> = listOf(
            "2001:02:03", "2001-02-03", "20010203", "20010203040506",
            "2001-02-03T04:05:06Z", "2001-02-03T04:05:06", "2001:02:03 04:05:06",
            "2002-03-04", "2002:03:04", "20020304", "2002-03-04T05:06:07",
            "2002-03-04T05:06:07Z", "2002:03:04 05:06:07",
            "2003-04-05", "2003:04:05", "20030405", "2003-04-05T06:07:08",
            "2003-04-05T06:07:08Z", "2003:04:05 06:07:08",
            "2004-05-06", "2004:05:06", "20040506", "2004-05-06T07:08:09",
            "2004-05-06T07:08:09Z", "2004:05:06 07:08:09",
        )
    }

    private data class Candidate(
        val start: Int,
        val end: Int,
        val kind: OldValueKind,
        val raw: String,
        val parsedEpochSeconds: Long? = null,
    )

    private val exifRegex = Regex("""\b\d{4}:\d{2}:\d{2} \d{2}:\d{2}:\d{2}\b""")
    private val pdfRegex = Regex("""D:\d{14}(?:[+-]\d{2}'\d{2}'|Z)?""")
    private val isoDateTimeRegex =
        Regex("""\b\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})?\b""")
    private val isoDateRegex = Regex("""\b(?:19|20)\d{2}-\d{2}-\d{2}\b""")
    private val compactDateRegex = Regex("""\b(?:19|20)\d{6}\b""")
    private val rtfRegex = Regex(
        """\\(?:creatim|revtim|printim|buptim)(?:\\yr\d{1,4})(?:\\mo\d{1,2})?(?:\\dy\d{1,2})?(?:\\hr\d{1,2})?(?:\\min\d{1,2})?(?:\\sec\d{1,2})?""",
    )

    fun scan(bytes: ByteArray, location: String = "raw"): List<OldValueMatch> {
        val text = String(bytes, Charsets.ISO_8859_1)
        val candidates = mutableListOf<Candidate>()

        for (m in exifRegex.findAll(text)) {
            candidates += Candidate(m.range.first, m.range.last + 1, OldValueKind.EXIF_LOCAL, m.value)
        }
        for (m in pdfRegex.findAll(text)) {
            candidates += Candidate(m.range.first, m.range.last + 1, OldValueKind.PDF_DATE, m.value)
        }
        for (m in isoDateTimeRegex.findAll(text)) {
            val epoch = parseOffsetEpoch(m.value)
            candidates += Candidate(m.range.first, m.range.last + 1, OldValueKind.ISO_DATETIME, m.value, epoch)
        }
        for (m in isoDateRegex.findAll(text)) {
            if (parseDate(m.value) != null) {
                candidates += Candidate(m.range.first, m.range.last + 1, OldValueKind.ISO_DATE, m.value)
            }
        }
        for (m in compactDateRegex.findAll(text)) {
            if (parseCompactDate(m.value) != null) {
                candidates += Candidate(m.range.first, m.range.last + 1, OldValueKind.COMPACT_DATE, m.value)
            }
        }
        for (m in rtfRegex.findAll(text)) {
            candidates += Candidate(m.range.first, m.range.last + 1, OldValueKind.RTF_DATE, m.value)
        }

        // Structural binary containers.
        collectZipHeaderDates(bytes, location, candidates)
        collectBmffDates(bytes, location, candidates)
        collectAsfDates(bytes, location, candidates)
        collectFlvAmfDates(bytes, location, candidates)
        collectMatroskaDates(bytes, location, candidates)

        val sorted = candidates.sortedWith(
            compareBy<Candidate> { it.start }.thenByDescending { it.end - it.start },
        )
        val kept = mutableListOf<Candidate>()
        var lastEnd = -1
        for (c in sorted) {
            if (c.start < lastEnd) continue
            kept += c
            lastEnd = c.end
        }
        return kept.map {
            OldValueMatch(
                kind = it.kind,
                offset = it.start.toLong(),
                raw = it.raw,
                location = location,
                parsedEpochSeconds = it.parsedEpochSeconds,
            )
        }
    }

    fun scanFile(file: File, deep: Boolean = true): List<OldValueMatch> {
        val bytes = file.readBytes()
        val matches = mutableListOf<OldValueMatch>()
        matches += scan(bytes, "raw")
        if (deep) {
            scanDeep(file, bytes, matches) { data, location ->
                scan(data, location)
            }
        }
        return matches.distinctBy { Triple(it.location, it.offset, it.kind) }
            .sortedWith(compareBy({ it.location }, { it.offset }, { it.kind.ordinal }))
    }

    /**
     * Exact legacy-sentinel scan used for the verification gate: looks for the
     * corpus sentinel date strings and exact binary encodings (Unix LE/BE,
     * QuickTime, Matroska ns, ZIP DOS, ASF FILETIME, FLV AMF ms). Unlike
     * [scan], this does not report arbitrary date-like tokens (including the
     * target date or legitimate document content such as spreadsheet cells).
     */
    fun scanOld(
        bytes: ByteArray,
        location: String = "raw",
        legacyEpochs: List<Long> = LEGACY_EPOCHS,
        asciiTokens: List<String> = LEGACY_ASCII_TOKENS,
    ): List<OldValueMatch> {
        val out = mutableListOf<OldValueMatch>()
        for (token in asciiTokens) {
            val needle = token.toByteArray(Charsets.ISO_8859_1)
            var from = 0
            while (true) {
                val pos = indexOf(bytes, needle, from)
                if (pos < 0) break
                out += OldValueMatch(
                    kind = asciiKind(token),
                    offset = pos.toLong(),
                    raw = token,
                    location = location,
                )
                from = pos + 1
            }
        }
        for (epoch in legacyEpochs) {
            for ((kind, needle) in legacyBinaryPatterns(epoch)) {
                var from = 0
                while (true) {
                    val pos = indexOf(bytes, needle, from)
                    if (pos < 0) break
                    out += OldValueMatch(
                        kind = kind,
                        offset = pos.toLong(),
                        raw = "epoch=$epoch",
                        location = location,
                        parsedEpochSeconds = epoch,
                    )
                    from = pos + 1
                }
            }
        }
        return out.distinctBy { Triple(it.location, it.offset, it.kind) }
            .sortedWith(compareBy({ it.location }, { it.offset }, { it.kind.ordinal }))
    }

    fun scanOldFile(file: File, deep: Boolean = true): List<OldValueMatch> {
        val bytes = file.readBytes()
        val matches = mutableListOf<OldValueMatch>()
        matches += scanOld(bytes, "raw")
        if (deep) {
            scanDeep(file, bytes, matches) { data, location ->
                scanOld(data, location)
            }
        }
        return matches.distinctBy { Triple(it.location, it.offset, it.kind) }
            .sortedWith(compareBy({ it.location }, { it.offset }, { it.kind.ordinal }))
    }

    private fun scanDeep(
        file: File,
        bytes: ByteArray,
        out: MutableList<OldValueMatch>,
        scanner: (ByteArray, String) -> List<OldValueMatch>,
    ) {
        val probe = Magic.probe(file)
        when (probe.format) {
            "zip", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub" -> {
                val entries = mutableListOf<OldValueMatch>()
                scanZipEntries(file) { data, location -> entries += scanner(data, location) }
                out += entries
            }
            "pdf" -> {
                val streams = mutableListOf<OldValueMatch>()
                scanPdfStreams(bytes) { data, location -> streams += scanner(data, location) }
                out += streams
            }
        }
    }

    private fun scanZipEntries(
        file: File,
        callback: (ByteArray, String) -> Unit,
    ) {
        try {
            ZipFile(file).use { zf ->
                for (entry in zf.entries()) {
                    if (entry.isDirectory) continue
                    if (entry.size > 64L * 1024 * 1024) continue
                    val data = zf.getInputStream(entry).use { it.readBytes() }
                    callback(data, "zip:${entry.name}")
                }
            }
        } catch (_: Exception) {
            // Corrupt/unsupported ZIP: raw scan already covered what is readable.
        }
    }

    private fun scanPdfStreams(
        bytes: ByteArray,
        callback: (ByteArray, String) -> Unit,
    ) {
        val text = String(bytes, Charsets.ISO_8859_1)
        var searchFrom = 0
        while (true) {
            val streamAt = text.indexOf("stream", searchFrom)
            if (streamAt < 0) break
            val endAt = text.indexOf("endstream", streamAt + 6)
            if (endAt < 0) break
            var dataStart = streamAt + 6
            if (dataStart < bytes.size && bytes[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < bytes.size && bytes[dataStart] == '\n'.code.toByte()) dataStart++
            if (dataStart < endAt) {
                val compressed = bytes.copyOfRange(dataStart, endAt)
                val inflated = inflate(compressed)
                if (inflated != null && inflated.isNotEmpty()) {
                    callback(inflated, "pdf:stream@$streamAt")
                }
            }
            searchFrom = endAt + 9
            if (searchFrom <= streamAt) break
        }
    }

    private fun asciiKind(token: String): OldValueKind = when {
        token.startsWith("D:") -> OldValueKind.PDF_DATE
        Regex("""\d{4}:\d{2}:\d{2}.*""").matches(token) -> OldValueKind.EXIF_LOCAL
        token.contains("T") -> OldValueKind.ISO_DATETIME
        token.contains("-") -> OldValueKind.ISO_DATE
        else -> OldValueKind.COMPACT_DATE
    }

    private fun legacyBinaryPatterns(epoch: Long): List<Pair<OldValueKind, ByteArray>> {
        val out = mutableListOf<Pair<OldValueKind, ByteArray>>()
        out += OldValueKind.ZIP_UT_EPOCH to ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(epoch.toInt()).array()
        out += OldValueKind.ZIP_UT_EPOCH to ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(epoch.toInt()).array()
        out += OldValueKind.QUICKTIME to ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            .putInt((epoch + DateFormats.QUICKTIME_OFFSET_SECONDS).toInt()).array()
        out += OldValueKind.QUICKTIME to ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt((epoch + DateFormats.QUICKTIME_OFFSET_SECONDS).toInt()).array()
        out += OldValueKind.MKV_NS to ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putLong((epoch - DateFormats.MKV_EPOCH_SECONDS) * DateFormats.NANOS_PER_SECOND).array()
        out += OldValueKind.FILETIME to ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putLong((epoch + DateFormats.FILETIME_EPOCH_DIFF_SECONDS) * 10_000_000L).array()
        out += OldValueKind.FLV_AMF_MS to ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putDouble(epoch * 1000.0).array()
        for (zone in listOf(ZoneOffset.UTC, ZoneId.of("Asia/Kolkata"))) {
            val local = LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch), zone)
            if (local.year in DateFormats.DOS_MIN_YEAR..DateFormats.DOS_MAX_YEAR) {
                val (date, time) = DateFormats.dosDateWords(local)
                val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(time.toShort()).putShort(date.toShort()).array()
                out += OldValueKind.ZIP_DOS to bytes
            }
        }
        return out
    }

    private fun inflate(data: ByteArray): ByteArray? {
        for (skip in 0..2) {
            if (skip >= data.size) break
            val inflater = Inflater()
            try {
                inflater.setInput(data, skip, data.size - skip)
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (!inflater.finished() && total < 32 * 1024 * 1024) {
                    val n = inflater.inflate(buffer)
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buffer, 0, n)
                        total += n
                    }
                }
                if (out.size() > 0) return out.toByteArray()
            } catch (_: Exception) {
                // Try next alignment.
            } finally {
                inflater.end()
            }
        }
        return null
    }

    private fun collectZipHeaderDates(bytes: ByteArray, location: String, out: MutableList<Candidate>) {
        var i = 0
        while (i + 30 <= bytes.size) {
            val sig = u32le(bytes, i)
            if (sig == 0x04034b50L && i + 30 <= bytes.size) {
                val time = u16le(bytes, i + 10)
                val date = u16le(bytes, i + 12)
                decodeDos(date, time)?.let { dt ->
                    out += Candidate(i + 10, i + 14, OldValueKind.ZIP_DOS, fmtDos(dt))
                }
                val nameLen = u16le(bytes, i + 26)
                val extraLen = u16le(bytes, i + 28)
                val next = i + 30 + nameLen + extraLen
                if (next <= i) break
                i = if (next > i) next else i + 1
            } else if (sig == 0x02014b50L && i + 46 <= bytes.size) {
                val time = u16le(bytes, i + 12)
                val date = u16le(bytes, i + 14)
                decodeDos(date, time)?.let { dt ->
                    out += Candidate(i + 12, i + 16, OldValueKind.ZIP_DOS, fmtDos(dt))
                }
                i += 1
            } else {
                i += 1
            }
        }
        // Exact epoch stored in UT extra 0x5455 (flags bit0) is found by scanning
        // local headers' extra fields.
        i = 0
        while (i + 30 <= bytes.size) {
            if (u32le(bytes, i) != 0x04034b50L) { i++; continue }
            val nameLen = u16le(bytes, i + 26)
            val extraLen = u16le(bytes, i + 28)
            val extraStart = i + 30 + nameLen
            val extraEnd = minOf(bytes.size, extraStart + extraLen)
            var p = extraStart
            while (p + 4 <= extraEnd) {
                val id = u16le(bytes, p)
                val size = u16le(bytes, p + 2)
                val dataStart = p + 4
                if (dataStart + size > extraEnd) break
                if (id == 0x5455 && size >= 5) {
                    val flags = bytes[dataStart].toInt() and 0xFF
                    if (flags and 1 != 0) {
                        val epoch = u32le(bytes, dataStart + 1)
                        out += Candidate(
                            p, dataStart + size, OldValueKind.ZIP_UT_EPOCH,
                            epoch.toString(), parsedEpochSeconds = epoch,
                        )
                    }
                }
                p = dataStart + size
            }
            i += 1
        }
    }

    private fun collectBmffDates(bytes: ByteArray, location: String, out: MutableList<Candidate>) {
        if (bytes.size < 16) return
        // Only descend when an ISO BMFF ftyp box is present.
        if (ascii(bytes, 4, 4) != "ftyp") return
        walkBmff(bytes, 0, bytes.size, 0, out)
    }

    private fun walkBmff(
        bytes: ByteArray,
        start: Int,
        end: Int,
        depth: Int,
        out: MutableList<Candidate>,
    ) {
        if (depth > 6) return
        var p = start
        while (p + 8 <= end) {
            var size = u32be(bytes, p).toLong()
            val type = ascii(bytes, p + 4, 4)
            var header = 8
            if (size == 1L) {
                if (p + 16 > end) return
                size = u64be(bytes, p + 8)
                header = 16
            } else if (size == 0L) {
                size = (end - p).toLong()
            }
            if (size < header || p + size > end) return
            val payloadStart = p + header
            if (type in setOf("moov", "trak", "mdia", "minf", "stbl", "udta", "meta")) {
                val childStart = if (type == "meta") payloadStart + 4 else payloadStart
                walkBmff(bytes, childStart, (p + size).toInt(), depth + 1, out)
            } else if (type == "mvhd" || type == "tkhd" || type == "mdhd") {
                if (payloadStart + 4 <= p + size) {
                    val version = bytes[payloadStart].toInt() and 0xFF
                    val creationOffset: Int
                    val modificationOffset: Int
                    if (version == 1) {
                        creationOffset = payloadStart + 4
                        modificationOffset = payloadStart + 12
                    } else {
                        creationOffset = payloadStart + 4
                        modificationOffset = payloadStart + 8
                    }
                    if (version == 1) {
                        if (modificationOffset + 8 <= p + size) {
                            addQuickTime(bytes, creationOffset, "$type.creation", out, 8)
                            addQuickTime(bytes, modificationOffset, "$type.modification", out, 8)
                        }
                    } else {
                        if (modificationOffset + 4 <= p + size) {
                            addQuickTime(bytes, creationOffset, "$type.creation", out, 4)
                            addQuickTime(bytes, modificationOffset, "$type.modification", out, 4)
                        }
                    }
                }
            }
            p = (p + size).toInt()
        }
    }

    private fun addQuickTime(
        bytes: ByteArray,
        offset: Int,
        label: String,
        out: MutableList<Candidate>,
        width: Int,
    ) {
        val value = if (width == 8) u64be(bytes, offset) else u32be(bytes, offset).toLong()
        val epoch = value - DateFormats.QUICKTIME_OFFSET_SECONDS
        if (epoch in 946_684_800L..4_102_444_800L) {
            out += Candidate(
                offset, offset + width, OldValueKind.QUICKTIME,
                value.toString(), parsedEpochSeconds = epoch,
            )
        }
    }

    private fun collectAsfDates(bytes: ByteArray, location: String, out: MutableList<Candidate>) {
        val headerGuid = hex("3026B2758E66CF11A6D900AA0062CE6C")
        if (!contains(bytes, headerGuid, 0)) return
        val filePropsGuid = hex("A1DCAB8C47A9CF118EE400C00C205365")
        var from = 0
        while (true) {
            val pos = indexOf(bytes, filePropsGuid, from)
            if (pos < 0) break
            val valPos = pos + 48
            if (valPos + 8 <= bytes.size) {
                val fileTime = u64le(bytes, valPos)
                val epoch = fileTime / 10_000_000L - DateFormats.FILETIME_EPOCH_DIFF_SECONDS
                if (epoch in 946_684_800L..4_102_444_800L) {
                    out += Candidate(
                        valPos, valPos + 8, OldValueKind.FILETIME,
                        fileTime.toString(), parsedEpochSeconds = epoch,
                    )
                }
            }
            from = pos + 1
        }
    }

    private fun collectFlvAmfDates(bytes: ByteArray, location: String, out: MutableList<Candidate>) {
        val key = "metadatadate".toByteArray(Charsets.ISO_8859_1)
        var from = 0
        while (true) {
            val pos = indexOf(bytes, key, from)
            if (pos < 0) break
            val limit = minOf(bytes.size - 8, pos + key.size + 24)
            var marker = -1
            for (i in (pos + key.size) until limit) {
                if ((bytes[i].toInt() and 0xFF) == 0x0B) { marker = i; break }
                if ((bytes[i].toInt() and 0xFF) == 0x00 || (bytes[i].toInt() and 0xFF) == 0x02) {
                    // Skip AMF string type marker then find 0x0B after the string length bytes.
                }
            }
            if (marker >= 0 && marker + 9 <= bytes.size) {
                val value = Double.fromBits(u64be(bytes, marker + 1))
                if (!value.isNaN() && value > 0.0 && value < 4_102_444_800_000.0) {
                    val epoch = (value / 1000.0).toLong()
                    if (epoch in 946_684_800L..4_102_444_800L) {
                        out += Candidate(
                            marker + 1, marker + 9, OldValueKind.FLV_AMF_MS,
                            "%.3f".format(value), parsedEpochSeconds = epoch,
                        )
                    }
                }
            }
            from = pos + key.size
        }
    }

    private fun collectMatroskaDates(bytes: ByteArray, location: String, out: MutableList<Candidate>) {
        if (bytes.size < 12) return
        // DateUTC element id 0x4461 with size 0x88 (8-byte signed nanoseconds since 2001).
        val id = intArrayOf(0x44, 0x61, 0x88)
        var i = 0
        while (i + 11 <= bytes.size) {
            if ((bytes[i].toInt() and 0xFF) == id[0] &&
                (bytes[i + 1].toInt() and 0xFF) == id[1] &&
                (bytes[i + 2].toInt() and 0xFF) == id[2]
            ) {
                val ns = ByteBuffer.wrap(bytes, i + 3, 8).order(ByteOrder.BIG_ENDIAN).long
                val epoch = ns / 1_000_000_000L + DateFormats.MKV_EPOCH_SECONDS
                if (epoch in 946_684_800L..4_102_444_800L) {
                    out += Candidate(i, i + 11, OldValueKind.MKV_NS, ns.toString(), parsedEpochSeconds = epoch)
                }
                i += 11
            } else {
                i++
            }
        }
    }

    private fun parseOffsetEpoch(value: String): Long? = try {
        if (value.endsWith("Z") || value.contains("+") || value.lastIndexOf('-') > 10) {
            OffsetDateTime.parse(value).toEpochSecond()
        } else {
            LocalDateTime.parse(value).toEpochSecond(ZoneOffset.UTC)
        }
    } catch (_: DateTimeParseException) {
        null
    }

    private fun parseDate(value: String): LocalDate? = try {
        LocalDate.parse(value)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun parseCompactDate(value: String): LocalDate? = try {
        LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun decodeDos(date: Int, time: Int): LocalDateTime? {
        val year = ((date shr 9) and 0x7F) + 1980
        val month = (date shr 5) and 0x0F
        val day = date and 0x1F
        val hour = (time shr 11) and 0x1F
        val minute = (time shr 5) and 0x3F
        val second = (time and 0x1F) * 2
        if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 59) return null
        return try {
            LocalDateTime.of(year, month, day, hour, minute, second)
        } catch (_: Exception) {
            null
        }
    }

    private fun fmtDos(dt: LocalDateTime): String =
        "%04d-%02d-%02d %02d:%02d:%02d".format(
            dt.year, dt.monthValue, dt.dayOfMonth, dt.hour, dt.minute, dt.second,
        )

    private fun u16le(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32le(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24)

    private fun u32be(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or
            ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or
            (b[o + 3].toLong() and 0xFF)

    private fun u64be(b: ByteArray, o: Int): Long =
        ByteBuffer.wrap(b, o, 8).order(ByteOrder.BIG_ENDIAN).long

    private fun u64le(b: ByteArray, o: Int): Long =
        ByteBuffer.wrap(b, o, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun ascii(b: ByteArray, o: Int, n: Int): String =
        if (o < 0 || o + n > b.size) "" else String(b, o, n, Charsets.ISO_8859_1)

    private fun contains(haystack: ByteArray, needle: ByteArray, from: Int): Boolean =
        indexOf(haystack, needle, from) >= 0

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return from
        var i = from.coerceAtLeast(0)
        val max = haystack.size - needle.size
        while (i <= max) {
            var ok = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) { ok = false; break }
            }
            if (ok) return i
            i++
        }
        return -1
    }

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
