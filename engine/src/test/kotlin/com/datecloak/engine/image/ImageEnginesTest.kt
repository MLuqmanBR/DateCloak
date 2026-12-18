package com.datecloak.engine.image

import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class ImageEnginesTest {
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val corpusRoot: File by lazy { File(javaClass.getResource("/fixtures/corpus")!!.toURI()) }

    @Test
    fun allImageFixturesAreRewrittenAndVerified() {
        val engines: Map<String, FormatEngine> = mapOf(
            "jpeg.jpg" to JpegEngine(),
            "png.png" to PngEngine(),
            "gif.gif" to GifEngine(),
            "webp.webp" to WebpEngine(),
            "tiff.tiff" to TiffEngine(),
            "dng.dng" to RawEngine(),
            "cr2.cr2" to RawEngine(),
            "nef.nef" to RawEngine(),
            "heic.heic" to HeifAvifEngine(),
            "avif.avif" to HeifAvifEngine(),
            "svg.svg" to SvgEngine(),
        )
        val failures = mutableListOf<String>()
        for ((name, engine) in engines) {
            val src = File(corpusRoot, "images/$name")
            if (!src.exists()) { failures += "$name: missing fixture"; continue }
            val temp = File.createTempFile("datecloak-img-", "-$name")
            try {
                val original = src.readBytes()
                temp.writeBytes(original)
                val applied = engine.apply(temp, target, ApplyOptions())
                val patched = temp.readBytes()
                if (applied.fieldsChanged <= 0) failures += "$name: no fields changed"
                if (patched.contentEquals(original)) failures += "$name: file unchanged"
                val verify = engine.verify(temp, target)
                if (!verify.ok) failures += "$name: verify failed: " +
                    verify.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" }
                val hits = OldValueScanner().scanOldFile(temp, deep = true)
                if (hits.isNotEmpty()) failures += "$name: old values remain: ${hits.take(3)}"
            } catch (e: Exception) {
                failures += "$name: ${e::class.simpleName}: ${e.message}"
            } finally {
                temp.delete()
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
