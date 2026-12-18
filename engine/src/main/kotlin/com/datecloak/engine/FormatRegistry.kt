package com.datecloak.engine

import com.datecloak.engine.model.FileKind

/**
 * Describes what DateCloak can address in a container. Engine implementations
 * arrive in Phase 4; this catalogue is the single source of truth for routing,
 * UI capability labels and test expectations.
 */
data class FormatSupport(
    val format: String,
    val kind: FileKind,
    val engineId: String,
    val embeddedWritable: Boolean,
    val archivePolicy: Boolean = false,
    val addressableFields: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
)

class FormatRegistry(initialSupports: List<FormatSupport> = defaultSupports()) {
    private val byFormat = LinkedHashMap<String, FormatSupport>()

    init {
        initialSupports.forEach(::register)
    }

    fun register(support: FormatSupport) {
        require(!byFormat.containsKey(support.format)) {
            "Duplicate format registration: ${support.format}"
        }
        require(support.engineId.isNotBlank()) { "Blank engine id for ${support.format}" }
        byFormat[support.format] = support
    }

    fun support(format: String): FormatSupport =
        byFormat[format] ?: unknownSupport

    fun knownSupports(): List<FormatSupport> = byFormat.values.toList()

    fun missingEngineIds(availableEngineIds: Set<String>): List<String> =
        byFormat.values.map { it.engineId }.distinct().filterNot { it in availableEngineIds }

