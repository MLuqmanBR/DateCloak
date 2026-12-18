package com.datecloak.engine.fs

import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties
import java.util.UUID

enum class StagedCheckpoint {
    AFTER_PREFLIGHT,
    AFTER_COPY,
    AFTER_APPLY,
    BEFORE_VERIFY_TEMP,
    AFTER_VERIFY_TEMP,
    AFTER_BACKUP_RENAME,
    AFTER_TEMP_RENAME,
    BEFORE_FINAL_VERIFY,
    AFTER_FINAL_VERIFY,
    BEFORE_CLEANUP,
}

fun interface StagedHook {
    fun onCheckpoint(checkpoint: StagedCheckpoint)
}

data class StagedOptions(
    val keepBackup: Boolean = false,
    val minimumFreeBytes: Long = 8L * 1024 * 1024,
)

data class StagedResult(
    val success: Boolean,
    val error: String? = null,
    val backupPath: Path? = null,
)

/**
 * Atomic replace transaction:
 * preflight -> copy original to same-dir .tmp -> engine edits .tmp -> target
 * times on .tmp -> verify .tmp -> original -> .bak -> .tmp -> original ->
 * verify final -> delete .bak -> done.
 *
 * Any failure after the swap restores the original from .bak. Only this
 * transaction's own UUID-named .tmp/.bak files are ever deleted.
 */
