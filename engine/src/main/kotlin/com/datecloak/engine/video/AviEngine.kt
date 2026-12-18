package com.datecloak.engine.video

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.Bin
import com.datecloak.engine.util.IsoDates
import java.io.File

class AviEngine : FormatEngine {
    override val id: String = "AviEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        validate(input)
        val working = input.copyOf()
        val fields = IsoDates.replaceInPlace(working, target)
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        if (data.size < 12) return null
        val text = String(data, Charsets.ISO_8859_1)
        return if (text.contains("ICRD")) listOf("riff.INFO.ICRD") else emptyList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val sizeOk = data.size >= 12 && Bin.u32(data, 4, true) == (data.size - 8).toLong()
        checks += check("avi.riff", data.size >= 12 &&
            String(data, 0, 4, Charsets.ISO_8859_1) == "RIFF" &&
            String(data, 8, 4, Charsets.ISO_8859_1) == "AVI " && sizeOk,
            "size=${data.size}")
        val vals = IsoDates.values(data)
        checks += check(
            "avi.iso.target",
            vals.none { it.contains("2001-02-03") || it.contains("2002-03-04") } &&
                IsoDates.allAtTarget(data, target),
            "values=$vals",
        )
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun validate(data: ByteArray) {
        if (data.size < 12 || String(data, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(data, 8, 4, Charsets.ISO_8859_1) != "AVI "
        ) throw EngineException("Not a RIFF AVI file")
    }
}
