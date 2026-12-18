package com.datecloak.engine.fs

import java.io.FileInputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

data class RecoveryResult(
    val restored: List<String> = emptyList(),
    val cleaned: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
)

/**
 * Crash recovery for staged transactions. Journals are written only by
 * StagedFile and name the exact original, temp and backup files. Recovery
 * touches nothing else, never follows symlinks, and restores the pre-job
 * original whenever a backup exists. Incomplete transactions are rolled back
 * conservatively so no partially verified file survives.
 */
object StagedRecovery {
    private const val PREFIX = ".datecloak-"
    private const val SUFFIX = ".journal"

    fun recoverDirectory(directory: Path, guard: PathGuard? = null): RecoveryResult {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return RecoveryResult()
        if (Files.isSymbolicLink(directory)) return RecoveryResult(errors = listOf("Refusing symlink directory: $directory"))
        val dir = try { directory.toRealPath() } catch (_: Exception) { directory.toAbsolutePath() }
        val journals = try {
            Files.list(dir).use { stream ->
                stream.filter { p ->
                    val name = p.fileName.toString()
                    name.startsWith(PREFIX) && name.endsWith(SUFFIX) &&
                        Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(p)
                }.toList()
            }
        } catch (e: Exception) {
            return RecoveryResult(errors = listOf("Cannot scan $dir: ${e.message}"))
        }
        val restored = mutableListOf<String>()
        val cleaned = mutableListOf<String>()
        val errors = mutableListOf<String>()
        for (journal in journals) {
            try {
                val props = Properties()
                FileInputStream(journal.toFile()).use { props.load(it) }
                val original = props.getProperty("original")?.let { Path.of(it) } ?: throw IOException("journal missing original")
                val tmp = props.getProperty("tmp")?.let { Path.of(it) } ?: throw IOException("journal missing tmp")
                val bak = props.getProperty("bak")?.let { Path.of(it) } ?: throw IOException("journal missing bak")
                fun validName(p: Path): Boolean {
                    val n = p.fileName?.toString() ?: return false
                    return n.startsWith(PREFIX)
                }
                if (!validName(tmp) || !validName(bak)) throw IOException("journal lists unexpected file names")
                if (original.toAbsolutePath().normalize().parent != dir ||
                    tmp.toAbsolutePath().normalize().parent != dir ||
                    bak.toAbsolutePath().normalize().parent != dir) {
                    throw IOException("journal paths escape directory")
                }
                if (Files.isSymbolicLink(original) || Files.isSymbolicLink(tmp) || Files.isSymbolicLink(bak)) {
                    throw IOException("journal target is a symlink")
                }
                guard?.let { it.requireAllowed(original) }
                if (Files.exists(bak, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isRegularFile(bak, LinkOption.NOFOLLOW_LINKS)) throw IOException("backup is not a regular file")
                    if (Files.exists(original, LinkOption.NOFOLLOW_LINKS)) {
                        if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS)) throw IOException("original is not a regular file")
                        Files.delete(original)
                    }
                    move(bak, original)
                    restored.add(original.toString())
                } else if (!Files.exists(original, LinkOption.NOFOLLOW_LINKS)) {
                    throw IOException("backup missing and original missing")
                }
                if (Files.exists(tmp, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isRegularFile(tmp, LinkOption.NOFOLLOW_LINKS)) throw IOException("temp is not a regular file")
                    Files.delete(tmp)
                    cleaned.add(tmp.toString())
                }
                Files.delete(journal)
            } catch (e: Exception) {
                errors.add("${journal.fileName}: ${e.message}")
            }
        }
        return RecoveryResult(restored, cleaned, errors)
    }

    private fun move(from: Path, to: Path) {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from, to)
        }
    }
}
