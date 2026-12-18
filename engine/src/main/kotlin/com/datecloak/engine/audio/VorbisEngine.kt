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

class VorbisEngine : FormatEngine {
    override val id: String = "VorbisEngine"

    private fun expectedComments(t: TargetMoment): Map<String, String> = mapOf(
        "DATE" to t.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")),
        "YEAR" to t.localDateTime().year.toString(),
        "ORIGINALDATE" to t.dateOnly(),
        "RELEASEDATE" to t.dateOnly(),
        "ENCODINGDATE" to t.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")),
    )

    private data class CommentBlock(
        val vendor: ByteArray,
        val comments: List<String>,
        val suffix: ByteArray,
    )

    private fun parseCommentBlock(data: ByteArray, start: Int, limit: Int): CommentBlock {
        var q = start
        if (q + 4 > limit) throw EngineException("Truncated vendor length")
        val vendorLen = Bin.u32(data, q, true).toInt()
        q += 4
        if (vendorLen < 0 || q + vendorLen + 4 > limit) throw EngineException("Truncated vendor string")
        val vendor = data.copyOfRange(q, q + vendorLen)
        q += vendorLen
        val count = Bin.u32(data, q, true).toInt()
        q += 4
        if (count < 0 || count > 100_000) throw EngineException("Invalid comment count $count")
        val comments = mutableListOf<String>()
        for (i in 0 until count) {
            if (q + 4 > limit) throw EngineException("Truncated comment length")
            val len = Bin.u32(data, q, true).toInt()
            q += 4
            if (len < 0 || q + len > limit) throw EngineException("Truncated comment value")
            comments += String(data, q, len, Charsets.ISO_8859_1)
            q += len
        }
        return CommentBlock(vendor, comments, data.copyOfRange(q, limit))
    }

    private fun serializeCommentBlock(block: CommentBlock): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeU32Le(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        writeU32Le(block.vendor.size)
        out.write(block.vendor)
        writeU32Le(block.comments.size)
        for (text in block.comments) {
            val bytes = text.toByteArray(Charsets.ISO_8859_1)
            writeU32Le(bytes.size)
            out.write(bytes)
        }
        out.write(block.suffix)
        return out.toByteArray()
    }

