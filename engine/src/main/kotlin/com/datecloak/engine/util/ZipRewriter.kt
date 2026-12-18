package com.datecloak.engine.util

import com.datecloak.engine.model.DateFormats
import com.datecloak.engine.model.TargetMoment
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Rebuilds a non-ZIP64 archive with new timestamps and optional entry payload
 * replacements. Entry order, compression method, external attributes, comments
 * and raw compressed bytes of untouched entries are preserved.
 *
 * Every entry gets:
 *  - DOS local time floored to 2-second resolution in the target zone
 *  - UT extra 0x5455, flags 0x07, with exact mtime/atime/ctime epoch seconds
 */
object ZipRewriter {
    class ZipFormatException(message: String) : Exception(message)

    data class Result(
        val bytes: ByteArray,
        val totalEntries: Int,
        val replacedEntries: List<String>,
        val archiveCommentPreserved: Boolean,
    )

    private data class CentralEntry(
        val versionMadeBy: Int,
        val versionNeeded: Int,
        val flags: Int,
        val method: Int,
        val crc: Long,
        val compSize: Long,
        val uncompSize: Long,
        val diskStart: Int,
        val internalAttrs: Int,
        val externalAttrs: Long,
        val localOffset: Long,
        val nameBytes: ByteArray,
        val centralExtra: ByteArray,
        val comment: ByteArray,
    ) {
        val name: String get() = decodeName(nameBytes, flags)
    }

    fun rewriteFile(
        input: File,
        output: File,
        target: TargetMoment,
        replacements: Map<String, ByteArray> = emptyMap(),
    ): Result {
        val result = rewriteBytes(input.readBytes(), target, replacements)
        output.writeBytes(result.bytes)
        return result
    }

    fun rewriteBytes(
        input: ByteArray,
        target: TargetMoment,
        replacements: Map<String, ByteArray> = emptyMap(),
    ): Result {
        val eocd = findEocd(input) ?: throw ZipFormatException("ZIP end-of-central-directory record not found")
        val commentLen = u16(input, eocd + 20)
        val comment = input.copyOfRange(eocd + 22, eocd + 22 + commentLen)
        val totalEntries = u16(input, eocd + 10)
        val cdSize = u32(input, eocd + 12)
        val cdOffset = u32(input, eocd + 16)
        if (totalEntries == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            throw ZipFormatException("ZIP64 archives are not supported by ZipRewriter")
        }
        if (cdOffset + cdSize > input.size.toLong()) {
            throw ZipFormatException("Central directory extends beyond end of archive")
        }

        val entries = readCentralDirectory(input, totalEntries, cdOffset.toInt(), cdSize.toInt())
        val names = entries.map { it.name }.toSet()
        val missing = replacements.keys.filterNot { it in names }
        if (missing.isNotEmpty()) {
            throw ZipFormatException("Replacement entry not found: ${missing.joinToString()}")
        }

        val dosLocal = target.zipDos().first
        val (dosDate, dosTime) = DateFormats.dosDateWords(dosLocal)
        val exactEpoch = target.epochSeconds
        if (exactEpoch < 0 || exactEpoch > 0xFFFFFFFFL) {
            throw ZipFormatException("Target epoch does not fit in a 32-bit UT timestamp")
        }

        val out = ByteArrayOutputStream(input.size + entries.size * 32)
        val centralRecords = mutableListOf<ByteArray>()
        val replacedNames = mutableListOf<String>()

        for (entry in entries) {
            if (entry.flags and 0x0001 != 0) {
                throw ZipFormatException("Encrypted ZIP entries are not supported: ${entry.name}")
            }
            val local = readLocal(input, entry)
            val name = entry.name
            val replacement = replacements[name]
            val payload: ByteArray
            val crc: Long
            val compSize: Long
            val uncompSize: Long
            val method: Int
            if (replacement != null) {
                val compressed = compressReplacement(replacement, entry.method)
                payload = compressed.bytes
                crc = compressed.crc
                compSize = compressed.bytes.size.toLong()
                uncompSize = replacement.size.toLong()
                method = entry.method
                replacedNames += name
            } else {
                payload = local.compressedData
                crc = entry.crc
                compSize = entry.compSize
                uncompSize = entry.uncompSize
                method = entry.method
            }
            if (compSize > 0xFFFFFFFFL || uncompSize > 0xFFFFFFFFL) {
                throw ZipFormatException("Entry is too large for non-ZIP64 rewriting: $name")
            }
            if (payload.size.toLong() != compSize) {
                throw ZipFormatException("Compressed payload size mismatch for $name")
            }

            val flags = entry.flags and 0x0008.inv()
            val localExtra = replaceUtExtra(local.extra, exactEpoch)
            val centralExtra = replaceUtExtra(entry.centralExtra, exactEpoch)
            val localOffset = out.size().toLong()
            if (localOffset > 0xFFFFFFFFL) {
                throw ZipFormatException("Archive grew beyond 4 GiB (ZIP64 required)")
            }
            writeLocalHeader(
                out = out,
                versionNeeded = entry.versionNeeded,
                flags = flags,
                method = method,
                dosTime = dosTime,
                dosDate = dosDate,
                crc = crc,
                compSize = compSize,
                uncompSize = uncompSize,
                name = entry.nameBytes,
                extra = localExtra,
            )
            out.write(payload)
            centralRecords += buildCentralRecord(
                entry = entry,
                flags = flags,
                method = method,
                dosTime = dosTime,
                dosDate = dosDate,
                crc = crc,
                compSize = compSize,
                uncompSize = uncompSize,
                localOffset = localOffset,
                extra = centralExtra,
            )
        }

        val cdStart = out.size().toLong()
        for (record in centralRecords) out.write(record)
        val cdEnd = out.size().toLong()
        val newCdSize = cdEnd - cdStart
        if (entries.size > 0xFFFF) throw ZipFormatException("Too many entries for non-ZIP64 archive")
        if (newCdSize > 0xFFFFFFFFL || cdStart > 0xFFFFFFFFL) {
            throw ZipFormatException("Archive too large for non-ZIP64 archive")
        }
        val eocdOut = ByteBuffer.allocate(22 + comment.size).order(ByteOrder.LITTLE_ENDIAN)
        eocdOut.putInt(0x06054B50)
        eocdOut.putShort(0)
        eocdOut.putShort(0)
        eocdOut.putShort(entries.size.toShort())
        eocdOut.putShort(entries.size.toShort())
        eocdOut.putInt(newCdSize.toInt())
        eocdOut.putInt(cdStart.toInt())
        eocdOut.putShort(comment.size.toShort())
        eocdOut.put(comment)
        out.write(eocdOut.array())

        return Result(
            bytes = out.toByteArray(),
            totalEntries = entries.size,
            replacedEntries = replacedNames,
            archiveCommentPreserved = comment.isNotEmpty(),
        )
    }

