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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32

class PngEngine : FormatEngine {
    override val id: String = "PngEngine"
    private val sig = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private data class Chunk(
        val type: String,
        val typeBytes: ByteArray,
        val data: ByteArray,
        val crc: Long,
        val dataOffset: Int,
    )

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val chunks = parse(input)
        val working = input.copyOf()
        var fields = 0
        val modified = mutableMapOf<Int, ByteArray>()
        for ((index, chunk) in chunks.withIndex()) {
            when (chunk.type) {
                "tEXt" -> {
                    val nul = chunk.data.indexOf(0)
                    if (nul > 0) {
                        val key = String(chunk.data, 0, nul, Charsets.ISO_8859_1)
                        if (key == "create-date" || key == "modify-date") {
                            val newValue = target.localDateTime()
                                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
                                .toByteArray(Charsets.ISO_8859_1)
                            val newData = chunk.data.copyOfRange(0, nul + 1) + newValue
                            if (!newData.contentEquals(chunk.data)) {
                                modified[index] = newData
                                fields++
                            }
                        }
                    }
                }
                "tIME" -> {
                    if (chunk.data.size != 7) throw EngineException("Invalid PNG tIME length")
                    val utc = target.instant().atOffset(ZoneOffset.UTC)
                    val newData = byteArrayOf(
                        ((utc.year shr 8) and 0xFF).toByte(), (utc.year and 0xFF).toByte(),
                        utc.monthValue.toByte(), utc.dayOfMonth.toByte(),
                        utc.hour.toByte(), utc.minute.toByte(), utc.second.toByte(),
                    )
                    if (!newData.contentEquals(chunk.data)) {
                        modified[index] = newData
                        fields++
                    }
                }
                "eXIf" -> {
                    val prefix = if (chunk.data.size > 6 && Bin.ascii(chunk.data, 0, 5) == "Exif\u0000") 6 else 0
                    val res = ExifTiff.patchInPlace(working, chunk.dataOffset + prefix, target)
                    fields += res.fieldsChanged
                    modified[index] = working.copyOfRange(chunk.dataOffset, chunk.dataOffset + chunk.data.size)
                }
                "iTXt" -> {
                    val nul = chunk.data.indexOf(0)
                    if (nul > 0) {
                        val keyword = String(chunk.data, 0, nul, Charsets.ISO_8859_1)
                        if (keyword == "XML:com.adobe.xmp") {
                            if (chunk.data.size < nul + 5) throw EngineException("Truncated PNG iTXt")
                            val compFlag = chunk.data[nul + 1].toInt() and 0xFF
                            if (compFlag != 0) throw EngineException("Compressed PNG XMP is not supported")
                            // keyword NUL, comp flag, comp method, language NUL, translated NUL
                            var p = nul + 3
                            val langEnd = indexOfByte(chunk.data, 0, p)
                            if (langEnd < 0) throw EngineException("Invalid PNG iTXt language")
                            p = langEnd + 1
                            val transEnd = indexOfByte(chunk.data, 0, p)
                            if (transEnd < 0) throw EngineException("Invalid PNG iTXt translated keyword")
                            p = transEnd + 1
                            val packet = String(chunk.data, p, chunk.data.size - p, Charsets.UTF_8)
                            val before = try { XmpDateUtil.read(packet).values.toSet() } catch (_: Exception) { emptySet<String>() }
                            val updated = XmpDateUtil.update(packet, target)
                            val after = try { XmpDateUtil.read(updated).values.toSet() } catch (_: Exception) { emptySet<String>() }
                            val prefixBytes = chunk.data.copyOfRange(0, p)
                            modified[index] = prefixBytes + updated.toByteArray(Charsets.UTF_8)
                            fields += (after - before).size.coerceAtLeast(1)
                        }
                    }
                }
            }
        }
        val out = ByteArrayOutputStream(input.size + 128)
        out.write(sig)
        for ((index, chunk) in chunks.withIndex()) {
            val data = modified[index] ?: chunk.data
            out.write((data.size shr 24) and 0xFF)
            out.write((data.size shr 16) and 0xFF)
            out.write((data.size shr 8) and 0xFF)
            out.write(data.size and 0xFF)
            out.write(chunk.typeBytes)
            out.write(data)
            val crc = CRC32().apply { update(chunk.typeBytes); update(data) }.value
            out.write(((crc shr 24) and 0xFF).toInt())
            out.write(((crc shr 16) and 0xFF).toInt())
            out.write(((crc shr 8) and 0xFF).toInt())
            out.write((crc and 0xFF).toInt())
        }
        val result = out.toByteArray()
        if (!result.contentEquals(input)) file.writeBytes(result)
        return EngineApplyResult(fields)
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val chunks = try { parse(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("png.structure", false, e.message))
        }
        val checks = mutableListOf<VerifyCheck>()
        var crcOk = true
        for (c in chunks) {
            val calc = CRC32().apply { update(c.typeBytes); update(c.data) }.value
            if (calc != c.crc) crcOk = false
        }
        checks += check("png.structure", chunks.isNotEmpty() && chunks.last().type == "IEND" && crcOk, "chunks=${chunks.size} crc=$crcOk")

