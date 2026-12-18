package com.datecloak.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileBrowserTest {
    private val root: File = Files.createTempDirectory("datecloak-browser-").toFile()
    private val browser = FileBrowser(listOf(root))

    @Test
    fun listsDirectoriesFirstAndSkipsFollowingSymlinks() {
        File(root, "b.txt").writeText("bbb")
        File(root, "a.txt").writeText("a")
        File(root, "zdir").mkdirs()
        File(root, ".hidden").writeText("h")
        val symlink = File(root, "link.txt").toPath()
        Files.createSymbolicLink(symlink, File(root, "a.txt").toPath())
        val json = browser.listDir("""{"path":"${root.path}"}""")
        val names = Regex(""""name":"([^"]+)"""").findAll(json).map { it.groupValues[1] }.toList()
        assertEquals(listOf("zdir", ".hidden", "a.txt", "b.txt", "link.txt"), names)
        assertTrue(json.contains("\"isDir\":true"))
        assertTrue(json.contains("\"isSymlink\":true"))
        assertTrue(json.contains("\"hidden\":true"))
    }

    @Test
    fun rejectsTraversalAndOutsideRoots() {
        assertFalse(browser.isAllowed("/etc/passwd"))
        assertFalse(browser.isAllowed(root.path + "/../escape"))
        assertFalse(browser.isAllowed(root.path + "/sub/../../escape"))
        assertFalse(browser.isAllowed(root.path + "\u0000x"))
        assertTrue(browser.isAllowed(File(root, "a.txt").path))
        val resp = browser.listDir("""{"path":"/etc"}""")
        assertTrue(resp.contains("outside allowed shared storage"))
    }

    @Test
    fun expandFilesHandlesRecursiveDirectoriesAndSkipsSymlinks() {
        val sub = File(root, "sub").apply { mkdirs() }
        File(root, "one.jpg").writeText("1")
        File(sub, "two.jpg").writeText("2")
        File(sub, "three.txt").writeText("3")
        val outside = Files.createTempFile("datecloak-outside-", ".txt").toFile()
        try {
            Files.createSymbolicLink(File(sub, "escape.txt").toPath(), outside.toPath())
        } catch (_: Exception) {
        }
        assertEquals(listOf(File(root, "one.jpg").path), browser.expandFiles(listOf(File(root, "one.jpg").path), false))
        val all = browser.expandFiles(listOf(root.path), true)
        assertEquals(3, all.size)
        assertTrue(all.any { it.endsWith("sub/two.jpg") })
        assertFalse(all.any { it.endsWith("escape.txt") })
        outside.delete()
    }
}
