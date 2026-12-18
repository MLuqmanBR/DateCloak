package com.datecloak.engine

import com.datecloak.engine.audio.Id3Engine
import com.datecloak.engine.audio.VorbisEngine
import com.datecloak.engine.audio.WavEngine
import com.datecloak.engine.docs.EpubEngine
import com.datecloak.engine.docs.OdfEngine
import com.datecloak.engine.docs.OoxmlEngine
import com.datecloak.engine.docs.PdfEngine
import com.datecloak.engine.docs.RtfEngine
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.image.GifEngine
import com.datecloak.engine.image.HeifAvifEngine
import com.datecloak.engine.image.PngEngine
import com.datecloak.engine.image.SvgEngine
import com.datecloak.engine.image.TiffEngine
import com.datecloak.engine.image.WebpEngine
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.video.AviEngine
import com.datecloak.engine.video.FlvEngine
import com.datecloak.engine.video.MatroskaEngine
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Every supported family must tolerate real-world files that lack optional metadata. */
class SparseMetadataEnginesTest {
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")

    private fun assertSparse(name: String, engine: FormatEngine, bytes: ByteArray, expectedFields: Int? = null) {
        val temp = File.createTempFile("datecloak-sparse-", "-$name")
        try {
            temp.writeBytes(bytes)
            val applied = engine.apply(temp, target, ApplyOptions())
            if (expectedFields != null) {
                assertTrue("$name: expected $expectedFields fields, got ${applied.fieldsChanged}", applied.fieldsChanged == expectedFields)
            }
            val verify = engine.verify(temp, target)
            assertTrue(
                "$name: " + verify.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" } +
                    " (all=${verify.checks.joinToString { "${it.name}=${it.ok}" }})",
                verify.ok,
            )
        } finally {
            temp.delete()
        }
    }

    // ---------- images ----------

    @Test fun pngWithoutOptionalMetadataChunks() {
        val bytes = minimalPng()
        assertSparse("sparse.png", PngEngine(), bytes, 0)
    }

    @Test fun webpWithoutExifOrXmpChunks() {
        val bytes = minimalWebp()
        assertSparse("sparse.webp", WebpEngine(), bytes, 0)
    }

    @Test fun gifWithoutXmpExtension() {
        val bytes = "GIF89a".toByteArray() + ByteArray(7) + byteArrayOf(0x3B)
        assertSparse("sparse.gif", GifEngine(), bytes, 0)
    }

    @Test fun tiffWithSingleExifDateAndNoXmp() {
        val bytes = minimalTiffWithDateTime("2001:02:03 04:05:06")
        assertSparse("sparse.tiff", TiffEngine(), bytes, 1)
    }

    @Test fun avifWithoutExifOrXmp() {
        val bytes = box("ftyp", "avif".toByteArray() + byteArrayOf(0, 0, 0, 0) + "avifmif1".toByteArray()) +
            box("meta", ByteArray(4)) + box("mdat", ByteArray(0))
        assertSparse("sparse.avif", HeifAvifEngine(), bytes, 0)
    }

    @Test fun svgWithoutMetadataIsUnchangedAndVerifies() {
        val bytes = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"/>".toByteArray()
        val temp = File.createTempFile("datecloak-sparse-", ".svg")
        try {
            temp.writeBytes(bytes)
            val applied = SvgEngine().apply(temp, target, ApplyOptions())
            assertTrue("svg should not rewrite metadata-less file", applied.fieldsChanged == 0)
            assertTrue("svg bytes changed", temp.readBytes().contentEquals(bytes))
            val verify = SvgEngine().verify(temp, target)
            assertTrue(verify.checks.joinToString(), verify.ok)
        } finally {
            temp.delete()
        }
    }

    // ---------- video ----------

    @Test fun mkvWithoutDateUtc() {
        val bytes = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(32)
        assertSparse("sparse.mkv", MatroskaEngine(), bytes, 0)
    }

    @Test fun aviWithoutInfoDates() {
        val body = "AVI ".toByteArray()
        val bytes = "RIFF".toByteArray() + le32(4) + body
        assertSparse("sparse.avi", AviEngine(), bytes, 0)
    }

