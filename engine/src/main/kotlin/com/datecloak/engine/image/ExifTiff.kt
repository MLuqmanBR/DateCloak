package com.datecloak.engine.image

import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.util.Bin
import com.datecloak.engine.util.BytePatch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class ExifException(message: String) : Exception(message)

data class ExifPatchField(
    val key: String,
    val oldValue: String,
    val newValue: String,
    val offset: Int,
)

data class ExifTagValue(
    val valueOffset: Int,
    val byteLength: Int,
    val type: Int,
    val count: Int,
)

data class ExifPatchResult(
    val fieldsChanged: Int,
    val fields: List<ExifPatchField>,
)

/**
 * Minimal but strict TIFF/EXIF date parser and in-place patcher. Supports both
 * II and MM byte orders, IFD chains, ExifIFD, GPS IFD, Interop IFD and SubIFDs.
 * Only fixed-length ASCII/RATIONAL date values are rewritten; MakerNote and all
 * other bytes are never touched.
 */
object ExifTiff {
    private const val TYPE_ASCII = 2
    private const val TYPE_RATIONAL = 5
    private const val TAG_MODIFY_DATE = 0x0132
    private const val TAG_EXIF_IFD = 0x8769
    private const val TAG_GPS_IFD = 0x8825
    private const val TAG_INTEROP_IFD = 0xA005
    private const val TAG_SUB_IFDS = 0x014A

    private data class RawEntry(
        val ifd: String,
        val tag: Int,
        val type: Int,
        val count: Int,
        val valueOffset: Int,
        val byteLength: Int,
    )

    private data class PatchField(
        val key: String,
        val newValue: String,
        val offset: Int,
        val byteLength: Int,
        val type: Int,
        val little: Boolean,
    )

    private val utcDateFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd")
    private val gpsTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val offsetFormatter = DateTimeFormatter.ofPattern("xxx")

    fun isTiff(data: ByteArray, offset: Int = 0): Boolean {
        if (offset < 0 || offset + 8 > data.size) return false
        val bo = Bin.ascii(data, offset, 2)
        if (bo != "II" && bo != "MM") return false
        return Bin.u16(data, offset + 2, bo == "II") == 42
    }

    fun findTag(data: ByteArray, tiffStart: Int, tag: Int, ifd: String = "IFD"): ExifTagValue? {
        val parsed = parse(data, tiffStart)
        val e = parsed.entries.firstOrNull { it.ifd == ifd && it.tag == tag } ?: return null
        return ExifTagValue(e.valueOffset, e.byteLength, e.type, e.count)
    }

