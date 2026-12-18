package com.datecloak.engine.docs

import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Read-only ZIP entry map used by document engines before ZipRewriter rebuilds the archive. */
object DocZip {
    fun readEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                if (!e.isDirectory) out[e.name] = zin.readBytes()
                zin.closeEntry()
            }
        }
        return out
    }

    fun readEntries(file: File): Map<String, ByteArray> = readEntries(file.readBytes())
}
