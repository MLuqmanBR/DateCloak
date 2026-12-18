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
import com.datecloak.engine.util.Bmff
import com.datecloak.engine.util.BmffBox
import java.io.File
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class QuickTimeEngine : FormatEngine {
    override val id: String = "QuickTimeEngine"
    private val isoRegex = Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(\.\d+)?(Z|[+-]\d{2}:\d{2})?""")

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val working = input.copyOf()
        val boxes = Bmff.parse(working)
        val all = Bmff.descendants(boxes)
        var fields = 0
        var yearPatched = 0
        for (b in all) {
            if (b.type in setOf("mvhd", "tkhd", "mdhd")) {
                val version = working[b.payloadStart].toInt() and 0xFF
                val time = target.quickTime()
                if (version == 1) {
                    if (b.payloadSize < 20) throw EngineException("Truncated ${b.type}")
                    writeU64(working, b.payloadStart + 4, time)
                    writeU64(working, b.payloadStart + 12, time)
                } else {
                    if (b.payloadSize < 12) throw EngineException("Truncated ${b.type}")
                    if (time > 0xFFFFFFFFL) throw EngineException("QuickTime v0 time overflow")
                    Bin.putU32(working, b.payloadStart + 4, time, false)
                    Bin.putU32(working, b.payloadStart + 8, time, false)
                }
                fields++
            } else if (b.type == "yrrc") {
                val y = target.localDateTime().year
                val off = b.payloadStart + 4
                if (b.payloadSize >= 6 && off + 2 <= working.size) {
                    Bin.putU16(working, off, y, false)
                    fields++
                    yearPatched++
                }
            }
        }
        fields += replaceIsoStrings(working, target)
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val boxes = try { Bmff.parse(data) } catch (_: Exception) { return null }
        val all = Bmff.descendants(boxes)
        val out = mutableListOf<String>()
        if (all.any { it.type == "mvhd" }) {
            out += "bmff.mvhd.creation"
            out += "bmff.mvhd.modification"
        }
        if (all.any { it.type == "tkhd" }) {
            out += "bmff.tkhd.creation"
            out += "bmff.tkhd.modification"
        }
        return out
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val boxes = try { Bmff.parse(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("quicktime.structure", false, e.message))
        }
        val checks = mutableListOf<VerifyCheck>()
        val ftyp = boxes.firstOrNull { it.type == "ftyp" }
        checks += check("quicktime.structure", ftyp != null && boxes.any { it.type == "mdat" }, "boxes=${boxes.map { it.type }}")
        if (ftyp == null) return EngineVerifyResult.of(*checks.toTypedArray())

        val all = Bmff.descendants(boxes)
        val timed = all.filter { it.type in setOf("mvhd", "tkhd", "mdhd") }
        val expected = target.quickTime()
        var timeOk = timed.isNotEmpty()
        var detail = ""
        val failures = mutableListOf<String>()
        for (b in timed) {
            val version = data[b.payloadStart].toInt() and 0xFF
            val c: Long
            val m: Long
            if (version == 1) {
                c = Bin.u64(data, b.payloadStart + 4, false)
                m = Bin.u64(data, b.payloadStart + 12, false)
            } else {
                c = Bin.u32(data, b.payloadStart + 4, false)
                m = Bin.u32(data, b.payloadStart + 8, false)
            }
            if (c != expected || m != expected) {
                timeOk = false
                failures += "${b.type}(v$version)=$c/$m"
            }
        }
        detail = failures.take(8).joinToString(",")
        checks += check("quicktime.header.times", timeOk, detail)

        val yrrc = all.filter { it.type == "yrrc" }
        if (yrrc.isNotEmpty()) {
            val ok = yrrc.all { b ->
                b.payloadSize >= 6 && Bin.u16(data, b.payloadStart + 4, false) == target.localDateTime().year
            }
            checks += check("quicktime.yrrc.year", ok, "count=${yrrc.size}")
        }

        val strings = isoRegex.findAll(String(data, Charsets.ISO_8859_1)).map { it.value }.toList()
        val expectedIso = target.instant().atOffset(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        val localIso = target.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        val bad = strings.filter { s ->
            val isZonedUtc = s.endsWith("Z")
            val hasOffset = Regex(""".*[+-]\d{2}:\d{2}$""").matches(s)
            val prefix = if (hasOffset && !isZonedUtc) localIso else expectedIso
            !s.startsWith(prefix)
        }
        checks += check(
            "quicktime.iso.dates",
            strings.none { it.contains("2001-02-03") || it.contains("2002-03-04") || it.contains("2003-04-05") || it.contains("2004-05-06") },
            "found=${strings.take(5)}",
        )
        checks += check("quicktime.iso.target", bad.isEmpty(), "bad=${bad.take(5)}")
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun replaceIsoStrings(data: ByteArray, target: TargetMoment): Int {
        val text = String(data, Charsets.ISO_8859_1)
        val matches = isoRegex.findAll(text).toList()
        if (matches.isEmpty()) return 0
        var changed = 0
        val replacements = mutableListOf<Pair<IntRange, ByteArray>>()
        for (m in matches) {
            val old = m.value
            val suffix = m.groupValues.getOrNull(8) ?: ""
            val frac = m.groupValues.getOrNull(7) ?: ""
            val newValue = if (suffix.startsWith("+") || suffix.startsWith("-")) {
                val off = target.instant().atZone(target.zone).offset
                val total = off.totalSeconds
                val sign = if (total < 0) '-' else '+'
                val abs = kotlin.math.abs(total)
                target.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")) + frac +
                    "%c%02d:%02d".format(sign, abs / 3600, (abs % 3600) / 60)
            } else {
                target.instant().atOffset(ZoneOffset.UTC)
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")) + frac + suffix
            }
            if (newValue.length != old.length) {
                throw EngineException("ISO date replacement changes length: '$old' -> '$newValue'")
            }
            if (newValue != old) {
                replacements += m.range to newValue.toByteArray(Charsets.ISO_8859_1)
                changed++
            }
        }
        for ((r, bytes) in replacements) {
            System.arraycopy(bytes, 0, data, r.first, bytes.size)
        }
        return changed
    }

    private fun writeU64(b: ByteArray, o: Int, value: Long) {
        var v = value
        for (i in 7 downTo 0) {
            b[o + i] = (v and 0xFF).toByte()
            v = v ushr 8
        }
    }
}
