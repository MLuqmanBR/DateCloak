package com.datecloak.engine.fs

/**
 * Refreshes MediaStore via the shell `content call` command that is proven to
 * work from the Shizuku UserService context. Paths are always single-quoted.
 */
object MediaStoreRefresher {
    data class RefreshResult(
        val ok: Boolean,
        val exitCode: Int? = null,
        val commandLine: String,
        val error: String? = null,
    )

    /** POSIX single-quote escaping; rejects newlines and NUL outright. */
    fun shellQuote(value: String): String {
        if (value.any { it == '\n' || it == '\r' || it == '\u0000' }) {
            throw IllegalArgumentException("Unsafe path: newline, carriage return or NUL is not allowed")
        }
        return "'" + value.replace("'", "'\\''") + "'"
    }

    fun commandLine(path: String): String =
        "content call --uri content://media --method scan_file --arg " + shellQuote(path)

    fun command(path: String): List<String> =
        listOf("/system/bin/sh", "-c", commandLine(path))

    fun refresh(path: String, executor: (List<String>) -> Int = ::runProcess): RefreshResult {
        val line = try {
            commandLine(path)
        } catch (e: IllegalArgumentException) {
            return RefreshResult(false, null, "", e.message)
        }
        return try {
            val exit = executor(command(path))
            if (exit == 0) {
                RefreshResult(true, 0, line)
            } else {
                RefreshResult(false, exit, line, "MediaStore scan_file exited with code $exit")
            }
        } catch (t: Throwable) {
            RefreshResult(false, null, line, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun runProcess(command: List<String>): Int {
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        process.inputStream.use { it.readBytes() }
        return process.waitFor()
    }
}
