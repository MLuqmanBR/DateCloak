package com.datecloak.engine.fs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class PathGuardTest {
    private lateinit var root: Path
    private lateinit var other: Path

    @Before
    fun setUp() {
        root = Files.createTempDirectory("datecloak-root-")
        other = Files.createTempDirectory("datecloak-other-")
    }

    @After
    fun tearDown() {
        root.toFile().walkBottomUp().forEach { it.delete() }
        other.toFile().walkBottomUp().forEach { it.delete() }
    }

    private fun guard() = PathGuard(
        allowedRoots = listOf(root),
        forbiddenRoots = listOf(root.resolve("protected")),
    )

    @Test
    fun pathInsideAllowedRootIsAllowed() {
        val file = root.resolve("DCIM/photo.jpg")
        Files.createDirectories(file.parent)
        Files.write(file, byteArrayOf(1))
        assertTrue(guard().check(file).allowed)
    }

    @Test
    fun pathOutsideAllowedRootsIsRejected() {
        val file = other.resolve("photo.jpg")
        Files.write(file, byteArrayOf(1))
        val result = guard().check(file)
        assertFalse(result.allowed)
        assertTrue(result.reason!!.contains("outside allowed storage roots"))
        assertThrows(SecurityException::class.java) { guard().requireAllowed(file) }
    }

    @Test
    fun traversalSegmentsAreRejected() {
        val traversal = Paths.get(root.toString(), "..", "escaped.jpg")
        val result = guard().check(traversal)
        assertFalse(result.allowed)
        assertTrue(result.reason!!.contains("traversal"))
    }

    @Test
    fun forbiddenSubtreeIsRejected() {
        val protectedDir = root.resolve("protected")
        Files.createDirectories(protectedDir)
        val file = protectedDir.resolve("secret.bin")
        Files.write(file, byteArrayOf(1))
        val result = guard().check(file)
        assertFalse(result.allowed)
        assertTrue(result.reason!!.contains("protected system location"))
    }

    @Test
    fun symlinkEscapingRootIsRejected() {
        val outside = other.resolve("outside.bin")
        Files.write(outside, byteArrayOf(1))
        val link = root.resolve("escape-link.bin")
        Files.createSymbolicLink(link, outside)
        val result = guard().check(link)
        assertFalse(result.allowed)
        assertTrue(result.reason!!.contains("Symlink resolves outside"))
    }

    @Test
    fun symlinkStayingInsideRootPassesGuardButStagedFileRejectsIt() {
        val real = root.resolve("real.bin")
        Files.write(real, byteArrayOf(1))
        val link = root.resolve("link.bin")
        Files.createSymbolicLink(link, real)
        assertTrue(guard().check(link).allowed)
        assertNotNull(guard().check(link).reason ?: "")
        val staged = StagedFile(link, guard = guard(), options = StagedOptions(minimumFreeBytes = 0))
        assertThrows(java.io.IOException::class.java) { staged.workspace() }
    }

    @Test
    fun defaultAllowedRootsContainPrimaryStorage() {
        assertTrue(PathGuard.defaultAllowedRoots().any { it.toString() == "/storage/emulated/0" })
    }

    @Test
    fun defaultForbiddenRootsContainSystemPaths() {
        val names = PathGuard.defaultForbiddenRoots().map { it.toString() }.toSet()
        assertEquals(setOf("/system", "/data", "/proc", "/sys", "/dev"), names)
    }
}
