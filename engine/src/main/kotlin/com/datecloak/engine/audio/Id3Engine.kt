package com.datecloak.engine.audio

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.Bin
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.format.DateTimeFormatter

/** ID3v2.2/v2.3/v2.4 date frame patcher for MP3 and AIFF embedded tags. */
class Id3Engine : FormatEngine {
    override val id: String = "Id3Engine"

    private val dateIds = setOf(
        "TDRC", "TDOR", "TDRL", "TDEN", "TDTG", "TORY", "TYER", "TDAT", "TIME",
        "TYE", "TDA", "TIM", "TOR", "TDR",
    )

    private fun localIsoNoZone(t: TargetMoment): String =
        t.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))

    private fun frameValue(id: String, t: TargetMoment): String? = when (id) {
        "TDRC", "TDEN", "TDTG" -> localIsoNoZone(t)
        "TDOR", "TDRL", "TDR" -> t.dateOnly()
        "TORY", "TYER", "TYE", "TOR" -> t.localDateTime().year.toString()
        "TDAT", "TDA" -> t.localDateTime().format(DateTimeFormatter.ofPattern("ddMM"))
        "TIME", "TIM" -> t.localDateTime().format(DateTimeFormatter.ofPattern("HHmm"))
        else -> null
    }

    private data class TagInfo(val major: Int, val tagEnd: Int, val framesStart: Int)

    private data class FrameSpan(
        val start: Int,
        val headerLen: Int,
        val id: String,
        val payloadStart: Int,
        val frameSize: Int,
        val end: Int,
    )

    private data class TagPatch(val region: ByteArray, val fields: Int)

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        var bytes = input.copyOf()
        var fields = 0
        val isAiff = bytes.size > 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "FORM" &&
            String(bytes, 8, 4, Charsets.ISO_8859_1) == "AIFF"
        if (isAiff) {
            fields += patchAiff(bytes, target, file)
        } else {
            if (bytes.size >= 10 && String(bytes, 0, 3, Charsets.ISO_8859_1) == "ID3") {
                val patch = patchTagRegion(bytes, 0, bytes.size, target)
                if (patch != null) {
                    fields += patch.fields
                    val info = parseTagHeader(bytes, 0, bytes.size)
                    val oldRegion = bytes.copyOfRange(0, info.tagEnd)
                    if (!patch.region.contentEquals(oldRegion)) {
                        bytes = patch.region + bytes.copyOfRange(info.tagEnd, bytes.size)
                    }
                }
            }
            fields += patchId3v1(bytes, target)
            if (!bytes.contentEquals(input)) file.writeBytes(bytes)
        }
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val isAiff = data.size > 12 && String(data, 0, 4, Charsets.ISO_8859_1) == "FORM" &&
            String(data, 8, 4, Charsets.ISO_8859_1) == "AIFF"
        if (isAiff) {
            val chunk = try { findAiffId3(data) } catch (_: Exception) { null } ?: return emptyList()
            val frames = try { readFrames(data, chunk.first, chunk.first + chunk.second) } catch (_: Exception) { return null }
            val out = mutableListOf<String>()
            if (frames.containsKey("TDRC")) out += "aiff.ID3.TDRC"
            if (frames.containsKey("TDRL")) out += "aiff.ID3.TDRL"
            if (frames.containsKey("TYER") || frames.containsKey("TYE")) out += "aiff.ID3.TYER"
            return out
        }
        val out = linkedSetOf<String>()
        val hasV2 = data.size >= 10 && String(data, 0, 3, Charsets.ISO_8859_1) == "ID3"
        if (hasV2) {
            val frames = try { readFrames(data, 0, data.size) } catch (_: Exception) { return null }
            val mapping = mapOf(
                "TDRC" to "id3.TDRC", "TDR" to "id3.TDRC",
                "TDRL" to "id3.TDRL",
                "TDTG" to "id3.TDTG",
                "TYER" to "id3.TYER", "TYE" to "id3.TYER", "TOR" to "id3.TYER",
                "TDAT" to "id3.TDAT", "TDA" to "id3.TDAT",
                "TIME" to "id3.TIME", "TIM" to "id3.TIME",
            )
            for (key in frames.keys) mapping[key]?.let { out += it }
        }
        return out.toList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val isAiff = data.size > 12 && String(data, 0, 4, Charsets.ISO_8859_1) == "FORM" &&
            String(data, 8, 4, Charsets.ISO_8859_1) == "AIFF"
        if (isAiff) {
            val chunk = try { findAiffId3(data) } catch (e: Exception) {
                checks += check("aiff.form", false, e.message)
                null
            }
            val formOk = data.size >= 12 && Bin.u32(data, 4, false) == (data.size - 8).toLong()
            checks += check("aiff.form", formOk, "size=${data.size}")
            if (chunk != null) {
                val frames = try { readFrames(data, chunk.first, chunk.first + chunk.second) } catch (e: Exception) { emptyMap() }
                checks += checkFrames("aiff.id3", frames, target)
            }
        } else {
            val hasV2 = data.size >= 10 && String(data, 0, 3, Charsets.ISO_8859_1) == "ID3"
            if (hasV2) {
                val frames = try { readFrames(data, 0, data.size) } catch (e: Exception) { emptyMap() }
                checks += checkFrames("mp3.id3v2", frames, target)
            }
            val v1 = readId3v1Year(data)
            if (v1 != null) {
                checks += check("mp3.id3v1.year", v1 == target.localDateTime().year.toString(), "year=$v1")
            }
            checks += check("mp3.container", data.isNotEmpty(), "size=${data.size}")
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun checkFrames(name: String, frames: Map<String, String>, target: TargetMoment): VerifyCheck {
        val expected = mutableMapOf(
            "TDRC" to localIsoNoZone(target),
            "TDOR" to target.dateOnly(),
            "TDRL" to target.dateOnly(),
            "TDEN" to localIsoNoZone(target),
            "TDTG" to localIsoNoZone(target),
            "TYER" to target.localDateTime().year.toString(),
            "TDAT" to target.localDateTime().format(DateTimeFormatter.ofPattern("ddMM")),
            "TIME" to target.localDateTime().format(DateTimeFormatter.ofPattern("HHmm")),
            "TDR" to target.dateOnly(),
            "TYE" to target.localDateTime().year.toString(),
            "TOR" to target.localDateTime().year.toString(),
            "TDA" to target.localDateTime().format(DateTimeFormatter.ofPattern("ddMM")),
            "TIM" to target.localDateTime().format(DateTimeFormatter.ofPattern("HHmm")),
        )
        if (frames.containsKey("TORY")) expected["TORY"] = target.localDateTime().year.toString()
        // Verify every date frame that this file actually carries. Optional
        // frames the file never had must not fail verification.
        val mismatches = expected.filter { (k, v) -> frames.containsKey(k) && frames[k] != v }
        return check(name, mismatches.isEmpty(), "mismatches=$mismatches frames=$frames")
    }

    private fun patchAiff(working: ByteArray, target: TargetMoment, file: File): Int {
        val chunk = findAiffId3(working) ?: return 0
        val patch = patchTagRegion(working, chunk.first, chunk.first + chunk.second, target) ?: return 0
        val oldRegion = working.copyOfRange(chunk.first, chunk.first + chunk.second)
        if (patch.region.contentEquals(oldRegion)) return patch.fields
        val chunkHeaderStart = chunk.first - 8
        val chunkHeader = working.copyOfRange(chunkHeaderStart, chunk.first)
        Bin.putU32(chunkHeader, 4, patch.region.size.toLong(), false)
        val pad = if (patch.region.size and 1 == 1) byteArrayOf(0) else ByteArray(0)
        val oldTotal = 8 + chunk.second + (chunk.second and 1)
        val afterStart = chunkHeaderStart + oldTotal
        val out = ByteArrayOutputStream(working.size + patch.region.size + pad.size - chunk.second)
        out.write(working, 0, chunkHeaderStart)
        out.write(chunkHeader)
        out.write(patch.region)
        out.write(pad)
        out.write(working, afterStart, working.size - afterStart)
        val result = out.toByteArray()
        Bin.putU32(result, 4, (result.size - 8).toLong(), false)
        file.writeBytes(result)
        return patch.fields
    }

    /** Returns (tagOffset, tagSpan) of the ID3 chunk inside an AIFF FORM, or null when absent. */
    private fun findAiffId3(data: ByteArray): Pair<Int, Int>? {
        if (data.size < 12 || String(data, 0, 4, Charsets.ISO_8859_1) != "FORM" ||
            String(data, 8, 4, Charsets.ISO_8859_1) != "AIFF"
        ) throw EngineException("Not an AIFF file")
        var p = 12
        val end = data.size
        while (p + 8 <= end) {
            val id = String(data, p, 4, Charsets.ISO_8859_1)
            val size = Bin.u32(data, p + 4, false).toInt()
            if (size < 0 || p + 8L + size > end) throw EngineException("Invalid AIFF chunk $id size $size")
            if (id == "ID3 ") return (p + 8) to size
            p += 8 + size + (size and 1)
        }
        return null
    }

    private fun parseTagHeader(data: ByteArray, tagOffset: Int, limit: Int): TagInfo {
        if (tagOffset + 10 > data.size || String(data, tagOffset, 3, Charsets.ISO_8859_1) != "ID3") {
            throw EngineException("Missing ID3v2 header")
        }
        val major = data[tagOffset + 3].toInt() and 0xFF
        if (major !in 2..4) throw EngineException("Unsupported ID3v2 version $major")
        val flags = data[tagOffset + 5].toInt() and 0xFF
        val tagSize = syncsafe(data, tagOffset + 6)
        val tagEnd = tagOffset + 10 + tagSize
        if (tagEnd > data.size || tagEnd > limit) throw EngineException("ID3v2 tag out of bounds")
        var p = tagOffset + 10
        if (flags and 0x40 != 0) {
            if (major == 2) throw EngineException("Compressed ID3v2.2 tags are not supported")
            if (p + 4 > tagEnd) throw EngineException("Truncated ID3 extended header")
            val extSize = if (major == 4) syncsafe(data, p) else Bin.u32(data, p, false).toInt()
            p += if (major == 4) extSize else extSize + 4
            if (p > tagEnd) throw EngineException("ID3 extended header out of bounds")
        }
        return TagInfo(major, tagEnd, p)
    }

    private fun readFrameSpan(data: ByteArray, p: Int, tagEnd: Int, major: Int): FrameSpan? {
        val headerLen = if (major == 2) 6 else 10
        if (p + headerLen > tagEnd) return null
        if (data[p].toInt() == 0) return null
        val idLen = if (major == 2) 3 else 4
        val id = String(data, p, idLen, Charsets.ISO_8859_1)
        val frameSize = when (major) {
            2 -> ((data[p + 3].toInt() and 0xFF) shl 16) or
                ((data[p + 4].toInt() and 0xFF) shl 8) or (data[p + 5].toInt() and 0xFF)
            4 -> syncsafe(data, p + 4)
            else -> Bin.u32(data, p + 4, false).toInt()
        }
        if (frameSize <= 0 || p + headerLen + frameSize > tagEnd) return null
        return FrameSpan(p, headerLen, id, p + headerLen, frameSize, p + headerLen + frameSize)
    }

    private fun patchTagRegion(data: ByteArray, tagOffset: Int, limit: Int, target: TargetMoment): TagPatch? {
        val info = parseTagHeader(data, tagOffset, limit)
        val prefix = data.copyOfRange(tagOffset + 10, info.framesStart)
        val out = ByteArrayOutputStream(info.tagEnd - tagOffset)
        out.write(prefix)
        var p = info.framesStart
        var fields = 0
        var matchedAny = false
        while (true) {
            val span = readFrameSpan(data, p, info.tagEnd, info.major) ?: break
            val newValue = frameValue(span.id, target)
            if (newValue != null) {
                matchedAny = true
                fields++
                val encoding = data[span.payloadStart].toInt() and 0xFF
                if (encoding !in setOf(0, 1, 2, 3)) throw EngineException("Unsupported ID3 text encoding $encoding in ${span.id}")
                val encoded = when (encoding) {
                    3 -> newValue.toByteArray(Charsets.UTF_8)
                    1 -> newValue.toByteArray(Charsets.UTF_16)
                    2 -> newValue.toByteArray(Charsets.UTF_16BE)
                    else -> newValue.toByteArray(Charsets.ISO_8859_1)
                }
                val terminator = if (encoding == 1 || encoding == 2) ByteArray(2) else byteArrayOf(0)
                val payload = ByteArray(1 + encoded.size + terminator.size)
                payload[0] = encoding.toByte()
                encoded.copyInto(payload, 1)
                val header = ByteArray(span.headerLen)
                span.id.toByteArray(Charsets.ISO_8859_1).copyInto(header, 0)
                when (info.major) {
                    2 -> {
                        val size = payload.size
                        header[3] = ((size ushr 16) and 0xFF).toByte()
                        header[4] = ((size ushr 8) and 0xFF).toByte()
                        header[5] = (size and 0xFF).toByte()
                    }
                    4 -> writeSyncsafe(header, 4, payload.size)
                    else -> Bin.putU32(header, 4, payload.size.toLong(), false)
                }
                if (span.headerLen == 10) {
                    System.arraycopy(data, span.start + 8, header, 8, 2)
                }
                out.write(header)
                out.write(payload)
            } else {
                out.write(data, span.start, span.end - span.start)
            }
            p = span.end
        }
        if (p < info.tagEnd) out.write(data, p, info.tagEnd - p)
        if (!matchedAny) return null
        val content = out.toByteArray()
        if (content.size > 0x0FFFFFFF) throw EngineException("ID3v2 tag too large")
        val header = data.copyOfRange(tagOffset, tagOffset + 10)
        writeSyncsafe(header, 6, content.size)
        val region = ByteArray(10 + content.size)
        header.copyInto(region, 0)
        content.copyInto(region, 10)
        return TagPatch(region, fields)
    }

    private fun readFrames(data: ByteArray, tagOffset: Int, limit: Int): Map<String, String> {
        val info = try { parseTagHeader(data, tagOffset, limit) } catch (_: Exception) { return emptyMap() }
        var p = info.framesStart
        val out = LinkedHashMap<String, String>()
        while (true) {
            val span = readFrameSpan(data, p, info.tagEnd, info.major) ?: break
            if (span.id in dateIds) {
                val enc = data[span.payloadStart].toInt() and 0xFF
                val raw = data.copyOfRange(span.payloadStart + 1, span.payloadStart + span.frameSize)
                val text = when (enc) {
                    3 -> String(raw, Charsets.UTF_8)
                    0 -> String(raw, Charsets.ISO_8859_1)
                    1 -> String(raw, Charsets.UTF_16)
                    2 -> String(raw, Charsets.UTF_16BE)
                    else -> ""
                }.trimEnd('\u0000')
                out[span.id] = text
            }
            p = span.end
        }
        return out
    }

    private fun patchId3v1(working: ByteArray, target: TargetMoment): Int {
        if (working.size < 128) return 0
        val tagStart = working.size - 128
        if (String(working, tagStart, 3, Charsets.ISO_8859_1) != "TAG") return 0
        val year = target.localDateTime().year.toString().padEnd(4, ' ').take(4).toByteArray(Charsets.ISO_8859_1)
        val old = String(working, tagStart + 93, 4, Charsets.ISO_8859_1)
        if (old == String(year, Charsets.ISO_8859_1)) return 0
        System.arraycopy(year, 0, working, tagStart + 93, 4)
        return 1
    }

    private fun readId3v1Year(data: ByteArray): String? {
        if (data.size < 128) return null
        val tagStart = data.size - 128
        if (String(data, tagStart, 3, Charsets.ISO_8859_1) != "TAG") return null
        val raw = String(data, tagStart + 93, 4, Charsets.ISO_8859_1)
        if (raw.trim().isEmpty() || raw.all { it == '\u0000' }) return null
        return raw.trimEnd('\u0000', ' ')
    }

    private fun syncsafe(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0x7F) shl 21) or
            ((data[off + 1].toInt() and 0x7F) shl 14) or
            ((data[off + 2].toInt() and 0x7F) shl 7) or
            (data[off + 3].toInt() and 0x7F)

    private fun writeSyncsafe(out: ByteArray, off: Int, value: Int) {
        out[off] = ((value ushr 21) and 0x7F).toByte()
        out[off + 1] = ((value ushr 14) and 0x7F).toByte()
        out[off + 2] = ((value ushr 7) and 0x7F).toByte()
        out[off + 3] = (value and 0x7F).toByte()
    }
}
