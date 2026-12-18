package com.datecloak.engine.format

import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import java.io.File

class EngineException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class EngineApplyResult(
    val fieldsChanged: Int,
    val warnings: List<PlanWarning> = emptyList(),
)

data class EngineVerifyResult(
    val ok: Boolean,
    val checks: List<VerifyCheck>,
    val warnings: List<PlanWarning> = emptyList(),
) {
    companion object {
        fun of(vararg checks: VerifyCheck, warnings: List<PlanWarning> = emptyList()): EngineVerifyResult =
            EngineVerifyResult(checks.all { it.ok }, checks.toList(), warnings)
    }
}

fun check(name: String, ok: Boolean, detail: String? = null): VerifyCheck =
    VerifyCheck(name = name, ok = ok, detail = detail)

/**
 * A format-specific timestamp engine. apply() rewrites the staged workspace
 * file in place (same path), verify() reads the file back through the format's
 * own parser and validates target dates plus structural invariants.
 */
interface FormatEngine {
    val id: String
    fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult
    fun verify(file: File, target: TargetMoment, options: ApplyOptions = ApplyOptions()): EngineVerifyResult

    /**
     * The registry-level date keys that are actually present in this specific
     * file. Returning null means the engine does not inspect presence and the
     * registry defaults apply. Returning an empty list means the file carries no
     * embedded date fields at all.
     */
    fun presentFields(file: File): List<String>? = null
}
