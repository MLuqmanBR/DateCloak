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

class WebpEngine : FormatEngine {
    override val id: String = "WebpEngine"

    private data class Chunk(val fourcc: String, val fourccBytes: ByteArray, val data: ByteArray, val dataOffset: Int)

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val chunks = parse(input)
        val working = input.copyOf()
        var fields = 0
        val modified = mutableMapOf<Int, ByteArray>()
        for ((index, c) in chunks.withIndex()) {
            if (c.fourcc == "EXIF") {
                val prefix = if (c.data.size > 6 && Bin.ascii(c.data, 0, 5) == "Exif\u0000") 6 else 0
                val res = ExifTiff.patchInPlace(working, c.dataOffset + prefix, target)
                fields += res.fieldsChanged
                modified[index] = working.copyOfRange(c.dataOffset, c.dataOffset + c.data.size)
            } else if (c.fourcc == "XMP ") {
                val packet = String(c.data, Charsets.UTF_8)
                val before = try { XmpDateUtil.read(packet).values.toSet() } catch (_: Exception) { emptySet<String>() }
                val updated = try {
                    XmpDateUtil.update(packet, target, targetLength = c.data.size)
                } catch (_: com.datecloak.engine.util.XmpDateException) {
                    XmpDateUtil.update(packet, target)
                }
                val after = try { XmpDateUtil.read(updated).values.toSet() } catch (_: Exception) { emptySet<String>() }
                fields += (after - before).size.coerceAtLeast(1)
                modified[index] = updated.toByteArray(Charsets.UTF_8)
            }
        }
        val out = ByteArrayOutputStream(input.size + 128)
        out.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write("WEBP".toByteArray(Charsets.ISO_8859_1))
        for ((index, c) in chunks.withIndex()) {
            val data = modified[index] ?: c.data
            out.write(c.fourccBytes)
            writeLe32(out, data.size)
            out.write(data)
            if (data.size and 1 == 1) out.write(0)
        }
        val bytes = out.toByteArray()
        val riffSize = bytes.size - 8
        bytes[4] = (riffSize and 0xFF).toByte()
        bytes[5] = ((riffSize shr 8) and 0xFF).toByte()
        bytes[6] = ((riffSize shr 16) and 0xFF).toByte()
        bytes[7] = ((riffSize shr 24) and 0xFF).toByte()
        if (!bytes.contentEquals(input)) file.writeBytes(bytes)
        return EngineApplyResult(fields)
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val chunks = try { parse(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("webp.structure", false, e.message))
        }
        val checks = mutableListOf<VerifyCheck>()
        val declared = Bin.u32(data, 4, true)
        checks += check(
            "webp.structure",
            declared == (data.size - 8).toLong() && chunks.isNotEmpty(),
            "riffSize=$declared fileSize=${data.size}",
        )
        val exif = chunks.firstOrNull { it.fourcc == "EXIF" }
        if (exif != null) {
            val prefix = if (exif.data.size > 6 && Bin.ascii(exif.data, 0, 5) == "Exif\u0000") 6 else 0
            val fields = try { ExifTiff.readDates(data, exif.dataOffset + prefix) } catch (e: Exception) {
                checks += check("webp.exif", false, e.message)
                null
            }
            if (fields != null) checks += ExifVerify.check("webp.exif", fields, target)
        }
        val xmp = chunks.firstOrNull { it.fourcc == "XMP " }
        if (xmp != null) {
            val packet = String(xmp.data, Charsets.UTF_8)
            val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { null }
            val ok = values != null && values.values.all { it == target.localIsoOffset() || it == target.dateOnly() }
            checks += check("webp.xmp.target", ok, "values=${values?.values?.toSet() ?: "malformed XMP"}")
        }
        checks += check("webp.image.payload", chunks.any { (it.fourcc == "VP8 " || it.fourcc == "VP8L") && it.data.isNotEmpty() })
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val chunks = try { parse(data) } catch (_: Exception) { return null }
        val present = linkedSetOf<String>()
        val exif = chunks.firstOrNull { it.fourcc == "EXIF" }
        if (exif != null) {
            val prefix = if (exif.data.size > 6 && Bin.ascii(exif.data, 0, 5) == "Exif\u0000") 6 else 0
            val dates = try { ExifTiff.readDates(data, exif.dataOffset + prefix) } catch (_: Exception) { emptyMap() }
            if (dates.isNotEmpty()) present += "riff.EXIF"
        }
        val xmp = chunks.firstOrNull { it.fourcc == "XMP " }
        if (xmp != null) {
            val values = try { XmpDateUtil.read(String(xmp.data, Charsets.UTF_8)) } catch (_: Exception) { emptyMap() }
            val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
            if ("CreateDate" in locals) present += "riff.XMP.CreateDate"
            if ("ModifyDate" in locals) present += "riff.XMP.ModifyDate"
        }
        return present.toList()
    }

    private fun parse(data: ByteArray): List<Chunk> {
        if (data.size < 12 || String(data, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(data, 8, 4, Charsets.ISO_8859_1) != "WEBP"
        ) throw EngineException("Not a WebP RIFF file")
        val out = mutableListOf<Chunk>()
        val riffSize = Bin.u32(data, 4, true)
        val end = minOf(data.size.toLong(), 8L + riffSize).toInt()
        var p = 12
        while (p + 8 <= end) {
            val fourccBytes = data.copyOfRange(p, p + 4)
            val fourcc = String(fourccBytes, Charsets.ISO_8859_1)
            val size = Bin.u32(data, p + 4, true).toInt()
            if (size < 0 || p + 8L + size > data.size) throw EngineException("Invalid WebP chunk size at $p")
            val payload = data.copyOfRange(p + 8, p + 8 + size)
            out += Chunk(fourcc, fourccBytes, payload, p + 8)
            p += 8 + size + (size and 1)
        }
        return out
    }

    private fun writeLe32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 24) and 0xFF)
    }
}
