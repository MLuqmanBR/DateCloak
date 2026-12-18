package com.datecloak.engine.docs

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineException
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.format.FormatEngine
import com.datecloak.engine.format.check
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.util.XmlDateMode
import com.datecloak.engine.util.XmlDateUtil
import com.datecloak.engine.util.ZipRewriter
import java.io.File

class OoxmlEngine : FormatEngine {
    override val id: String = "OoxmlEngine"
    private val part = "docProps/core.xml"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val entries = DocZip.readEntries(input)
        val core = entries[part]
        var dateReplacements = 0
        val replacements = if (core != null) {
            val res = XmlDateUtil.update(String(core, Charsets.UTF_8), target, XmlDateMode.OOXML_CORE)
            dateReplacements = res.replacements
            if (res.replacements > 0) mapOf(part to res.xml.toByteArray(Charsets.UTF_8)) else emptyMap()
        } else emptyMap()
        val out = ZipRewriter.rewriteBytes(input, target, replacements)
        if (!out.bytes.contentEquals(input)) file.writeBytes(out.bytes)
        return EngineApplyResult(dateReplacements)
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val entries = try { DocZip.readEntries(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("ooxml.zip", false, e.message))
        }
        val core = entries[part]
        checks += check("ooxml.zip", entries.isNotEmpty(), "entries=${entries.keys}")
        if (core != null) {
            val text = String(core, Charsets.UTF_8)
            val res = try { XmlDateUtil.update(text, target, XmlDateMode.OOXML_CORE) } catch (e: Exception) {
                checks += check("ooxml.core.target", false, e.message)
                null
            }
            if (res != null) {
                checks += check(
                    "ooxml.core.target",
                    res.replacements == 0,
                    "remaining=${res.replacements}",
                )
            }
        }
        checks += check("ooxml.entries.timestamps", zipTimestampsOk(data, target), "zip timestamps")
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val entries = try { DocZip.readEntries(data) } catch (_: Exception) { return null }
        val out = linkedSetOf<String>()
        if (entries.isNotEmpty()) {
            out += "zip.dos"
            out += "zip.ut"
        }
        val core = entries[part]
        if (core != null) {
            val matched = try {
                XmlDateUtil.matchedFields(String(core, Charsets.UTF_8), XmlDateMode.OOXML_CORE)
            } catch (_: Exception) { emptyList() }
            for (name in matched) {
                val local = name.substringBefore('@').substringAfterLast(':')
                when (local) {
                    "created" -> out += "ooxml.dcterms:created"
                    "modified" -> out += "ooxml.dcterms:modified"
                    "lastPrinted" -> out += "ooxml.cp:lastPrinted"
                }
            }
        }
        return out.toList()
    }

    protected fun zipTimestampsOk(data: ByteArray, target: TargetMoment): Boolean = zipEntriesAtTarget(data, target)
}

class OdfEngine : FormatEngine {
    override val id: String = "OdfEngine"
    private val part = "meta.xml"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val entries = DocZip.readEntries(input)
        val meta = entries[part]
        var dateReplacements = 0
        val replacements = if (meta != null) {
            val res = XmlDateUtil.update(String(meta, Charsets.UTF_8), target, XmlDateMode.ODF_META)
            dateReplacements = res.replacements
            if (res.replacements > 0) mapOf(part to res.xml.toByteArray(Charsets.UTF_8)) else emptyMap()
        } else emptyMap()
        val out = ZipRewriter.rewriteBytes(input, target, replacements)
        if (!out.bytes.contentEquals(input)) file.writeBytes(out.bytes)
        return EngineApplyResult(dateReplacements)
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val entries = try { DocZip.readEntries(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("odf.zip", false, e.message))
        }
        val meta = entries[part]
        val mimetype = entries["mimetype"]?.let { String(it, Charsets.ISO_8859_1) }
        checks += check(
            "odf.zip",
            entries.isNotEmpty() && mimetype != null,
            "entries=${entries.keys} mimetype=$mimetype",
        )
        if (meta != null) {
            val text = String(meta, Charsets.UTF_8)
            val res = try { XmlDateUtil.update(text, target, XmlDateMode.ODF_META) } catch (e: Exception) {
                checks += check("odf.meta.target", false, e.message)
                null
            }
            if (res != null) {
                checks += check(
                    "odf.meta.target",
                    res.replacements == 0,
                    "remaining=${res.replacements}",
                )
            }
        }
        checks += check("odf.entries.timestamps", zipEntriesAtTarget(data, target))
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val entries = try { DocZip.readEntries(data) } catch (_: Exception) { return null }
        val out = linkedSetOf<String>()
        if (entries.isNotEmpty()) {
            out += "zip.dos"
            out += "zip.ut"
        }
        val meta = entries[part]
        if (meta != null) {
            val matched = try {
                XmlDateUtil.matchedFields(String(meta, Charsets.UTF_8), XmlDateMode.ODF_META)
            } catch (_: Exception) { emptyList() }
            for (name in matched) {
                val local = name.substringBefore('@').substringAfterLast(':')
                when (local) {
                    "creation-date" -> out += "odf.meta:creation-date"
                    "print-date" -> out += "odf.meta:print-date"
                    "date" -> out += "odf.dc:date"
                }
            }
        }
        return out.toList()
    }
}

class EpubEngine : FormatEngine {
    override val id: String = "EpubEngine"

