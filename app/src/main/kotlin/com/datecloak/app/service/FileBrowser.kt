package com.datecloak.app.service

import com.datecloak.engine.FormatRegistry
import com.datecloak.engine.model.BridgeDirEntry
import com.datecloak.engine.model.BridgeListRequest
import com.datecloak.engine.model.BridgeListResponse
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.util.Magic
import java.io.File
import java.nio.file.Files

/**
 * Shell-identity directory listing. Every path is constrained to primary
 * shared storage or a removable volume root; symlinks are reported but never
 * followed. No write operations live here.
 */
class FileBrowser(
    private val allowedRoots: List<File> = defaultRoots(),
) {
    fun isAllowed(path: String): Boolean {
        if (path.isBlank() || path.contains('\u0000')) return false
        if (path.split('/').any { it == ".." }) return false
        val file = File(path)
        if (Files.isSymbolicLink(file.toPath())) return false
        val canonical = try { file.canonicalFile } catch (_: Exception) { return false }
        return allowedRoots.any { root ->
            val rc = try { root.canonicalFile } catch (_: Exception) { root.absoluteFile }
            canonical.path == rc.path || canonical.path.startsWith(rc.path + File.separator)
        }
    }

    fun listDir(requestJson: String): String {
        val request = try {
            EventJson.decode<BridgeListRequest>(requestJson)
        } catch (e: Exception) {
            return EventJson.encode(BridgeListResponse("", error = "Invalid request"))
        }
        if (!isAllowed(request.path)) {
            return EventJson.encode(BridgeListResponse(request.path, error = "Path is outside allowed shared storage"))
        }
        val dir = File(request.path)
        if (!dir.exists()) return EventJson.encode(BridgeListResponse(request.path, error = "Directory not found"))
        if (!dir.isDirectory) return EventJson.encode(BridgeListResponse(request.path, error = "Not a directory"))
        if (Files.isSymbolicLink(dir.toPath())) {
            return EventJson.encode(BridgeListResponse(request.path, error = "Symlink directories are refused"))
        }
        val children = try {
            dir.listFiles()?.toList() ?: emptyList()
        } catch (e: Exception) {
            return EventJson.encode(BridgeListResponse(request.path, error = "Cannot list directory: ${e.message}"))
        }
        val registry = FormatRegistry.Default
        val entries = children.mapNotNull { child ->
            try {
                val symlink = Files.isSymbolicLink(child.toPath())
                val isDir = child.isDirectory && !symlink
                val hidden = child.name.startsWith(".")
                var kind: com.datecloak.engine.model.FileKind? = null
                if (!isDir && !symlink && child.isFile) {
                    kind = try {
                        registry.support(Magic.probe(child).format).kind
                    } catch (_: Exception) {
                        null
                    }
                }
                BridgeDirEntry(
                    name = child.name,
                    isDir = isDir,
                    size = if (isDir) 0L else child.length(),
                    isSymlink = symlink,
                    hidden = hidden,
                    kind = kind,
                )
            } catch (_: Exception) {
                null
            }
        }.sortedWith(compareByDescending<BridgeDirEntry> { it.isDir }.thenBy { it.name.lowercase() })
        return EventJson.encode(BridgeListResponse(request.path, entries))
    }

    fun expandFiles(paths: List<String>, recursive: Boolean): List<String> {
        val out = LinkedHashSet<String>()
        for (path in paths) {
            if (!isAllowed(path)) continue
            val file = File(path)
            if (file.isFile && !Files.isSymbolicLink(file.toPath())) {
                out.add(file.path)
            } else if (recursive && file.isDirectory && !Files.isSymbolicLink(file.toPath())) {
                collectRecursive(file, out, 0)
            }
        }
        return out.toList()
    }

    private fun collectRecursive(dir: File, out: MutableSet<String>, depth: Int) {
        if (depth > 12) return
        val children = try { dir.listFiles()?.toList() ?: return } catch (_: Exception) { return }
        children.sortedBy { it.name }.forEach { child ->
            if (Files.isSymbolicLink(child.toPath())) return@forEach
            if (child.isDirectory) collectRecursive(child, out, depth + 1)
            else if (child.isFile && isAllowed(child.path)) out.add(child.path)
        }
    }

    companion object {
        fun defaultRoots(): List<File> {
            val roots = mutableListOf(File("/storage/emulated/0"))
            val storage = File("/storage")
            storage.listFiles()?.forEach { child ->
                val name = child.name
                if (name != "emulated" && name != "self" && child.isDirectory && !Files.isSymbolicLink(child.toPath())) {
                    roots.add(child)
                }
            }
            return roots
        }
    }
}
