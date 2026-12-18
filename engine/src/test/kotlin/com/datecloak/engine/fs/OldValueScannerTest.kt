package com.datecloak.engine.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OldValueScannerTest {
    private val scanner = OldValueScanner()
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }
    private val sentinel = 981_173_106L

    @Test
    fun scansAsciiDateRepresentationsWithOffsets() {
        val text = "aaaa 2001:02:03 04:05:06 bbbb 2001-02-03T04:05:06+05:30 cccc 2001-02-03 " +
            "dddd D:20010203040506+05'30' " +
            "{\\rtf1{\\info{\\creatim\\yr2001\\mo2\\dy3\\hr4\\min5\\sec6}}}"
        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        val matches = scanner.scan(bytes)
        val exif = matches.first { it.kind == OldValueKind.EXIF_LOCAL }
        assertEquals(5L, exif.offset)
        assertEquals("2001:02:03 04:05:06", exif.raw)
        assertTrue(matches.any { it.kind == OldValueKind.ISO_DATETIME && it.raw == "2001-02-03T04:05:06+05:30" })
        assertTrue(matches.any { it.kind == OldValueKind.ISO_DATE && it.raw == "2001-02-03" })
        assertTrue(matches.any { it.kind == OldValueKind.PDF_DATE && it.raw == "D:20010203040506+05'30'" })
        assertTrue(matches.any { it.kind == OldValueKind.RTF_DATE && it.raw.contains("\\creatim") })
        // The date prefix inside an ISO datetime must not be reported as a second match.
        assertEquals(1, matches.count { it.kind == OldValueKind.ISO_DATE && it.raw == "2001-02-03" })
    }

    @Test
    fun randomBinaryDoesNotProduceFalsePositives() {
        val bytes = ByteArray(2048)
        Random(4242).nextBytes(bytes)
        assertTrue(scanner.scan(bytes).isEmpty())
    }

    @Test
    fun findsQuickTimeFieldsInsideBmffBoxes() {
        val creation = 3_100_000_000L
        val modification = 3_200_000_000L
        val ftyp = box("ftyp", "isom".toByteArray().copyOf(12))
        val mvhdPayload = ByteArray(12)
        ByteBuffer.wrap(mvhdPayload).order(ByteOrder.BIG_ENDIAN)
            .put(0, 0).put(1, 0).put(2, 0).put(3, 0)
            .putInt(4, creation.toInt()).putInt(8, modification.toInt())
        val mvhd = box("mvhd", mvhdPayload)
        val moov = box("moov", mvhd)
        val bytes = ftyp + moov
        val matches = scanner.scan(bytes).filter { it.kind == OldValueKind.QUICKTIME }
        assertEquals(2, matches.size)
        assertEquals(3_100_000_000L - 2_082_844_800L, matches[0].parsedEpochSeconds)
        assertEquals(3_200_000_000L - 2_082_844_800L, matches[1].parsedEpochSeconds)
    }

    @Test
    fun findsAsfFileTimeInFileProperties() {
        val headerGuid = hex("3026B2758E66CF11A6D900AA0062CE6C")
        val filePropsGuid = hex("A1DCAB8C47A9CF118EE400C00C205365")
        val bytes = ByteArray(260)
        System.arraycopy(headerGuid, 0, bytes, 0, 16)
        val pos = 80
        System.arraycopy(filePropsGuid, 0, bytes, pos, 16)
        val fileTime = (sentinel + 11_644_473_600L) * 10_000_000L
        ByteBuffer.wrap(bytes, pos + 48, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(fileTime)
        val matches = scanner.scan(bytes).filter { it.kind == OldValueKind.FILETIME }
        assertEquals(1, matches.size)
        assertEquals(sentinel, matches[0].parsedEpochSeconds)
        assertEquals((pos + 48).toLong(), matches[0].offset)
    }

    @Test
    fun findsFlvAmfMetadataDate() {
        val key = "metadatadate".toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream()
        out.write("onMetaData".toByteArray())
        out.write(key)
        out.write(0x0B)
        val bb = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(sentinel * 1000.0)
        out.write(bb.array())
        val matches = scanner.scan(out.toByteArray()).filter { it.kind == OldValueKind.FLV_AMF_MS }
        assertEquals(1, matches.size)
        assertEquals(sentinel, matches[0].parsedEpochSeconds)
    }

    @Test
    fun findsMatroskaDateUtc() {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()))
        out.write(byteArrayOf(0x44, 0x61, 0x88.toByte()))
        val ns = (sentinel - 978_307_200L) * 1_000_000_000L
        out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(ns).array())
        val matches = scanner.scan(out.toByteArray()).filter { it.kind == OldValueKind.MKV_NS }
        assertEquals(1, matches.size)
        assertEquals(sentinel, matches[0].parsedEpochSeconds)
    }

    @Test
    fun syntheticZipFindsDosHeaderAndDeepEntryDates() {
        val file = File.createTempFile("datecloak-scan-", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("payload.txt"))
                zos.write("old exif-like 2001:02:03 04:05:06".toByteArray())
                zos.closeEntry()
            }
            val matches = scanner.scanFile(file, deep = true)
            assertTrue(matches.any { it.kind == OldValueKind.ZIP_DOS })
            assertTrue(matches.any {
                it.kind == OldValueKind.EXIF_LOCAL && it.location == "zip:payload.txt"
            })
        } finally {
            file.delete()
        }
    }

    @Test
    fun legacySentinelScanFindsCorpusAndIgnoresCleanReference() {
        val jpegHits = scanner.scanOldFile(File(corpusRoot, "images/jpeg.jpg"))
        assertTrue(jpegHits.any { it.kind == OldValueKind.EXIF_LOCAL && it.raw == "2001:02:03" })
        val docxHits = scanner.scanOldFile(File(corpusRoot, "docs/docx.docx"), deep = true)
        assertTrue(docxHits.any { it.location == "zip:docProps/core.xml" && it.raw.startsWith("2001-02-03") })
        val mp4Hits = scanner.scanOldFile(File(corpusRoot, "video/mp4.mp4"))
        assertTrue("expected an old binary QuickTime/UTC value in mp4", mp4Hits.isNotEmpty())

        val cleanDir = System.getenv("DATECLOAK_CLEAN_ORACLE")
        val cleanRoot = cleanDir?.takeIf { it.isNotBlank() }?.let(::File)
        org.junit.Assume.assumeTrue(
            "set DATECLOAK_CLEAN_ORACLE to the clean reference directory to run this check",
            cleanRoot?.isDirectory == true
        )
        val oracleRoot = cleanRoot!!
        val files = oracleRoot.walkTopDown()
            .filter { it.isFile && !it.invariantSeparatorsPath.contains("/archives/") }
            .toList()
        assertTrue("expected the 36 non-archive clean reference fixtures", files.size >= 35)
        for (f in files) {
            val hits = scanner.scanOldFile(f, deep = true)
            assertTrue("legacy sentinel hits in clean ${f.relativeTo(oracleRoot)}: $hits", hits.isEmpty())
        }
    }

    @Test
    fun corpusJpegFindsOldExifDate() {
        val matches = scanner.scanFile(File(corpusRoot, "images/jpeg.jpg"))
        assertTrue(matches.any { it.kind == OldValueKind.EXIF_LOCAL && it.raw == "2001:02:03 04:05:06" })
        assertTrue(matches.any { it.location == "raw" })
    }

    @Test
    fun corpusDocxDeepScanFindsCoreXmlDates() {
        val matches = scanner.scanFile(File(corpusRoot, "docs/docx.docx"), deep = true)
        assertTrue(matches.any {
            it.location == "zip:docProps/core.xml" &&
                it.kind == OldValueKind.ISO_DATETIME &&
                it.raw.startsWith("2001-02-03T04:05:06")
        })
    }

    @Test
    fun corpusPdfFindsPdfAndXmpDates() {
        val matches = scanner.scanFile(File(corpusRoot, "docs/pdf.pdf"), deep = true)
        assertTrue(matches.any { it.kind == OldValueKind.PDF_DATE })
        assertTrue(matches.any { it.kind == OldValueKind.ISO_DATETIME })
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        ByteBuffer.wrap(out, 0, 4).order(ByteOrder.BIG_ENDIAN).putInt(out.size)
        System.arraycopy(type.toByteArray(Charsets.ISO_8859_1), 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