        val expectedLocal = target.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        val textDates = chunks.filter { it.type == "tEXt" }.mapNotNull { c ->
            val nul = c.data.indexOf(0)
            if (nul <= 0) null
            else {
                val key = String(c.data, 0, nul, Charsets.ISO_8859_1)
                if (key == "create-date" || key == "modify-date") {
                    key to String(c.data, nul + 1, c.data.size - nul - 1, Charsets.ISO_8859_1)
                } else null
            }
        }
        if (textDates.isNotEmpty()) {
            val badTexts = textDates.filter { it.second != expectedLocal }
            checks += check("png.text.dates", badTexts.isEmpty(), "dates=$textDates")
        }

        val time = chunks.firstOrNull { it.type == "tIME" }
        if (time != null) {
            val utc = target.instant().atOffset(ZoneOffset.UTC)
            val timeOk = time.data.size == 7 &&
                Bin.u16(time.data, 0, false) == utc.year &&
                (time.data[2].toInt() and 0xFF) == utc.monthValue &&
                (time.data[3].toInt() and 0xFF) == utc.dayOfMonth &&
                (time.data[4].toInt() and 0xFF) == utc.hour &&
                (time.data[5].toInt() and 0xFF) == utc.minute &&
                (time.data[6].toInt() and 0xFF) == utc.second
            checks += check("png.tIME.utc", timeOk, "time=${time.data.joinToString { "%02x".format(it) }}")
        }

        val exif = chunks.firstOrNull { it.type == "eXIf" }
        if (exif != null) {
            val prefix = if (exif.data.size > 6 && Bin.ascii(exif.data, 0, 5) == "Exif\u0000") 6 else 0
            val fields = try { ExifTiff.readDates(data, exif.dataOffset + prefix) } catch (e: Exception) {
                checks += check("png.exif", false, e.message)
                null
            }
            if (fields != null) checks += ExifVerify.check("png.exif", fields, target)
        }

