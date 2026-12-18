package com.datecloak.engine

import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.util.Magic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class FormatRegistryTest {
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val registry = FormatRegistry.Default
    private val engine = TimestampEngine(registry)

    @Test
    fun everyCorpusFixtureMapsToKnownSupport() {
        val files = corpusRoot.walkTopDown().filter { it.isFile }.toList()
        assertEquals(45, files.size)
        for (file in files) {
            val probe = Magic.probe(file)
            val support = registry.support(probe.format)
            assertEquals(file.name, probe.kind, support.kind)
            assertTrue("${file.name}: blank engine id", support.engineId.isNotBlank())
            assertNotNull(registry.knownSupports().firstOrNull { it.format == probe.format })
            if (probe.kind == FileKind.ARCHIVE) {
                assertEquals("ArchiveFsOnlyEngine", support.engineId)
                assertTrue(support.archivePolicy)
                assertFalse(support.embeddedWritable)
            }
        }
    }

    @Test
    fun archiveSupportCoversAllNineArchiveFormats() {
        val archives = registry.knownSupports().filter { it.kind == FileKind.ARCHIVE }
        assertEquals(9, archives.size)
        assertEquals(
            setOf("zip", "7z", "rar", "tar", "targz", "gz", "bz2", "xz", "zst"),
            archives.map { it.format }.toSet(),
        )
        assertTrue(archives.all { it.engineId == "ArchiveFsOnlyEngine" && it.archivePolicy && !it.embeddedWritable })
    }

    @Test
    fun missingEngineIdsReportsMissingAndAcceptsCompleteSet() {
        val allEngineIds = registry.knownSupports().map { it.engineId }.distinct().toSet()
        assertTrue(registry.missingEngineIds(emptySet()).isNotEmpty())
        assertTrue(registry.missingEngineIds(allEngineIds).isEmpty())
        val missing = registry.missingEngineIds(allEngineIds - "JpegEngine")
        assertEquals(listOf("JpegEngine"), missing)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateFormatRegistrationIsRejected() {
        val support = FormatSupport("dup", FileKind.IMAGE, "E", true)
        FormatRegistry(listOf(support, support))
    }

    @Test
    fun unknownFormatReturnsFsOnlySupportWithNote() {
        val support = registry.support("unknown")
        assertEquals("FsOnlyEngine", support.engineId)
        assertTrue(support.archivePolicy)
        assertFalse(support.embeddedWritable)
        assertTrue(support.notes.any { it.contains("filesystem") })
    }

    @Test
    fun planForUnknownTemporaryFileReturnsFsOnlyPlanWithWarning() {
        val file = File.createTempFile("datecloak-plan-unknown-", ".bin")
        try {
            file.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            val plan = engine.plan(file.path, target, ApplyOptions())
            assertTrue(plan.supported)
            assertEquals(FileKind.OTHER, plan.kind)
            assertEquals("FsOnlyEngine", plan.engineId)
            assertTrue(plan.archivePolicy)
            assertTrue(plan.fields.all { it.key.startsWith("fs.") })
            assertTrue(plan.warnings.any { it.code == "UNKNOWN_FORMAT" })
        } finally {
            file.delete()
        }
    }

    @Test
    fun planForArchiveReturnsArchivePolicyAndInnerUntouchedWarning() {
        val zip = File(corpusRoot, "archives/zip.zip")
        val plan = engine.plan(zip.path, target, ApplyOptions())
        assertEquals(FileKind.ARCHIVE, plan.kind)
        assertEquals("ArchiveFsOnlyEngine", plan.engineId)
        assertTrue(plan.archivePolicy)
        assertTrue(plan.supported)
        assertTrue(plan.fields.all { it.key.startsWith("fs.") })
        assertTrue(plan.warnings.any { it.code == "ARCHIVE_INNER_UNTOUCHED" })
    }

    @Test
    fun planForTxtIsFilesystemOnlyButNotArchive() {
        val txt = File(corpusRoot, "docs/txt.txt")
        val plan = engine.plan(txt.path, target, ApplyOptions())
        assertEquals(FileKind.DOCUMENT, plan.kind)
        assertEquals("TxtEngine", plan.engineId)
        assertFalse(plan.archivePolicy)
        assertTrue(plan.supported)
        assertTrue(plan.fields.all { it.key.startsWith("fs.") })
    }

    @Test
    fun planForKnownEmbeddedFormatIncludesEmbeddedFields() {
        val jpeg = File(corpusRoot, "images/jpeg.jpg")
        val plan = engine.plan(jpeg.path, target, ApplyOptions())
        assertEquals(FileKind.IMAGE, plan.kind)
        assertEquals("JpegEngine", plan.engineId)
        assertTrue(plan.fields.any { it.key == "exif.DateTimeOriginal" })
        assertTrue(plan.fields.any { it.key == "fs.mtime" })
    }

    @Test
    fun planForMissingPathIsBlockingFailure() {
        val plan = engine.plan("/tmp/no-such-datecloak-path.png", target, ApplyOptions())
        assertFalse(plan.supported)
        assertTrue(plan.warnings.any { it.code == "NOT_A_FILE" && it.blocking })
    }
}
