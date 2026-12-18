package com.datecloak.engine.fs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class FileTimeEngineTest {
    private lateinit var dir: Path
    private val engine = FileTimeEngine()
    private val sentinel = 981_173_106L // 2001-02-03 04:05:06 UTC
    private val target = 1_797_519_899L

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("datecloak-ft-")
    }

    @After
    fun tearDown() {
        dir.toFile().walkBottomUp().forEach { it.delete() }
    }

    private fun newFile(name: String = "sample.bin", bytes: ByteArray = "hello".toByteArray()): Path {
        val p = dir.resolve(name)
        Files.write(p, bytes)
        return p
    }

    @Test
    fun setAtimeMtimeStoresExactSeconds() {
        val file = newFile()
        val after = engine.setAtimeMtime(file, sentinel)
        assertEquals(sentinel, after.mtimeEpochSeconds)
        assertEquals(sentinel, after.atimeEpochSeconds)
        assertEquals(5L, after.size)
        assertTrue(after.isRegularFile)

        val raw = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes::class.java)
        assertEquals(sentinel, raw.lastModifiedTime().to(TimeUnit.SECONDS))
        assertEquals(sentinel, raw.lastAccessTime().to(TimeUnit.SECONDS))
        assertEquals(0L, raw.lastModifiedTime().to(TimeUnit.NANOSECONDS) % 1_000_000_000L)
    }

    @Test
    fun secondSetOverwritesBothTimes() {
        val file = newFile()
        engine.setAtimeMtime(file, sentinel)
        val after = engine.setAtimeMtime(file, target)
        assertEquals(target, after.mtimeEpochSeconds)
        assertEquals(target, after.atimeEpochSeconds)
        assertEquals(target, engine.read(file)?.mtimeEpochSeconds)
    }

    @Test
    fun readMissingReturnsNull() {
        assertNull(engine.read(dir.resolve("missing.bin")))
    }

    @Test
    fun symlinkIsRefused() {
        val real = newFile("real.bin")
        val link = dir.resolve("link.bin")
        Files.createSymbolicLink(link, real)
        assertTrue(Files.isSymbolicLink(link))
        assertThrows(IOException::class.java) { engine.setAtimeMtime(link, target) }
        // Real file's times were not touched through the link.
        val attrs = Files.readAttributes(real, java.nio.file.attribute.BasicFileAttributes::class.java)
        assertTrue(attrs.lastModifiedTime().to(TimeUnit.SECONDS) != target)
        assertFalse(engine.read(link)!!.isRegularFile)
    }

    @Test
    fun nonRegularFileIsRefused() {
        val sub = dir.resolve("subdir")
        Files.createDirectory(sub)
        assertThrows(IOException::class.java) { engine.setAtimeMtime(sub, target) }
    }

    @Test
    fun missingFileIsRefused() {
        assertThrows(IOException::class.java) { engine.setAtimeMtime(dir.resolve("nope.bin"), target) }
    }

    @Test
    fun readOnlyFileIsRefusedWithClearError() {
        val file = newFile("readonly.bin")
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--r--r--"))
        try {
            val e = assertThrows(IOException::class.java) { engine.setAtimeMtime(file, target) }
            assertNotNull(e.message)
            assertTrue(e.message!!.contains("read-only"))
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"))
        }
    }
}
