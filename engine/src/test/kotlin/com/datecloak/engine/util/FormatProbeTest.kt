package com.datecloak.engine.util

import com.datecloak.engine.model.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FormatProbeTest {
    private val corpusRoot: File by lazy {
        File(javaClass.getResource("/fixtures/corpus")!!.toURI())
    }

    private val expected: Map<String, Pair<String, FileKind>> = mapOf(
        "archives/bz2.bz2" to ("bz2" to FileKind.ARCHIVE),
        "archives/gz.gz" to ("gz" to FileKind.ARCHIVE),
        "archives/rar.rar" to ("rar" to FileKind.ARCHIVE),
        "archives/sevenz.7z" to ("7z" to FileKind.ARCHIVE),
        "archives/targz.tar.gz" to ("targz" to FileKind.ARCHIVE),
        "archives/tar.tar" to ("tar" to FileKind.ARCHIVE),
        "archives/xz.xz" to ("xz" to FileKind.ARCHIVE),
        "archives/zip.zip" to ("zip" to FileKind.ARCHIVE),
        "archives/zst.zst" to ("zst" to FileKind.ARCHIVE),
        "audio/aiff.aiff" to ("aiff" to FileKind.AUDIO),
        "audio/flac.flac" to ("flac" to FileKind.AUDIO),
        "audio/mp3.mp3" to ("mp3" to FileKind.AUDIO),
        "audio/ogg.ogg" to ("ogg" to FileKind.AUDIO),
        "audio/wav.wav" to ("wav" to FileKind.AUDIO),
        "audio/wma.wma" to ("wma" to FileKind.AUDIO),
        "docs/docx.docx" to ("docx" to FileKind.DOCUMENT),
        "docs/epub.epub" to ("epub" to FileKind.DOCUMENT),
        "docs/odp.odp" to ("odp" to FileKind.DOCUMENT),
        "docs/ods.ods" to ("ods" to FileKind.DOCUMENT),
        "docs/odt.odt" to ("odt" to FileKind.DOCUMENT),
        "docs/pdf.pdf" to ("pdf" to FileKind.DOCUMENT),
        "docs/pptx.pptx" to ("pptx" to FileKind.DOCUMENT),
        "docs/rtf.rtf" to ("rtf" to FileKind.DOCUMENT),
        "docs/txt.txt" to ("txt" to FileKind.DOCUMENT),
        "docs/xlsx.xlsx" to ("xlsx" to FileKind.DOCUMENT),
        "images/avif.avif" to ("avif" to FileKind.IMAGE),
        "images/cr2.cr2" to ("cr2" to FileKind.RAW),
        "images/dng.dng" to ("dng" to FileKind.RAW),
        "images/gif.gif" to ("gif" to FileKind.IMAGE),
        "images/heic.heic" to ("heic" to FileKind.IMAGE),
        "images/jpeg.jpg" to ("jpeg" to FileKind.IMAGE),
        "images/nef.nef" to ("nef" to FileKind.RAW),
        "images/png.png" to ("png" to FileKind.IMAGE),
        "images/svg.svg" to ("svg" to FileKind.SVG),
        "images/tiff.tiff" to ("tiff" to FileKind.IMAGE),
        "images/webp.webp" to ("webp" to FileKind.IMAGE),
        "video/3gp.3gp" to ("3gp" to FileKind.VIDEO),
        "video/avi.avi" to ("avi" to FileKind.VIDEO),
        "video/flv.flv" to ("flv" to FileKind.VIDEO),
        "video/m4a.m4a" to ("m4a" to FileKind.AUDIO),
        "video/mkv.mkv" to ("mkv" to FileKind.VIDEO),
        "video/mov.mov" to ("mov" to FileKind.VIDEO),
        "video/mp4.mp4" to ("mp4" to FileKind.VIDEO),
        "video/webm.webm" to ("webm" to FileKind.VIDEO),
        "video/wmv.wmv" to ("wmv" to FileKind.VIDEO),
    )

    @Test
    fun corpusContainsExactlyTheExpectedFixtureCount() {
        val actualFiles = corpusRoot.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(corpusRoot).path }.toSet()
        assertEquals(45, actualFiles.size)
        assertEquals(expected.keys, actualFiles)
    }

    @Test
    fun everyCorpusFixtureProbesToExpectedFormatAndKind() {
        var checked = 0
        for ((relative, pair) in expected) {
            val file = File(corpusRoot, relative)
            val probe = Magic.probe(file)
            assertEquals(relative, pair.first, probe.format)
            assertEquals(relative, pair.second, probe.kind)
            checked++
        }
        assertEquals(45, checked)
    }

    @Test
    fun unknownFileReturnsUnknownKind() {
        val file = File.createTempFile("datecloak-unknown-", ".bin")
        try {
            file.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
            val probe = Magic.probe(file)
            assertEquals("unknown", probe.format)
            assertEquals(FileKind.OTHER, probe.kind)
            assertNull(Magic.probeKind(file.path, Magic.readHead(file)))
        } finally {
            file.delete()
        }
    }

    @Test
    fun emptyFileIsUnknownNotCrash() {
        val file = File.createTempFile("datecloak-empty-", ".bin")
        try {
            file.writeBytes(ByteArray(0))
            val probe = Magic.probe(file)
            assertEquals("unknown", probe.format)
            assertEquals(FileKind.OTHER, probe.kind)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingFileIsUnknownNotCrash() {
        val probe = Magic.probe(File("/tmp/definitely-missing-datecloak-file.bin"))
        assertEquals("unknown", probe.format)
        assertEquals(FileKind.OTHER, probe.kind)
    }

    @Test
    fun svgSniffWorksWithBomAndXmlProlog() {
        val file = File.createTempFile("datecloak-svg-", ".bin")
        try {
            file.writeText("\uFEFF<?xml version=\"1.0\"?>\n<!-- comment -->\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>\n")
            assertEquals("svg", Magic.probe(file).format)
        } finally {
            file.delete()
        }
    }

    @Test
    fun plainTxtExtensionIsFallbackOnly() {
        val file = File.createTempFile("datecloak-text-", ".txt")
        try {
            file.writeText("hello world\n")
            val probe = Magic.probe(file)
            assertEquals("txt", probe.format)
            assertTrue(probe.kind == FileKind.DOCUMENT)
        } finally {
            file.delete()
        }
    }
}