        for (c in chunks.filter { it.type == "iTXt" }) {
            val nul = c.data.indexOf(0)
            if (nul <= 0 || String(c.data, 0, nul, Charsets.ISO_8859_1) != "XML:com.adobe.xmp") continue
            var p = nul + 3
            val langEnd = indexOfByte(c.data, 0, p)
            if (langEnd < 0) continue
            val transEnd = indexOfByte(c.data, 0, langEnd + 1)
            if (transEnd < 0) continue
            p = transEnd + 1
            val packet = String(c.data, p, c.data.size - p, Charsets.UTF_8)
            val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { null }
            val ok = values != null && values.values.all { it == target.localIsoOffset() || it == target.dateOnly() }
            checks += check("png.xmp.target", ok, "values=${values?.values?.toSet() ?: "malformed XMP"}")
        }
        checks += check("png.idat.present", chunks.any { it.type == "IDAT" && it.data.isNotEmpty() })
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val chunks = try { parse(data) } catch (_: Exception) { return null }
        val present = linkedSetOf<String>()
        if (chunks.any { it.type == "tIME" }) present += "png.TIME"
        val exif = chunks.firstOrNull { it.type == "eXIf" }
        if (exif != null) {
            val prefix = if (exif.data.size > 6 && Bin.ascii(exif.data, 0, 5) == "Exif\u0000") 6 else 0
            val dates = try { ExifTiff.readDates(data, exif.dataOffset + prefix) } catch (_: Exception) { emptyMap() }
            if (dates.isNotEmpty()) present += "png.eXIf"
        }
        for (c in chunks.filter { it.type == "iTXt" }) {
            val nul = c.data.indexOf(0)
            if (nul <= 0 || String(c.data, 0, nul, Charsets.ISO_8859_1) != "XML:com.adobe.xmp") continue
            val langEnd = indexOfByte(c.data, 0, nul + 3)
            if (langEnd < 0) continue
            val transEnd = indexOfByte(c.data, 0, langEnd + 1)
            if (transEnd < 0) continue
            val packet = String(c.data, transEnd + 1, c.data.size - transEnd - 1, Charsets.UTF_8)
            val values = try { XmpDateUtil.read(packet) } catch (_: Exception) { emptyMap() }
            val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
            if ("CreateDate" in locals) present += "xmp.CreateDate"
            if ("ModifyDate" in locals) present += "xmp.ModifyDate"
        }
        return present.toList()
    }

    private fun indexOfByte(data: ByteArray, value: Int, from: Int): Int {
        var i = from.coerceAtLeast(0)
        while (i < data.size) {
            if ((data[i].toInt() and 0xFF) == value) return i
            i++
        }
        return -1
    }

    private fun parse(data: ByteArray): List<Chunk> {
        if (data.size < 8 || !data.copyOfRange(0, 8).contentEquals(sig)) throw EngineException("Missing PNG signature")
        val out = mutableListOf<Chunk>()
        var p = 8
        while (p + 12 <= data.size) {
            val len = Bin.u32(data, p, false).toInt()
            if (len < 0 || p + 12L + len > data.size) throw EngineException("Invalid PNG chunk length at $p")
            val typeBytes = data.copyOfRange(p + 4, p + 8)
            val type = String(typeBytes, Charsets.ISO_8859_1)
            val chunkData = data.copyOfRange(p + 8, p + 8 + len)
            val crc = Bin.u32(data, p + 8 + len, false)
            out += Chunk(type, typeBytes, chunkData, crc, p + 8)
            p += 12 + len
            if (type == "IEND") break
        }
        return out
    }
}

object ExifVerify {
    fun check(name: String, fields: Map<String, String>, target: TargetMoment): VerifyCheck {
        val utcTime = DateTimeFormatter.ofPattern("HH:mm:ss")
            .format(target.instant().atOffset(ZoneOffset.UTC).toLocalTime())
        val utcDate = DateTimeFormatter.ofPattern("yyyy:MM:dd")
            .format(java.time.LocalDateTime.ofInstant(target.instant(), ZoneOffset.UTC))
        val offset = DateTimeFormatter.ofPattern("xxx").format(target.instant().atZone(target.zone).offset)
        val expected = mapOf(
            "exif.DateTime" to target.exifLocal(),
            "exif.DateTimeOriginal" to target.exifLocal(),
            "exif.DateTimeDigitized" to target.exifLocal(),
            "exif.OffsetTime" to offset,
            "exif.OffsetTimeOriginal" to offset,
            "exif.OffsetTimeDigitized" to offset,
            "exif.SubSecTime" to "000",
            "exif.SubSecTimeOriginal" to "000",
            "exif.SubSecTimeDigitized" to "000",
            "exif.GPSDateStamp" to utcDate,
            "exif.GPSTimeStamp" to utcTime,
        )
        // Real photos carry only a subset of these tags (for example no offset,
        // sub-second or GPS fields). Verify every date tag that is present;
        // never fail because an optional tag the file never had is absent.
        val mismatches = expected.filter { (k, v) -> fields[k] != null && fields[k] != v }
        return check(name, mismatches.isEmpty(), "mismatches=$mismatches fields=$fields")
    }
}
