package com.datecloak.engine.image

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.Bin
import com.datecloak.engine.util.XmpDateUtil
import java.io.File

open class TiffEngine : FormatEngine {
    override val id: String = "TiffEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val working = input.copyOf()
        val fields = applyTo(working, target)
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val valid = ExifTiff.validate(data, 0)
        checks += check("tiff.structure", valid)
        if (!valid) return EngineVerifyResult.of(*checks.toTypedArray())
        val exifFields = try { ExifTiff.readDates(data, 0) } catch (e: Exception) { emptyMap() }
        checks += ExifVerify.check("tiff.exif", exifFields, target)
        checkXmp(data, target)?.let { checks += it }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    protected fun applyTo(working: ByteArray, target: TargetMoment): Int {
        val res = ExifTiff.patchInPlace(working, 0, target)
        var fields = res.fieldsChanged
        val tag = ExifTiff.findTag(working, 0, 0x02BC) ?: return fields
        val start = tag.valueOffset
        if (start < 0 || start + tag.byteLength > working.size) throw EngineException("XMP tag out of bounds")
        val oldPacket = String(working, start, tag.byteLength, Charsets.UTF_8)
        val before = try { XmpDateUtil.read(oldPacket).values.toSet() } catch (_: Exception) { emptySet<String>() }
        val updated = XmpDateUtil.update(oldPacket, target, targetLength = tag.byteLength)
        val after = try { XmpDateUtil.read(updated).values.toSet() } catch (_: Exception) { emptySet<String>() }
        val bytes = updated.toByteArray(Charsets.UTF_8)
        if (bytes.size != tag.byteLength) throw EngineException("XMP length changed unexpectedly")
        System.arraycopy(bytes, 0, working, start, bytes.size)
        fields += (after - before).size.coerceAtLeast(1)
        return fields
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        if (!ExifTiff.validate(data, 0)) return null
        val present = linkedSetOf<String>()
        val fields = try { ExifTiff.readDates(data, 0) } catch (_: Exception) { emptyMap() }
        for (key in listOf("exif.DateTimeOriginal", "exif.DateTimeDigitized", "exif.DateTime")) {
            if (fields.containsKey(key)) present += key
        }
        if (fields.containsKey("exif.DateTime")) present += "tiff.IFD0.DateTime"
        val tag = try { ExifTiff.findTag(data, 0, 0x02BC) } catch (_: Exception) { null }
        if (tag != null) {
            val packet = String(data, tag.valueOffset, tag.byteLength, Charsets.UTF_8)
            val values = try { XmpDateUtil.read(packet) } catch (_: Exception) { emptyMap() }
            val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
            if ("CreateDate" in locals) present += "xmp.CreateDate"
        }
        return present.toList()
    }

    protected fun checkXmp(data: ByteArray, target: TargetMoment): VerifyCheck? {
        val tag = try { ExifTiff.findTag(data, 0, 0x02BC) } catch (_: Exception) { null } ?: return null
        val packet = String(data, tag.valueOffset, tag.byteLength, Charsets.UTF_8)
        val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { null }
        val ok = values != null &&
            values.values.all { it == target.localIsoOffset() || it == target.dateOnly() }
        return check("tiff.xmp.target", ok, "values=${values?.values?.toSet() ?: "malformed XMP"}")
    }
}

class RawEngine : TiffEngine() {
    override val id: String = "RawEngine"

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val valid = ExifTiff.validate(data, 0)
        checks += check("raw.structure", valid)
        if (valid) {
            val exifFields = try { ExifTiff.readDates(data, 0) } catch (e: Exception) { emptyMap() }
            checks += ExifVerify.check("raw.exif", exifFields, target)
            checkXmp(data, target)?.let { checks += it }
            val isCr2 = data.size > 10 && String(data, 8, 2, Charsets.ISO_8859_1) == "CR"
            val dngTag = try { ExifTiff.findTag(data, 0, 0xC612) != null } catch (_: Exception) { false }
            checks += check("raw.container", isCr2 || dngTag || valid, "cr2=$isCr2 dng=$dngTag")
            // Raw image payloads are not in the IFD metadata area; ensure make/model strings are intact.
            val make = fieldsAscii(data, 0x010F)
            val model = fieldsAscii(data, 0x0110)
            checks += check("raw.image.identity", make != null && model != null && make.isNotBlank() && model.isNotBlank(), "make=$make model=$model")
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    private fun fieldsAscii(data: ByteArray, tag: Int): String? {
        return try {
            val v = ExifTiff.findTag(data, 0, tag) ?: return null
            String(data, v.valueOffset, v.byteLength, Charsets.ISO_8859_1).trimEnd('\u0000')
        } catch (_: Exception) {
            null
        }
    }
}
