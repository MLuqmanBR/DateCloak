package com.datecloak.engine.fs

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

data class FileTimes(
    val atimeEpochSeconds: Long,
    val mtimeEpochSeconds: Long,
    val size: Long,
    val isRegularFile: Boolean,
)

/**
 * Exact-second atime/mtime writes using NIO attribute view with NOFOLLOW_LINKS.
 * This class is also used inside the Shizuku UserService (shell UID 2000).
 */
class FileTimeEngine {

    fun read(path: Path): FileTimes? {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        return FileTimes(
            atimeEpochSeconds = attrs.lastAccessTime().to(TimeUnit.SECONDS),
            mtimeEpochSeconds = attrs.lastModifiedTime().to(TimeUnit.SECONDS),
            size = attrs.size(),
            isRegularFile = attrs.isRegularFile,
        )
    }

    /**
     * Sets both atime and mtime to [epochSeconds]. Refuses symlinks, non-regular
     * files and read-only files; verifies the stored values afterward.
     */
    fun setAtimeMtime(path: Path, epochSeconds: Long): FileTimes {
        if (Files.isSymbolicLink(path)) {
            throw IOException("Refusing to set timestamps through a symlink: $path")
        }
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("File does not exist: $path")
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Not a regular file: $path")
        }
        if (!path.toFile().canWrite()) {
            throw IOException("File is read-only — cannot safely set timestamps: $path")
        }
        val view = Files.getFileAttributeView(
            path,
            BasicFileAttributeView::class.java,
            LinkOption.NOFOLLOW_LINKS,
        ) ?: throw IOException("Filesystem does not provide basic file attributes: $path")
        val time = FileTime.from(epochSeconds, TimeUnit.SECONDS)
        view.setTimes(time, time, null)
        val after = read(path) ?: throw IOException("File disappeared after setting times: $path")
        if (after.atimeEpochSeconds != epochSeconds || after.mtimeEpochSeconds != epochSeconds) {
            throw IOException(
                "Filesystem did not store exact timestamps: wanted atime/mtime=$epochSeconds, " +
                    "got atime=${after.atimeEpochSeconds} mtime=${after.mtimeEpochSeconds}",
            )
        }
        return after
    }
}
