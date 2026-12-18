package com.datecloak.engine.audio

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.Bin
import java.io.File
import java.time.format.DateTimeFormatter

class WavEngine : FormatEngine {
    override val id: String = "WavEngine"

    private data class RiffChunk(val id: String, val start: Int, val dataStart: Int, val size: Int)

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        validate(input)
        val working = input.copyOf()
        var fields = 0
        val date = target.dateOnly().toByteArray(Charsets.ISO_8859_1)
        val time = target.localDateTime().format(DateTimeFormatter.ofPattern("HH:mm:ss")).toByteArray(Charsets.ISO_8859_1)
        val dateTime = target.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        for (c in parseChunks(working, 12, minOf(working.size, 8 + Bin.u32(working, 4, true).toInt()))) {
            if (c.id == "bext" && c.size >= 338) {
                if (date.size != 10 || time.size != 8) throw EngineException("Unexpected target date length")
                System.arraycopy(date, 0, working, c.dataStart + 320, 10)
                System.arraycopy(time, 0, working, c.dataStart + 330, 8)
                fields++
            } else if (c.id == "LIST" && c.size >= 4 &&
                String(working, c.dataStart, 4, Charsets.ISO_8859_1) == "INFO"
            ) {
                for (sub in parseChunks(working, c.dataStart + 4, c.dataStart + c.size)) {
                    if (sub.id == "ICRD" || sub.id == "IDIT") {
                        val old = String(working, sub.dataStart, sub.size, Charsets.ISO_8859_1).trimEnd('\u0000')
                        val desired = when {
                            sub.size >= 19 -> dateTime
                            sub.size >= 10 -> target.dateOnly()
                            else -> continue
                        }
                        if (old != desired) {
                            val bytes = desired.toByteArray(Charsets.ISO_8859_1)
                            if (bytes.size > sub.size) throw EngineException("LIST ${sub.id} too short")
                            System.arraycopy(bytes, 0, working, sub.dataStart, bytes.size)
                            for (i in sub.dataStart + bytes.size until sub.dataStart + sub.size) working[i] = 0
                            fields++
                        }
                    }
                }
            }
        }
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val chunks = try { parseChunks(data, 12, minOf(data.size, 8 + Bin.u32(data, 4, true).toInt())) } catch (_: Exception) {
            return null
        }
        val out = mutableListOf<String>()
        if (chunks.any { it.id == "bext" && it.size >= 338 }) {
            out += "wav.bext.OriginationDate"
            out += "wav.bext.OriginationTime"
        }
        for (c in chunks) {
            if (c.id != "LIST" || c.size < 4 || String(data, c.dataStart, 4, Charsets.ISO_8859_1) != "INFO") continue
            val subs = try { parseChunks(data, c.dataStart + 4, c.dataStart + c.size) } catch (_: Exception) { emptyList() }
            if (subs.any { it.id == "ICRD" }) out += "wav.INFO.ICRD"
        }
        return out
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val riffOk = data.size >= 12 && String(data, 0, 4, Charsets.ISO_8859_1) == "RIFF" &&
            String(data, 8, 4, Charsets.ISO_8859_1) == "WAVE" &&
            Bin.u32(data, 4, true) == (data.size - 8).toLong()
        checks += check("wav.riff", riffOk, "size=${data.size}")
        if (!riffOk) return EngineVerifyResult.of(*checks.toTypedArray())
        val chunks = try { parseChunks(data, 12, data.size) } catch (e: Exception) {
            checks += check("wav.chunks", false, e.message)
            return EngineVerifyResult.of(*checks.toTypedArray())
        }
        checks += check("wav.chunks", chunks.any { it.id == "fmt " } && chunks.any { it.id == "data" })
        val dateExpected = target.dateOnly()
        val timeExpected = target.localDateTime().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        val bext = chunks.firstOrNull { it.id == "bext" }
        if (bext != null && bext.size >= 338) {
            val d = String(data, bext.dataStart + 320, 10, Charsets.ISO_8859_1)
            val t = String(data, bext.dataStart + 330, 8, Charsets.ISO_8859_1)
            checks += check("wav.bext", d == dateExpected && t == timeExpected, "date=$d time=$t")
        }
        val expectedDateTime = target.localDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        var checkedIcrd = false
        for (c in chunks) {
            if (c.id != "LIST" || c.size < 4 || String(data, c.dataStart, 4, Charsets.ISO_8859_1) != "INFO") continue
            for (sub in parseChunks(data, c.dataStart + 4, c.dataStart + c.size)) {
                if (sub.id != "ICRD") continue
                val icrd = String(data, sub.dataStart, sub.size, Charsets.ISO_8859_1).trimEnd('\u0000')
                val expected = when {
                    sub.size >= 19 -> expectedDateTime
                    sub.size >= 10 -> dateExpected
                    else -> continue
                }
                checks += check("wav.info.icrd", icrd == expected, "icrd=$icrd expected=$expected")
                checkedIcrd = true
            }
        }
        if (!checkedIcrd) { /* No INFO ICRD chunk present: nothing embedded to verify. */ }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun parseChunks(data: ByteArray, start: Int, end: Int): List<RiffChunk> {
        val out = mutableListOf<RiffChunk>()
        var p = start
        while (p + 8 <= end) {
            val id = String(data, p, 4, Charsets.ISO_8859_1)
            val size = Bin.u32(data, p + 4, true).toInt()
            if (size < 0 || p + 8L + size > end) throw EngineException("Invalid RIFF chunk $id size $size at $p")
            out += RiffChunk(id, p, p + 8, size)
            p += 8 + size + (size and 1)
        }
        return out
    }

    private fun validate(data: ByteArray) {
        if (data.size < 12 || String(data, 0, 4, Charsets.ISO_8859_1) != "RIFF" ||
            String(data, 8, 4, Charsets.ISO_8859_1) != "WAVE"
        ) throw EngineException("Not a RIFF WAVE file")
    }
}
