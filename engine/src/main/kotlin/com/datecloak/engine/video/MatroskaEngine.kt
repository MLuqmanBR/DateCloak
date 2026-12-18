package com.datecloak.engine.video

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.IsoDates
import java.io.File

class MatroskaEngine : FormatEngine {
    override val id: String = "MatroskaEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        validate(input)
        val working = input.copyOf()
        var fields = 0
        val ns = target.mkvNs()
        var i = 0
        val limit = working.size - 11
        while (i <= limit) {
            if ((working[i].toInt() and 0xFF) == 0x44 && (working[i + 1].toInt() and 0xFF) == 0x61 &&
                (working[i + 2].toInt() and 0xFF) == 0x88
            ) {
                writeBe64(working, i + 3, ns)
                fields++
                i += 11
            } else {
                i++
            }
        }
        fields += IsoDates.replaceInPlace(working, target)
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        var i = 0
        while (i <= data.size - 11) {
            if ((data[i].toInt() and 0xFF) == 0x44 && (data[i + 1].toInt() and 0xFF) == 0x61 &&
                (data[i + 2].toInt() and 0xFF) == 0x88
            ) return listOf("ebml.DateUTC")
            i++
        }
        return emptyList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        checks += check("mkv.ebml", data.size >= 4 &&
            (data[0].toInt() and 0xFF) == 0x1A && (data[1].toInt() and 0xFF) == 0x45 &&
            (data[2].toInt() and 0xFF) == 0xDF && (data[3].toInt() and 0xFF) == 0xA3)
        val expected = target.mkvNs()
        val found = mutableListOf<Long>()
        var i = 0
        while (i <= data.size - 11) {
            if ((data[i].toInt() and 0xFF) == 0x44 && (data[i + 1].toInt() and 0xFF) == 0x61 &&
                (data[i + 2].toInt() and 0xFF) == 0x88
            ) {
                found += readBe64(data, i + 3)
                i += 11
            } else i++
        }
        checks += check("mkv.dateutc", found.all { it == expected }, "found=$found expected=$expected")
        val vals = IsoDates.values(data)
        checks += check(
            "mkv.iso.target",
            vals.none { it.contains("2001-02-03") || it.contains("2002-03-04") || it.contains("2003-04-05") || it.contains("2004-05-06") } &&
                IsoDates.allAtTarget(data, target),
            "values=$vals",
        )
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun validate(data: ByteArray) {
        if (data.size < 4 || (data[0].toInt() and 0xFF) != 0x1A || (data[1].toInt() and 0xFF) != 0x45 ||
            (data[2].toInt() and 0xFF) != 0xDF || (data[3].toInt() and 0xFF) != 0xA3
        ) throw EngineException("Not an EBML/Matroska file")
    }

    private fun writeBe64(b: ByteArray, o: Int, value: Long) {
        var v = value
        for (j in 7 downTo 0) {
            b[o + j] = (v and 0xFF).toByte()
            v = v ushr 8
        }
    }

    private fun readBe64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (j in 0 until 8) v = (v shl 8) or (b[o + j].toLong() and 0xFF)
        return v
    }
}