    private data class LocalInfo(val compressedData: ByteArray, val extra: ByteArray)

    private fun readLocal(input: ByteArray, entry: CentralEntry): LocalInfo {
        val off = entry.localOffset
        if (off < 0 || off + 30 > input.size) {
            throw ZipFormatException("Local header out of range for ${entry.name}")
        }
        val o = off.toInt()
        if (u32(input, o) != 0x04034B50L) {
            throw ZipFormatException("Bad local header signature for ${entry.name}")
        }
        val nameLen = u16(input, o + 26)
        val extraLen = u16(input, o + 28)
        val nameStart = o + 30
        val extraStart = nameStart + nameLen
        val dataStart = extraStart + extraLen
        if (dataStart > input.size) throw ZipFormatException("Local extra out of range for ${entry.name}")
        val localName = input.copyOfRange(nameStart, extraStart)
        if (!localName.contentEquals(entry.nameBytes)) {
            throw ZipFormatException("Local/central name mismatch for ${entry.name}")
        }
        val compSize = entry.compSize.toInt()
        if (compSize < 0 || dataStart + compSize > input.size) {
            throw ZipFormatException("Compressed data out of range for ${entry.name}")
        }
        return LocalInfo(
            compressedData = input.copyOfRange(dataStart, dataStart + compSize),
            extra = input.copyOfRange(extraStart, dataStart),
        )
    }

    private fun readCentralDirectory(
        input: ByteArray,
        totalEntries: Int,
        offset: Int,
        size: Int,
    ): List<CentralEntry> {
        val entries = ArrayList<CentralEntry>(totalEntries)
        var p = offset
        val end = offset + size
        repeat(totalEntries) {
            if (p + 46 > end + 4 || p + 46 > input.size) {
                throw ZipFormatException("Truncated central directory")
            }
            if (u32(input, p) != 0x02014B50L) {
                throw ZipFormatException("Bad central directory signature at $p")
            }
            val versionMadeBy = u16(input, p + 4)
            val versionNeeded = u16(input, p + 6)
            val flags = u16(input, p + 8)
            val method = u16(input, p + 10)
            val crc = u32(input, p + 16)
            val compSize = u32(input, p + 20)
            val uncompSize = u32(input, p + 24)
            val nameLen = u16(input, p + 28)
            val extraLen = u16(input, p + 30)
            val commentLen = u16(input, p + 32)
            val diskStart = u16(input, p + 34)
            val internalAttrs = u16(input, p + 36)
            val externalAttrs = u32(input, p + 38)
            val localOffset = u32(input, p + 42)
            val nameStart = p + 46
            val extraStart = nameStart + nameLen
            val commentStart = extraStart + extraLen
            val next = commentStart + commentLen
            if (next > input.size) throw ZipFormatException("Central directory record out of range")
            entries += CentralEntry(
                versionMadeBy = versionMadeBy,
                versionNeeded = versionNeeded,
                flags = flags,
                method = method,
                crc = crc,
                compSize = compSize,
                uncompSize = uncompSize,
                diskStart = diskStart,
                internalAttrs = internalAttrs,
                externalAttrs = externalAttrs,
                localOffset = localOffset,
                nameBytes = input.copyOfRange(nameStart, extraStart),
                centralExtra = input.copyOfRange(extraStart, commentStart),
                comment = input.copyOfRange(commentStart, next),
            )
            p = next
        }
        return entries
    }