    companion object {
        private val FS_FIELDS = listOf("fs.atime", "fs.mtime")

        val unknownSupport = FormatSupport(
            format = "unknown",
            kind = FileKind.OTHER,
            engineId = "FsOnlyEngine",
            embeddedWritable = false,
            archivePolicy = true,
            addressableFields = FS_FIELDS,
            notes = listOf("Unknown format — filesystem timestamps only"),
        )

        private fun imageFields(vararg extra: String): List<String> =
            extra.toList() + FS_FIELDS

        fun defaultSupports(): List<FormatSupport> = listOf(
            // Images
            FormatSupport(
                "jpeg", FileKind.IMAGE, "JpegEngine", true, false,
                imageFields(
                    "exif.DateTimeOriginal", "exif.DateTimeDigitized", "exif.DateTime",
                    "xmp.CreateDate", "xmp.ModifyDate", "xmp.MetadataDate",
                    "iptc.DateCreated", "iptc.DigitizationDate",
                ),
            ),
            FormatSupport(
                "png", FileKind.IMAGE, "PngEngine", true, false,
                imageFields("png.tIME", "png.eXIf", "xmp.CreateDate", "xmp.ModifyDate"),
            ),
            FormatSupport(
                "gif", FileKind.IMAGE, "GifEngine", true, false,
                imageFields("gif.XMP.CreateDate", "gif.XMP.ModifyDate"),
            ),
            FormatSupport(
                "webp", FileKind.IMAGE, "WebpEngine", true, false,
                imageFields("riff.EXIF", "riff.XMP.CreateDate", "riff.XMP.ModifyDate"),
            ),
            FormatSupport(
                "tiff", FileKind.IMAGE, "TiffEngine", true, false,
                imageFields("tiff.IFD0.DateTime", "exif.DateTimeOriginal", "xmp.CreateDate"),
            ),
            FormatSupport(
                "dng", FileKind.RAW, "RawEngine", true, false,
                imageFields("exif.DateTimeOriginal", "exif.DateTimeDigitized", "exif.DateTime"),
                notes = listOf("MakerNote and image strips are preserved byte-for-byte"),
            ),
            FormatSupport(
                "cr2", FileKind.RAW, "RawEngine", true, false,
                imageFields("exif.DateTimeOriginal", "exif.DateTimeDigitized", "exif.DateTime"),
                notes = listOf("MakerNote and image strips are preserved byte-for-byte"),
            ),
            FormatSupport(
                "nef", FileKind.RAW, "RawEngine", true, false,
                imageFields("exif.DateTimeOriginal", "exif.DateTimeDigitized", "exif.DateTime"),
                notes = listOf("MakerNote and image strips are preserved byte-for-byte"),
            ),
            FormatSupport(
                "heic", FileKind.IMAGE, "HeifAvifEngine", true, false,
                imageFields("bmff.exif.DateTimeOriginal", "bmff.exif.DateTime", "bmff.xmp.CreateDate"),
            ),
            FormatSupport(
                "avif", FileKind.IMAGE, "HeifAvifEngine", true, false,
                imageFields("bmff.exif.DateTimeOriginal", "bmff.exif.DateTime", "bmff.xmp.CreateDate"),
            ),
            FormatSupport(
                "svg", FileKind.SVG, "SvgEngine", true, false,
                listOf(
                    "xmp.CreateDate", "xmp.ModifyDate", "xmp.MetadataDate",
                    "dc:date", "photoshop:DateCreated",
                ) + FS_FIELDS,
                notes = listOf("C2PA-signed files are skipped by default"),
            ),

            // Video / audio containers
            FormatSupport(
                "mp4", FileKind.VIDEO, "QuickTimeEngine", true, false,
                listOf("bmff.mvhd.creation", "bmff.mvhd.modification",
                    "bmff.tkhd.creation", "bmff.tkhd.modification") + FS_FIELDS,
            ),
            FormatSupport(
                "mov", FileKind.VIDEO, "QuickTimeEngine", true, false,
                listOf("bmff.mvhd.creation", "bmff.mvhd.modification",
                    "bmff.tkhd.creation", "bmff.tkhd.modification") + FS_FIELDS,
            ),
            FormatSupport(
                "3gp", FileKind.VIDEO, "QuickTimeEngine", true, false,
                listOf("bmff.mvhd.creation", "bmff.mvhd.modification",
                    "bmff.tkhd.creation", "bmff.tkhd.modification") + FS_FIELDS,
            ),
            FormatSupport(
                "m4a", FileKind.AUDIO, "QuickTimeEngine", true, false,
                listOf("bmff.mvhd.creation", "bmff.mvhd.modification",
                    "bmff.tkhd.creation", "bmff.tkhd.modification") + FS_FIELDS,
            ),
            FormatSupport(
                "mkv", FileKind.VIDEO, "MatroskaEngine", true, false,
                listOf("ebml.DateUTC", "ebml.DATE") + FS_FIELDS,
            ),
            FormatSupport(
                "webm", FileKind.VIDEO, "MatroskaEngine", true, false,
                listOf("ebml.DateUTC", "ebml.DATE") + FS_FIELDS,
            ),
            FormatSupport(
                "avi", FileKind.VIDEO, "AviEngine", true, false,
                listOf("riff.INFO.ICRD") + FS_FIELDS,
            ),
            FormatSupport(
                "wmv", FileKind.VIDEO, "AsfEngine", true, false,
                listOf("asf.FileProperties.CreationDate") + FS_FIELDS,
            ),
            FormatSupport(
                "wma", FileKind.AUDIO, "AsfEngine", true, false,
                listOf("asf.FileProperties.CreationDate") + FS_FIELDS,
            ),
            FormatSupport(
                "flv", FileKind.VIDEO, "FlvEngine", true, false,
                listOf("flv.onMetaData.metadatadate", "flv.onMetaData.creationdate") + FS_FIELDS,
            ),
            FormatSupport(
                "mp3", FileKind.AUDIO, "Id3Engine", true, false,
                listOf("id3.TDRC", "id3.TDRL", "id3.TDTG", "id3.TYER", "id3.TDAT", "id3.TIME") + FS_FIELDS,
            ),
            FormatSupport(
                "aiff", FileKind.AUDIO, "Id3Engine", true, false,
                listOf("aiff.ID3.TDRC", "aiff.ID3.TDRL", "aiff.ID3.TYER") + FS_FIELDS,
            ),
            FormatSupport(
                "flac", FileKind.AUDIO, "VorbisEngine", true, false,
                listOf("vorbis.DATE", "vorbis.YEAR", "vorbis.ORIGINALDATE") + FS_FIELDS,
            ),
            FormatSupport(
                "ogg", FileKind.AUDIO, "VorbisEngine", true, false,
                listOf("vorbis.DATE", "vorbis.YEAR", "vorbis.ORIGINALDATE") + FS_FIELDS,
            ),
            FormatSupport(
                "wav", FileKind.AUDIO, "WavEngine", true, false,
                listOf("wav.bext.OriginationDate", "wav.bext.OriginationTime", "wav.INFO.ICRD") + FS_FIELDS,
            ),

            // Documents
            FormatSupport(
                "pdf", FileKind.DOCUMENT, "PdfEngine", true, false,
                listOf("pdf.Info.CreationDate", "pdf.Info.ModDate",
                    "xmp.CreateDate", "xmp.ModifyDate", "xmp.MetadataDate") + FS_FIELDS,
                notes = listOf("Encrypted PDFs are rejected cleanly in v1"),
            ),
            FormatSupport(
                "docx", FileKind.DOCUMENT, "OoxmlEngine", true, false,
                listOf("ooxml.dcterms:created", "ooxml.dcterms:modified", "ooxml.cp:lastPrinted",
                    "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "xlsx", FileKind.DOCUMENT, "OoxmlEngine", true, false,
                listOf("ooxml.dcterms:created", "ooxml.dcterms:modified", "ooxml.cp:lastPrinted",
                    "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "pptx", FileKind.DOCUMENT, "OoxmlEngine", true, false,
                listOf("ooxml.dcterms:created", "ooxml.dcterms:modified", "ooxml.cp:lastPrinted",
                    "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "odt", FileKind.DOCUMENT, "OdfEngine", true, false,
                listOf("odf.meta:creation-date", "odf.meta:print-date", "odf.dc:date",
                    "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "ods", FileKind.DOCUMENT, "OdfEngine", true, false,
                listOf("odf.meta:creation-date", "odf.meta:print-date", "odf.dc:date",
                    "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "odp", FileKind.DOCUMENT, "OdfEngine", true, false,
                listOf("odf.meta:creation-date", "odf.meta:print-date", "odf.dc:date",
                    "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "epub", FileKind.DOCUMENT, "EpubEngine", true, false,
                listOf("epub.dcterms:modified", "epub.dc:date", "zip.dos", "zip.ut") + FS_FIELDS,
            ),
            FormatSupport(
                "rtf", FileKind.DOCUMENT, "RtfEngine", true, false,
                listOf("rtf.creatim", "rtf.revtim", "rtf.printim", "rtf.buptim") + FS_FIELDS,
            ),
            FormatSupport(
                "txt", FileKind.DOCUMENT, "TxtEngine", false, false,
                FS_FIELDS,
                notes = listOf("Plain text has no embedded date fields — filesystem timestamps only"),
            ),

            // Archives: never rewrite; only the archive file's own filesystem times change.
            FormatSupport("zip", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("7z", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("rar", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("tar", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("targz", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("gz", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("bz2", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("xz", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
            FormatSupport("zst", FileKind.ARCHIVE, "ArchiveFsOnlyEngine", false, true, FS_FIELDS,
                listOf("Archive entries are never modified")),
        )

        val Default: FormatRegistry by lazy { FormatRegistry() }
    }
}
