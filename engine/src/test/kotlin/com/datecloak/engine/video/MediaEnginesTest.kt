package com.datecloak.engine.video

import com.datecloak.engine.audio.Id3Engine
import com.datecloak.engine.audio.VorbisEngine
import com.datecloak.engine.audio.WavEngine
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class MediaEnginesTest {
    private val target = TargetMoment.fromLocal(LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")
    private val corpusRoot: File by lazy { File(javaClass.getResource("/fixtures/corpus")!!.toURI()) }

    @Test
    fun allAudioAndVideoFixturesAreRewrittenAndVerified() {
        val cases: List<Triple<String, String, FormatEngine>> = listOf(
            Triple("video/mp4.mp4", "video", QuickTimeEngine()),
            Triple("video/mov.mov", "video", QuickTimeEngine()),
            Triple("video/3gp.3gp", "video", QuickTimeEngine()),
            Triple("video/m4a.m4a", "video", QuickTimeEngine()),
            Triple("video/mkv.mkv", "video", MatroskaEngine()),
            Triple("video/webm.webm", "video", MatroskaEngine()),
            Triple("video/avi.avi", "video", AviEngine()),
            Triple("video/wmv.wmv", "video", AsfEngine()),
            Triple("video/flv.flv", "video", FlvEngine()),
            Triple("audio/mp3.mp3", "audio", Id3Engine()),
            Triple("audio/aiff.aiff", "audio", Id3Engine()),
            Triple("audio/flac.flac", "audio", VorbisEngine()),
            Triple("audio/ogg.ogg", "audio", VorbisEngine()),
            Triple("audio/wav.wav", "audio", WavEngine()),
            Triple("audio/wma.wma", "audio", AsfEngine()),
        )
        val failures = mutableListOf<String>()
        for ((rel, _, engine) in cases) {
            val src = File(corpusRoot, rel)
            if (!src.exists()) { failures += "$rel: missing fixture"; continue }
            val temp = File.createTempFile("datecloak-media-", "-" + src.name)
            try {
                val original = src.readBytes()
                temp.writeBytes(original)
                val applied = engine.apply(temp, target, ApplyOptions())
                val patched = temp.readBytes()
                if (applied.fieldsChanged <= 0) failures += "$rel: no fields changed"
                if (patched.contentEquals(original)) failures += "$rel: file unchanged"
                val verify = engine.verify(temp, target)
                if (!verify.ok) failures += "$rel: verify failed: " +
                    verify.checks.filterNot { it.ok }.joinToString { "${it.name}=${it.detail}" }
                val hits = OldValueScanner().scanOldFile(temp, deep = true)
                if (hits.isNotEmpty()) failures += "$rel: old values remain: ${hits.take(3)}"
            } catch (e: Exception) {
                failures += "$rel: ${e::class.simpleName}: ${e.message}"
            } finally {
                temp.delete()
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
