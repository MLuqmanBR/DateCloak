package com.datecloak.engine.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreRefresherTest {
    @Test
    fun shellQuoteWrapsSimplePath() {
        assertEquals("'/storage/emulated/0/DCIM/photo.jpg'", MediaStoreRefresher.shellQuote("/storage/emulated/0/DCIM/photo.jpg"))
    }

    @Test
    fun shellQuoteHandlesSpacesAndSingleQuotes() {
        val path = "/storage/emulated/0/DCIM/a b's \$file;.jpg"
        val quoted = MediaStoreRefresher.shellQuote(path)
        assertEquals("'/storage/emulated/0/DCIM/a b'\\''s \$file;.jpg'", quoted)
        val line = MediaStoreRefresher.commandLine(path)
        assertEquals(
            "content call --uri content://media --method scan_file --arg " +
                "'/storage/emulated/0/DCIM/a b'\\''s \$file;.jpg'",
            line,
        )
    }

    @Test
    fun shellQuoteNeutralisesShellInjectionCharacters() {
        val path = "/storage/emulated/0/x.jpg; rm -rf / #"
        val line = MediaStoreRefresher.commandLine(path)
        assertEquals(
            "content call --uri content://media --method scan_file --arg '/storage/emulated/0/x.jpg; rm -rf / #'",
            line,
        )
        // Only the outer command shell is invoked; the payload stays inside one single-quoted argument.
        val command = MediaStoreRefresher.command(path)
        assertEquals(listOf("/system/bin/sh", "-c", line), command)
    }

    @Test
    fun shellQuoteRejectsNewlineCarriageReturnAndNul() {
        assertThrows(IllegalArgumentException::class.java) { MediaStoreRefresher.shellQuote("/a\nrm -rf /") }
        assertThrows(IllegalArgumentException::class.java) { MediaStoreRefresher.shellQuote("/a\rb") }
        assertThrows(IllegalArgumentException::class.java) { MediaStoreRefresher.shellQuote("/a\u0000b") }
    }

    @Test
    fun commandUsesSystemShAndCorrectArguments() {
        val cmd = MediaStoreRefresher.command("/storage/emulated/0/DCIM/a b.jpg")
        assertEquals("/system/bin/sh", cmd[0])
        assertEquals("-c", cmd[1])
        assertTrue(cmd[2].contains("--method scan_file"))
        assertTrue(cmd[2].endsWith("'/storage/emulated/0/DCIM/a b.jpg'"))
    }

    @Test
    fun refreshReturnsSuccessOnZeroExit() {
        var executed: List<String>? = null
        val result = MediaStoreRefresher.refresh("/storage/emulated/0/a b.jpg") { cmd ->
            executed = cmd
            0
        }
        assertTrue(result.ok)
        assertEquals(0, result.exitCode)
        assertEquals(MediaStoreRefresher.command("/storage/emulated/0/a b.jpg"), executed)
    }

    @Test
    fun refreshReturnsFailureOnNonZeroExit() {
        val result = MediaStoreRefresher.refresh("/storage/emulated/0/a.jpg") { 1 }
        assertFalse(result.ok)
        assertEquals(1, result.exitCode)
        assertTrue(result.error!!.contains("exited with code 1"))
    }

    @Test
    fun refreshRejectsUnsafePathWithoutExecuting() {
        var called = false
        val result = MediaStoreRefresher.refresh("/a\nb") {
            called = true
            0
        }
        assertFalse(result.ok)
        assertFalse(called)
        assertTrue(result.error!!.contains("Unsafe path"))
    }
}
