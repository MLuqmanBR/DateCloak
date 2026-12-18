package com.datecloak.engine.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class BytePatchTest {
    private fun tempFile(bytes: ByteArray): File {
        val f = File.createTempFile("datecloak-patch-", ".bin")
        f.writeBytes(bytes)
        f.deleteOnExit()
        return f
    }

    @Test
    fun exactPatchChangesOnlyTheExpectedRange() {
        val original = ByteArray(32) { it.toByte() }
        val file = tempFile(original)
        val expected = byteArrayOf(4, 5, 6, 7)
        val replacement = "PATC".toByteArray()
        val patch = BytePatch(4, expected, replacement)
        RandomAccessFile(file, "rw").use { raf ->
            val changed = BytePatch.applyAll(raf, listOf(patch))
            assertEquals(listOf(ChangedRange(4, 4)), changed)
        }
        val result = file.readBytes()
        assertEquals(original.size, result.size)
        assertArrayEquals(original.copyOfRange(0, 4), result.copyOfRange(0, 4))
        assertArrayEquals(replacement, result.copyOfRange(4, 8))
        assertArrayEquals(original.copyOfRange(8, 32), result.copyOfRange(8, 32))
    }

    @Test
    fun mismatchThrowsBeforeAnyPatchIsWritten() {
        val original = ByteArray(32) { it.toByte() }
        val file = tempFile(original)
        val good = BytePatch(0, byteArrayOf(0, 1, 2, 3), "GOOD".toByteArray())
        val bad = BytePatch(8, byteArrayOf(99, 99, 99, 99), "BAD!".toByteArray())
        RandomAccessFile(file, "rw").use { raf ->
            assertThrows(PatchException::class.java) { BytePatch.applyAll(raf, listOf(good, bad)) }
        }
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun overlappingPatchesAreRejected() {
        val a = BytePatch(0, ByteArray(4), ByteArray(4))
        val b = BytePatch(2, ByteArray(4), ByteArray(4))
        assertThrows(PatchException::class.java) { BytePatch.merge(listOf(a, b)) }
        val sameOffset = BytePatch(0, ByteArray(2), ByteArray(2))
        assertThrows(PatchException::class.java) { BytePatch.merge(listOf(a, sameOffset)) }
    }

    @Test
    fun unsortedPatchesAreSortedAndApplied() {
        val original = ByteArray(24) { it.toByte() }
        val file = tempFile(original)
        val later = BytePatch(12, byteArrayOf(12, 13), byteArrayOf(100, 101))
        val earlier = BytePatch(2, byteArrayOf(2, 3), byteArrayOf(200.toByte(), 201.toByte()))
        RandomAccessFile(file, "rw").use { raf ->
            val changed = BytePatch.applyAll(raf, listOf(later, earlier))
            assertEquals(listOf(ChangedRange(2, 2), ChangedRange(12, 2)), changed)
        }
        val result = file.readBytes()
        assertEquals(200.toByte().toInt(), result[2].toInt())
        assertEquals(201.toByte().toInt(), result[3].toInt())
        assertEquals(100.toByte().toInt(), result[12].toInt())
        assertEquals(101.toByte().toInt(), result[13].toInt())
    }

    @Test
    fun noOpPatchProducesNoDiff() {
        val original = ByteArray(16) { (it + 3).toByte() }
        val file = tempFile(original)
        val noOp = BytePatch(4, byteArrayOf(7, 8, 9), byteArrayOf(7, 8, 9))
        RandomAccessFile(file, "rw").use { raf ->
            assertNull(noOp.applyTo(raf))
            assertTrue(BytePatch.applyAll(raf, listOf(noOp)).isEmpty())
        }
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun replacementLengthChangeRequiresSplice() {
        val file = tempFile(ByteArray(8) { it.toByte() })
        val patch = BytePatch(2, byteArrayOf(2, 3), byteArrayOf(1, 2, 3))
        RandomAccessFile(file, "rw").use { raf ->
            assertThrows(PatchException::class.java) { patch.applyTo(raf) }
        }
    }

    @Test
    fun outOfBoundsPatchIsRejected() {
        val file = tempFile(ByteArray(8))
        val patch = BytePatch(6, ByteArray(4), ByteArray(4))
        RandomAccessFile(file, "rw").use { raf ->
            assertThrows(PatchException::class.java) { patch.applyTo(raf) }
            assertThrows(PatchException::class.java) { BytePatch.applyAll(raf, listOf(patch)) }
        }
    }

    @Test
    fun spliceInsertsAndDeletesBytes() {
        val input = "abcdefgh".toByteArray()
        val replaced = BytePatch.splice(input, 2, 3, "XYZ".toByteArray())
        assertEquals("abXYZfgh", String(replaced))
        val shorter = BytePatch.splice(input, 2, 3, ByteArray(0))
        assertEquals("abfgh", String(shorter))
        val longer = BytePatch.splice(input, 8, 0, "ij".toByteArray())
        assertEquals("abcdefghij", String(longer))
    }
}
