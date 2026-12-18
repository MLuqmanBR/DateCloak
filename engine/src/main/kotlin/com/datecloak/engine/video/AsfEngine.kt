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
import java.io.File

class AsfEngine : FormatEngine {
    override val id: String = "AsfEngine"
    private val headerGuid = Bin.hex("3026b2758e66cf11a6d900aa0062ce6c")
    private val filePropsGuid = Bin.hex("a1dcab8c47a9cf118ee400c00c205365")

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        validate(input)
        val working = input.copyOf()
        val objectCount = Bin.u32(working, 24, true).toInt()
        var off = 30
        var fields = 0
        val ft = target.fileTime()
        for (i in 0 until objectCount) {
            if (off + 24 > working.size) throw EngineException("Truncated ASF object header")
            val guid = working.copyOfRange(off, off + 16)
            val size = Bin.u64(working, off + 16, true)
            if (size < 24 || off + size > working.size) throw EngineException("Invalid ASF object size $size")
            if (guid.contentEquals(filePropsGuid)) {
                if (size < 56) throw EngineException("ASF File Properties object too small")
                writeU64Le(working, off + 48, ft)
                fields++
            }
            off += size.toInt()
        }
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        if (data.size < 30 || !data.copyOfRange(0, 16).contentEquals(headerGuid)) return null
        val objectCount = Bin.u32(data, 24, true).toInt()
        var off = 30
        for (i in 0 until objectCount) {
            if (off + 24 > data.size) break
            val guid = data.copyOfRange(off, off + 16)
            val size = Bin.u64(data, off + 16, true)
            if (size < 24 || off + size > data.size) break
            if (guid.contentEquals(filePropsGuid) && size >= 56) {
                return listOf("asf.FileProperties.CreationDate")
            }
            off += size.toInt()
        }
        return emptyList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val headerOk = data.size >= 30 && data.copyOfRange(0, 16).contentEquals(headerGuid)
        checks += check("asf.header", headerOk)
        if (!headerOk) return EngineVerifyResult.of(*checks.toTypedArray())
        val objectCount = Bin.u32(data, 24, true).toInt()
        var off = 30
        var found = false
        val expected = target.fileTime()
        var actual = -1L
        for (i in 0 until objectCount) {
            if (off + 24 > data.size) break
            val guid = data.copyOfRange(off, off + 16)
            val size = Bin.u64(data, off + 16, true)
            if (size < 24 || off + size > data.size) break
            if (guid.contentEquals(filePropsGuid) && size >= 56) {
                found = true
                actual = Bin.u64(data, off + 48, true)
            }
            off += size.toInt()
        }
        checks += check("asf.filetime", found && actual == expected, "actual=$actual expected=$expected")
        checks += check("asf.structure", objectCount > 0 && off <= data.size)
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun validate(data: ByteArray) {
        if (data.size < 30 || !data.copyOfRange(0, 16).contentEquals(headerGuid)) throw EngineException("Not an ASF/WMV/WMA file")
    }

    private fun writeU64Le(b: ByteArray, o: Int, value: Long) {
        var v = value
        for (i in 0 until 8) {
            b[o + i] = (v and 0xFF).toByte()
            v = v ushr 8
        }
    }
}
