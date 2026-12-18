package com.datecloak.engine.util

import com.datecloak.engine.model.TargetMoment
import java.time.format.DateTimeFormatter

class IsoDateException(message: String) : Exception(message)

/** Fixed-width ISO-8601 date-time string replacement shared by media containers. */
object IsoDates {
    val regex = Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(\.\d+)?(Z|[+-]\d{2}:\d{2})?""")

    fun values(data: ByteArray): List<String> =
        regex.findAll(String(data, Charsets.ISO_8859_1)).map { it.value }.toList()

    fun expectedFor(old: String, target: TargetMoment): String {
        val m = regex.matchEntire(old) ?: throw IsoDateException("Not an ISO date: $old")
        val frac = m.groupValues[7]
        val suffix = m.groupValues[8]
        val full = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
        return if (suffix.startsWith("+") || suffix.startsWith("-")) {
            val off = target.instant().atZone(target.zone).offset
            val total = off.totalSeconds
            val sign = if (total < 0) '-' else '+'
            val abs = kotlin.math.abs(total)
            target.localDateTime().format(full) + frac +
                "%c%02d:%02d".format(sign, abs / 3600, (abs % 3600) / 60)
        } else {
            target.instant().atOffset(java.time.ZoneOffset.UTC).format(full) + frac + suffix
        }
    }

    fun replaceInPlace(data: ByteArray, target: TargetMoment): Int {
        val text = String(data, Charsets.ISO_8859_1)
        val matches = regex.findAll(text).toList()
        var changed = 0
        val replacements = mutableListOf<Pair<Int, ByteArray>>()
        for (m in matches) {
            val old = m.value
            val newValue = expectedFor(old, target)
            if (newValue.length != old.length) {
                throw IsoDateException("ISO date replacement changes length: '$old' -> '$newValue'")
            }
            if (newValue != old) {
                replacements += m.range.first to newValue.toByteArray(Charsets.ISO_8859_1)
                changed++
            }
        }
        for ((offset, bytes) in replacements) System.arraycopy(bytes, 0, data, offset, bytes.size)
        return changed
    }

    fun allAtTarget(data: ByteArray, target: TargetMoment): Boolean {
        val vals = values(data)
        return vals.all { v ->
            try { expectedFor(v, target) == v } catch (_: Exception) { false }
        }
    }
}
