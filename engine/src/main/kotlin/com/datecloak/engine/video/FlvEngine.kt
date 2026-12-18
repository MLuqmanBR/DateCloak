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
import java.nio.ByteBuffer

class FlvEngine : FormatEngine {
    override val id: String = "FlvEngine"
    private val key = "metadatadate\u000b".toByteArray(Charsets.ISO_8859_1)

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        validate(input)
        val working = input.copyOf()
        val idx = Bin.indexOf(working, key, 0)
        if (idx < 0) return EngineApplyResult(0)
        val p = idx + key.size
        if (p + 10 > working.size) throw EngineException("Truncated FLV metadata date")
        val bb = ByteBuffer.allocate(8).putDouble(target.amfMillis())
        System.arraycopy(bb.array(), 0, working, p, 8)
        working[p + 8] = 0
        working[p + 9] = 0
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(2)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        return if (Bin.indexOf(data, key, 0) >= 0) listOf("flv.onMetaData.metadatadate") else emptyList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val headerOk = data.size > 13 && String(data, 0, 3, Charsets.ISO_8859_1) == "FLV"
        checks += check("flv.header", headerOk)
        if (!headerOk) return EngineVerifyResult.of(*checks.toTypedArray())
        val idx = Bin.indexOf(data, key, 0)
        if (idx >= 0) {
            val p = idx + key.size
            val ok = p + 10 <= data.size &&
                ByteBuffer.wrap(data, p, 8).double == target.amfMillis() &&
                Bin.u16(data, p + 8, false) == 0
            checks += check("flv.metadata.date", ok, "offset=$p")
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun validate(data: ByteArray) {
        if (data.size <= 13 || String(data, 0, 3, Charsets.ISO_8859_1) != "FLV") throw EngineException("Not an FLV file")
    }
}