    override fun apply(file: File, target: TargetMoment, options: ApplyOptions): EngineApplyResult {
        val input = file.readBytes()
        val entries = DocZip.readEntries(input)
        val opfs = entries.keys.filter { it.endsWith(".opf") }
        if (opfs.isEmpty()) throw EngineException("EPUB has no OPF package document")
        var fields = 0
        val replacements = mutableMapOf<String, ByteArray>()
        for (name in opfs) {
            val text = String(entries.getValue(name), Charsets.UTF_8)
            val res = XmlDateUtil.update(text, target, XmlDateMode.EPUB_OPF)
            fields += res.replacements
            if (res.replacements > 0) replacements[name] = res.xml.toByteArray(Charsets.UTF_8)
        }
        val out = ZipRewriter.rewriteBytes(input, target, replacements)
        if (!out.bytes.contentEquals(input)) file.writeBytes(out.bytes)
        return EngineApplyResult(fields)
    }

    override fun verify(file: File, target: TargetMoment, options: ApplyOptions): EngineVerifyResult {
        val data = file.readBytes()
        val checks = mutableListOf<VerifyCheck>()
        val entries = try { DocZip.readEntries(data) } catch (e: Exception) {
            return EngineVerifyResult.of(check("epub.zip", false, e.message))
        }
        val mime = entries["mimetype"]?.let { String(it, Charsets.ISO_8859_1) } ?: ""
        val opfName = entries.keys.firstOrNull { it.endsWith(".opf") }
        checks += check(
            "epub.zip",
            mime == "application/epub+zip" && opfName != null,
            "mimetype=$mime entries=${entries.keys}",
        )
        if (opfName != null) {
            val text = String(entries.getValue(opfName), Charsets.UTF_8)
            val res = try { XmlDateUtil.update(text, target, XmlDateMode.EPUB_OPF) } catch (e: Exception) {
                checks += check("epub.opf.target", false, e.message)
                null
            }
            if (res != null) {
                checks += check(
                    "epub.opf.target",
                    res.replacements == 0,
                    "remaining=${res.replacements}",
                )
            }
        }
        checks += check("epub.entries.timestamps", zipEntriesAtTarget(data, target))
        return EngineVerifyResult.of(*checks.toTypedArray())
    }

    override fun presentFields(file: File): List<String>? {
        val data = try { file.readBytes() } catch (_: Exception) { return null }
        val entries = try { DocZip.readEntries(data) } catch (_: Exception) { return null }
        val out = linkedSetOf<String>()
        if (entries.isNotEmpty()) {
            out += "zip.dos"
            out += "zip.ut"
        }
        for ((name, bytes) in entries) {
            if (!name.endsWith(".opf")) continue
            val matched = try {
                XmlDateUtil.matchedFields(String(bytes, Charsets.UTF_8), XmlDateMode.EPUB_OPF)
            } catch (_: Exception) { emptyList() }
            for (m in matched) {
                val local = m.substringBefore('@').substringAfterLast(':')
                when (local) {
                    "meta" -> out += "epub.dcterms:modified"
                    "date" -> out += "epub.dc:date"
                }
            }
        }
        return out.toList()
    }
}

/** Validates every central-directory entry's DOS date/time and UT 0x5455 mtime against the target. */
internal fun zipEntriesAtTarget(data: ByteArray, target: TargetMoment): Boolean {
    try {
        val eocd = findEocd(data) ?: return false
        val total = u16(data, eocd + 10)
        val cdSize = u32(data, eocd + 12)
        val cdOffset = u32(data, eocd + 16)
        if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) return false
        val (dosDate, dosTime) = com.datecloak.engine.model.DateFormats.dosDateWords(target.zipDos().first)
        var p = cdOffset.toInt()
        val end = p + cdSize.toInt()
        if (end > data.size) return false
        var seen = 0
        while (p + 46 <= end) {
            if (u32(data, p) != 0x02014B50L) return false
            val flags = u16(data, p + 8)
            val time = u16(data, p + 12)
            val date = u16(data, p + 14)
            val nameLen = u16(data, p + 28)
            val extraLen = u16(data, p + 30)
            val commentLen = u16(data, p + 32)
            if ((flags and 0x800) == 0) {
                if (time != dosTime || date != dosDate) return false
            } else {
                // UTF-8 names may still use target DOS timestamp.
                if (time != dosTime || date != dosDate) return false
            }
            val extra = data.copyOfRange(p + 46 + nameLen, p + 46 + nameLen + extraLen)
            var ut = false
            var q = 0
            while (q + 4 <= extra.size) {
                val id = u16(extra, q)
                val len = u16(extra, q + 2)
                if (q + 4 + len > extra.size) break
                if (id == 0x5455 && len >= 5 && (extra[q + 4].toInt() and 0x01) != 0) {
                    val mtime = u32(extra, q + 5)
                    if (mtime == target.epochSeconds) ut = true
                }
                q += 4 + len
            }
            if (!ut) return false
            seen++
            p += 46 + nameLen + extraLen + commentLen
        }
        return seen == total
    } catch (_: Exception) {
        return false
    }
}

private fun findEocd(data: ByteArray): Int? {
    for (i in data.size - 22 downTo maxOf(0, data.size - 22 - 65535)) {
        if (u32(data, i) == 0x06054B50L) return i
    }
    return null
}

private fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
private fun u32(b: ByteArray, o: Int): Long = (b[o].toLong() and 0xFF) or
    ((b[o + 1].toLong() and 0xFF) shl 8) or
    ((b[o + 2].toLong() and 0xFF) shl 16) or
    ((b[o + 3].toLong() and 0xFF) shl 24)