    fun readDates(data: ByteArray, tiffStart: Int = 0): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val parsed = parse(data, tiffStart)
        for (entry in parsed.entries) {
            val key = dateKey(entry) ?: continue
            out[key] = valueString(data, tiffStart, entry, parsed.little)
        }
        return out
    }

    /** Applies all existing EXIF date patches in place on [data]. */
    fun patchInPlace(data: ByteArray, tiffStart: Int, target: TargetMoment): ExifPatchResult {
        val parsed = parse(data, tiffStart)
        val fields = mutableListOf<PatchField>()
        val oldValues = mutableListOf<String>()
        val resultFields = mutableListOf<ExifPatchField>()
        for (entry in parsed.entries) {
            val key = dateKey(entry) ?: continue
            val newValue = newValueFor(key, target)
            val oldValue = valueString(data, tiffStart, entry, parsed.little)
            if (key == "exif.GPSTimeStamp") {
                if (entry.type != TYPE_RATIONAL || entry.count < 3 || entry.byteLength < 24) {
                    throw ExifException("Unsupported GPSTimeStamp layout")
                }
                fields += PatchField(key, newValue, entry.valueOffset, 24, entry.type, parsed.little)
            } else {
                if (entry.type != TYPE_ASCII) {
                    throw ExifException("Date tag ${String.format("0x%04X", entry.tag)} is not ASCII")
                }
                val needed = newValue.toByteArray(Charsets.ISO_8859_1).size + 1
                if (needed > entry.byteLength) {
                    throw ExifException(
                        "Date field $key has ${entry.byteLength} bytes but new value needs $needed",
                    )
                }
                fields += PatchField(
                    key, newValue, entry.valueOffset, entry.byteLength, entry.type, parsed.little,
                )
            }
            oldValues += oldValue
            resultFields += ExifPatchField(key, oldValue, newValue, tiffStart + entry.valueOffset)
        }
        val patches = mutableListOf<BytePatch>()
        for (f in fields) {
            val abs = tiffStart + f.offset
            if (abs < 0 || abs + f.byteLength > data.size) {
                throw ExifException("Date field ${f.key} is outside file bounds")
            }
            val expected = data.copyOfRange(abs, abs + f.byteLength)
            val replacement = if (f.type == TYPE_RATIONAL) {
                encodeGpsTime(f.newValue, f.little)
            } else {
                val raw = f.newValue.toByteArray(Charsets.ISO_8859_1)
                ByteArray(f.byteLength).also { out -> System.arraycopy(raw, 0, out, 0, raw.size) }
            }
            patches += BytePatch(abs.toLong(), expected, replacement)
        }
        for (p in patches.distinctBy { it.offset }) {
            System.arraycopy(p.replacement, 0, data, p.offset.toInt(), p.replacement.size)
        }
        return ExifPatchResult(fields.size, resultFields)
    }

    fun validate(data: ByteArray, tiffStart: Int = 0): Boolean = try {
        parse(data, tiffStart).entries.isNotEmpty()
    } catch (_: Exception) {
        false
    }

    private fun dateKey(entry: RawEntry): String? = when {
        entry.ifd == "IFD" && entry.tag == TAG_MODIFY_DATE -> "exif.DateTime"
        entry.ifd == "ExifIFD" && entry.tag == 0x9003 -> "exif.DateTimeOriginal"
        entry.ifd == "ExifIFD" && entry.tag == 0x9004 -> "exif.DateTimeDigitized"
        entry.ifd == "ExifIFD" && entry.tag == 0x9010 -> "exif.OffsetTime"
        entry.ifd == "ExifIFD" && entry.tag == 0x9011 -> "exif.OffsetTimeOriginal"
        entry.ifd == "ExifIFD" && entry.tag == 0x9012 -> "exif.OffsetTimeDigitized"
        entry.ifd == "ExifIFD" && entry.tag == 0x9290 -> "exif.SubSecTime"
        entry.ifd == "ExifIFD" && entry.tag == 0x9291 -> "exif.SubSecTimeOriginal"
        entry.ifd == "ExifIFD" && entry.tag == 0x9292 -> "exif.SubSecTimeDigitized"
        entry.ifd == "GPS" && entry.tag == 0x001D -> "exif.GPSDateStamp"
        entry.ifd == "GPS" && entry.tag == 0x0007 -> "exif.GPSTimeStamp"
        else -> null
    }

    private fun newValueFor(key: String, target: TargetMoment): String = when {
        key == "exif.GPSTimeStamp" -> gpsTimeFormatter.format(target.instant().atOffset(ZoneOffset.UTC).toLocalTime())
        key == "exif.GPSDateStamp" -> utcDateFormatter.format(LocalDateTime.ofInstant(target.instant(), ZoneOffset.UTC))
        key.contains("OffsetTime") -> offsetFormatter.format(target.instant().atZone(target.zone).offset)
        key.startsWith("exif.SubSec") -> "000"
        else -> target.exifLocal()
    }

    private data class Parsed(val little: Boolean, val entries: List<RawEntry>)

    private fun parse(data: ByteArray, tiffStart: Int): Parsed {
        if (!isTiff(data, tiffStart)) throw ExifException("Not a TIFF header at $tiffStart")
        val bo = Bin.ascii(data, tiffStart, 2)
        val little = bo == "II"
        val ifd0 = Bin.u32(data, tiffStart + 4, little)
        if (ifd0 <= 0 || ifd0 >= data.size) throw ExifException("Invalid IFD0 offset")
        val entries = mutableListOf<RawEntry>()
        val visited = mutableSetOf<Int>()
        parseIfd(data, tiffStart, little, ifd0.toInt(), "IFD", entries, visited, 0)
        return Parsed(little, entries)
    }

    private fun parseIfd(
        data: ByteArray,
        tiffStart: Int,
        little: Boolean,
        offset: Int,
        ifdName: String,
        out: MutableList<RawEntry>,
        visited: MutableSet<Int>,
        depth: Int,
    ) {
        if (depth > 12) return
        if (offset <= 0 || offset + 2 > data.size - tiffStart) return
        if (!visited.add(offset)) return
        val abs = tiffStart + offset
        val count = Bin.u16(data, abs, little)
        val tableEnd = abs + 2 + count * 12 + 4
        if (count > 4096 || tableEnd > data.size) throw ExifException("Truncated IFD at $offset")
        val pointers = mutableListOf<Pair<Int, String>>()
        for (i in 0 until count) {
            val eAbs = abs + 2 + i * 12
            val tag = Bin.u16(data, eAbs, little)
            val type = Bin.u16(data, eAbs + 2, little)
            val values = Bin.u32(data, eAbs + 4, little).toInt()
            val unit = typeSize(type)
            if (unit <= 0 || values < 0) continue
            val byteLength = unit.toLong() * values.toLong()
            if (byteLength > data.size.toLong()) continue
            val valueOffset: Int
            if (byteLength <= 4) {
                valueOffset = (eAbs + 8) - tiffStart
            } else {
                val raw = Bin.u32(data, eAbs + 8, little)
                if (raw < 0 || raw + byteLength > data.size) continue
                valueOffset = raw.toInt()
            }
            if (valueOffset < 0 || tiffStart + valueOffset + byteLength > data.size) continue
            out += RawEntry(ifdName, tag, type, values, valueOffset, byteLength.toInt())
            if (type == 4 || type == 13) {
                if (values == 1) {
                    val pointer = Bin.u32(data, tiffStart + valueOffset, little)
                    if (pointer > 0) {
                        when (tag) {
                            TAG_EXIF_IFD -> pointers += pointer.toInt() to "ExifIFD"
                            TAG_GPS_IFD -> pointers += pointer.toInt() to "GPS"
                            TAG_INTEROP_IFD -> pointers += pointer.toInt() to "Interop"
                        }
                    }
                }
                if (tag == TAG_SUB_IFDS && values in 1..8) {
                    for (j in 0 until values) {
                        val p = Bin.u32(data, tiffStart + valueOffset + j * 4, little)
                        if (p > 0) pointers += p.toInt() to "SubIFD"
                    }
                }
            }
        }
        val nextOff = Bin.u32(data, abs + 2 + count * 12, little)
        for ((ptr, name) in pointers) {
            if (ptr > 0 && ptr < data.size) parseIfd(data, tiffStart, little, ptr, name, out, visited, depth + 1)
        }
        if (nextOff > 0 && nextOff < data.size) {
            parseIfd(data, tiffStart, little, nextOff.toInt(), "IFD", out, visited, depth + 1)
        }
    }

    private fun typeSize(type: Int): Int = when (type) {
        1, 2, 6, 7 -> 1
        3, 8 -> 2
        4, 9, 11 -> 4
        5, 10, 12 -> 8
        else -> 0
    }

    private fun valueString(data: ByteArray, tiffStart: Int, entry: RawEntry, little: Boolean): String {
        val start = tiffStart + entry.valueOffset
        return if (entry.tag == 0x0007 && entry.ifd == "GPS") {
            formatGpsTime(data.copyOfRange(start, start + minOf(24, entry.byteLength)), little)
        } else {
            String(data, start, entry.byteLength, Charsets.ISO_8859_1).trimEnd('\u0000')
        }
    }

    private fun formatGpsTime(bytes: ByteArray, little: Boolean): String {
        if (bytes.size < 24) return ""
        return try {
            val bb = ByteBuffer.wrap(bytes).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            val h = bb.int.let { num -> val den = bb.int; if (den == 0) 0 else num / den }
            val m = bb.int.let { num -> val den = bb.int; if (den == 0) 0 else num / den }
            val s = bb.int.let { num -> val den = bb.int; if (den == 0) 0 else num / den }
            "%02d:%02d:%02d".format(h, m, s)
        } catch (_: Exception) {
            ""
        }
    }

    private fun encodeGpsTime(time: String, little: Boolean): ByteArray {
        val parts = time.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val s = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val bb = ByteBuffer.allocate(24).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        for (v in listOf(h, m, s)) {
            bb.putInt(v)
            bb.putInt(1)
        }
        return bb.array()
    }
}
