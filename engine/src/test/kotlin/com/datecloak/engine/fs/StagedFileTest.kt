package com.datecloak.engine.fs

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

class StagedFileTest {
    private lateinit var root: Path
    private lateinit var work: Path
    private val times = FileTimeEngine()
    private val sentinel = 981_173_106L // 2001-02-03 04:05:06 UTC
    private val target = 1_797_519_899L // 2026-12-17 20:34:59 IST
    private val originalBytes = "ORIGINAL CONTENT — DateCloak staged transaction test\n".toByteArray()
    private val patchedBytes = "PATCHED CONTENT — DateCloak staged transaction test!\n".toByteArray()

    @Before
    fun setUp() {
        root = Files.createTempDirectory("datecloak-stage-root-")
        work = Files.createDirectory(root.resolve("work"))
    }

    @After
    fun tearDown() {
        root.toFile().walkBottomUp().forEach { it.delete() }
    }

    private fun guard() = PathGuard(allowedRoots = listOf(root), forbiddenRoots = emptyList())

    private fun createOriginal(name: String = "target.bin"): Path {
        val file = work.resolve(name)
        Files.write(file, originalBytes)
        times.setAtimeMtime(file, sentinel)
        return file
    }

    private fun leftovers(): List<String> =
        Files.list(work).use { stream -> stream.map { it.fileName.toString() }.toList() }
            .filter { it.startsWith(".datecloak-") }

    private fun verifier(checkTargetTime: Boolean = true): (Path) -> Boolean = { p ->
        val bytesOk = Files.readAllBytes(p).contentEquals(patchedBytes)
        val timeOk = !checkTargetTime ||
            Files.getLastModifiedTime(p).to(TimeUnit.SECONDS) == target
        bytesOk && timeOk
    }

    @Test
    fun successfulCommitReplacesAtomicallyAndCleansUp() {
        val original = createOriginal()
        val inodeBefore = Files.readAttributes(original, java.nio.file.attribute.BasicFileAttributes::class.java).fileKey()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        assertTrue(tmp.fileName.toString().startsWith(".datecloak-"))
        assertTrue(tmp.fileName.toString().endsWith(".tmp"))
        assertEquals(original.parent, tmp.parent)
        assertArrayEquals(originalBytes, Files.readAllBytes(tmp))
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)

        val result = staged.commit(verifier())
        assertTrue(result.error, result.success)
        assertArrayEquals(patchedBytes, Files.readAllBytes(original))
        assertEquals(target, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        assertEquals(target, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        val inodeAfter = Files.readAttributes(original, java.nio.file.attribute.BasicFileAttributes::class.java).fileKey()
        if (inodeBefore != null && inodeAfter != null) assertNotEquals(inodeBefore, inodeAfter)
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun keepBackupRetainsOriginalCopy() {
        val original = createOriginal()
        val staged = StagedFile(
            original, target, guard(), StagedOptions(keepBackup = true, minimumFreeBytes = 0),
        )
        val tmp = staged.workspace()
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
        val result = staged.commit(verifier())
        assertTrue(result.error, result.success)
        val backup = result.backupPath
        assertNotNull(backup)
        assertTrue(Files.exists(backup!!))
        assertArrayEquals(originalBytes, Files.readAllBytes(backup))
        assertArrayEquals(patchedBytes, Files.readAllBytes(original))
        assertEquals(1, leftovers().count { it.endsWith(".bak") })
    }

    @Test
    fun manualRollbackBeforeCommitLeavesOriginalUntouched() {
        val original = createOriginal()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
        assertTrue(staged.rollback())
        assertArrayEquals(originalBytes, Files.readAllBytes(original))
        assertEquals(sentinel, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun faultAfterPreflightLeavesOriginalUntouched() {
        assertFaultRestores(StagedCheckpoint.AFTER_PREFLIGHT, failsDuringWorkspace = true)
    }

    @Test
    fun faultAfterCopyLeavesOriginalUntouched() {
        assertFaultRestores(StagedCheckpoint.AFTER_COPY, failsDuringWorkspace = true)
    }

    @Test
    fun faultAfterApplyRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.AFTER_APPLY)
    }

    @Test
    fun faultBeforeVerifyTempRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.BEFORE_VERIFY_TEMP)
    }

