package com.datecloak.engine.fs

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths

data class GuardResult(val allowed: Boolean, val reason: String? = null)

/**
 * Restricts every engine write to user storage roots (/storage/emulated/0 and
 * removable volume roots by default) and blocks traversal/symlink escapes.
 */
class PathGuard(
    private val allowedRoots: List<Path> = defaultAllowedRoots(),
    private val forbiddenRoots: List<Path> = defaultForbiddenRoots(),
) {
    fun check(path: Path): GuardResult {
        if (path.any { it.toString() == ".." }) {
            return GuardResult(false, "Path traversal is not allowed: $path")
        }
        val absolute = path.toAbsolutePath().normalize()
        val normalizedAllowed = allowedRoots.map { it.toAbsolutePath().normalize() }
        if (normalizedAllowed.none { absolute.startsWith(it) }) {
            return GuardResult(false, "Path is outside allowed storage roots: $absolute")
        }
        if (forbiddenRoots.any { absolute.startsWith(it.toAbsolutePath().normalize()) }) {
            return GuardResult(false, "Path is in a protected system location: $absolute")
        }
        if (Files.exists(absolute, LinkOption.NOFOLLOW_LINKS)) {
            val real = try {
                absolute.toRealPath()
            } catch (e: Exception) {
                return GuardResult(false, "Cannot resolve path: ${e.message}")
            }
            if (normalizedAllowed.none { root ->
                    val realRoot = try { root.toRealPath() } catch (_: Exception) { root }
                    real.startsWith(realRoot)
                }
            ) {
                return GuardResult(false, "Symlink resolves outside allowed storage roots: $absolute")
            }
        }
        return GuardResult(true)
    }

    fun requireAllowed(path: Path) {
        val result = check(path)
        if (!result.allowed) throw SecurityException(result.reason)
    }

    companion object {
        fun defaultAllowedRoots(): List<Path> {
            val roots = mutableListOf(Paths.get("/storage/emulated/0"))
            val storage = File("/storage")
            storage.listFiles()
                ?.filter { it.name.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) }
                ?.forEach { roots.add(it.toPath()) }
            return roots
        }

        fun defaultForbiddenRoots(): List<Path> = listOf(
            "/system", "/data", "/proc", "/sys", "/dev",
        ).map { Paths.get(it) }
    }
}
