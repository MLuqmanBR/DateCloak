package com.datecloak.engine.docs

import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class DocumentsEnginesTest {
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val corpusRoot: File by lazy { File(javaClass.getResource("/fixtures/corpus")!!.toURI()) }

    @Test
    fun allDocumentFixturesAreRewrittenAndVerified() {
        val cases: List<Pair<String, FormatEngine>> = listOf(
            "docs/docx.docx" to OoxmlEngine(),
            "docs/xlsx.xlsx" to OoxmlEngine(),
            "docs/pptx.pptx" to OoxmlEngine(),
            "docs/odt.odt" to OdfEngine(),
            "docs/ods.ods" to OdfEngine(),
            "docs/odp.odp" to OdfEngine(),
            "docs/epub.epub" to EpubEngine(),
            "docs/rtf.rtf" to RtfEngine(),
            "docs/pdf.pdf" to PdfEngine(),
            "docs/txt.txt" to TxtEngine(),
        )
        val failures = mutableListOf<String>()
        for ((rel, engine) in cases) {
            val src = File(corpusRoot, rel)
            val temp = File.createTempFile("datecloak-doc-", "-" + src.name)
            try {
                val original = src.readBytes()
                temp.writeBytes(original)
                val applied = engine.apply(temp, target, ApplyOptions())
                val patched = temp.readBytes()
                if (engine !is TxtEngine && applied.fieldsChanged <= 0) failures += "$rel: no fields changed"
                if (engine !is TxtEngine && patched.contentEquals(original)) failures += "$rel: file unchanged"
                if (engine is TxtEngine && !patched.contentEquals(original)) failures += "$rel: txt bytes changed"
                val verify = engine.verify(temp, target)
                if (!verify.ok) failures += "$rel: verify failed: " +
                    verify.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" }
                if (engine !is TxtEngine) {
                    val hits = OldValueScanner().scanOldFile(temp, deep = true)
                    if (hits.isNotEmpty()) failures += "$rel: old values remain: ${hits.take(3)}"
                }
            } catch (e: Exception) {
                failures += "$rel: ${e::class.simpleName}: ${e.message}"
            } finally {
                temp.delete()
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun archivesAreNeverModified() {
        val failures = mutableListOf<String>()
        val engine = ArchiveFsOnlyEngine()
        val names = listOf("zip.zip", "sevenz.7z", "rar.rar", "tar.tar", "targz.tar.gz", "gz.gz", "bz2.bz2", "xz.xz", "zst.zst")
        for (name in names) {
            val src = File(corpusRoot, "archives/$name")
            val temp = File.createTempFile("datecloak-archive-", "-$name")
            try {
                val original = src.readBytes()
                temp.writeBytes(original)
                val applied = engine.apply(temp, target, ApplyOptions())
                if (applied.fieldsChanged != 0) failures += "$name: fields changed"
                if (applied.warnings.none { it.code == "ARCHIVE_INNER_UNTOUCHED" }) failures += "$name: missing warning"
                if (!temp.readBytes().contentEquals(original)) failures += "$name: bytes changed"
                val verify = engine.verify(temp, target)
                if (!verify.ok) failures += "$name: verify failed"
                if (verify.warnings.none { it.code == "ARCHIVE_INNER_UNTOUCHED" }) failures += "$name: verify warning missing"
            } finally {
                temp.delete()
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