    @Test
    fun faultAfterVerifyTempRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.AFTER_VERIFY_TEMP)
    }

    @Test
    fun faultAfterBackupRenameRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.AFTER_BACKUP_RENAME)
    }

    @Test
    fun faultAfterTempRenameRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.AFTER_TEMP_RENAME)
    }

    @Test
    fun faultBeforeFinalVerifyRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.BEFORE_FINAL_VERIFY)
    }

    @Test
    fun faultAfterFinalVerifyRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.AFTER_FINAL_VERIFY)
    }

    @Test
    fun faultBeforeCleanupRestoresOriginal() {
        assertFaultRestores(StagedCheckpoint.BEFORE_CLEANUP)
    }

    private fun assertFaultRestores(checkpoint: StagedCheckpoint, failsDuringWorkspace: Boolean = false) {
        val original = createOriginal()
        val hook = StagedHook { if (it == checkpoint) throw IOException("injected $it") }
        val staged = StagedFile(
            original, target, guard(), StagedOptions(minimumFreeBytes = 0), listOf(hook),
        )
        if (failsDuringWorkspace) {
            assertThrows(IOException::class.java) { staged.workspace() }
        } else {
            val tmp = staged.workspace()
            Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
            val result = staged.commit(verifier())
            assertFalse("Expected fault $checkpoint to fail", result.success)
            assertTrue(result.error!!.contains("injected") || result.error!!.contains("rollback", ignoreCase = true))
        }
        assertArrayEquals("Original bytes after fault $checkpoint", originalBytes, Files.readAllBytes(original))
        assertEquals("Original mtime after fault $checkpoint", sentinel, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        assertTrue("No staging leftovers after fault $checkpoint: ${leftovers()}", leftovers().isEmpty())
    }

    @Test
    fun stagingVerificationFailureLeavesOriginalUntouched() {
        val original = createOriginal()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
        val result = staged.commit { false }
        assertFalse(result.success)
        assertTrue(result.error!!.contains("Verification"))
        assertArrayEquals(originalBytes, Files.readAllBytes(original))
        assertEquals(sentinel, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun finalVerificationFailureRollsBackToOriginal() {
        val original = createOriginal()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
        var calls = 0
        val result = staged.commit { path ->
            calls++
            if (calls == 1) {
                // First (staging) verification passes.
                Files.readAllBytes(path).contentEquals(patchedBytes)
            } else {
                false
            }
        }
        assertEquals(2, calls)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("Final path verification failed"))
        assertArrayEquals(originalBytes, Files.readAllBytes(original))
        assertEquals(sentinel, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun verifierExceptionRollsBackToOriginal() {
        val original = createOriginal()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
        val result = staged.commit { throw IllegalStateException("decoder exploded") }
        assertFalse(result.success)
        assertTrue(result.error!!.contains("decoder exploded"))
        assertArrayEquals(originalBytes, Files.readAllBytes(original))
        assertEquals(sentinel, Files.getLastModifiedTime(original).to(TimeUnit.SECONDS))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun symlinkTargetIsRejected() {
        val real = createOriginal("real.bin")
        val link = work.resolve("link.bin")
        Files.createSymbolicLink(link, real)
        val staged = StagedFile(link, target, guard(), StagedOptions(minimumFreeBytes = 0))
        assertThrows(IOException::class.java) { staged.workspace() }
        assertTrue(Files.isSymbolicLink(link))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun outsideAllowedRootIsRejected() {
        val outside = Files.createTempFile("datecloak-outside-", ".bin")
        try {
            Files.write(outside, originalBytes)
            val staged = StagedFile(outside, target, guard(), StagedOptions(minimumFreeBytes = 0))
            assertThrows(SecurityException::class.java) { staged.workspace() }
            assertArrayEquals(originalBytes, Files.readAllBytes(outside))
        } finally {
            Files.deleteIfExists(outside)
        }
    }

    @Test
    fun readOnlyDirectoryGivesClearError() {
        assumeTrue("Root user bypasses POSIX directory permissions", System.getProperty("user.name") != "root")
        val original = createOriginal()
        Files.setPosixFilePermissions(work, PosixFilePermissions.fromString("r-xr-xr-x"))
        try {
            val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
            val e = assertThrows(IOException::class.java) { staged.workspace() }
            assertTrue(e.message!!.contains("not writable"))
        } finally {
            Files.setPosixFilePermissions(work, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    @Test
    fun nonRegularTargetIsRejected() {
        val dirTarget = Files.createDirectory(work.resolve("subdir"))
        val staged = StagedFile(dirTarget, target, guard(), StagedOptions(minimumFreeBytes = 0))
        assertThrows(IOException::class.java) { staged.workspace() }
    }

    @Test
    fun commitWithoutWorkspaceFailsCleanly() {
        val original = createOriginal()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val result = staged.commit { true }
        assertFalse(result.success)
        assertTrue(result.error!!.contains("Workspace not prepared"))
    }

    @Test
    fun unchangedOriginalAfterSuccessHasTargetTimes() {
        val original = createOriginal()
        val staged = StagedFile(original, target, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, patchedBytes, StandardOpenOption.TRUNCATE_EXISTING)
        val result = staged.commit(verifier())
        assertTrue(result.success)
        val read = times.read(original)
        assertNotNull(read)
        assertEquals(target, read!!.mtimeEpochSeconds)
        assertEquals(target, read.atimeEpochSeconds)
        assertTrue(Files.exists(original, LinkOption.NOFOLLOW_LINKS))
    }
}