    @Test fun flvWithoutMetadataDate() {
        val bytes = "FLV".toByteArray() + byteArrayOf(1, 0) + be32(9) + be32(0) + byteArrayOf(0)
        assertSparse("sparse.flv", FlvEngine(), bytes, 0)
    }

    // ---------- audio ----------

    @Test fun wavWithoutBextOrInfoChunks() {
        val fmt = "fmt ".toByteArray() + le32(16) + ByteArray(16)
        val data = "data".toByteArray() + le32(4) + ByteArray(4)
        val body = "WAVE".toByteArray() + fmt + data
        val bytes = "RIFF".toByteArray() + le32(body.size) + body
        assertSparse("sparse.wav", WavEngine(), bytes, 0)
    }

    @Test fun mp3WithoutAnyId3Tags() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64) + ByteArray(200)
        assertSparse("sparse.mp3", Id3Engine(), bytes, 0)
    }

    @Test fun aiffWithoutId3Chunk() {
        val bytes = "FORM".toByteArray() + be32(4) + "AIFF".toByteArray()
        assertSparse("sparse.aiff", Id3Engine(), bytes, 0)
    }

    @Test fun flacWithoutCommentBlock() {
        val blockHeader = byteArrayOf(0x80.toByte(), 0, 0, 34)
        val bytes = "fLaC".toByteArray() + blockHeader + ByteArray(34) + ByteArray(1)
        assertSparse("sparse.flac", VorbisEngine(), bytes, 0)
    }

    @Test fun oggOpusWithNoDateComments() {
        val bytes = opusOgg(emptyList())
        assertSparse("sparse.ogg", VorbisEngine(), bytes, 0)
    }

    @Test fun oggOpusRewritesDateCommentsOfDifferentLength() {
        val bytes = opusOgg(listOf("TITLE=Test", "DATE=2001-02-03", "YEAR=2001"))
        assertSparse("short-date.ogg", VorbisEngine(), bytes, 2)
    }

    @Test fun id3v24ShortDateFrameIsResizedAndVerifies() {
        val frames = id3Frame("TDRC", byteArrayOf(3) + "2024".toByteArray(), major = 4)
        val bytes = id3Tag(frames, major = 4) + byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64) + ByteArray(64)
        assertSparse("short-tdrc.mp3", Id3Engine(), bytes, 1)
    }

    @Test fun id3v22DateFramesArePatchedAndVerifies() {
        val frames = id3Frame("TYE", byteArrayOf(0) + "20".toByteArray(), major = 2) +
            id3Frame("TDA", byteArrayOf(0) + "0101".toByteArray(), major = 2)
        val bytes = id3Tag(frames, major = 2) + byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64) + ByteArray(64)
        assertSparse("short-id3v22.mp3", Id3Engine(), bytes, 2)
    }

    @Test fun aiffId3TagWithShortDateFrameIsResizedAndVerifies() {
        val tag = id3Tag(id3Frame("TDRC", byteArrayOf(3) + "2024".toByteArray(), major = 4), major = 4)
        val chunk = "ID3 ".toByteArray() + be32(tag.size) + tag + (if (tag.size and 1 == 1) byteArrayOf(0) else ByteArray(0))
        val body = "AIFF".toByteArray() + chunk
        val bytes = "FORM".toByteArray() + be32(body.size) + body
        assertSparse("short-aiff.aiff", Id3Engine(), bytes, 1)
    }

    // ---------- documents ----------

    @Test fun docxWithoutCorePropertiesPart() {
        val bytes = zipOf(mapOf("word/document.xml" to "<w:document/>".toByteArray()))
        assertSparse("sparse.docx", OoxmlEngine(), bytes, 0)
    }

    @Test fun odtWithoutMetaXml() {
        val bytes = zipOf(
            mapOf(
                "mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(),
                "content.xml" to "<office:document-content/>".toByteArray(),
            ),
        )
        assertSparse("sparse.odt", OdfEngine(), bytes, 0)
    }

    @Test fun epubWithoutDatesInOpf() {
        val opf = "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">" +
            "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>x</dc:title></metadata></package>"
        val bytes = zipOf(
            mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                "META-INF/container.xml" to "<container/>".toByteArray(),
                "OEBPS/content.opf" to opf.toByteArray(),
            ),
        )
        assertSparse("sparse.epub", EpubEngine(), bytes, 0)
    }

    @Test fun rtfWithoutDateGroups() {
        val bytes = "{\\rtf1\\ansi hello}".toByteArray()
        assertSparse("sparse.rtf", RtfEngine(), bytes, 0)
    }

    @Test fun pdfWithoutXmpMetadata() {
        val temp = File.createTempFile("datecloak-sparse-", ".pdf")
        try {
            PDDocument().use { doc ->
                doc.addPage(PDPage())
                doc.save(temp)
            }
            assertSparse("sparse.pdf", PdfEngine(), temp.readBytes(), 2)
        } finally {
            temp.delete()
        }
    }

    @Test fun sparseFilesDoNotReportAbsentFieldsInPlan() {
        val cases: List<Triple<String, FormatEngine, Pair<ByteArray, List<String>>>> = listOf(
            Triple("png", PngEngine(), minimalPng() to emptyList()),
            Triple("webp", WebpEngine(), minimalWebp() to emptyList()),
            Triple("gif", GifEngine(), ("GIF89a".toByteArray() + ByteArray(7) + byteArrayOf(0x3B)) to emptyList()),
            Triple("avif", HeifAvifEngine(), (box("ftyp", "avifmif1".toByteArray()) + box("meta", ByteArray(4)) + box("mdat", ByteArray(0))) to emptyList()),
            Triple("svg", SvgEngine(), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray() to emptyList()),
            Triple("mkv", MatroskaEngine(), (byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(32)) to emptyList()),
            Triple("avi", AviEngine(), ("RIFF".toByteArray() + le32(4) + "AVI ".toByteArray()) to emptyList()),
            Triple("flv", FlvEngine(), ("FLV".toByteArray() + byteArrayOf(1, 0) + be32(9) + be32(0) + byteArrayOf(0)) to emptyList()),
            Triple("mp3", Id3Engine(), (byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64) + ByteArray(200)) to emptyList()),
            Triple("aiff", Id3Engine(), ("FORM".toByteArray() + be32(4) + "AIFF".toByteArray()) to emptyList()),
            Triple("flac", VorbisEngine(), ("fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 34) + ByteArray(34) + ByteArray(1)) to emptyList()),
            Triple("ogg", VorbisEngine(), opusOgg(emptyList()) to emptyList()),
            Triple("rtf", RtfEngine(), "{\\rtf1 hello}".toByteArray() to emptyList()),
            Triple("docx", OoxmlEngine(), zipOf(mapOf("word/document.xml" to "<w:document/>".toByteArray())) to listOf("zip.dos", "zip.ut")),
            Triple("odt", OdfEngine(), zipOf(mapOf("mimetype" to "application/vnd.oasis.opendocument.text".toByteArray())) to listOf("zip.dos", "zip.ut")),
            Triple("epub", EpubEngine(), zipOf(mapOf("mimetype" to "application/epub+zip".toByteArray(), "x.opf" to "<package><metadata/></package>".toByteArray())) to listOf("zip.dos", "zip.ut")),
        )
        for ((name, engine, pair) in cases) {
            val temp = File.createTempFile("datecloak-present-", "-$name")
            try {
                temp.writeBytes(pair.first)
                val actual = engine.presentFields(temp)
                assertTrue("$name: presentFields returned null", actual != null)
                assertTrue("$name: expected ${pair.second}, got $actual", actual == pair.second)
            } finally {
                temp.delete()
            }
        }
    }

    // ---------- helpers ----------

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(be32(8 + payload.size))
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun minimalPng(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
            val crc = CRC32().apply { update(typeBytes); update(data) }.value
            out.write(be32(data.size))
            out.write(typeBytes)
            out.write(data)
            out.write(be32(crc.toInt()))
        }
        chunk("IHDR", ByteBufferCompat.u32be(1) + ByteBufferCompat.u32be(1) + byteArrayOf(8, 2, 0, 0, 0))
        chunk("IDAT", byteArrayOf(0x78, 0x9C.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0x01))
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun minimalWebp(): ByteArray {
        val payload = byteArrayOf(1, 2, 3, 4)
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray())
        out.write(le32(4 + 8 + payload.size))
        out.write("WEBP".toByteArray())
        out.write("VP8 ".toByteArray())
        out.write(le32(payload.size))
        out.write(payload)
        return out.toByteArray()
    }

    private fun minimalTiffWithDateTime(value: String): ByteArray {
        val ascii = value.toByteArray() + byteArrayOf(0)
        val out = ByteArrayOutputStream()
        out.write("II".toByteArray())
        out.write(le16(42))
        out.write(le32(8))
        out.write(le16(1))
        out.write(le16(0x0132))
        out.write(le16(2))
        out.write(le32(ascii.size))
        out.write(le32(8 + 2 + 12 + 4))
        out.write(le32(0))
        out.write(ascii)
        return out.toByteArray()
    }

    private fun opusOgg(comments: List<String>): ByteArray {
        val vendor = "test".toByteArray()
        val tags = ByteArrayOutputStream()
        tags.write("OpusTags".toByteArray())
        tags.write(le32(vendor.size))
        tags.write(vendor)
        tags.write(le32(comments.size))
        for (c in comments) {
            val b = c.toByteArray(Charsets.ISO_8859_1)
            tags.write(le32(b.size))
            tags.write(b)
        }
        val head = "OpusHead".toByteArray() + ByteArray(11)
        return oggPage(head, seq = 0, flags = 2) + oggPage(tags.toByteArray(), seq = 1, flags = 0)
    }

    private fun oggPage(payload: ByteArray, seq: Int, flags: Int): ByteArray {
        val lacing = mutableListOf<Int>()
        var rem = payload.size
        while (rem >= 255) { lacing += 255; rem -= 255 }
        lacing += rem
        val page = ByteArray(27 + lacing.size + payload.size)
        "OggS".toByteArray().copyInto(page, 0)
        page[4] = 0
        page[5] = flags.toByte()
        for (i in 6..13) page[i] = 0
        le32(1).copyInto(page, 14)
        le32(seq).copyInto(page, 18)
        page[26] = lacing.size.toByte()
        var q = 27
        for (v in lacing) page[q++] = v.toByte()
        payload.copyInto(page, q)
        val crc = oggCrc(page)
        le32(crc.toInt()).copyInto(page, 22)
        return page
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

    private fun id3Frame(id: String, payload: ByteArray, major: Int): ByteArray {
        return if (major == 2) {
            id.toByteArray(Charsets.ISO_8859_1) +
                byteArrayOf(
                    ((payload.size ushr 16) and 0xFF).toByte(),
                    ((payload.size ushr 8) and 0xFF).toByte(),
                    (payload.size and 0xFF).toByte(),
                ) + payload
        } else {
            val header = ByteArray(10)
            id.toByteArray(Charsets.ISO_8859_1).copyInto(header, 0)
            if (major == 4) syncsafe4(payload.size).copyInto(header, 4) else be32(payload.size).copyInto(header, 4)
            header + payload
        }
    }

    private fun id3Tag(frames: ByteArray, major: Int): ByteArray {
        val header = ByteArray(10)
        "ID3".toByteArray().copyInto(header, 0)
        header[3] = major.toByte()
        header[4] = 0
        header[5] = 0
        syncsafe4(frames.size).copyInto(header, 6)
        return header + frames
    }

    private fun syncsafe4(v: Int) = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(), ((v ushr 14) and 0x7F).toByte(),
        ((v ushr 7) and 0x7F).toByte(), (v and 0x7F).toByte(),
    )

    private fun zipOf(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun be32(v: Int) = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(), ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(), (v and 0xFF).toByte(),
    )

    private fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())

    private fun le32(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(), ((v ushr 24) and 0xFF).toByte(),
    )
}

private object ByteBufferCompat {
    fun u32be(v: Int) = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(), ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(), (v and 0xFF).toByte(),
    )
}