class StagedFile(
    private val originalPath: Path,
    private val targetEpochSeconds: Long? = null,
    private val guard: PathGuard = PathGuard(),
    private val options: StagedOptions = StagedOptions(),
    private val hooks: List<StagedHook> = emptyList(),
) {
    private enum class State { INIT, WORKSPACE, COMMITTED, FAILED }

    private val uuid: String = UUID.randomUUID().toString()
    private val fileTimes = FileTimeEngine()
    private var state: State = State.INIT
    private var workspacePath: Path? = null
    private var backupPath: Path? = null
    private var plannedBak: Path? = null
    private var journalPath: Path? = null

    val tempPath: Path? get() = workspacePath
    val backupFilePath: Path? get() = backupPath

    /**
     * Runs preflight checks and creates the same-directory staging copy.
     * The returned path can be edited by the format engine.
     */
    fun workspace(): Path {
        check(state == State.INIT) { "Staging workspace already prepared or transaction finished ($state)" }
        try {
            guard.requireAllowed(originalPath)
            if (Files.isSymbolicLink(originalPath)) {
                throw IOException("Refusing to stage a symlink: $originalPath")
            }
            if (!Files.exists(originalPath, LinkOption.NOFOLLOW_LINKS)) {
                throw IOException("Target does not exist: $originalPath")
            }
            if (!Files.isRegularFile(originalPath, LinkOption.NOFOLLOW_LINKS)) {
                throw IOException("Target is not a regular file: $originalPath")
            }
            val parent = originalPath.parent ?: throw IOException("Target has no parent directory")
            if (!Files.isDirectory(parent)) throw IOException("Target directory does not exist: $parent")
            if (!Files.isWritable(parent)) {
                throw IOException("Target directory is not writable: $parent")
            }
            val size = Files.size(originalPath)
            val usable = parent.toFile().usableSpace
            val required = size + options.minimumFreeBytes
            if (usable in 1 until required) {
                throw IOException(
                    "Not enough free space in $parent: need $required bytes, only $usable available",
                )
            }
            fire(StagedCheckpoint.AFTER_PREFLIGHT)
            val originalName = originalPath.fileName?.toString() ?: "file"
            val tmp = parent.resolve(".datecloak-$uuid-$originalName.tmp")
            val bak = parent.resolve(".datecloak-$uuid-$originalName.bak")
            plannedBak = bak
            try {
                writeJournal(parent, tmp, bak)
                copyStream(originalPath, tmp)
                fsyncFile(tmp)
                workspacePath = tmp
                state = State.WORKSPACE
                fire(StagedCheckpoint.AFTER_COPY)
                return tmp
            } catch (t: Throwable) {
                try { Files.deleteIfExists(tmp) } catch (_: Exception) {}
                deleteJournal()
                plannedBak = null
                workspacePath = null
                state = State.INIT
                throw t
            }
        } catch (t: Throwable) {
            if (state != State.WORKSPACE) state = State.INIT
            if (t is IOException || t is SecurityException) throw t
            throw IOException("Staging failed: ${t.message ?: t.javaClass.simpleName}", t)
        }
    }

    /**
     * Sets target times on the staging file, verifies the staging file,
     * atomically swaps it into place and verifies the final path. On any
     * failure the original is restored and a failure result is returned.
     */
    fun commit(verifier: (Path) -> Boolean): StagedResult {
        if (state != State.WORKSPACE || workspacePath == null) {
            return StagedResult(false, "Workspace not prepared")
        }
        val tmp = workspacePath!!
        val parent = tmp.parent
        try {
            targetEpochSeconds?.let { epoch ->
                fileTimes.setAtimeMtime(tmp, epoch)
                fsyncFile(tmp)
            }
            fire(StagedCheckpoint.AFTER_APPLY)

            fire(StagedCheckpoint.BEFORE_VERIFY_TEMP)
            if (!runVerifier(verifier, tmp, "Staging verification")) {
                throw IOException("Verification of staged file failed")
            }
            fire(StagedCheckpoint.AFTER_VERIFY_TEMP)

            val bak = plannedBak ?: parent.resolve(".datecloak-$uuid-${originalPath.fileName}.bak")
            move(originalPath, bak)
            backupPath = bak
            fire(StagedCheckpoint.AFTER_BACKUP_RENAME)

            move(tmp, originalPath)
            workspacePath = null
            fsyncDirectory(parent)
            fire(StagedCheckpoint.AFTER_TEMP_RENAME)

            fire(StagedCheckpoint.BEFORE_FINAL_VERIFY)
            if (!runVerifier(verifier, originalPath, "Final verification")) {
                throw IOException("Final path verification failed")
            }
            // Reading for verification can advance atime; restore exact target times
            // after the last read so the final state matches the requested moment.
            targetEpochSeconds?.let { epoch ->
                fileTimes.setAtimeMtime(originalPath, epoch)
                fsyncFile(originalPath)
            }
            fire(StagedCheckpoint.AFTER_FINAL_VERIFY)
            fire(StagedCheckpoint.BEFORE_CLEANUP)

            val retained: Path? = if (options.keepBackup) {
                bak
            } else {
                Files.deleteIfExists(bak)
                null
            }
            backupPath = retained
            deleteJournal()
            state = State.COMMITTED
            fsyncDirectory(parent)
            return StagedResult(success = true, backupPath = retained)
        } catch (t: Throwable) {
            val restored = rollbackInternal()
            state = State.FAILED
            val message = t.message ?: t.javaClass.simpleName
            return StagedResult(
                success = false,
                error = if (restored) message else "$message (ROLLBACK FAILED)",
                backupPath = backupPath,
            )
        }
    }

    /** Explicitly restores original from backup and removes staging leftovers. */
    fun rollback(): Boolean {
        val ok = rollbackInternal()
        if (state != State.COMMITTED) state = State.FAILED
        return ok
    }

    private fun rollbackInternal(): Boolean {
        var success = true
        try {
            val bak = backupPath
            if (bak != null && Files.exists(bak, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.exists(originalPath, LinkOption.NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(originalPath)
                }
                move(bak, originalPath)
                backupPath = null
            } else if (bak == null && state == State.WORKSPACE) {
                // Original was never moved; nothing to restore.
            } else if (bak == null && state == State.FAILED) {
                // No backup tracked; check original still exists.
                success = Files.exists(originalPath, LinkOption.NOFOLLOW_LINKS)
            }
            workspacePath?.let {
                if (Files.exists(it, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(it)
                workspacePath = null
            }
            backupPath?.let {
                // keepBackup path was already committed; do not delete on manual rollback?
                backupPath = it
            }
            if (success) deleteJournal()
            originalPath.parent?.let { fsyncDirectory(it) }
            return success
        } catch (_: Throwable) {
            return false
        }
    }

    private fun writeJournal(parent: Path, tmp: Path, bak: Path) {
        val journal = parent.resolve(".datecloak-$uuid.journal")
        journalPath = journal
        val props = Properties()
        props.setProperty("original", originalPath.toAbsolutePath().toString())
        props.setProperty("tmp", tmp.toAbsolutePath().toString())
        props.setProperty("bak", bak.toAbsolutePath().toString())
        FileOutputStream(journal.toFile()).use { out ->
            props.store(out, "DateCloak staged transaction journal")
            out.flush()
            out.fd.sync()
        }
        journalPath = journal
    }

    private fun deleteJournal() {
        val j = journalPath
        if (j != null) {
            try { Files.deleteIfExists(j) } catch (_: Exception) {}
            journalPath = null
        }
    }

    private fun runVerifier(verifier: (Path) -> Boolean, path: Path, label: String): Boolean {
        return try {
            verifier(path)
        } catch (t: Throwable) {
            throw IOException("$label threw: ${t.message ?: t.javaClass.simpleName}", t)
        }
    }

    private fun fire(checkpoint: StagedCheckpoint) {
        for (hook in hooks) hook.onCheckpoint(checkpoint)
    }

    private fun copyStream(source: Path, destination: Path) {
        Files.newInputStream(source).use { input ->
            FileOutputStream(destination.toFile()).use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
                output.fd.sync()
            }
        }
    }

    private fun fsyncFile(path: Path) {
        try {
            FileOutputStream(path.toFile(), true).use { it.fd.sync() }
        } catch (_: Exception) {
            // Some filesystems reject fsync on certain descriptors; the copy itself already completed.
        }
    }

    private fun fsyncDirectory(dir: Path) {
        try {
            FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
        } catch (_: Exception) {
            // Directory fsync is best-effort on filesystems that disallow opening directories.
        }
    }

    private fun move(from: Path, to: Path) {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from, to)
        }
    }
}
