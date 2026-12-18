package com.datecloak.engine

import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.FieldPlan
import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.FilePlan
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.util.Magic
import java.io.File
import java.security.MessageDigest

/**
 * Planning entry point. Phase 4 swaps in per-format engines; this skeleton
 * already routes every known format to its registered engine id and degrades
 * safely to filesystem-only plans for archives, plain text and unknown files.
 */
class TimestampEngine(private val registry: FormatRegistry = FormatRegistry.Default) {

    fun plan(path: String, target: TargetMoment, options: ApplyOptions = ApplyOptions()): FilePlan {
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            return FilePlan(
                path = path,
                size = if (file.exists()) file.length() else 0L,
                kind = FileKind.OTHER,
                engineId = "FsOnlyEngine",
                supported = false,
                archivePolicy = false,
                warnings = listOf(
                    PlanWarning("NOT_A_FILE", "Path is not a regular file", blocking = true),
                ),
                target = target,
            )
        }
        val probe = Magic.probe(file)
        val support = registry.support(probe.format)
        val fsOnly = probe.format == "unknown" || support.archivePolicy || !support.embeddedWritable

        val warnings = buildList {
            if (probe.format == "unknown") {
                add(PlanWarning("UNKNOWN_FORMAT", "Unknown format — filesystem timestamps only"))
            }
            if (probe.kind == FileKind.ARCHIVE) {
                add(PlanWarning(
                    "ARCHIVE_INNER_UNTOUCHED",
                    "Archive entries are never modified — only the archive file's filesystem timestamps change",
                ))
            }
            if (probe.format == "svg" && !options.allowC2paEdit) {
                val text = try { file.readText(Charsets.UTF_8) } catch (_: Exception) { "" }
                if (Regex("""(?i)(urn:c2pa|c2pa:manifest|xmlns:c2pa\s*=|<c2pa:)""").containsMatchIn(text)) {
                    add(PlanWarning(
                        "C2PA_SIGNED",
                        "SVG carries a C2PA manifest; editing is blocked unless allowC2paEdit is explicitly enabled",
                        blocking = true,
                    ))
                }
            }
        }

        val fields: List<FieldPlan> = if (fsOnly) {
            fsFields(target, options)
        } else {
            val selected = if (!options.setEmbedded) {
                emptyList()
            } else {
                val present = runCatching { Engines.of(support.engineId).presentFields(file) }.getOrNull()
                if (present != null) support.addressableFields.filter { it in present }
                else support.addressableFields
            }
            selected.map { key ->
                FieldPlan(
                    key = key,
                    label = labelFor(key),
                    oldValue = null,
                    newValue = newValueFor(key, target),
                )
            } + if (options.setFsTimes) fsFields(target, options) else emptyList()
        }

        return FilePlan(
            path = path,
            size = file.length(),
            md5Prefix = md5Prefix(file),
            kind = probe.kind,
            engineId = if (probe.format == "unknown") "FsOnlyEngine" else support.engineId,
            supported = true,
            archivePolicy = support.archivePolicy || probe.kind == FileKind.ARCHIVE,
            fields = fields,
            warnings = warnings,
            target = target,
        )
    }

    private fun fsFields(target: TargetMoment, options: ApplyOptions): List<FieldPlan> {
        if (!options.setFsTimes) return emptyList()
        val value = target.localIsoOffset()
        return listOf(
            FieldPlan("fs.atime", "Filesystem accessed time", null, value),
            FieldPlan("fs.mtime", "Filesystem modified time", null, value),
        )
    }

    private fun labelFor(key: String): String = when {
        key.startsWith("fs.") -> "Filesystem time"
        key.contains("DateTimeOriginal") -> "Capture date (EXIF)"
        key.contains("DateTimeDigitized") -> "Digitized date (EXIF)"
        key.contains("DateTime") -> "Modify date (EXIF)"
        key.contains("CreateDate") -> "Create date"
        key.contains("ModifyDate") -> "Modify date"
        key.contains("creation") -> "Creation time"
        key.contains("modification") -> "Modification time"
        key.contains("meta:creation-date") -> "Creation date"
        key.contains("dcterms:created") -> "Created"
        key.contains("dcterms:modified") -> "Modified"
        key == "dc:date" || key == "odf.dc:date" -> "Date"
        key.contains("zip.dos") -> "ZIP DOS timestamp"
        key.contains("zip.ut") -> "ZIP extended timestamp"
        else -> key.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    private fun newValueFor(key: String, target: TargetMoment): String = when {
        key.endsWith("zip.dos") -> target.zipDos().first.toString()
        key.endsWith("zip.ut") -> target.epochSeconds.toString()
        key.startsWith("exif.") || key.endsWith("EXIF") -> target.exifLocal()
        key.contains("DateTime") -> target.exifLocal()
        key.contains("dcterms:created") || key.contains("modified") ||
            key.contains("creation-date") || key.contains("creation") -> target.utcIso()
        key == "dc:date" || key == "odf.dc:date" || key == "epub.dc:date" -> target.dateOnly()
        else -> target.localIsoOffset()
    }

    private fun md5Prefix(file: File): String? = try {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            val read = input.read(buf)
            if (read > 0) digest.update(buf, 0, read)
        }
        digest.digest().joinToString("") { "%02x".format(it) }.take(16)
    } catch (_: Exception) {
        null
    }
}
