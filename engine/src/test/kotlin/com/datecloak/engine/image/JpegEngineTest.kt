package com.datecloak.engine.image

import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class JpegEngineTest {
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }

    @Test
    fun rewritesAllJpegDateFieldsAndPreservesScan() {
        val originalFile = File(corpusRoot, "images/jpeg.jpg")
        val original = originalFile.readBytes()
        val temp = File.createTempFile("datecloak-jpeg-", ".jpg")
        try {
            temp.writeBytes(original)
            val engine = JpegEngine()
            val applied = engine.apply(temp, target, ApplyOptions())
            assertTrue("expected changed fields", applied.fieldsChanged >= 15)
            val report = engine.verify(temp, target)
            assertTrue(report.checks.joinToString("\n"), report.ok)

            val patched = temp.readBytes()
            val hits = OldValueScanner().scanOldFile(temp, deep = true)
            assertTrue("old sentinels remain: $hits", hits.isEmpty())
            assertArrayEquals("JPEG scan data changed", scanTail(original), scanTail(patched))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun realWorldJpegWithOnlyThreeExifDateTagsVerifies() {
        // Mirrors a phone screenshot: DateTimeOriginal, OffsetTimeOriginal and
        // SubSecTimeOriginal only; no XMP, no IPTC, no other EXIF date tags.
        assertRealWorldFixture("partial_exif.jpg", expectedChanged = 3)
    }

    @Test
    fun realWorldJpegWithSingleExifDateTagVerifies() {
        assertRealWorldFixture("exif_original_only.jpg", expectedChanged = 1)
    }

    @Test
    fun realWorldJpegWithoutAnyMetadataSegmentsVerifies() {
        assertRealWorldFixture("no_metadata.jpg", expectedChanged = 0)
    }

    @Test
    fun realWorldJpegWithDateOnlyXmpVerifies() {
        assertRealWorldFixture("xmp_date_only.jpg", expectedChanged = 1)
    }

    @Test
    fun planListsOnlyMetadataFieldsActuallyPresent() {
        val fixtures = File(corpusRoot.parentFile, "realworld")
        val noMeta = File.createTempFile("datecloak-plan-", ".jpg")
        val partial = File.createTempFile("datecloak-plan-", ".jpg")
        try {
            File(fixtures, "no_metadata.jpg").copyTo(noMeta, overwrite = true)
            File(fixtures, "partial_exif.jpg").copyTo(partial, overwrite = true)
            val engine = com.datecloak.engine.TimestampEngine()
            val noMetaKeys = engine.plan(noMeta.path, target, ApplyOptions()).fields.map { it.key }
            val partialKeys = engine.plan(partial.path, target, ApplyOptions()).fields.map { it.key }
            assertTrue("unexpected no-metadata plan keys: $noMetaKeys", noMetaKeys == listOf("fs.atime", "fs.mtime"))
            assertTrue("unexpected partial plan keys: $partialKeys", partialKeys == listOf("exif.DateTimeOriginal", "fs.atime", "fs.mtime"))
        } finally {
            noMeta.delete()
            partial.delete()
        }
    }

    private fun assertRealWorldFixture(relativePath: String, expectedChanged: Int) {
        val originalFile = File(File(corpusRoot.parentFile, "realworld"), relativePath)
        val original = originalFile.readBytes()
        val temp = File.createTempFile("datecloak-realjpeg-", ".jpg")
        try {
            temp.writeBytes(original)
            val engine = JpegEngine()
            val applied = engine.apply(temp, target, ApplyOptions())
            assertTrue("expected $expectedChanged fields, got ${applied.fieldsChanged}", applied.fieldsChanged == expectedChanged)
            val report = engine.verify(temp, target)
            assertTrue("$relativePath failed: " + report.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" }, report.ok)
            val hits = OldValueScanner().scanOldFile(temp, deep = true)
            assertTrue("old sentinels remain: $hits", hits.isEmpty())
            assertArrayEquals("JPEG scan data changed", scanTail(original), scanTail(temp.readBytes()))
        } finally {
            temp.delete()
        }
    }

    private fun scanTail(bytes: ByteArray): ByteArray {
        var p = 2
        while (p + 4 <= bytes.size) {
            val marker = bytes[p + 1].toInt() and 0xFF
            if (marker == 0xDA) {
                val len = ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
                return bytes.copyOfRange(p + 2 + len, bytes.size)
            }
            val len = ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
            p += 2 + len
        }
        error("no SOS found")
    }
}
