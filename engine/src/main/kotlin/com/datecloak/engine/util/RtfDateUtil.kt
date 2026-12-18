package com.datecloak.engine.util

import com.datecloak.engine.model.TargetMoment

data class RtfDateResult(
    val rtf: String,
    val replacements: Int,
)

/**
 * Rewrites RTF \creatim, \revtim, \printim and \buptim groups. Only the
 * date-control words inside those groups are rebuilt; the rest of the document
 * is left byte-for-byte untouched.
 */
object RtfDateUtil {
    private val groupRegex =
        Regex("""\\(creatim|revtim|printim|buptim)((?:\\[a-zA-Z]+-?\d+)*)""")

    fun update(rtf: String, target: TargetMoment): RtfDateResult {
        val local = target.localDateTime()
        val replacementBody = "\\yr${local.year}\\mo${local.monthValue}\\dy${local.dayOfMonth}" +
            "\\hr${local.hour}\\min${local.minute}\\sec${local.second}"
        var count = 0
        val updated = groupRegex.replace(rtf) { match ->
            count++
            "\\${match.groupValues[1]}$replacementBody"
        }
        return RtfDateResult(updated, count)
    }
}