    private data class Compressed(val bytes: ByteArray, val crc: Long)

    private fun compressReplacement(data: ByteArray, method: Int): Compressed {
        val crc = CRC32().apply { update(data) }.value
        return when (method) {
            0 -> Compressed(data.copyOf(), crc)
            8 -> {
                val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
                try {
                    deflater.setInput(data)
                    deflater.finish()
                    val out = ByteArrayOutputStream(maxOf(64, data.size / 2))
                    val buf = ByteArray(8192)
                    while (!deflater.finished()) {
                        val n = deflater.deflate(buf)
                        if (n > 0) out.write(buf, 0, n)
                    }
                    Compressed(out.toByteArray(), crc)
                } finally {
                    deflater.end()
                }
            }
            else -> throw ZipFormatException("Unsupported compression method $method for replacement entry")
        }
    }

    private fun writeLocalHeader(
        out: ByteArrayOutputStream,
        versionNeeded: Int,
        flags: Int,
        method: Int,
        dosTime: Int,
        dosDate: Int,
        crc: Long,
        compSize: Long,
        uncompSize: Long,
        name: ByteArray,
        extra: ByteArray,
    ) {
        if (name.size > 0xFFFF || extra.size > 0xFFFF) throw ZipFormatException("Local header field too long")
        val header = ByteBuffer.allocate(30 + name.size + extra.size).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x04034B50)
        header.putShort(versionNeeded.toShort())
        header.putShort(flags.toShort())
        header.putShort(method.toShort())
        header.putShort(dosTime.toShort())
        header.putShort(dosDate.toShort())
        header.putInt(crc.toInt())
        header.putInt(compSize.toInt())
        header.putInt(uncompSize.toInt())
        header.putShort(name.size.toShort())
        header.putShort(extra.size.toShort())
        header.put(name)
        header.put(extra)
        out.write(header.array())
    }

    private fun buildCentralRecord(
        entry: CentralEntry,
        flags: Int,
        method: Int,
        dosTime: Int,
        dosDate: Int,
        crc: Long,
        compSize: Long,
        uncompSize: Long,
        localOffset: Long,
        extra: ByteArray,
    ): ByteArray {
        val name = entry.nameBytes
        val comment = entry.comment
        if (name.size > 0xFFFF || extra.size > 0xFFFF || comment.size > 0xFFFF) {
            throw ZipFormatException("Central record field too long for ${entry.name}")
        }
        val buf = ByteBuffer.allocate(46 + name.size + extra.size + comment.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x02014B50)
        buf.putShort(entry.versionMadeBy.toShort())
        buf.putShort(entry.versionNeeded.toShort())
        buf.putShort(flags.toShort())
        buf.putShort(method.toShort())
        buf.putShort(dosTime.toShort())
        buf.putShort(dosDate.toShort())
        buf.putInt(crc.toInt())
        buf.putInt(compSize.toInt())
        buf.putInt(uncompSize.toInt())
        buf.putShort(name.size.toShort())
        buf.putShort(extra.size.toShort())
        buf.putShort(comment.size.toShort())
        buf.putShort(entry.diskStart.toShort())
        buf.putShort(entry.internalAttrs.toShort())
        buf.putInt(entry.externalAttrs.toInt())
        buf.putInt(localOffset.toInt())
        buf.put(name)
        buf.put(extra)
        buf.put(comment)
        return buf.array()
    }

    private fun replaceUtExtra(extra: ByteArray, epoch: Long): ByteArray {
        val out = ByteArrayOutputStream(extra.size + 17)
        var p = 0
        while (p + 4 <= extra.size) {
            val id = u16(extra, p)
            val len = u16(extra, p + 2)
            val end = p + 4 + len
            if (end > extra.size) {
                // Preserve any trailing malformed bytes rather than losing them.
                out.write(extra, p, extra.size - p)
                p = extra.size
                break
            }
            if (id != 0x5455) out.write(extra, p, end - p)
            p = end
        }
        if (p < extra.size) out.write(extra, p, extra.size - p)
        val ut = ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN)
        ut.putShort(0x5455.toShort())
        ut.putShort(13)
        ut.put(0x07)
        ut.putInt(epoch.toInt())
        ut.putInt(epoch.toInt())
        ut.putInt(epoch.toInt())
        out.write(ut.array())
        return out.toByteArray()
    }

    private fun findEocd(input: ByteArray): Int? {
        val minPos = maxOf(0, input.size - 22 - 0xFFFF)
        for (i in (input.size - 22) downTo minPos) {
            if (u32(input, i) == 0x06054B50L) {
                val commentLen = u16(input, i + 20)
                if (i + 22 + commentLen == input.size) return i
            }
        }
        return null
    }

    private fun decodeName(bytes: ByteArray, flags: Int): String =
        String(bytes, Charsets.UTF_8)

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24)
}
