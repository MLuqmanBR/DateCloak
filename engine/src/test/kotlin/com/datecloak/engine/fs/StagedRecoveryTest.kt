package com.datecloak.engine.fs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties

class StagedRecoveryTest {
    private lateinit var work: Path

    @Before
    fun setUp() {
        work = Files.createTempDirectory("datecloak-recovery-")
    }

    private fun guard() = PathGuard(allowedRoots = listOf(work), forbiddenRoots = emptyList())

    private fun leftovers(): List<String> = Files.list(work).use { s ->
        s.map { it.fileName.toString() }.filter { it.startsWith(".datecloak-") }.toList()
    }

    private fun original(): Path {
        val f = work.resolve("photo.jpg")
        Files.write(f, "ORIGINAL-BYTES".toByteArray())
        return f
    }

    private fun journalProps(): Properties {
        val journal = Files.list(work).use { s ->
            s.filter { it.fileName.toString().endsWith(".journal") }.findFirst().orElseThrow()
        }
        val p = Properties()
        FileInputStream(journal.toFile()).use { p.load(it) }
        return p
    }

    @Test
    fun crashBeforeSwapCleansTempAndJournalWithoutTouchingOriginal() {
        val original = original()
        val staged = StagedFile(original, 1797519899L, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, "PARTIAL".toByteArray(), StandardOpenOption.TRUNCATE_EXISTING)
        val result = StagedRecovery.recoverDirectory(work, guard())
        assertTrue(result.errors.isEmpty())
        assertArrayEquals("ORIGINAL-BYTES".toByteArray(), Files.readAllBytes(original))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun crashAfterBackupRenameRestoresOriginal() {
        val original = original()
        val staged = StagedFile(original, 1797519899L, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, "NEW-VERIFIED".toByteArray(), StandardOpenOption.TRUNCATE_EXISTING)
        val props = journalProps()
        val bak = Path.of(props.getProperty("bak"))
        Files.move(original, bak, StandardCopyOption.ATOMIC_MOVE)
        // Process dies here: original missing, backup holds the only copy.
        val result = StagedRecovery.recoverDirectory(work, guard())
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertArrayEquals("ORIGINAL-BYTES".toByteArray(), Files.readAllBytes(original))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun crashAfterTempRenameRollsBackToPreJobOriginal() {
        val original = original()
        val staged = StagedFile(original, 1797519899L, guard(), StagedOptions(minimumFreeBytes = 0))
        val tmp = staged.workspace()
        Files.write(tmp, "NEW-UNVERIFIED".toByteArray(), StandardOpenOption.TRUNCATE_EXISTING)
        val props = journalProps()
        val bak = Path.of(props.getProperty("bak"))
        Files.move(original, bak, StandardCopyOption.ATOMIC_MOVE)
        Files.move(tmp, original, StandardCopyOption.ATOMIC_MOVE)
        val result = StagedRecovery.recoverDirectory(work, guard())
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertArrayEquals("ORIGINAL-BYTES".toByteArray(), Files.readAllBytes(original))
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun recoveryRefusesJournalEscapingDirectory() {
        val original = original()
        val staged = StagedFile(original, 1797519899L, guard(), StagedOptions(minimumFreeBytes = 0))
        staged.workspace()
        val journal = Files.list(work).use { s ->
            s.filter { it.fileName.toString().endsWith(".journal") }.findFirst().orElseThrow()
        }
        val p = Properties()
        p.setProperty("original", "/etc/passwd")
        p.setProperty("tmp", work.resolve(".datecloak-evil.tmp").toString())
        p.setProperty("bak", work.resolve(".datecloak-evil.bak").toString())
        Files.newOutputStream(journal).use { p.store(it, "tampered") }
        val result = StagedRecovery.recoverDirectory(work, guard())
        assertTrue(result.errors.isNotEmpty())
        assertEquals(2, leftovers().size)
        assertTrue(leftovers().any { it.endsWith(".journal") })
        assertTrue(leftovers().any { it.endsWith(".tmp") })
        assertTrue(Files.readAllBytes(original).contentEquals("ORIGINAL-BYTES".toByteArray()))
    }
}
