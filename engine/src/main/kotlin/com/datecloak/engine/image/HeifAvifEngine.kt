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
import com.datecloak.engine.util.Bmff
import com.datecloak.engine.util.XmpDateException
import com.datecloak.engine.util.XmpDateUtil
import java.io.File

class HeifAvifEngine : FormatEngine {
    override val id: String = "HeifAvifEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val working = input.copyOf()
        val boxes = Bmff.parse(working)
        if (boxes.none { it.type == "ftyp" } || boxes.none { it.type == "mdat" }) {
            throw EngineException("Not a HEIF/AVIF BMFF file")
        }
        var fields = 0
        val exifMarker = "Exif\u0000".toByteArray(Charsets.ISO_8859_1)
        var from = 0
        while (true) {
            val idx = Bin.indexOf(working, exifMarker, from)
            if (idx < 0) break
            if (ExifTiff.isTiff(working, idx + 6)) {
                val res = ExifTiff.patchInPlace(working, idx + 6, target)
                fields += res.fieldsChanged
            }
            from = idx + 6
        }

        val xmpMarker = "<?xpacket".toByteArray(Charsets.ISO_8859_1)
        val endMarker = "<?xpacket end".toByteArray(Charsets.ISO_8859_1)
        var xmpFrom = 0
        while (true) {
            val start = Bin.indexOf(working, xmpMarker, xmpFrom)
            if (start < 0) break
            val endRel = Bin.indexOf(working, endMarker, start)
            if (endRel < 0) throw EngineException("HEIC/AVIF XMP packet lacks xpacket end")
            val closeRel = Bin.indexOf(working, "?>".toByteArray(Charsets.ISO_8859_1), endRel)
            if (closeRel < 0) throw EngineException("HEIC/AVIF XMP packet lacks closing PI")
            val packetEnd = closeRel + 2
            val slotLen = packetEnd - start
            val packet = String(working, start, slotLen, Charsets.UTF_8)
            val before = try { XmpDateUtil.read(packet).values.toSet() } catch (_: Exception) { emptySet<String>() }
            val updated = try {
                XmpDateUtil.update(packet, target, targetLength = slotLen)
            } catch (e: XmpDateException) {
                throw EngineException("HEIC/AVIF XMP item cannot grow in place: ${e.message}")
            }
            val bytes = updated.toByteArray(Charsets.UTF_8)
            if (bytes.size != slotLen) throw EngineException("HEIC/AVIF XMP slot length mismatch")
            val after = try { XmpDateUtil.read(updated).values.toSet() } catch (_: Exception) { emptySet<String>() }
            System.arraycopy(bytes, 0, working, start, bytes.size)
            fields += (after - before).size.coerceAtLeast(1)
            xmpFrom = packetEnd
        }
        if (!working.contentEquals(input)) file.writeBytes(working)
        return EngineApplyResult(fields)
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val boxes = try { Bmff.parse(data) } catch (_: Exception) { return null }
        val present = linkedSetOf<String>()
        val exifMarker = "Exif\u0000".toByteArray(Charsets.ISO_8859_1)
        var from = 0
        while (true) {
            val idx = Bin.indexOf(data, exifMarker, from)
            if (idx < 0) break
            if (ExifTiff.isTiff(data, idx + 6)) {
                val fields = try { ExifTiff.readDates(data, idx + 6) } catch (_: Exception) { emptyMap() }
                if (fields.containsKey("exif.DateTimeOriginal")) present += "bmff.exif.DateTimeOriginal"
                if (fields.containsKey("exif.DateTime")) present += "bmff.exif.DateTime"
            }
            from = idx + 6
        }
        val xmpStart = Bin.indexOf(data, "<?xpacket".toByteArray(Charsets.ISO_8859_1), 0)
        if (xmpStart >= 0) {
            val endRel = Bin.indexOf(data, "<?xpacket end".toByteArray(Charsets.ISO_8859_1), xmpStart)
            val close = if (endRel >= 0) Bin.indexOf(data, "?>".toByteArray(Charsets.ISO_8859_1), endRel) else -1
            if (close >= 0) {
                val packet = String(data, xmpStart, close + 2 - xmpStart, Charsets.UTF_8)
                val values = try { XmpDateUtil.read(packet) } catch (_: Exception) { emptyMap() }
                val locals = values.keys.map { it.substringAfterLast('}') }.toSet()
                if ("CreateDate" in locals) present += "bmff.xmp.CreateDate"
            }
        }
        if (boxes.isEmpty()) return null
        return present.toList()
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val boxes = try { Bmff.parse(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("heif.structure", false, e.message))
        }
        val checks = mutableListOf<VerifyCheck>()
        val brands = boxes.firstOrNull { it.type == "ftyp" }?.let {
            String(data, it.payloadStart + 4, maxOf(0, it.payloadSize - 4), Charsets.ISO_8859_1)
        } ?: ""
        checks += check(
            "heif.structure",
            boxes.any { it.type == "ftyp" } && boxes.any { it.type == "meta" } && boxes.any { it.type == "mdat" },
            "brands=$brands",
        )
        val exifMarker = "Exif\u0000".toByteArray(Charsets.ISO_8859_1)
        var exifIdx = -1
        var scanFrom = 0
        while (true) {
            val idx = Bin.indexOf(data, exifMarker, scanFrom)
            if (idx < 0) break
            if (ExifTiff.isTiff(data, idx + 6)) {
                exifIdx = idx
                break
            }
            scanFrom = idx + 6
        }
        if (exifIdx >= 0) {
            val fields = try { ExifTiff.readDates(data, exifIdx + 6) } catch (e: Exception) { emptyMap() }
            checks += ExifVerify.check("heif.exif", fields, target)
        }
        val xmpStart = Bin.indexOf(data, "<?xpacket".toByteArray(Charsets.ISO_8859_1), 0)
        if (xmpStart >= 0) {
            val endRel = Bin.indexOf(data, "<?xpacket end".toByteArray(Charsets.ISO_8859_1), xmpStart)
            val close = if (endRel >= 0) Bin.indexOf(data, "?>".toByteArray(Charsets.ISO_8859_1), endRel) else -1
            if (close < 0) {
                checks += check("heif.xmp.target", false, "malformed XMP")
            } else {
                val packet = String(data, xmpStart, close + 2 - xmpStart, Charsets.UTF_8)
                val values = try { XmpDateUtil.read(packet) } catch (e: Exception) { null }
                val ok = values != null && values.values.all { it == target.localIsoOffset() || it == target.dateOnly() }
                checks += check("heif.xmp.target", ok, "values=${values?.values?.toSet() ?: "malformed XMP"}")
            }
        }
        return EngineVerifyResult.of(*checks.toTypedArray())
    }
}
