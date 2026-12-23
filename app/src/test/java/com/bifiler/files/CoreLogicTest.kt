package com.bifiler.files

import com.bifiler.files.model.Locators
import com.bifiler.files.util.FileOps
import com.bifiler.files.util.FormatUtils
import com.bifiler.files.util.RootShell
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CoreLogicTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun formatSizeAndKind() {
        assertEquals("0 B", FormatUtils.formatSize(0))
        assertEquals("512 B", FormatUtils.formatSize(512))
        assertEquals("1.0 KB", FormatUtils.formatSize(1024))
        assertEquals("1.0 MB", FormatUtils.formatSize(1024L * 1024))
        assertEquals(FormatUtils.Kind.APK, FormatUtils.kindOf("app-release.APK", false))
        assertEquals(FormatUtils.Kind.IMAGE, FormatUtils.kindOf("photo.jpg", false))
        assertEquals(FormatUtils.Kind.DIR, FormatUtils.kindOf("anything.zip", true))
    }

    @Test
    fun locatorsNavigation() {
        assertEquals("local:/storage/emulated/0", Locators.parentOf(Locators.local("/storage/emulated/0/Download")))
        assertEquals("local:/", Locators.parentOf(Locators.local("/storage")))
        assertNull(Locators.parentOf(Locators.local("/")))
        val zipLoc = Locators.zip("/tmp/a.zip", "docs/inner/")
        assertEquals("zip:/tmp/a.zip!/docs/", Locators.parentOf(zipLoc))
        assertEquals("local:/tmp", Locators.parentOf(Locators.zip("/tmp/a.zip", "")))
        assertEquals("ftp://c1/a", Locators.parentOf(Locators.ftp("c1", "/a/b")))
        assertEquals("ftp://c1/", Locators.parentOf(Locators.ftp("c1", "/a")))
        assertNull(Locators.parentOf(Locators.ftp("c1", "/")))
    }

    @Test
    fun zipRoundTripAndVirtualListing() {
        val root = temp.newFolder("src")
        val sub = File(root, "子目录").apply { mkdirs() }
        File(sub, "你好 world.txt").writeText("hello 世界", Charsets.UTF_8)
        File(root, "note.md").writeText("# test", Charsets.UTF_8)
        val hidden = File(root, ".hidden.txt").apply { writeText("secret") }

        val zipFile = File(temp.root, "out.zip")
        FileOps.zipFiles(listOf(sub, File(root, "note.md"), hidden), zipFile)
        assertTrue(zipFile.length() > 0)

        val top = FileOps.listZip(zipFile.absolutePath, "", showHidden = false)
        assertTrue(top.none { it.name.startsWith(".") })
        assertTrue(top.any { it.name == "子目录" && it.isDir })
        assertTrue(top.any { it.name == "note.md" })

        val subItems = FileOps.listZip(zipFile.absolutePath, "子目录", showHidden = true)
        assertTrue(subItems.any { it.name == "你好 world.txt" })

        val dest = temp.newFolder("extracted")
        val count = FileOps.extractZip(zipFile.absolutePath, dest)
        assertTrue(count >= 3)
        val extracted = File(dest, "子目录/你好 world.txt")
        assertTrue(extracted.exists())
        assertEquals("hello 世界", extracted.readText(Charsets.UTF_8))
        assertTrue(File(dest, "note.md").exists())
        assertTrue(File(dest, ".hidden.txt").exists())

        val singleOut = FileOps.extractZipEntryTo(zipFile.absolutePath, "子目录/你好 world.txt", temp.newFolder("single"))
        assertEquals("hello 世界", singleOut.readText(Charsets.UTF_8))
    }

    @Test
    fun zipSlipIsBlocked() {
        val evilZip = File(temp.root, "evil.zip")
        ZipOutputStream(evilZip.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("../evil_pwn.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("sub/../../evil_pwn2.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }
        val dest = temp.newFolder("safe_dest")
        assertThrows(IOException::class.java) {
            FileOps.extractZip(evilZip.absolutePath, dest)
        }
        assertFalse(File(temp.root, "evil_pwn.txt").exists())
        assertFalse(File(dest.parentFile, "evil_pwn2.txt").exists())
    }

    @Test
    fun rootLsParserHandlesLinksHiddenAndSpaces() {
        val sample = """
            total 128
            drwxr-xr-x 2 root root 4096 Dec 23 16:03 .
            drwxr-xr-x 10 root root 4096 Dec 22 10:00 ..
            drwx------ 3 u0_a1 u0_a1 4096 Nov 12 2025 Android
            -rw-rw-r-- 1 u0_a1 u0_a1 1024 Dec 23 12:00 my file.txt
            -rw-rw-r-- 1 root root 55 Dec 23 12:01 .secret
            lrwxrwxrwx 1 root root 11 Dec 20 09:00 sdcard -> /storage/self
        """.trimIndent()
        val items = RootShell.parseLsOutput("/", sample, showHidden = false)
        val names = items.map { it.name }
        assertTrue(names.containsAll(listOf("Android", "my file.txt", "sdcard")))
        assertFalse(names.contains(".secret"))
        val dir = items.first { it.name == "Android" }
        assertTrue(dir.isDir)
        assertEquals(Locators.local("/Android"), dir.locator)
        val withHidden = RootShell.parseLsOutput("/data", sample, showHidden = true)
        assertTrue(withHidden.any { it.name == ".secret" && it.locator == "local:/data/.secret" })
    }

    @Test
    fun deepNestedDirectories_doNotStackOverflow_andSearchRespectsDepth() {
        val root = java.nio.file.Files.createTempDirectory("bifiler_deep").toFile()
        try {
            var cur = root
            // Create 60 nested directories; search must stop safely and computeSize must terminate
            for (i in 0 until 60) {
                cur = File(cur, "d$i")
                cur.mkdirs()
            }
            File(cur, "target_at_bottom.txt").writeText("hi")
            val found = com.bifiler.files.util.FileOps.searchLocal(root, "target_at_bottom", true, 500)
            assertTrue(found.isEmpty())
            assertTrue(com.bifiler.files.util.FileOps.computeSize(root) >= 0L)
        } finally {
            root.deleteRecursively()
        }
    }
}
