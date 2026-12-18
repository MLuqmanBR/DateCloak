package com.datecloak.engine.docs

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.XmpDateUtil
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Calendar
import java.util.TimeZone

class PdfEngine : FormatEngine {
    override val id: String = "PdfEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        if (!options.setEmbedded) return EngineApplyResult(0)
        val doc = try {
            PDDocument.load(file)
        } catch (e: InvalidPasswordException) {
            throw EngineException("ENCRYPTED_PDF: password-protected PDFs are rejected in v1")
        } catch (e: Exception) {
            throw EngineException("Cannot load PDF: ${e.message}", e)
        }
        var tmp: File? = null
        try {
            if (doc.isEncrypted) throw EngineException("ENCRYPTED_PDF: password-protected PDFs are rejected in v1")
            val cal = Calendar.getInstance(TimeZone.getTimeZone(target.zoneId))
            cal.timeInMillis = target.epochSeconds * 1000L
            val info = doc.documentInformation
            info.creationDate = cal.clone() as Calendar
            info.modificationDate = cal.clone() as Calendar
            var fields = 2
            val metadata = doc.documentCatalog.metadata
            if (metadata != null) {
                val raw = metadata.exportXMPMetadata().use { it.readBytes() }
                val packet = String(raw, Charsets.UTF_8)
                val before = try { XmpDateUtil.read(packet) } catch (_: Exception) { emptyMap() }
                val updated = try {
                    XmpDateUtil.update(packet, target)
                } catch (e: Exception) {
                    throw EngineException("Cannot update PDF XMP metadata: ${e.message}", e)
                }
                val after = try { XmpDateUtil.read(updated) } catch (_: Exception) { emptyMap() }
                metadata.importXMPMetadata(updated.toByteArray(Charsets.UTF_8))
                fields += before.entries.count { (k, v) -> after[k] != v }.coerceAtLeast(if (after.isNotEmpty()) 1 else 0)
            }
            tmp = File(file.parentFile, ".${file.name}.datecloak-pdf.tmp")
            if (tmp.exists()) tmp.delete()
            doc.save(tmp)
            doc.close()
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                file.writeBytes(tmp.readBytes())
                tmp.delete()
            }
            return EngineApplyResult(fields)
        } finally {
            try { doc.close() } catch (_: Exception) {}
            try { if (tmp != null && tmp.exists()) tmp.delete() } catch (_: Exception) {}
        }
    }

    override fun presentFields(file: File): List<String>? {
        return try {
            PDDocument.load(file).use { doc ->
                val out = linkedSetOf<String>("pdf.Info.CreationDate", "pdf.Info.ModDate")
                val metadata = doc.documentCatalog?.metadata
                val packet = try {
                    metadata?.exportXMPMetadata()?.use { String(it.readBytes(), Charsets.UTF_8) }
                } catch (_: Exception) { null }
                if (packet != null) {
                    val values = try {
                        com.datecloak.engine.util.XmpDateUtil.read(packet)
                    } catch (_: Exception) { emptyMap() }
                    val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
                    if ("CreateDate" in locals) out += "xmp.CreateDate"
                    if ("ModifyDate" in locals) out += "xmp.ModifyDate"
                    if ("MetadataDate" in locals) out += "xmp.MetadataDate"
                }
                out.toList()
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val checks = mutableListOf<VerifyCheck>()
        val doc = try {
            PDDocument.load(file)
        } catch (e: InvalidPasswordException) {
            return EngineVerifyResult.of(check("pdf.load", false, "ENCRYPTED_PDF"))
        } catch (e: Exception) {
            return EngineVerifyResult.of(check("pdf.load", false, e.message))
        }
        try {
            checks += check("pdf.load", !doc.isEncrypted, "pages=${doc.numberOfPages}")
            checks += check("pdf.pages", doc.numberOfPages > 0, "pages=${doc.numberOfPages}")
            val expectedMillis = target.epochSeconds * 1000L
            val info = doc.documentInformation
            val c = info.creationDate?.timeInMillis
            val m = info.modificationDate?.timeInMillis
            checks += check("pdf.info.dates", c == expectedMillis && m == expectedMillis, "creation=$c mod=$m expected=$expectedMillis")
            val metadata = doc.documentCatalog.metadata
            if (metadata != null) {
                val packet = String(metadata.exportXMPMetadata().use { it.readBytes() }, Charsets.UTF_8)
                val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { null }
                val ok = values != null && values.values.all { it == target.localIsoOffset() || it == target.dateOnly() }
                checks += check("pdf.xmp.target", ok, "values=${values?.values?.toSet() ?: "malformed XMP"}")
            }
            val old = try { OldValueScanner().scanOldFile(file, deep = true) } catch (_: Exception) { emptyList() }
            checks += check("pdf.oldValues", old.isEmpty(), "remaining=${old.size}")
        } finally {
            try { doc.close() } catch (_: Exception) {}
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }
}
