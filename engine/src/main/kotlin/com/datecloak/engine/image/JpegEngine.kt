package com.datecloak.engine.image

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.Bin
import com.datecloak.engine.util.XmpDateUtil
import java.io.File
import java.time.format.DateTimeFormatter

class JpegEngine : FormatEngine {
    override val id: String = "JpegEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val out = rewrite(input, target)
        if (!out.bytes.contentEquals(input)) file.writeBytes(out.bytes)
        return EngineApplyResult(out.fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val segments = try { parseSegments(data) } catch (_: Exception) { return null }
        val present = linkedSetOf<String>()

        val exifSegment = segments.segments.firstOrNull {
            it.marker == 0xE1 && it.data.size > 6 && Bin.ascii(it.data, 0, 5) == "Exif\u0000"
        }
        if (exifSegment != null) {
            val fields = try { ExifTiff.readDates(data, exifSegment.dataOffset + 6) } catch (_: Exception) { emptyMap() }
            for (key in listOf("exif.DateTimeOriginal", "exif.DateTimeDigitized", "exif.DateTime")) {
                if (fields.containsKey(key)) present += key
            }
        }

        val xmpSegment = segments.segments.firstOrNull {
            it.marker == 0xE1 && it.data.size > 29 &&
                String(it.data, 0, 28, Charsets.ISO_8859_1) == "http://ns.adobe.com/xap/1.0/"
        }
        if (xmpSegment != null) {
            val packetStart = xmpSegment.dataOffset + 29
            val packet = String(data, packetStart, xmpSegment.dataLength - 29, Charsets.UTF_8)
            val values = try { XmpDateUtil.read(packet) } catch (_: Exception) { emptyMap() }
            val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
            if ("CreateDate" in locals) present += "xmp.CreateDate"
            if ("ModifyDate" in locals) present += "xmp.ModifyDate"
            if ("MetadataDate" in locals) present += "xmp.MetadataDate"
        }

        val iptcSegment = segments.segments.firstOrNull {
            it.marker == 0xED && it.data.size > 14 &&
                String(it.data, 0, 14, Charsets.ISO_8859_1) == "Photoshop 3.0\u0000"
        }
        if (iptcSegment != null) {
            val iptc = try { IptcDateUtil.read(data, iptcSegment.dataOffset, iptcSegment.dataLength) } catch (_: Exception) { null }
            if (iptc != null) {
                if (iptc.dateCreated.isNotEmpty()) present += "iptc.DateCreated"
                if (iptc.digitalCreationDate.isNotEmpty()) present += "iptc.DigitizationDate"
            }
        }
        return present.toList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val segments = try {
            parseSegments(data)
        } catch (e: Exception) {
            return EngineVerifyResult.of(check("jpeg.structure", false, e.message))
        }
        checks += check("jpeg.structure", segments.soi && segments.sos != null, "segments=${segments.segments.size}")

        val exifSegment = segments.segments.firstOrNull {
            it.marker == 0xE1 && it.data.size > 6 && Bin.ascii(it.data, 0, 5) == "Exif\u0000"
        }
        val xmpSegment = segments.segments.firstOrNull {
            it.marker == 0xE1 && it.data.size > 29 &&
                String(it.data, 0, 28, Charsets.ISO_8859_1) == "http://ns.adobe.com/xap/1.0/"
        }
        val iptcSegment = segments.segments.firstOrNull {
            it.marker == 0xED && it.data.size > 14 &&
                String(it.data, 0, 14, Charsets.ISO_8859_1) == "Photoshop 3.0\u0000"
        }
        if (exifSegment != null) {
            val fields = ExifTiff.readDates(data, exifSegment.dataOffset + 6)
            checks += ExifVerify.check("jpeg.exif.target", fields, target)
        }
        if (xmpSegment != null) {
            val packetStart = xmpSegment.dataOffset + 29
            val packet = String(data, packetStart, xmpSegment.dataLength - 29, Charsets.UTF_8)
            val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { emptyMap() }
            checks += check(
                "jpeg.xmp.target",
                values.values.all { it == target.localIsoOffset() || it == target.dateOnly() },
                "values=${values.values.toSet()}",
            )
        }
        if (iptcSegment != null) {
            val iptc = IptcDateUtil.read(data, iptcSegment.dataOffset, iptcSegment.dataLength)
            val date = target.dateOnly().replace("-", "")
            val time = target.localDateTime().format(DateTimeFormatter.ofPattern("HHmmss"))
            val dateOk = { v: String -> v.isEmpty() || v == date }
            val timeOk = { v: String -> v.isEmpty() || v.startsWith(time) }
            checks += check(
                "jpeg.iptc.target",
                dateOk(iptc.dateCreated) && timeOk(iptc.timeCreated) &&
                    dateOk(iptc.digitalCreationDate) && timeOk(iptc.digitalCreationTime),
                "iptc=$iptc",
            )
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private data class Segment(val marker: Int, val offset: Int, val dataOffset: Int, val dataLength: Int, val data: ByteArray = ByteArray(0))

    private data class SegmentList(
        val soi: Boolean,
        val segments: List<Segment>,
        val sos: Int?,
        val scanStart: Int?,
    )

    private fun parseSegments(data: ByteArray): SegmentList {
        if (data.size < 4 || (data[0].toInt() and 0xFF) != 0xFF || (data[1].toInt() and 0xFF) != 0xD8) {
            throw EngineException("Missing JPEG SOI")
        }
        val segments = mutableListOf<Segment>()
        var p = 2
        var sosPos: Int? = null
        var scanStart: Int? = null
        while (p + 1 < data.size) {
            if ((data[p].toInt() and 0xFF) != 0xFF) throw EngineException("Expected JPEG marker at $p")
            while (p < data.size && (data[p].toInt() and 0xFF) == 0xFF) p++
            if (p >= data.size) break
            val marker = data[p].toInt() and 0xFF
            val markerPos = p - 1
            p++
            if (marker == 0xD9) break
            if (marker in 0xD0..0xD7 || marker == 0x01) continue
            if (p + 2 > data.size) throw EngineException("Truncated JPEG segment length")
            val len = Bin.u16(data, p, false)
            if (len < 2 || p + len > data.size) throw EngineException("Invalid JPEG segment length $len at $p")
            val dataOffset = p + 2
            val dataLength = len - 2
            segments += Segment(marker, markerPos, dataOffset, dataLength, data.copyOfRange(dataOffset, dataOffset + dataLength))
            p += len
            if (marker == 0xDA) {
                sosPos = markerPos
                scanStart = dataOffset + dataLength
                break
            }
        }
        return SegmentList(soi = true, segments = segments, sos = sosPos, scanStart = scanStart)
    }

    private data class Rewritten(val bytes: ByteArray, val fields: Int)

    private fun rewrite(data: ByteArray, target: TargetMoment): Rewritten {
        val parsed = parseSegments(data)
        if (parsed.sos == null) throw EngineException("JPEG has no SOS scan")
        val working = data.copyOf()
        var fields = 0
        val replacements = mutableMapOf<Int, ByteArray>() // original segment offset -> new payload
        for (seg in parsed.segments) {
            if (seg.marker == 0xE1 && seg.dataLength > 6 && Bin.ascii(seg.data, 0, 5) == "Exif\u0000") {
                val res = ExifTiff.patchInPlace(working, seg.dataOffset + 6, target)
                fields += res.fieldsChanged
            } else if (seg.marker == 0xE1 && seg.dataLength > 29 &&
                String(seg.data, 0, 28, Charsets.ISO_8859_1) == "http://ns.adobe.com/xap/1.0/"
            ) {
                val payload = working.copyOfRange(seg.dataOffset, seg.dataOffset + seg.dataLength)
                val headerLen = 29
                val packet = String(payload, headerLen, payload.size - headerLen, Charsets.UTF_8)
                val updated = XmpDateUtil.update(packet, target)
                val newPayload = payload.copyOfRange(0, headerLen) + updated.toByteArray(Charsets.UTF_8)
                replacements[seg.offset] = newPayload
                fields++
            } else if (seg.marker == 0xED && seg.dataLength > 14 &&
                String(seg.data, 0, 14, Charsets.ISO_8859_1) == "Photoshop 3.0\u0000"
            ) {
                val payload = working.copyOfRange(seg.dataOffset, seg.dataOffset + seg.dataLength)
                fields += IptcDateUtil.patchInPlace(payload, target)
                replacements[seg.offset] = payload
            }
        }
        // Rebuild all segments up to SOS, preserving scan bytes verbatim.
        val out = java.io.ByteArrayOutputStream(working.size + 64)
        out.write(0xFF); out.write(0xD8)
        for (seg in parsed.segments) {
            val payload = replacements[seg.offset] ?: working.copyOfRange(seg.dataOffset, seg.dataOffset + seg.dataLength)
            val len = payload.size + 2
            if (len > 0xFFFF) throw EngineException("JPEG segment too large: ${seg.marker}")
            out.write(0xFF); out.write(seg.marker)
            out.write((len shr 8) and 0xFF); out.write(len and 0xFF)
            out.write(payload)
            if (seg.marker == 0xDA) break
        }
        val scanStart = parsed.scanStart!!
        out.write(working, scanStart, working.size - scanStart)
        return Rewritten(out.toByteArray(), fields)
    }

}

data class IptcDates(
    val dateCreated: String,
    val timeCreated: String,
    val digitalCreationDate: String,
    val digitalCreationTime: String,
)

/** Minimal Photoshop 8BIM/IPTC-NAA date patcher used by JPEG APP13. */
object IptcDateUtil {
    private const val SIG = "8BIM"

    fun read(data: ByteArray, start: Int, length: Int): IptcDates {
        val iptc = findIptcBlock(data, start, length) ?: throw EngineException("IPTC block not found")
        val map = mutableMapOf<Pair<Int, Int>, String>()
        var p = iptc.first
        val end = iptc.first + iptc.second
        while (p + 5 <= end) {
            if ((data[p].toInt() and 0xFF) != 0x1C) { p++; continue }
            val record = data[p + 1].toInt() and 0xFF
            val dataset = data[p + 2].toInt() and 0xFF
            val len = Bin.u16(data, p + 3, false)
            if (p + 5 + len > end) break
            map[record to dataset] = String(data, p + 5, len, Charsets.ISO_8859_1)
            p += 5 + len
        }
        return IptcDates(
            dateCreated = map[2 to 55] ?: "",
            timeCreated = map[2 to 60] ?: "",
            digitalCreationDate = map[2 to 62] ?: "",
            digitalCreationTime = map[2 to 63] ?: "",
        )
    }

    fun patchInPlace(data: ByteArray, target: TargetMoment): Int {
        val iptc = findIptcBlock(data, 0, data.size) ?: return 0
        var p = iptc.first
        val end = iptc.first + iptc.second
        var changed = 0
        val date = target.dateOnly().replace("-", "")
        val off = target.instant().atZone(target.zone).offset
        val total = off.totalSeconds
        val sign = if (total < 0) '-' else '+'
        val abs = kotlin.math.abs(total)
        val offsetText = "%c%02d%02d".format(sign, abs / 3600, (abs % 3600) / 60)
        val localTime = target.localDateTime().format(DateTimeFormatter.ofPattern("HHmmss"))
        val timeWithOffset = localTime + offsetText
        while (p + 5 <= end) {
            if ((data[p].toInt() and 0xFF) != 0x1C) { p++; continue }
            val record = data[p + 1].toInt() and 0xFF
            val dataset = data[p + 2].toInt() and 0xFF
            val len = Bin.u16(data, p + 3, false)
            if (p + 5 + len > end) break
            val newValue = when (record to dataset) {
                2 to 55, 2 to 62 -> date
                2 to 60, 2 to 63 -> if (len == 6) localTime else timeWithOffset
                else -> null
            }
            if (newValue != null && newValue.toByteArray(Charsets.ISO_8859_1).size == len) {
                val old = String(data, p + 5, len, Charsets.ISO_8859_1)
                if (old != newValue) {
                    System.arraycopy(newValue.toByteArray(Charsets.ISO_8859_1), 0, data, p + 5, len)
                    changed++
                }
            }
            p += 5 + len
        }
        return changed
    }

    private fun findIptcBlock(data: ByteArray, start: Int, length: Int): Pair<Int, Int>? {
        var p = start + 14
        val end = start + length
        while (p + 12 <= end) {
            if (String(data, p, 4, Charsets.ISO_8859_1) != SIG) { p++; continue }
            val id = Bin.u16(data, p + 4, false)
            val nameStart = p + 6
            val nameLen = data[nameStart].toInt() and 0xFF
            var q = nameStart + 1 + nameLen
            if (((1 + nameLen) % 2) != 0) q++
            if (q + 4 > end) return null
            val size = Bin.u32(data, q, false).toInt()
            val dataStart = q + 4
            if (dataStart + size > end) return null
            if (id == 0x0404) return dataStart to size
            p = dataStart + size + (size and 1)
        }
        return null
    }
}
