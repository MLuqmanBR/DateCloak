package com.datecloak.engine

import com.datecloak.engine.fs.FileTimeEngine
import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.fs.PathGuard
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

class EngineRunnerCorpusTest {
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val corpusRoot: File by lazy { File(javaClass.getResource("/fixtures/corpus")!!.toURI()) }

    @Test
    fun all45CorpusFilesRunThroughEndToEndStagedPipeline() {
        val root = Files.createTempDirectory("datecloak-e2e-").toFile()
        try {
            val work = File(root, "corpus").apply { mkdirs() }
            corpusRoot.copyRecursively(work, overwrite = true)
            val runner = EngineRunner(pathGuard = PathGuard(listOf(root.toPath()), emptyList()))
            val options = ApplyOptions(refreshMediaStore = false)
            val failures = mutableListOf<String>()
            var processed = 0
            var metadataChanged = 0
            val files = work.walkTopDown().filter { it.isFile }.sortedBy { it.path }.toList()
            if (files.size != 45) failures += "corpus count=${files.size} expected 45"
            for (file in files) {
                val rel = file.relativeTo(work).path
                val before = file.readBytes()
                val plan = TimestampEngine().plan(file.path, target, options)
                try {
                    val result = runner.applyFile(file.path, target, options)
                    processed++
                    if (!result.success) {
                        failures += "$rel: apply failed: ${result.message} checks=" +
                            result.verify.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" }
                        continue
                    }
                    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                    val atime = attrs.lastAccessTime().to(TimeUnit.SECONDS)
                    val mtime = attrs.lastModifiedTime().to(TimeUnit.SECONDS)
                    if (atime != target.epochSeconds) failures += "$rel: atime=$atime expected=${target.epochSeconds}"
                    if (mtime != target.epochSeconds) failures += "$rel: mtime=$mtime expected=${target.epochSeconds}"
                    val after = file.readBytes()
                    val isArchive = plan.archivePolicy || plan.kind == com.datecloak.engine.model.FileKind.ARCHIVE
                    if (isArchive) {
                        if (!before.contentEquals(after)) failures += "$rel: archive bytes changed"
                        if (result.warnings.none { it.code == "ARCHIVE_INNER_UNTOUCHED" }) failures += "$rel: missing archive warning"
                    } else if (plan.engineId == "TxtEngine") {
                        if (!before.contentEquals(after)) failures += "$rel: txt bytes changed"
                    } else {
                        metadataChanged++
                        if (result.fieldsChanged <= 0) failures += "$rel: no fields changed"
                        if (before.contentEquals(after)) failures += "$rel: metadata file unchanged"
                        val hits = OldValueScanner().scanOldFile(file, deep = true)
                        if (hits.isNotEmpty()) failures += "$rel: old values remain: ${hits.take(2)}"
                        if (!result.verify.ok) failures += "$rel: verify not ok: " +
                            result.verify.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" }
                    }
                    // Reading for verification in the test can move atime; only assert mtime again after restore check.
                } catch (e: Exception) {
                    failures += "$rel: ${e::class.simpleName}: ${e.message}"
                }
            }
            if (processed != 45) failures += "processed=$processed"
            if (metadataChanged < 35) failures += "metadataChanged=$metadataChanged expected at least 35"
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun keepInodeModeStillSucceedsAndVerifies() {
        val root = Files.createTempDirectory("datecloak-inode-").toFile()
        try {
            val work = File(root, "jpeg.jpg")
            File(corpusRoot, "images/jpeg.jpg").copyTo(work)
            val runner = EngineRunner(pathGuard = PathGuard(listOf(root.toPath()), emptyList()))
            val result = runner.applyFile(
                work.path, target, ApplyOptions(refreshMediaStore = false, keepInode = true),
            )
            assertTrue(result.message ?: result.verify.checks.joinToString(), result.success)
            val attrs = Files.readAttributes(work.toPath(), BasicFileAttributes::class.java)
            assertTrue(attrs.lastModifiedTime().to(TimeUnit.SECONDS) == target.epochSeconds)
            assertTrue(OldValueScanner().scanOldFile(work, deep = true).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun setEmbeddedFalseTouchesOnlyFilesystemTimesAndBytesStayIdentical() {
        val root = Files.createTempDirectory("datecloak-fsonly-").toFile()
        try {
            val work = File(root, "jpeg.jpg")
            File(corpusRoot, "images/jpeg.jpg").copyTo(work)
            val before = work.readBytes()
            val runner = EngineRunner(pathGuard = PathGuard(listOf(root.toPath()), emptyList()))
            val result = runner.applyFile(
                work.path, target, ApplyOptions(refreshMediaStore = false, setEmbedded = false),
            )
            assertTrue(result.message ?: result.verify.checks.joinToString(), result.success)
            assertTrue(result.fieldsChanged == 0)
            assertTrue(result.verify.checks.any { it.name == "embedded.skipped" && it.ok })
            assertTrue(before.contentEquals(work.readBytes()))
            val attrs = Files.readAttributes(work.toPath(), BasicFileAttributes::class.java)
            assertTrue(attrs.lastModifiedTime().to(TimeUnit.SECONDS) == target.epochSeconds)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun c2paSvgIsBlockedByDefaultAndAllowedExplicitly() {
        val root = Files.createTempDirectory("datecloak-c2pa-").toFile()
        try {
            val svg = File(root, "signed.svg")
            svg.writeText("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:c2pa=\"http://c2pa.org/ns/\">" +
                "<metadata><x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
                "<rdf:Description xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\" xmp:CreateDate=\"2001-02-03T04:05:06+05:30\"/>" +
                "</rdf:RDF></x:xmpmeta></metadata></svg>")
            val runner = EngineRunner(
                pathGuard = PathGuard(listOf(root.toPath()), emptyList()),
                fileTimes = FileTimeEngine(),
            )
            val blocked = runner.applyFile(svg.path, target, ApplyOptions(refreshMediaStore = false))
            assertTrue(!blocked.success)
            assertTrue(blocked.warnings.any { it.code == "C2PA_SIGNED" && it.blocking })
            val allowed = runner.applyFile(
                svg.path, target, ApplyOptions(refreshMediaStore = false, allowC2paEdit = true),
            )
            assertTrue(allowed.message ?: allowed.verify.checks.joinToString(), allowed.success)
        } finally {
            root.deleteRecursively()
        }
    }
}
