package com.datecloak.engine.util

import java.io.RandomAccessFile

class PatchException(message: String) : Exception(message)

data class ChangedRange(val offset: Long, val length: Int)

/**
 * One verified byte replacement. The engine must state what it expects to
 * find at [offset]; apply verifies that before touching the file.
 */
data class BytePatch(
    val offset: Long,
    val expected: ByteArray,
    val replacement: ByteArray,
) {
    init {
        require(offset >= 0) { "Negative patch offset: $offset" }
    }

    val isNoOp: Boolean get() = expected.contentEquals(replacement)

    /**
     * Verifies the current bytes then applies this single patch. Returns null
     * for a no-op patch. Replacement must be the same length; use [splice]
     * for grow/shrink edits in rewritten buffers.
     */
    fun applyTo(raf: RandomAccessFile): ChangedRange? {
        if (expected.size != replacement.size) {
            throw PatchException(
                "Replacement length ${replacement.size} differs from expected ${expected.size} at $offset",
            )
        }
        if (offset + expected.size > raf.length()) {
            throw PatchException("Patch at $offset extends past end of file (${raf.length()})")
        }
        if (isNoOp) return null
        val current = ByteArray(expected.size)
        raf.seek(offset)
        raf.readFully(current)
        if (!current.contentEquals(expected)) {
            throw PatchException("Bytes at offset $offset do not match expected data")
        }
        raf.seek(offset)
        raf.write(replacement)
        return ChangedRange(offset, replacement.size)
    }

    companion object {
        /** Sorts patches and rejects overlapping ranges. */
        fun merge(patches: List<BytePatch>): List<BytePatch> {
            val sorted = patches.sortedBy { it.offset }
            var previousEnd = -1L
            for (patch in sorted) {
                if (patch.offset < previousEnd) {
                    throw PatchException(
                        "Overlapping patches: ${patch.offset} overlaps previous range ending at $previousEnd",
                    )
                }
                previousEnd = patch.offset + maxOf(patch.expected.size, patch.replacement.size)
            }
            return sorted
        }

        /**
         * Verifies every patch before writing any of them, so a mismatch never
         * leaves a partially patched file.
         */
        fun applyAll(raf: RandomAccessFile, patches: List<BytePatch>): List<ChangedRange> {
            val sorted = merge(patches)
            for (patch in sorted) {
                if (patch.expected.size != patch.replacement.size) {
                    throw PatchException(
                        "Replacement length differs at ${patch.offset}: use rewrite/splice path",
                    )
                }
                if (patch.offset + patch.expected.size > raf.length()) {
                    throw PatchException("Patch at ${patch.offset} extends past end of file (${raf.length()})")
                }
                if (patch.isNoOp) continue
                val current = ByteArray(patch.expected.size)
                raf.seek(patch.offset)
                raf.readFully(current)
                if (!current.contentEquals(patch.expected)) {
                    throw PatchException("Bytes at offset ${patch.offset} do not match expected data")
                }
            }
            val changed = mutableListOf<ChangedRange>()
            for (patch in sorted) {
                if (patch.isNoOp) continue
                raf.seek(patch.offset)
                raf.write(patch.replacement)
                changed += ChangedRange(patch.offset, patch.replacement.size)
            }
            return changed
        }

        /** Returns a new buffer with [length] bytes replaced by [replacement]. */
        fun splice(input: ByteArray, offset: Int, length: Int, replacement: ByteArray): ByteArray {
            require(offset >= 0 && length >= 0 && offset + length <= input.size) {
                "Splice range $offset..${offset + length} outside buffer ${input.size}"
            }
            val out = ByteArray(input.size - length + replacement.size)
            System.arraycopy(input, 0, out, 0, offset)
            System.arraycopy(replacement, 0, out, offset, replacement.size)
            System.arraycopy(input, offset + length, out, offset + replacement.size, input.size - offset - length)
            return out
        }
    }
}
