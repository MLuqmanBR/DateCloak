package com.datecloak.engine.image

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.XmlDateMode
import com.datecloak.engine.util.XmlDateUtil
import java.io.File

class SvgEngine : FormatEngine {
    override val id: String = "SvgEngine"
    private val c2pa = Regex("""(?i)(urn:c2pa|c2pa:manifest|xmlns:c2pa\s*=|<c2pa:)""")

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        if (!options.setEmbedded) return EngineApplyResult(0)
        val input = file.readBytes()
        val text = String(input, Charsets.UTF_8)
        val signed = c2pa.containsMatchIn(text)
        if (signed && !options.allowC2paEdit) {
            throw EngineException("C2PA-signed SVG: editing requires explicit allowC2paEdit")
        }
        val res = XmlDateUtil.update(text, target, XmlDateMode.SVG_XMP)
        if (res.replacements > 0) {
            val bytes = res.xml.toByteArray(Charsets.UTF_8)
            if (!bytes.contentEquals(input)) file.writeBytes(bytes)
        }
        val warnings = if (signed && res.replacements > 0) listOf(
            PlanWarning("C2PA_MODIFIED", "C2PA manifest is no longer valid after editing; signature not updated", blocking = false),
        ) else emptyList()
        return EngineApplyResult(res.replacements, warnings)
    }

    override fun presentFields(file: File): List<String>? {
        val text = try { String(file.readBytes(), Charsets.UTF_8) } catch (_: Exception) { return null }
        val matched = try { XmlDateUtil.matchedFields(text, XmlDateMode.SVG_XMP) } catch (_: Exception) { return null }
        val out = linkedSetOf<String>()
        for (name in matched) {
            val local = name.substringBefore('@').substringAfterLast(':')
            when (local) {
                "CreateDate" -> out += "xmp.CreateDate"
                "ModifyDate" -> out += "xmp.ModifyDate"
                "MetadataDate" -> out += "xmp.MetadataDate"
                "DateCreated" -> out += "photoshop:DateCreated"
                "date" -> out += "dc:date"
            }
        }
        return out.toList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val text = String(data, Charsets.UTF_8)
        val checks = mutableListOf<VerifyCheck>()
        val signed = c2pa.containsMatchIn(text)
        if (signed && !options.allowC2paEdit) {
            checks += check("svg.c2pa", false, "file carries a C2PA manifest; editing is blocked unless allowC2paEdit is enabled")
            return EngineVerifyResult.of(*checks.toTypedArray())
        }
        if (signed) {
            checks += check("svg.c2pa", true, "C2PA manifest present; signature is invalidated by the edit")
        }
        val result = try {
            XmlDateUtil.update(text, target, XmlDateMode.SVG_XMP)
        } catch (e: Exception) {
            return EngineVerifyResult.of(
                *checks.toTypedArray(),
                check("svg.xml", false, e.message),
            )
        }
        checks += check("svg.xml", result.xml.contains("<svg"), "xml parsed")
        checks += check("svg.xmp.idempotent", result.replacements == 0, "replacements=${result.replacements}")
        return EngineVerifyResult.of(*checks.toTypedArray())
    }
}