    private fun replaceComments(block: CommentBlock, target: TargetMoment): Pair<CommentBlock, Int> {
        val expected = expectedComments(target)
        var changed = 0
        val updated = block.comments.map { text ->
            val eq = text.indexOf('=')
            if (eq <= 0) text
            else {
                val key = text.substring(0, eq).uppercase()
                val newValue = expected[key]
                if (newValue == null) text
                else {
                    val newText = text.substring(0, eq + 1) + newValue
                    if (newText != text) changed++
                    newText
                }
            }
        }
        return CommentBlock(block.vendor, updated, block.suffix) to changed
    }

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val fields = if (input.size >= 4 && String(input, 0, 4, Charsets.ISO_8859_1) == "fLaC") {
            patchFlac(input, target)?.let { file.writeBytes(it.second); it.first } ?: 0
        } else if (input.size >= 4 && String(input, 0, 4, Charsets.ISO_8859_1) == "OggS") {
            patchOgg(input, target)?.let { file.writeBytes(it.second); it.first } ?: 0
        } else throw EngineException("Not a FLAC or Ogg file")
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val map: Map<String, String> = try {
            if (data.size >= 4 && String(data, 0, 4, Charsets.ISO_8859_1) == "fLaC") {
                val block = findFlacCommentBlock(data)
                if (block == null) emptyMap()
                else commentsToMap(parseCommentBlock(data, block.first, block.first + block.second).comments)
            } else if (data.size >= 4 && String(data, 0, 4, Charsets.ISO_8859_1) == "OggS") {
                val pages = parsePages(data)
                val commentPage = pages.firstOrNull {
                    val head = Bin.ascii(data, it.payloadStart, minOf(8, it.payloadLen))
                    head.startsWith("OpusTags") || head.startsWith("\u0003vorbis")
                }
                if (commentPage == null) emptyMap()
                else {
                    val comment = locateCommentPacket(data, commentPage)
                    commentsToMap(
                        parseCommentBlock(
                            data,
                            commentPage.payloadStart + comment.headerLen,
                            commentPage.payloadStart + comment.packetLen,
                        ).comments,
                    )
                }
            } else emptyMap()
        } catch (_: Exception) {
            return null
        }
        val out = mutableListOf<String>()
        if (map.containsKey("DATE")) out += "vorbis.DATE"
        if (map.containsKey("YEAR")) out += "vorbis.YEAR"
        if (map.containsKey("ORIGINALDATE")) out += "vorbis.ORIGINALDATE"
        return out
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val expected = expectedComments(target)
        if (data.size >= 4 && String(data, 0, 4, Charsets.ISO_8859_1) == "fLaC") {
            try {
                checks += check(
                    "flac.structure",
                    data.size > 42 && (data[4].toInt() and 0x7F) == 0,
                )
                val block = findFlacCommentBlock(data)
                if (block != null) {
                    val comments = parseCommentBlock(data, block.first, block.first + block.second)
                    checks += checkComments("flac.comments", commentsToMap(comments.comments), expected)
                }
            } catch (e: Exception) {
                checks += check("flac.comments", false, e.message)
            }
        } else if (data.size >= 4 && String(data, 0, 4, Charsets.ISO_8859_1) == "OggS") {
            try {
                val pages = parsePages(data)
                var crcOk = pages.isNotEmpty()
                for (pg in pages) if (storedCrc(data, pg) != computePageCrc(data, pg)) crcOk = false
                checks += check("ogg.pages", crcOk, "pages=${pages.size}")
                val commentPage = pages.firstOrNull {
                    val head = Bin.ascii(data, it.payloadStart, minOf(8, it.payloadLen))
                    head.startsWith("OpusTags") || head.startsWith("\u0003vorbis")
                }
                if (commentPage != null) {
                    val comment = locateCommentPacket(data, commentPage)
                    val block = parseCommentBlock(
                        data,
                        commentPage.payloadStart + comment.headerLen,
                        commentPage.payloadStart + comment.packetLen,
                    )
                    checks += checkComments("ogg.comments", commentsToMap(block.comments), expected)
                }
            } catch (e: Exception) {
                checks += check("ogg.comments", false, e.message)
            }
        } else {
            checks += check("vorbis.container", false, "not FLAC or Ogg")
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun commentsToMap(comments: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (text in comments) {
            val eq = text.indexOf('=')
            if (eq > 0) out[text.substring(0, eq).uppercase()] = text.substring(eq + 1)
        }
        return out
    }

    private fun checkComments(name: String, map: Map<String, String>, expected: Map<String, String>): VerifyCheck {
        val mismatches = expected.filter { (k, v) -> map.containsKey(k) && map[k] != v }
        return check(name, mismatches.isEmpty(), "mismatches=$mismatches map=$map")
    }

    /** Returns (fieldsChanged, newBytes) or null when nothing changed. */
    private fun patchFlac(input: ByteArray, target: TargetMoment): Pair<Int, ByteArray>? {
        var p = 4
        while (p + 4 <= input.size) {
            val hdr = input[p].toInt() and 0xFF
            val last = hdr and 0x80 != 0
            val type = hdr and 0x7F
            val size = ((input[p + 1].toInt() and 0xFF) shl 16) or
                ((input[p + 2].toInt() and 0xFF) shl 8) or (input[p + 3].toInt() and 0xFF)
            val start = p + 4
            if (start + size > input.size) throw EngineException("Truncated FLAC metadata block")
            if (type == 4) {
                val block = parseCommentBlock(input, start, start + size)
                val (updated, changed) = replaceComments(block, target)
                if (changed == 0) return null
                val bytes = serializeCommentBlock(updated)
                if (bytes.size > 0xFFFFFF) throw EngineException("FLAC comment block too large")
                val out = ByteArrayOutputStream(input.size + bytes.size - size)
                out.write(input, 0, p)
                out.write(hdr)
                out.write((bytes.size ushr 16) and 0xFF)
                out.write((bytes.size ushr 8) and 0xFF)
                out.write(bytes.size and 0xFF)
                out.write(bytes)
                out.write(input, start + size, input.size - start - size)
                return changed to out.toByteArray()
            }
            if (last) break
            p = start + size
        }
        return null
    }

    private fun findFlacCommentBlock(data: ByteArray): Pair<Int, Int>? {
        if (data.size < 8 || String(data, 0, 4, Charsets.ISO_8859_1) != "fLaC") throw EngineException("Not FLAC")
        var p = 4
        while (p + 4 <= data.size) {
            val hdr = data[p].toInt() and 0xFF
            val last = hdr and 0x80 != 0
            val type = hdr and 0x7F
            val size = ((data[p + 1].toInt() and 0xFF) shl 16) or
                ((data[p + 2].toInt() and 0xFF) shl 8) or (data[p + 3].toInt() and 0xFF)
            val start = p + 4
            if (start + size > data.size) throw EngineException("Truncated FLAC metadata block")
            if (type == 4) return start to size
            if (last) break
            p = start + size
        }
        return null
    }

    private data class OggPage(
        val start: Int,
        val headerSize: Int,
        val payloadStart: Int,
        val payloadLen: Int,
        val lacing: List<Int>,
    )

    private data class CommentPacket(val headerLen: Int, val packetLen: Int, val endSegment: Int)

    private fun locateCommentPacket(data: ByteArray, pg: OggPage): CommentPacket {
        val head = Bin.ascii(data, pg.payloadStart, minOf(8, pg.payloadLen))
        val headerLen = when {
            head.startsWith("OpusTags") -> 8
            head.startsWith("\u0003vorbis") -> 7
            else -> throw EngineException("Not a Vorbis/Opus comment page")
        }
        var total = 0
        var seg = 0
        while (seg < pg.lacing.size) {
            total += pg.lacing[seg]
            val v = pg.lacing[seg]
            seg++
            if (v < 255) return CommentPacket(headerLen, total, seg)
        }
        throw EngineException("Ogg comment header spans multiple pages")
    }

    private fun parsePages(data: ByteArray): List<OggPage> {
        val pages = mutableListOf<OggPage>()
        var p = 0
        while (p + 27 <= data.size) {
            if (String(data, p, 4, Charsets.ISO_8859_1) != "OggS") throw EngineException("Bad Ogg page at $p")
            val nseg = data[p + 26].toInt() and 0xFF
            if (p + 27 + nseg > data.size) throw EngineException("Truncated Ogg segment table")
            val lacing = ArrayList<Int>(nseg)
            var plen = 0
            for (i in 0 until nseg) {
                val v = data[p + 27 + i].toInt() and 0xFF
                lacing += v
                plen += v
            }
            val payloadStart = p + 27 + nseg
            if (payloadStart + plen > data.size) throw EngineException("Truncated Ogg page payload")
            pages += OggPage(p, 27 + nseg, payloadStart, plen, lacing)
            p = payloadStart + plen
        }
        if (pages.isEmpty() || p != data.size) throw EngineException("Ogg stream has trailing/invalid bytes")
        return pages
    }

    private fun packetLacing(length: Int): List<Int> {
        val out = mutableListOf<Int>()
        var remaining = length
        while (remaining >= 255) {
            out += 255
            remaining -= 255
        }
        out += remaining
        return out
    }

    /** Returns (fieldsChanged, newBytes) or null when nothing changed. */
    private fun patchOgg(input: ByteArray, target: TargetMoment): Pair<Int, ByteArray>? {
        val pages = parsePages(input)
        for (pg in pages) {
            val head = Bin.ascii(input, pg.payloadStart, minOf(8, pg.payloadLen))
            if (!head.startsWith("OpusTags") && !head.startsWith("\u0003vorbis")) continue
            val packet = locateCommentPacket(input, pg)
            val block = parseCommentBlock(
                input,
                pg.payloadStart + packet.headerLen,
                pg.payloadStart + packet.packetLen,
            )
            val (updated, changed) = replaceComments(block, target)
            if (changed == 0) return null
            val newCommentBlock = serializeCommentBlock(updated)
            val headerBytes = input.copyOfRange(pg.payloadStart, pg.payloadStart + packet.headerLen)
            val trailingLacing = pg.lacing.subList(packet.endSegment, pg.lacing.size)
            val trailingLen = trailingLacing.sum()
            val trailingBytes = input.copyOfRange(
                pg.payloadStart + packet.packetLen,
                pg.payloadStart + packet.packetLen + trailingLen,
            )
            val newPacket = headerBytes + newCommentBlock
            val lacing = packetLacing(newPacket.size) + trailingLacing
            if (lacing.size > 255) throw EngineException("Ogg comment page would exceed 255 segments")
            val payload = newPacket + trailingBytes
            val page = ByteArray(27 + lacing.size + payload.size)
            System.arraycopy(input, pg.start, page, 0, 27)
            page[26] = lacing.size.toByte()
            var q = 27
            for (v in lacing) page[q++] = v.toByte()
            System.arraycopy(payload, 0, page, q, payload.size)
            for (i in 22..25) page[i] = 0
            val crc = oggCrc(page)
            Bin.putU32(page, 22, crc, true)
            val oldPageEnd = pg.start + pg.headerSize + pg.payloadLen
            val out = ByteArrayOutputStream(input.size - (oldPageEnd - pg.start) + page.size)
            out.write(input, 0, pg.start)
            out.write(page)
            out.write(input, oldPageEnd, input.size - oldPageEnd)
            return changed to out.toByteArray()
        }
        return null
    }

    private fun storedCrc(data: ByteArray, pg: OggPage): Long = Bin.u32(data, pg.start + 22, true)

    private fun computePageCrc(data: ByteArray, pg: OggPage): Long {
        val total = pg.headerSize + pg.payloadLen
        val bytes = data.copyOfRange(pg.start, pg.start + total)
        for (i in 22..25) bytes[i] = 0
        return oggCrc(bytes)
    }

    private fun oggCrc(bytes: ByteArray): Long {
        var crc = 0
        for (b in bytes) {
            var x = ((b.toInt() and 0xFF) shl 24) xor crc
            for (i in 0 until 8) {
                x = if ((x and 0x80000000.toInt()) != 0) (x shl 1) xor 0x04C11DB7 else x shl 1
            }
            crc = x
        }
        return crc.toLong() and 0xFFFFFFFFL
    }
}
