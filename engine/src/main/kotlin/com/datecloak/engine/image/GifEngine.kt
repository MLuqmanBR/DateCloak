package com.datecloak.engine.image

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.util.XmpDateUtil
import java.io.ByteArrayOutputStream
import java.io.File

class GifEngine : FormatEngine {
    override val id: String = "GifEngine"

    private val appMarker = byteArrayOf(0x21, 0xFF.toByte(), 0x0B) + "XMP DataXMP".toByteArray(Charsets.ISO_8859_1)

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        validateHeader(input)
        val result = ByteArrayOutputStream(input.size + 256)
        var c = 0
        var f = 0
        var found = false
        while (true) {
            val idx = indexOf(input, appMarker, c)
            if (idx < 0) {
                result.write(input, c, input.size - c)
                break
            }
            found = true
            val packetStart = idx + appMarker.size
            val endMarker = "<?xpacket end".toByteArray(Charsets.ISO_8859_1)
            val endRel = indexOf(input, endMarker, packetStart)
            if (endRel < 0) throw EngineException("GIF XMP packet has no xpacket end")
            val close = indexOf(input, "?>".toByteArray(Charsets.ISO_8859_1), endRel)
            if (close < 0) throw EngineException("GIF XMP packet has no closing PI")
            val packetEnd = close + 2
            val packet = String(input, packetStart, packetEnd - packetStart, Charsets.UTF_8)
            val updated = XmpDateUtil.update(packet, target)
            val before = try { XmpDateUtil.read(packet).values.toSet() } catch (_: Exception) { emptySet<String>() }
            val after = try { XmpDateUtil.read(updated).values.toSet() } catch (_: Exception) { emptySet<String>() }
            f += (after - before).size.coerceAtLeast(1)
            result.write(input, c, packetStart - c)
            result.write(updated.toByteArray(Charsets.UTF_8))
            c = packetEnd
        }
        if (found && !result.toByteArray().contentEquals(input)) file.writeBytes(result.toByteArray())
        return EngineApplyResult(f)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val idx = indexOf(data, appMarker, 0)
        if (idx < 0) return emptyList()
        val packetStart = idx + appMarker.size
        val endRel = indexOf(data, "<?xpacket end".toByteArray(Charsets.ISO_8859_1), packetStart)
        val close = if (endRel >= 0) indexOf(data, "?>".toByteArray(Charsets.ISO_8859_1), endRel) else -1
        if (close < 0) return null
        val packet = String(data, packetStart, close + 2 - packetStart, Charsets.UTF_8)
        val values = try { XmpDateUtil.read(packet) } catch (_: Exception) { return null }
        val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
        val out = mutableListOf<String>()
        if ("CreateDate" in locals) out += "gif.XMP.CreateDate"
        if ("ModifyDate" in locals) out += "gif.XMP.ModifyDate"
        return out
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<com.datecloak.engine.model.VerifyCheck>()
        val headerOk = try {
            validateHeader(data)
            true
        } catch (e: Exception) {
            checks += check("gif.header", false, e.message)
            false
        }
        if (headerOk) checks += check("gif.header", true)
        val idx = indexOf(data, appMarker, 0)
        if (idx >= 0) {
            val packetStart = idx + appMarker.size
            val endMarker = "<?xpacket end".toByteArray(Charsets.ISO_8859_1)
            val endRel = indexOf(data, endMarker, packetStart)
            val close = if (endRel >= 0) indexOf(data, "?>".toByteArray(Charsets.ISO_8859_1), endRel) else -1
            if (close < 0) {
                checks += check("gif.xmp.target", false, "malformed XMP packet")
            } else {
                val packet = String(data, packetStart, close + 2 - packetStart, Charsets.UTF_8)
                val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { null }
                checks += check(
                    "gif.xmp.target",
                    values != null && values.values.all { it == target.localIsoOffset() || it == target.dateOnly() },
                    "values=${values?.values?.toSet() ?: "malformed XMP"}",
                )
            }
        }
        checks += check("gif.trailer", data.isNotEmpty() && data.last().toInt() == 0x3B)
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun validateHeader(data: ByteArray) {
        if (data.size < 13) throw EngineException("GIF too short")
        val h = String(data, 0, 6, Charsets.ISO_8859_1)
        if (h != "GIF87a" && h != "GIF89a") throw EngineException("Bad GIF header: $h")
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return from
        var i = from.coerceAtLeast(0)
        val max = haystack.size - needle.size
        while (i <= max) {
            var ok = true
            for (j in needle.indices) if (haystack[i + j] != needle[j]) { ok = false; break }
            if (ok) return i
            i++
        }
        return -1
    }
}
