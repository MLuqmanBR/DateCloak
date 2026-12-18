package com.datecloak.engine.util

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Small endian-aware byte helpers shared by binary format parsers/writers. */
object Bin {
    fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF

    fun u16(b: ByteArray, o: Int, little: Boolean): Int =
        if (little) {
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
        } else {
            ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        }

    fun u32(b: ByteArray, o: Int, little: Boolean): Long {
        val b0 = b[o].toLong() and 0xFF
        val b1 = b[o + 1].toLong() and 0xFF
        val b2 = b[o + 2].toLong() and 0xFF
        val b3 = b[o + 3].toLong() and 0xFF
        return if (little) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    fun u64(b: ByteArray, o: Int, little: Boolean): Long =
        ByteBuffer.wrap(b, o, 8).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN).long

    fun ascii(b: ByteArray, o: Int, n: Int): String =
        if (o < 0 || n <= 0 || o + n > b.size) "" else String(b, o, n, Charsets.ISO_8859_1)

    fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int = 0): Int {
        if (needle.isEmpty()) return from.coerceAtLeast(0)
        var i = from.coerceAtLeast(0)
        val max = haystack.size - needle.size
        while (i <= max) {
            var ok = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) { ok = false; break }
            }
            if (ok) return i
            i++
        }
        return -1
    }

    fun hex(s: String): ByteArray {
        val clean = s.filterNot { it.isWhitespace() }
        return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun putU16(b: ByteArray, o: Int, value: Int, little: Boolean) {
        if (little) {
            b[o] = (value and 0xFF).toByte()
            b[o + 1] = ((value shr 8) and 0xFF).toByte()
        } else {
            b[o] = ((value shr 8) and 0xFF).toByte()
            b[o + 1] = (value and 0xFF).toByte()
        }
    }

    fun putU32(b: ByteArray, o: Int, value: Long, little: Boolean) {
        if (little) {
            b[o] = (value and 0xFF).toByte()
            b[o + 1] = ((value shr 8) and 0xFF).toByte()
            b[o + 2] = ((value shr 16) and 0xFF).toByte()
            b[o + 3] = ((value shr 24) and 0xFF).toByte()
        } else {
            b[o] = ((value shr 24) and 0xFF).toByte()
            b[o + 1] = ((value shr 16) and 0xFF).toByte()
            b[o + 2] = ((value shr 8) and 0xFF).toByte()
            b[o + 3] = (value and 0xFF).toByte()
        }
    }
}
