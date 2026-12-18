package com.datecloak.engine.util

import com.datecloak.engine.model.DateFormats
import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

class ZipRewriterTest {
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val expectedDos = DateFormats.dosDateWords(target.zipDos().first)

    private data class Meta(
        val name: String,
        val method: Int,
        val flags: Int,
        val time: Int,
        val date: Int,
        val crc: Long,
        val compSize: Int,
        val uncompSize: Int,
        val externalAttrs: Long,
        val localOffset: Int,
        val extra: ByteArray,
        val comment: ByteArray,
    )

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val tmp = File.createTempFile("datecloak-zr-read-", ".zip")
        try {
            tmp.writeBytes(bytes)
            ZipFile(tmp).use { zf ->
                val out = LinkedHashMap<String, ByteArray>()
                for (e in zf.entries()) {
                    if (!e.isDirectory) out[e.name] = zf.getInputStream(e).use { it.readBytes() }
                }
                return out
            }
        } finally {
            tmp.delete()
        }
    }

    private fun zipOrder(bytes: ByteArray): List<String> {
        val tmp = File.createTempFile("datecloak-zr-order-", ".zip")
        try {
            tmp.writeBytes(bytes)
            ZipFile(tmp).use { zf -> return zf.entries().asSequence().map { it.name }.toList() }
        } finally {
            tmp.delete()
        }
    }

    private fun centralMeta(bytes: ByteArray): List<Meta> {
        val eocd = (bytes.size - 22 downTo 0).first { i ->
            i + 22 <= bytes.size && u32(bytes, i) == 0x06054B50L &&
                i + 22 + u16(bytes, i + 20) == bytes.size
        }
        val total = u16(bytes, eocd + 10)
        var p = u32(bytes, eocd + 16).toInt()
        val out = mutableListOf<Meta>()
        repeat(total) {
            assertEquals(0x02014B50L, u32(bytes, p))
            val nameLen = u16(bytes, p + 28)
            val extraLen = u16(bytes, p + 30)
            val commentLen = u16(bytes, p + 32)
            val m = Meta(
                name = String(bytes, p + 46, nameLen, Charsets.UTF_8),
                method = u16(bytes, p + 10),
                flags = u16(bytes, p + 8),
                time = u16(bytes, p + 12),
                date = u16(bytes, p + 14),
                crc = u32(bytes, p + 16),
                compSize = u32(bytes, p + 20).toInt(),
                uncompSize = u32(bytes, p + 24).toInt(),
                externalAttrs = u32(bytes, p + 38),
                localOffset = u32(bytes, p + 42).toInt(),
                extra = bytes.copyOfRange(p + 46 + nameLen, p + 46 + nameLen + extraLen),
                comment = bytes.copyOfRange(p + 46 + nameLen + extraLen, p + 46 + nameLen + extraLen + commentLen),
            )
            out += m
            p += 46 + nameLen + extraLen + commentLen
        }
        return out
    }

    private fun localData(bytes: ByteArray, meta: Meta): ByteArray {
        val o = meta.localOffset
        assertEquals(0x04034B50L, u32(bytes, o))
        val nameLen = u16(bytes, o + 26)
        val extraLen = u16(bytes, o + 28)
        val start = o + 30 + nameLen + extraLen
        return bytes.copyOfRange(start, start + meta.compSize)
    }

    private fun localExtra(bytes: ByteArray, meta: Meta): ByteArray {
        val o = meta.localOffset
        val nameLen = u16(bytes, o + 26)
        val extraLen = u16(bytes, o + 28)
        return bytes.copyOfRange(o + 30 + nameLen, o + 30 + nameLen + extraLen)
    }

    private data class UtExtra(val flags: Int, val times: List<Long>, val count: Int)

    private fun findUt(extra: ByteArray): UtExtra? {
        var p = 0
        var found: UtExtra? = null
        var count = 0
        while (p + 4 <= extra.size) {
            val id = u16(extra, p)
            val len = u16(extra, p + 2)
            val end = p + 4 + len
            if (end > extra.size) break
            if (id == 0x5455) {
                count++
                val data = extra.copyOfRange(p + 4, end)
                val flags = data[0].toInt() and 0xFF
                val times = mutableListOf<Long>()
                var q = 1
                if (flags and 1 != 0 && q + 4 <= data.size) { times += u32(data, q); q += 4 }
                if (flags and 2 != 0 && q + 4 <= data.size) { times += u32(data, q); q += 4 }
                if (flags and 4 != 0 && q + 4 <= data.size) { times += u32(data, q); q += 4 }
                found = UtExtra(flags, times, count)
            }
            p = end
        }
        if (found != null) found = found.copy(count = count)
        return found
    }

    @Test
    fun docxRewritePreservesPayloadsAndSetsDosPlusUt() {
        val input = File(corpusRoot, "docs/docx.docx").readBytes()
        val oldEntries = zipEntries(input)
        val oldMeta = centralMeta(input)
        val core = oldEntries.getValue("docProps/core.xml").toString(Charsets.UTF_8)
        val newCore = core.replace("2001-02-03T04:05:06Z", "2026-12-17T15:04:59Z")
            .replace("2002-03-04T05:06:07Z", "2026-12-17T15:04:59Z")
            .replace("2003-04-05T06:07:08Z", "2026-12-17T15:04:59Z")
        val result = ZipRewriter.rewriteBytes(input, target, mapOf("docProps/core.xml" to newCore.toByteArray()))
        assertEquals(oldEntries.size, result.totalEntries)
        assertEquals(listOf("docProps/core.xml"), result.replacedEntries)

        val newEntries = zipEntries(result.bytes)
        assertEquals(zipOrder(input), zipOrder(result.bytes))
        for ((name, data) in oldEntries) {
            if (name == "docProps/core.xml") {
                assertEquals(newCore, newEntries.getValue(name).toString(Charsets.UTF_8))
                assertNotNull(parseXml(newCore))
            } else {
                assertTrue("payload changed for $name", data.contentEquals(newEntries.getValue(name)))
            }
        }
        assertCentralMetadata(input, result.bytes, oldMeta, setOf("docProps/core.xml"))
    }

    @Test
    fun odtRewriteKeepsMimetypeFirstStoredAndXmlParses() {
        val input = File(corpusRoot, "docs/odt.odt").readBytes()
        val oldEntries = zipEntries(input)
        val oldMeta = centralMeta(input)
        val metaXml = oldEntries.getValue("meta.xml").toString(Charsets.UTF_8)
        val newMeta = metaXml.replace("2001-02-03T04:05:06", "2026-12-17T15:04:59Z")
            .replace("2002-03-04T05:06:07", "2026-12-17T15:04:59Z")
        val result = ZipRewriter.rewriteBytes(input, target, mapOf("meta.xml" to newMeta.toByteArray()))
        val order = zipOrder(result.bytes)
        assertEquals("mimetype", order.first())
        val newMetaList = centralMeta(result.bytes)
        assertEquals("mimetype", newMetaList.first().name)
        assertEquals(0, newMetaList.first().method)
        assertEquals("application/vnd.oasis.opendocument.text", zipEntries(result.bytes).getValue("mimetype").toString(Charsets.UTF_8))
        assertEquals(newMeta, zipEntries(result.bytes).getValue("meta.xml").toString(Charsets.UTF_8))
        assertNotNull(parseXml(newMeta))
        assertCentralMetadata(input, result.bytes, oldMeta, setOf("meta.xml"))
    }

    @Test
    fun epubRewritePreservesContentOpfAndOrder() {
        val input = File(corpusRoot, "docs/epub.epub").readBytes()
        val oldEntries = zipEntries(input)
        val oldMeta = centralMeta(input)
        val opf = oldEntries.getValue("OEBPS/content.opf").toString(Charsets.UTF_8)
        val newOpf = opf.replace("2001-02-03", "2026-12-17").replace("2001-02-03T04:05:06Z", "2026-12-17T15:04:59Z")
        val result = ZipRewriter.rewriteBytes(input, target, mapOf("OEBPS/content.opf" to newOpf.toByteArray()))
        assertEquals("mimetype", zipOrder(result.bytes).first())
        assertEquals("mimetype", centralMeta(result.bytes).first().name)
        assertEquals(0, centralMeta(result.bytes).first().method)
        assertEquals(newOpf, zipEntries(result.bytes).getValue("OEBPS/content.opf").toString(Charsets.UTF_8))
        assertNotNull(parseXml(newOpf))
        assertCentralMetadata(input, result.bytes, oldMeta, setOf("OEBPS/content.opf"))
    }

    @Test
    fun odsRewritePreservesPayloadsAndAddsSingleUtExtra() {
        val input = File(corpusRoot, "docs/ods.ods").readBytes()
        val oldEntries = zipEntries(input)
        val oldMeta = centralMeta(input)
        val metaXml = oldEntries.getValue("meta.xml").toString(Charsets.UTF_8)
        val newMeta = metaXml.replace("2001-02-03T04:05:06Z", "2026-12-17T15:04:59Z")
        val result = ZipRewriter.rewriteBytes(input, target, mapOf("meta.xml" to newMeta.toByteArray()))
        assertEquals(newMeta, zipEntries(result.bytes).getValue("meta.xml").toString(Charsets.UTF_8))
        assertCentralMetadata(input, result.bytes, oldMeta, setOf("meta.xml"))
        // Rewriting the output a second time must replace, not duplicate, the UT extra.
        val second = ZipRewriter.rewriteBytes(result.bytes, target)
        for (meta in centralMeta(second.bytes)) {
            val ut = findUt(meta.extra)
            assertNotNull(ut)
            assertEquals(1, ut!!.count)
        }
    }

    @Test
    fun archiveAndEntryCommentsArePreserved() {
        val file = File.createTempFile("datecloak-zr-comment-", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { zos ->
                zos.setComment("archive comment ✓")
                val e1 = ZipEntry("dir/a.txt").apply { comment = "entry comment" }
                zos.putNextEntry(e1)
                zos.write("payload a".toByteArray())
                zos.closeEntry()
                val e2 = ZipEntry("dir/")
                zos.putNextEntry(e2)
                zos.closeEntry()
                val e3 = ZipEntry("b.txt")
                zos.putNextEntry(e3)
                zos.write("payload b".toByteArray())
                zos.closeEntry()
            }
            val input = file.readBytes()
            val result = ZipRewriter.rewriteBytes(input, target)
            assertTrue(result.archiveCommentPreserved)
            val oldMeta = centralMeta(input)
            val newMeta = centralMeta(result.bytes)
            assertEquals(oldMeta.map { it.name }, newMeta.map { it.name })
            assertEquals("entry comment", String(newMeta.first().comment, Charsets.UTF_8))
            assertEquals("archive comment ✓", readArchiveComment(result.bytes))
            assertEquals(3, newMeta.size)
            assertTrue(newMeta.any { it.name == "dir/" && it.uncompSize == 0 })
            assertEquals("payload a", zipEntries(result.bytes).getValue("dir/a.txt").toString(Charsets.UTF_8))
        } finally {
            file.delete()
        }
    }

    @Test
    fun rewriteFileWritesOutputWithoutTouchingInput() {
        val input = File(corpusRoot, "docs/docx.docx")
        val inputBytes = input.readBytes()
        val out = File.createTempFile("datecloak-zr-out-", ".docx")
        try {
            val result = ZipRewriter.rewriteFile(input, out, target)
            assertTrue(out.length() > 0)
            assertEquals(inputBytes.size.toLong(), input.length())
            assertTrue(inputBytes.contentEquals(input.readBytes()))
            assertEquals(zipOrder(inputBytes), zipOrder(out.readBytes()))
            assertEquals(result.totalEntries, centralMeta(out.readBytes()).size)
        } finally {
            out.delete()
        }
    }

    @Test
    fun missingReplacementEntryThrows() {
        val input = File(corpusRoot, "docs/docx.docx").readBytes()
        assertThrows(ZipRewriter.ZipFormatException::class.java) {
            ZipRewriter.rewriteBytes(input, target, mapOf("does/not/exist.xml" to byteArrayOf(1)))
        }
    }

    @Test
    fun encryptedFlagIsRejected() {
        val input = File(corpusRoot, "docs/docx.docx").readBytes()
        val bytes = input.copyOf()
        val meta = centralMeta(bytes)
        val eocd = bytes.size - 22
        var cdOffset = u32(bytes, eocd + 16).toInt()
        // Flip the encryption bit in the first central directory record's flags.
        val flagsPos = cdOffset + 8
        bytes[flagsPos] = (bytes[flagsPos].toInt() or 0x01).toByte()
        assertThrows(ZipRewriter.ZipFormatException::class.java) {
            ZipRewriter.rewriteBytes(bytes, target)
        }
        assertTrue(meta.isNotEmpty())
    }

    @Test
    fun unchangedSingleEntryIsByteIdenticalPayloadAndPreservesMethodAndAttrs() {
        val file = File.createTempFile("datecloak-zr-attrs-", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { zos ->
                val e = ZipEntry("data.txt")
                zos.putNextEntry(e)
                zos.write("hello zip".toByteArray())
                zos.closeEntry()
            }
            val input = file.readBytes()
            val oldMeta = centralMeta(input).single()
            val result = ZipRewriter.rewriteBytes(input, target)
            val newMeta = centralMeta(result.bytes).single()
            assertEquals(oldMeta.name, newMeta.name)
            assertEquals(oldMeta.method, newMeta.method)
            assertEquals(oldMeta.externalAttrs, newMeta.externalAttrs)
            assertEquals(oldMeta.uncompSize, newMeta.uncompSize)
            assertEquals(oldMeta.crc, newMeta.crc)
            assertTrue(localData(input, oldMeta).contentEquals(localData(result.bytes, newMeta)))
            assertEquals("hello zip", zipEntries(result.bytes).getValue("data.txt").toString(Charsets.UTF_8))
        } finally {
            file.delete()
        }
    }

    private fun assertCentralMetadata(input: ByteArray, output: ByteArray, oldMeta: List<Meta>, replaced: Set<String>) {
        val newMeta = centralMeta(output)
        assertEquals(oldMeta.map { it.name }, newMeta.map { it.name })
        for ((old, new) in oldMeta.zip(newMeta)) {
            assertEquals("DOS date for ${old.name}", expectedDos.first, new.date)
            assertEquals("DOS time for ${old.name}", expectedDos.second, new.time)
            assertEquals("flags bit 3 cleared for ${old.name}", 0, new.flags and 0x0008)
            if (old.name !in replaced) {
                assertEquals("method ${old.name}", old.method, new.method)
                assertEquals("crc ${old.name}", old.crc, new.crc)
                assertTrue("raw compressed payload ${old.name}", localData(input, old).contentEquals(localData(output, new)))
            }
            assertEquals("external attrs ${old.name}", old.externalAttrs, new.externalAttrs)
            val centralUt = findUt(new.extra)
            assertNotNull("central UT missing for ${old.name}", centralUt)
            assertEquals(1, centralUt!!.count)
            assertEquals(0x07, centralUt.flags)
            assertEquals(listOf(target.epochSeconds, target.epochSeconds, target.epochSeconds), centralUt.times)

            val localUt = findUt(localExtra(output, new))
            assertNotNull("local UT missing for ${old.name}", localUt)
            assertEquals(1, localUt!!.count)
            assertEquals(0x07, localUt.flags)
            assertEquals(listOf(target.epochSeconds, target.epochSeconds, target.epochSeconds), localUt.times)

            val localOffset = new.localOffset
            assertEquals(expectedDos.second, u16(output, localOffset + 10))
            assertEquals(expectedDos.first, u16(output, localOffset + 12))
        }
    }

    private fun parseXml(xml: String): Any? = try {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(InputSource(StringReader(xml)))
    } catch (_: Exception) {
        null
    }

    private fun readArchiveComment(bytes: ByteArray): String {
        val eocd = (bytes.size - 22 downTo 0).first { i ->
            i + 22 <= bytes.size && u32(bytes, i) == 0x06054B50L &&
                i + 22 + u16(bytes, i + 20) == bytes.size
        }
        val len = u16(bytes, eocd + 20)
        return String(bytes, eocd + 22, len, Charsets.UTF_8)
    }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24)
}
