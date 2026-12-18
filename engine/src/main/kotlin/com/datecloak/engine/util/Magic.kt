package com.datecloak.engine.util

import com.datecloak.engine.model.FileKind
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

data class ProbeResult(val format: String, val kind: FileKind)

/**
 * Format sniffing by content first, extension only as a disambiguator for
 * containers that cannot be told apart from the magic bytes alone.
 */
object Magic {
    const val HEAD_BYTES = 64 * 1024

    private val ASF_HEADER_GUID = byteArrayOf(
        0x30, 0x26, 0xB2.toByte(), 0x75, 0x8E.toByte(), 0x66, 0xCF.toByte(), 0x11,
        0xA6.toByte(), 0xD9.toByte(), 0x00, 0xAA.toByte(), 0x00, 0x62, 0xCE.toByte(), 0x6C,
    )
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
    private val SVG_REGEX = Regex("(?is)<svg(\\s|>)")

    fun readHead(file: File, maxBytes: Int = HEAD_BYTES): ByteArray =
        try {
            file.inputStream().use { readUpTo(it, maxBytes) }
        } catch (_: Exception) {
            ByteArray(0)
        }

    private fun readUpTo(input: java.io.InputStream, maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buf = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = input.read(buf, 0, minOf(buf.size, remaining))
            if (read <= 0) break
            out.write(buf, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    fun probe(path: String, head: ByteArray? = null): ProbeResult =
        probe(File(path), head)

    fun probeKind(path: String, head: ByteArray): FileKind? {
        val result = probe(File(path), head)
        return if (result.format == "unknown") null else result.kind
    }

    fun probe(file: File, providedHead: ByteArray? = null): ProbeResult {
        val head = providedHead ?: readHead(file)
        if (head.isEmpty()) return ProbeResult("unknown", FileKind.OTHER)
        val ext = file.extension.lowercase()
        val b = head

        // ZIP-based containers first: they are also archives.
        if (startsWith(b, 0x50, 0x4B, 0x03, 0x04) || startsWith(b, 0x50, 0x4B, 0x05, 0x06)) {
            val format = probeZip(file)
            val kind = if (format in setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub")) {
                FileKind.DOCUMENT
            } else {
                FileKind.ARCHIVE
            }
            return ProbeResult(format, kind)
        }

        if (ascii(b, 0, 5) == "%PDF-") return ProbeResult("pdf", FileKind.DOCUMENT)

        // TIFF family (TIFF / DNG / CR2 / NEF).
        if (startsWith(b, 0x49, 0x49, 0x2A, 0x00) || startsWith(b, 0x4D, 0x4D, 0x00, 0x2A)) {
            val format = when {
                ascii(b, 8, 2) == "CR" -> "cr2"
                ext == "dng" -> "dng"
                ext == "nef" -> "nef"
                ext == "cr2" -> "cr2"
                else -> "tiff"
            }
            val kind = if (format == "tiff") FileKind.IMAGE else FileKind.RAW
            return ProbeResult(format, kind)
        }

        if (startsWith(b, 0xFF, 0xD8, 0xFF)) return ProbeResult("jpeg", FileKind.IMAGE)
        if (startsWith(b, PNG_SIGNATURE)) return ProbeResult("png", FileKind.IMAGE)
        if (ascii(b, 0, 6) == "GIF87a" || ascii(b, 0, 6) == "GIF89a") {
            return ProbeResult("gif", FileKind.IMAGE)
        }

        if (ascii(b, 0, 4) == "RIFF") {
            return when (ascii(b, 8, 4)) {
                "WEBP" -> ProbeResult("webp", FileKind.IMAGE)
                "AVI " -> ProbeResult("avi", FileKind.VIDEO)
                "WAVE" -> ProbeResult("wav", FileKind.AUDIO)
                else -> ProbeResult("unknown", FileKind.OTHER)
            }
        }

        if (startsWith(b, 0x1A, 0x45, 0xDF, 0xA3)) {
            val text = String(b, Charsets.ISO_8859_1)
            return if (text.contains("webm")) {
                ProbeResult("webm", FileKind.VIDEO)
            } else {
                ProbeResult("mkv", FileKind.VIDEO)
            }
        }

        if (ascii(b, 4, 4) == "ftyp") {
            val brands = buildList {
                add(ascii(b, 8, 4).trim())
                var off = 16
                while (off + 4 <= minOf(b.size, 64)) {
                    add(ascii(b, off, 4).trim())
                    off += 4
                }
            }
            val major = brands.firstOrNull().orEmpty()
            val has = { brand: String -> brands.any { it == brand } }
            return when {
                has("avif") || has("avis") -> ProbeResult("avif", FileKind.IMAGE)
                has("heic") || has("heix") || has("hevc") || has("hevx") || has("mif1") || has("msf1") ->
                    ProbeResult("heic", FileKind.IMAGE)
                major.startsWith("M4A") || major.startsWith("M4B") -> ProbeResult("m4a", FileKind.AUDIO)
                major.startsWith("3gp") || major.startsWith("3g2") -> ProbeResult("3gp", FileKind.VIDEO)
                major == "qt" || ext == "mov" -> ProbeResult("mov", FileKind.VIDEO)
                else -> ProbeResult("mp4", FileKind.VIDEO)
            }
        }

        if (startsWith(b, ASF_HEADER_GUID)) {
            return if (ext == "wma") ProbeResult("wma", FileKind.AUDIO) else ProbeResult("wmv", FileKind.VIDEO)
        }

        if (ascii(b, 0, 3) == "FLV") return ProbeResult("flv", FileKind.VIDEO)

        if (ascii(b, 0, 3) == "ID3" ||
            ((b[0].toInt() and 0xFF) == 0xFF && b.size > 1 && (b[1].toInt() and 0xE0) == 0xE0)
        ) {
            return ProbeResult("mp3", FileKind.AUDIO)
        }

        if (ascii(b, 0, 4) == "fLaC") return ProbeResult("flac", FileKind.AUDIO)
        if (ascii(b, 0, 4) == "OggS") return ProbeResult("ogg", FileKind.AUDIO)
        if (ascii(b, 0, 4) == "FORM" && (ascii(b, 8, 4) == "AIFF" || ascii(b, 8, 4) == "AIFC")) {
            return ProbeResult("aiff", FileKind.AUDIO)
        }

        if (ascii(b, 0, 5) == "{\\rtf") return ProbeResult("rtf", FileKind.DOCUMENT)

        // SVG: XML prolog/BOM/comments may precede the root element.
        val text = String(b, Charsets.UTF_8)
        if (SVG_REGEX.containsMatchIn(text)) return ProbeResult("svg", FileKind.SVG)

        // Plain tar (ustar magic at offset 257) and compressed tar.
        if (ascii(b, 257, 5) == "ustar") return ProbeResult("tar", FileKind.ARCHIVE)

        if (startsWith(b, 0x1F, 0x8B)) {
            val format = if (looksLikeTarGz(b)) "targz" else "gz"
            return ProbeResult(format, FileKind.ARCHIVE)
        }
        if (ascii(b, 0, 3) == "BZh") return ProbeResult("bz2", FileKind.ARCHIVE)
        if (startsWith(b, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00)) {
            return ProbeResult("xz", FileKind.ARCHIVE)
        }
        if (startsWith(b, 0x28, 0xB5, 0x2F, 0xFD)) {
            return ProbeResult("zst", FileKind.ARCHIVE)
        }
        if (startsWith(b, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)) {
            return ProbeResult("7z", FileKind.ARCHIVE)
        }
        if (ascii(b, 0, 4) == "Rar!" && startsWith(b, 0x52, 0x61, 0x72, 0x21)) {
            return ProbeResult("rar", FileKind.ARCHIVE)
        }

        if (ext in setOf("txt", "md", "csv", "log")) return ProbeResult("txt", FileKind.DOCUMENT)

        return ProbeResult("unknown", FileKind.OTHER)
    }

    private fun probeZip(file: File): String {
        return try {
            ZipFile(file).use { zf ->
                val names = zf.entries().asSequence().map { it.name }.toSet()
                if ("mimetype" in names) {
                    val mime = zf.getInputStream(zf.getEntry("mimetype"))
                        .use { String(readUpTo(it, 200), Charsets.UTF_8).trim() }
                    when {
                        mime.startsWith("application/vnd.oasis.opendocument.text") -> return "odt"
                        mime.startsWith("application/vnd.oasis.opendocument.spreadsheet") -> return "ods"
                        mime.startsWith("application/vnd.oasis.opendocument.presentation") -> return "odp"
                        mime.startsWith("application/epub+zip") -> return "epub"
                    }
                }
                if ("META-INF/container.xml" in names) return "epub"
                if ("[Content_Types].xml" in names) {
                    when {
                        "word/document.xml" in names -> return "docx"
                        "xl/workbook.xml" in names -> return "xlsx"
                        "ppt/presentation.xml" in names -> return "pptx"
                    }
                }
            }
            "zip"
        } catch (_: Exception) {
            "zip"
        }
    }

    private fun looksLikeTarGz(gzHead: ByteArray): Boolean {
        return try {
            GZIPInputStream(ByteArrayInputStream(gzHead)).use { gz ->
                val first = readUpTo(gz, 512)
                first.size >= 262 && String(first, 257, 5, Charsets.ISO_8859_1) == "ustar"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun startsWith(b: ByteArray, vararg expected: Int): Boolean {
        if (b.size < expected.size) return false
        for (i in expected.indices) {
            if ((b[i].toInt() and 0xFF) != (expected[i] and 0xFF)) return false
        }
        return true
    }

    private fun startsWith(b: ByteArray, expected: ByteArray): Boolean {
        if (b.size < expected.size) return false
        for (i in expected.indices) {
            if (b[i] != expected[i]) return false
        }
        return true
    }

    private fun ascii(b: ByteArray, offset: Int, length: Int): String {
        if (offset < 0 || length < 0 || offset + length > b.size) return ""
        return String(b, offset, length, Charsets.ISO_8859_1)
    }
}
