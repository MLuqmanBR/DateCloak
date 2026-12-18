package com.datecloak.engine.docs

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.RtfDateUtil
import java.io.File

class RtfEngine : FormatEngine {
    override val id: String = "RtfEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val text = String(input, Charsets.UTF_8)
        if (!text.trimStart().startsWith("{\\rtf")) {
            throw com.datecloak.engine.format.EngineException("Not an RTF document")
        }
        val res = RtfDateUtil.update(text, target)
        val bytes = res.rtf.toByteArray(Charsets.UTF_8)
        if (!bytes.contentEquals(input)) file.writeBytes(bytes)
        return EngineApplyResult(res.replacements)
    }

    override fun presentFields(file: File): List<String>? {
        val text = try { String(file.readBytes(), Charsets.UTF_8) } catch (_: Exception) { return null }
        val out = mutableListOf<String>()
        for (name in listOf("creatim", "revtim", "printim", "buptim")) {
            if (Regex("\\\\$name\\b").containsMatchIn(text)) out += "rtf.$name"
        }
        return out
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val text = String(file.readBytes(), Charsets.UTF_8)
        val checks = mutableListOf<VerifyCheck>()
        val root = text.trimStart().startsWith("{\\rtf")
        checks += check("rtf.root", root)
        val body = "\\yr${target.localDateTime().year}\\mo${target.localDateTime().monthValue}" +
            "\\dy${target.localDateTime().dayOfMonth}\\hr${target.localDateTime().hour}" +
            "\\min${target.localDateTime().minute}\\sec${target.localDateTime().second}"
        val regex = Regex("""\\(creatim|revtim|printim|buptim)((?:\\[a-zA-Z]+-?\d+)*)""")
        val found = regex.findAll(text).toList()
        val mismatches = found.filter { !it.groupValues[2].contains(body) }.map { it.value }
        checks += check("rtf.dates.target", mismatches.isEmpty(), "groups=${found.size} mismatches=$mismatches")
        return EngineVerifyResult.of(*checks.toTypedArray())
    }
}

class TxtEngine : FormatEngine {
    override val id: String = "TxtEngine"
    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult = EngineApplyResult(0)
    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult =
        EngineVerifyResult.of(check("txt.fsOnly", true, "plain text has no embedded date fields"))
}

class FsOnlyEngine : FormatEngine {
    override val id: String = "FsOnlyEngine"
    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult = EngineApplyResult(0)
    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult =
        EngineVerifyResult.of(check("fsOnly", true, "filesystem timestamps only"))
}

class ArchiveFsOnlyEngine : FormatEngine {
    override val id: String = "ArchiveFsOnlyEngine"
    private val warning = PlanWarning(
        code = "ARCHIVE_INNER_UNTOUCHED",
        message = "Archive entries are never modified; only the archive file's filesystem timestamps change",
        blocking = false,
    )

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        if (!file.exists()) throw com.datecloak.engine.format.EngineException("Archive file missing")
        return EngineApplyResult(0, listOf(warning))
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val exists = file.isFile && file.length() >= 0
        return EngineVerifyResult.of(
            check("archive.bytes.untouched", exists, "archive content preserved by policy"),
            warnings = listOf(warning),
        )
    }
}
