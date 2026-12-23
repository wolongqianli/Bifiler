package com.bifiler.files.util

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileOps {
    interface ProgressCallback {
        fun onProgress(currentFile: String, doneBytes: Long, totalBytes: Long, doneItems: Int, totalItems: Int)
        fun isCancelled(): Boolean = false
    }

    fun uniqueFile(dir: File, desiredName: String): File {
        val first = File(dir, desiredName)
        if (!first.exists()) return first
        val dot = desiredName.lastIndexOf('.')
        val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    private fun isSymlink(f: File): Boolean {
        return try {
            java.nio.file.Files.isSymbolicLink(f.toPath())
        } catch (_: Throwable) { false }
    }

    fun computeSize(file: File): Long = computeSizeInternal(file, 0, HashSet())

    private fun computeSizeInternal(file: File, depth: Int, activeAncestors: MutableSet<String>): Long {
        if (depth > 48) return 0L
        if (!file.isDirectory || isSymlink(file)) return try { if (file.exists() && !file.isDirectory) file.length() else 0L } catch (_: Throwable) { 0L }
        val key = try { file.canonicalPath } catch (_: Exception) { file.absolutePath }
        if (!activeAncestors.add(key)) return 0L
        try {
            var total = 0L
            val children = try { file.listFiles() } catch (_: Throwable) { null } ?: return 0L
            for (c in children) total += computeSizeInternal(c, depth + 1, activeAncestors)
            return total
        } finally {
            activeAncestors.remove(key)
        }
    }

    fun copyLocal(src: File, dstDir: File, cb: ProgressCallback? = null, overwrite: Boolean = false): File {
        if (!dstDir.exists() && !dstDir.mkdirs()) throw IOException("无法创建目标目录: ${dstDir.absolutePath}")
        val dst = if (overwrite) File(dstDir, src.name) else uniqueFile(dstDir, src.name)
        val canonicalSrc = src.canonicalPath
        val canonicalDstDir = dstDir.canonicalPath
        if (src.isDirectory && canonicalDstDir.startsWith(canonicalSrc + File.separator)) {
            throw IOException("不能把文件夹复制到它自己内部: ${src.name}")
        }
        val total = computeSize(src)
        val counter = longArrayOf(0L)
        val items = intArrayOf(0, countItems(src))
        copyRecursive(src, dst, counter, total, items, cb)
        return dst
    }

    fun moveLocal(src: File, dstDir: File, cb: ProgressCallback? = null, overwrite: Boolean = false): File {
        if (!dstDir.exists()) dstDir.mkdirs()
        val target = File(dstDir, src.name)
        if (target.exists() && !overwrite) {
            val dst = copyLocal(src, dstDir, cb, false)
            deleteLocal(src, cb)
            return dst
        }
        if (src.renameTo(target)) {
            cb?.onProgress(src.name, 0, 0, 1, 1)
            return target
        }
        val dst = copyLocal(src, dstDir, cb, overwrite)
        deleteLocal(src, cb)
        return dst
    }

    fun deleteLocal(file: File, cb: ProgressCallback? = null): Boolean {
        return deleteLocalInternal(file, cb, 0)
    }

    private fun deleteLocalInternal(file: File, cb: ProgressCallback?, depth: Int): Boolean {
        if (depth > 48) return false
        if (!file.exists()) return true
        if (file.isDirectory && !isSymlink(file)) {
            val children = try { file.listFiles() } catch (_: Throwable) { null } ?: emptyArray()
            for (c in children) {
                if (cb?.isCancelled() == true) return false
                if (!deleteLocalInternal(c, cb, depth + 1)) return false
            }
        }
        val ok = try { file.delete() } catch (_: Throwable) { false }
        if (!ok && file.exists() && Prefs.rootMode) {
            val (code, _) = RootShell.runSu("rm -rf " + RootShell.shellEscape(file.absolutePath), 20)
            return code == 0
        }
        return ok || !file.exists()
    }

    private fun countItems(f: File): Int = countItemsInternal(f, 0)

    private fun countItemsInternal(f: File, depth: Int): Int {
        if (depth > 48) return 0
        var n = 1
        if (f.isDirectory && !isSymlink(f)) {
            val kids = try { f.listFiles() } catch (_: Throwable) { null }
            kids?.forEach { n += countItemsInternal(it, depth + 1) }
        }
        return n
    }

    private fun copyRecursive(src: File, dst: File, counter: LongArray, total: Long, items: IntArray, cb: ProgressCallback?) {
        if (cb?.isCancelled() == true) throw InterruptedException("用户取消操作")
        if (src.isDirectory && !isSymlink(src)) {
            if (!dst.exists() && !dst.mkdirs()) throw IOException("无法创建目录: ${dst.absolutePath}")
            cb?.onProgress(src.name, counter[0], total, items[1] - items[0], items[1])
            items[0]++
            for (child in src.listFiles() ?: emptyArray()) {
                copyRecursive(child, File(dst, child.name), counter, total, items, cb)
            }
        } else {
            BufferedInputStream(FileInputStream(src)).use { input ->
                BufferedOutputStream(FileOutputStream(dst)).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var n: Int
                    while (input.read(buf).also { n = it } != -1) {
                        if (cb?.isCancelled() == true) throw InterruptedException("用户取消操作")
                        output.write(buf, 0, n)
                        counter[0] = counter[0] + n.toLong()
                        cb?.onProgress(src.name, counter[0], total, items[1] - items[0], items[1])
                    }
                }
            }
            dst.setLastModified(src.lastModified())
            items[0]++
        }
    }

    fun listZip(zipFilePath: String, entryPrefix: String, showHidden: Boolean): List<com.bifiler.files.model.FileItem> {
        val prefix = if (entryPrefix.isEmpty() || entryPrefix.endsWith("/")) entryPrefix else "$entryPrefix/"
        val items = LinkedHashMap<String, com.bifiler.files.model.FileItem>()
        val dirs = LinkedHashMap<String, Pair<Long, Int>>()
        openZipFile(File(zipFilePath)).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val full = e.name.replace('\\', '/')
                if (!full.startsWith(prefix) || full == prefix) continue
                val rest = full.substring(prefix.length)
                val slashIdx = rest.indexOf('/')
                if (slashIdx < 0) {
                    if (rest.isEmpty()) continue
                    val hidden = rest.startsWith(".")
                    if (hidden && !showHidden) continue
                    items[rest] = com.bifiler.files.model.FileItem(
                        locator = "zip:$zipFilePath!/$full",
                        name = rest,
                        isDir = false,
                        size = e.size.coerceAtLeast(0L),
                        modified = if (e.time > 0) e.time else 0L,
                        isHidden = hidden
                    )
                } else {
                    val dirName = rest.substring(0, slashIdx)
                    val hidden = dirName.startsWith(".")
                    if (hidden && !showHidden) continue
                    val prev = dirs[dirName]
                    dirs[dirName] = (prev?.first ?: 0L) + e.size.coerceAtLeast(0L) to (prev?.second ?: 0) + 1
                }
            }
        }
        val result = ArrayList<com.bifiler.files.model.FileItem>()
        for ((name, info) in dirs) {
            result.add(
                com.bifiler.files.model.FileItem(
                    locator = "zip:$zipFilePath!/$prefix$name/",
                    name = name,
                    isDir = true,
                    size = info.first,
                    modified = 0L,
                    isHidden = name.startsWith("."),
                    childCount = info.second
                )
            )
        }
        result.addAll(items.values)
        return result
    }

    fun openZipFile(file: File): ZipFile {
        return try {
            ZipFile(file, Charset.forName("UTF-8"))
        } catch (e: IllegalArgumentException) {
            ZipFile(file, Charset.forName("GBK"))
        }
    }

    /** Safe zip entry target resolution preventing Zip Slip. Pure JVM for unit testing. */
    fun resolveZipEntryTarget(destDir: File, entryName: String): File {
        val normalized = entryName.replace('\\', '/')
        val clean = normalized.trimStart('/')
        val target = File(destDir, clean).canonicalFile
        val root = destDir.canonicalFile
        if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) {
            throw IOException("检测到不安全的压缩包路径 (Zip Slip): $entryName")
        }
        return target
    }

    fun extractZip(zipFilePath: String, destDir: File, entryFilter: String? = null, cb: ProgressCallback? = null): Int {
        if (!destDir.exists() && !destDir.mkdirs()) throw IOException("无法创建解压目录: ${destDir.absolutePath}")
        openZipFile(File(zipFilePath)).use { zip ->
            val entries = zip.entries()
            val list = ArrayList<ZipEntry>()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val name = e.name.replace('\\', '/')
                if (entryFilter == null || name == entryFilter || name.startsWith(if (entryFilter.endsWith("/")) entryFilter else "$entryFilter/")) {
                    list.add(e)
                }
            }
            val totalBytes = list.sumOf { it.size.coerceAtLeast(0L) }
            var doneBytes = 0L
            for ((idx, e) in list.withIndex()) {
                if (cb?.isCancelled() == true) throw InterruptedException("用户取消解压")
                val target = resolveZipEntryTarget(destDir, e.name)
                if (e.isDirectory || e.name.endsWith("/")) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    BufferedInputStream(zip.getInputStream(e)).use { input ->
                        BufferedOutputStream(FileOutputStream(target)).use { output ->
                            val buf = ByteArray(64 * 1024)
                            var n: Int
                            while (input.read(buf).also { n = it } != -1) {
                                output.write(buf, 0, n)
                                doneBytes += n
                                cb?.onProgress(e.name, doneBytes, totalBytes, idx + 1, list.size)
                            }
                        }
                    }
                    if (e.time > 0) target.setLastModified(e.time)
                }
            }
            return list.size
        }
    }

    fun extractZipEntryTo(zipFilePath: String, entryPath: String, outDir: File): File {
        outDir.mkdirs()
        val hadTrailingSlash = entryPath.replace('\\', '/').endsWith("/")
        val clean = entryPath.replace('\\', '/').trimEnd('/')
        val outName = clean.substringAfterLast('/').ifBlank { "entry" }
        val outFile = File(outDir, outName)
        if (outFile.exists()) outFile.deleteRecursively()
        openZipFile(File(zipFilePath)).use { zip ->
            val isDir = hadTrailingSlash || zip.getEntry("$clean/") != null
            if (isDir) {
                outFile.mkdirs()
                val prefix = "$clean/"
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    val name = e.name.replace('\\', '/')
                    if (name.startsWith(prefix) && name != prefix) {
                        val rel = name.substring(prefix.length)
                        val target = resolveZipEntryTarget(outFile, rel)
                        if (e.isDirectory || name.endsWith("/")) target.mkdirs()
                        else {
                            target.parentFile?.mkdirs()
                            zip.getInputStream(e).use { inp -> FileOutputStream(target).use { out -> inp.copyTo(out) } }
                        }
                    }
                }
            } else {
                val entry = zip.getEntry(entryPath) ?: zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/') == clean }
                if (entry != null) {
                    zip.getInputStream(entry).use { inp -> BufferedOutputStream(FileOutputStream(outFile)).use { out -> inp.copyTo(out) } }
                } else throw ZipException("压缩包内找不到文件: $entryPath")
            }
        }
        return outFile
    }

    fun zipFiles(sources: List<File>, outZip: File, cb: ProgressCallback? = null) {
        if (outZip.exists() && !outZip.delete()) throw IOException("无法覆盖已存在的压缩包: ${outZip.name}")
        outZip.parentFile?.mkdirs()
        val totalBytes = sources.sumOf { computeSize(it) }
        var doneBytes = 0L
        var doneItems = 0
        val totalItems = sources.sumOf { countItems(it) }
        val usedNames = HashSet<String>()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
            for (src in sources) {
                val baseName = uniqueBaseName(src.name, usedNames)
                addToZip(src, baseName, zos, totalBytes, doneBytesHolder = longArrayOf(doneBytes), onBytes = { n ->
                    doneBytes += n
                }, onItem = {
                    doneItems++
                    cb?.onProgress(src.name, doneBytes, totalBytes, doneItems, totalItems)
                    if (cb?.isCancelled() == true) throw InterruptedException("用户取消压缩")
                })
            }
        }
    }

    private fun uniqueBaseName(name: String, used: MutableSet<String>): String {
        if (used.add(name)) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (!used.add("$base($i)$ext")) i++
        return "$base($i)$ext"
    }

    private fun addToZip(
        file: File,
        entryName: String,
        zos: ZipOutputStream,
        totalBytes: Long,
        doneBytesHolder: LongArray,
        onBytes: (Long) -> Unit,
        onItem: () -> Unit
    ) {
        if (file.isDirectory && !isSymlink(file)) {
            val dirEntry = if (entryName.endsWith("/")) entryName else "$entryName/"
            zos.putNextEntry(ZipEntry(dirEntry))
            zos.closeEntry()
            onItem()
            for (child in file.listFiles() ?: emptyArray()) {
                addToZip(child, dirEntry + child.name, zos, totalBytes, doneBytesHolder, onBytes, onItem)
            }
        } else {
            val entry = ZipEntry(entryName)
            if (file.lastModified() > 0) entry.time = file.lastModified()
            zos.putNextEntry(entry)
            BufferedInputStream(FileInputStream(file)).use { input ->
                val buf = ByteArray(64 * 1024)
                var n: Int
                while (input.read(buf).also { n = it } != -1) {
                    zos.write(buf, 0, n)
                    onBytes(n.toLong())
                }
            }
            zos.closeEntry()
            onItem()
        }
    }

    fun searchLocal(root: File, query: String, recursive: Boolean, maxResults: Int = 500): List<File> {
        val result = ArrayList<File>()
        val q = query.lowercase()
        fun walk(dir: File, depth: Int) {
            if (result.size >= maxResults || depth > 32) return
            val files = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in files) {
                if (result.size >= maxResults) break
                if (f.name.lowercase().contains(q)) result.add(f)
                if (recursive && f.isDirectory && !isSymlink(f)) walk(f, depth + 1)
            }
        }
        walk(root, 0)
        return result
    }

    fun readPrefix(file: File, maxBytes: Int): Pair<ByteArray, Long> {
        FileInputStream(file).use { input ->
            val buf = ByteArray(maxBytes)
            var off = 0
            while (off < maxBytes) {
                val r = input.read(buf, off, maxBytes - off)
                if (r < 0) break
                off += r
            }
            return Pair(buf.copyOf(off), file.length())
        }
    }

    fun looksLikeText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        val checkLen = bytes.size.coerceAtMost(8192)
        var suspicious = 0
        for (i in 0 until checkLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 7 || (b in 14..31)) suspicious++
        }
        return suspicious < checkLen / 20
    }

    fun calculateMd5(file: File): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
