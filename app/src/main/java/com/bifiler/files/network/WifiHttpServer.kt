package com.bifiler.files.network

import com.bifiler.files.util.FormatUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Lightweight HTTP server for Wi-Fi file sharing.
 * Pure JVM socket implementation (only depends on FormatUtils / org.json) so it can be tested with real sockets.
 */
private const val WEB_PAGE_VER = "1.0.5"

class WifiHttpServer(
    private val port: Int,
    @Volatile var rootDir: File,
    @Volatile var token: String,
    private val assetLoader: ((String) -> ByteArray?)? = null
) {
    companion object {
        const val WEB_BUILD = "105"
    }
    private val assetCache = LinkedHashMap<String, ByteArray>()
    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    private var pool = Executors.newCachedThreadPool()
    val localPort: Int get() = serverSocket?.localPort ?: port
    var onRequest: ((String) -> Unit)? = null

    fun start() {
        stop()
        pool = Executors.newCachedThreadPool()
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port), 50)
        serverSocket = ss
        running = true
        Thread {
            while (running) {
                try {
                    val client = ss.accept()
                    pool.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }.apply { isDaemon = true; name = "Bifiler-WifiAccept" }.start()
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        try { pool.shutdownNow() } catch (_: Exception) {}
    }

    private class Request(
        val method: String,
        val path: String,
        val query: MutableMap<String, String>,
        val multiQuery: MutableMap<String, MutableList<String>>,
        val headers: MutableMap<String, String>,
        val input: InputStream,
        val out: BufferedOutputStream
    )

    private fun readLine(stream: InputStream, maxLen: Int = 8192): String? {
        val sb = StringBuilder()
        while (sb.length < maxLen) {
            val c = stream.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun decodeQuery(s: String): String {
        return try {
            URLDecoder.decode(s, "UTF-8")
        } catch (_: Exception) {
            s
        }
    }

    private fun parseQuery(q: String?, multi: MutableMap<String, MutableList<String>>? = null): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (q.isNullOrEmpty()) return map
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = if (idx < 0) decodeQuery(pair) else decodeQuery(pair.substring(0, idx))
            val value = if (idx < 0) "" else decodeQuery(pair.substring(idx + 1))
            map[key] = value
            if (multi != null) {
                multi.getOrPut(key) { mutableListOf() }.add(value)
            }
        }
        return map
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 60000
            socket.tcpNoDelay = true
            val bis = BufferedInputStream(socket.getInputStream())
            val pushIn = PushbackInputStream(bis, 64 * 1024)
            val firstLine = readLine(pushIn) ?: run { socket.close(); return }
            val parts = firstLine.split(" ")
            if (parts.size < 2) { socket.close(); return }
            val method = parts[0].uppercase()
            val fullTarget = parts[1]
            val qIdx = fullTarget.indexOf('?')
            val rawPath = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
            val multiQuery = LinkedHashMap<String, MutableList<String>>()
            val query = parseQuery(if (qIdx >= 0) fullTarget.substring(qIdx + 1) else "", multiQuery)
            val path = try { decodePath(rawPath) } catch (_: Exception) { rawPath }

            val headers = LinkedHashMap<String, String>()
            var lineCount = 0
            while (lineCount++ < 100) {
                val line = readLine(pushIn) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }

            val out = BufferedOutputStream(socket.getOutputStream())
            val req = Request(method, path, query, multiQuery, headers, pushIn, out)
            try { onRequest?.invoke("$method $path") } catch (_: Throwable) {}

            if (!authorized(req)) {
                if (path.startsWith("/api/")) {
                    writeJson(out, 401, JSONObject().put("ok", false).put("error", "未授权：缺少或错误的访问令牌").toString())
                } else {
                    writeText(req, 401, "Unauthorized - 缺少或错误的访问令牌（请在手机 Wi-Fi 共享页面核对完整带 t= 参数的网址）")
                }
                out.flush()
                return
            }
            route(req)
            out.flush()
        } catch (_: Exception) {
            // broken client connection / socket closed during write
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun decodePath(s: String): String {
        // In a URL path, '+' is a literal plus (only query strings map '+' to space).
        return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    }

    private fun authorized(req: Request): Boolean {
        val expected = token
        if (expected.isEmpty()) return true
        if (req.path.startsWith("/static/pdfjs/")) return true
        if (req.query["t"] == expected) return true
        val cookie = req.headers["cookie"] ?: ""
        return cookie.split(';').any {
            val kv = it.trim()
            if (kv.startsWith("x_token=")) decodeQuery(kv.removePrefix("x_token=")) == expected else false
        }
    }

    private fun resolveSafe(relPath: String): File? {
        val cleaned = relPath.trim().trimStart('/')
        val base = rootDir.canonicalFile
        val target = if (cleaned.isEmpty()) base else File(base, cleaned).canonicalFile
        return if (target.path == base.path || target.path.startsWith(base.path + File.separator)) target else null
    }

    private fun route(req: Request) {
        val out = req.out
        val tokenParam = if (token.isNotEmpty()) URLEncoder.encode(token, "UTF-8") else ""

        when {
            (req.method == "GET" || req.method == "HEAD") && (req.path == "/" || req.path == "/index.html") -> {
                val html = buildHtmlPage(tokenParam).toByteArray(StandardCharsets.UTF_8)
                val cookieVal = URLEncoder.encode(token, "UTF-8")
                writeBytes(
                    out, 200, "text/html; charset=utf-8", html,
                    extraHeaders = "Set-Cookie: x_token=$cookieVal; Path=/; SameSite=Lax\r\nPragma: no-cache\r\nExpires: 0\r\n",
                    cacheControl = "no-store, no-cache, must-revalidate, max-age=0"
                )
            }
            req.method == "GET" && req.path == "/api/list" -> handleList(req)
            req.method == "GET" && req.path == "/api/info" -> {
                val info = JSONObject()
                    .put("ok", true)
                    .put("serverVer", WEB_PAGE_VER)
                    .put("webVer", WEB_PAGE_VER)
                    .put("rootDir", rootDir.absolutePath)
                    .put("time", System.currentTimeMillis())
                writeJson(req.out, 200, info.toString())
            }
            req.method == "GET" && req.path.startsWith("/static/pdfjs/") -> servePdfJsAsset(req)
            req.method == "GET" && req.path == "/zip" -> handleZipDownload(req)
            req.method == "GET" && req.path == "/api/text" -> handleText(req)
            (req.method == "POST" || req.method == "DELETE") && req.path == "/api/delete" -> handleDelete(req)
            (req.method == "POST" || req.method == "GET") && req.path == "/api/mkdir" -> handleMkdir(req)
            req.method == "GET" && req.path == "/dl" -> {
                val file = resolveSafe(req.query["path"] ?: "")
                if (file == null) { writeJsonError(out, 403, "禁止访问共享目录之外的路径"); return }
                if (!file.isFile) { writeText(req, 404, "文件不存在"); return }
                serveFile(req, file)
            }
            req.method == "POST" && req.path == "/upload" -> handleUpload(req)
            else -> writeText(req, 404, "404 Not Found")
        }
    }

    private fun servePdfJsAsset(req: Request) {
        val rel = req.path.removePrefix("/static/pdfjs/")
        val valid = when {
            rel == "pdf.min.js" || rel == "pdf.worker.min.js" -> true
            rel.startsWith("cmaps/") -> rel.removePrefix("cmaps/").let { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.contains("..") && it.endsWith(".bcmap") }
            rel.startsWith("standard_fonts/") -> rel.removePrefix("standard_fonts/").let { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.contains("..") }
            else -> false
        }
        if (!valid) { writeText(req, 404, "Not Found"); return }
        val bytes = synchronized(assetCache) {
            assetCache[rel] ?: assetLoader?.invoke(rel)?.also { b ->
                if (assetCache.size > 140) assetCache.clear()
                assetCache[rel] = b
            }
        }
        if (bytes == null) { writeText(req, 404, "PDF 组件资源不可用"); return }
        val mime = if (rel.endsWith(".js")) "application/javascript; charset=utf-8" else "application/octet-stream"
        writeBytes(req.out, 200, mime, bytes, extraHeaders = "Access-Control-Allow-Origin: *\r\n")
    }

    private class ChunkedOutputStream(private val inner: OutputStream) : OutputStream() {
        private val crlf = byteArrayOf(13.toByte(), 10.toByte())
        override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            inner.write((len.toString(16) + "\r\n").toByteArray(StandardCharsets.ISO_8859_1))
            inner.write(b, off, len)
            inner.write(crlf)
        }
        override fun flush() { inner.flush() }
        fun finishChunks() {
            inner.write("0\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
            inner.flush()
        }
    }

    private fun handleZipDownload(req: Request) {
        val rawList = (req.multiQuery["path"]?.takeIf { it.isNotEmpty() } ?: listOf(req.query["path"] ?: ""))
            .map { it.trim() }.distinct().take(200)
        val singleRoot = rawList.size == 1 && rawList[0].isEmpty()
        val targets = ArrayList<Pair<String, File>>()
        val usedPrefixes = HashSet<String>()
        for (p in rawList) {
            val f = resolveSafe(p)
            if (f == null || !f.exists()) continue
            var prefix = if (singleRoot) "" else f.name
            if (!singleRoot) {
                var candidate = prefix
                var n = 2
                while (!usedPrefixes.add(candidate)) {
                    candidate = "${prefix}_${n}"
                    n++
                }
                prefix = candidate
            }
            targets.add(prefix to f)
        }
        if (targets.isEmpty()) {
            writeJsonError(req.out, 404, "没有可打包的文件夹或文件（路径不存在或不可访问）")
            return
        }
        val zipFileName = (if (targets.size == 1) {
            val n = targets[0].second.name
            (if (n.isEmpty()) "shared_root" else n) + ".zip"
        } else "bifiler_打包文件.zip")
        val encodedName = URLEncoder.encode(zipFileName, "UTF-8").replace("+", "%20")

        val hdr = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/zip\r\n" +
            "Content-Disposition: attachment; filename=\"download.zip\"; filename*=UTF-8''$encodedName\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        req.out.write(hdr.toByteArray(StandardCharsets.ISO_8859_1))
        req.out.flush()

        val chunked = ChunkedOutputStream(req.out)
        val buffered = java.io.BufferedOutputStream(chunked, 32 * 1024)
        val zos = ZipOutputStream(buffered, StandardCharsets.UTF_8)
        zos.setLevel(Deflater.BEST_SPEED)
        try {
            val visited = HashSet<String>()
            val stats = LongArray(2)
            for ((prefix, f) in targets) {
                putZipTree(f, prefix, zos, visited, 0, stats)
            }
            zos.finish()
            buffered.flush()
            chunked.finishChunks()
            req.out.flush()
        } catch (_: Exception) {
            // Client aborted or stream error: close abruptly without terminating chunk marker
            try { req.out.flush() } catch (_: Exception) {}
        }
    }

    private fun putZipTree(
        f: File,
        entryPrefix: String,
        zos: ZipOutputStream,
        visited: MutableSet<String>,
        depth: Int,
        stats: LongArray
    ) {
        if (depth > 64) return
        if (Files.isSymbolicLink(f.toPath())) { stats[1]++; return }
        val cleanPrefix = entryPrefix.replace('\\', '/').trimStart('/')
        if (!f.isDirectory) {
            if (cleanPrefix.isEmpty()) return
            val entry = ZipEntry(cleanPrefix)
            zos.putNextEntry(entry)
            BufferedInputStream(FileInputStream(f)).use { ins -> ins.copyTo(zos, 64 * 1024) }
            zos.closeEntry()
            stats[0]++
            return
        }
        val canon = try { f.canonicalPath } catch (_: Exception) { return }
        if (!visited.add(canon)) return
        try {
            if (cleanPrefix.isNotEmpty()) {
                zos.putNextEntry(ZipEntry(cleanPrefix.trimEnd('/') + "/"))
                zos.closeEntry()
            }
            val children = f.listFiles() ?: emptyArray()
            for (child in children) {
                if (child.name.isEmpty()) continue
                val sub = if (cleanPrefix.isEmpty()) child.name else "$cleanPrefix/${child.name}"
                putZipTree(child, sub, zos, visited, depth + 1, stats)
            }
        } finally {
            visited.remove(canon)
        }
    }

    private fun writeJsonError(out: OutputStream, status: Int, msg: String) {
        writeJson(out, status, JSONObject().put("ok", false).put("error", msg).toString())
    }

    private fun handleList(req: Request) {
        val dir = resolveSafe(req.query["path"] ?: "")
        if (dir == null) {
            writeJsonError(req.out, 403, "禁止访问共享目录之外的路径")
            return
        }
        if (!dir.isDirectory) {
            writeJsonError(req.out, 404, "目录不存在或已被删除")
            return
        }
        try {
            val arr = JSONArray()
            val files: List<File> = dir.listFiles()?.toList()?.sortedWith(
                compareBy<File>({ if (it.isDirectory) 0 else 1 }, { it.name.lowercase() })
            ) ?: emptyList()
            val baseCanonical = rootDir.canonicalFile
            for (f in files) {
                val isLink = Files.isSymbolicLink(f.toPath())
                val rel = f.relativeTo(rootDir).path.replace('\\', '/')
                arr.put(JSONObject().apply {
                    put("name", f.name)
                    put("path", rel)
                    put("dir", f.isDirectory)
                    put("isLink", isLink)
                    put("size", if (f.isDirectory) 0L else f.length())
                    put("mtime", f.lastModified())
                    put("ext", FormatUtils.extension(f.name))
                    put("preview", previewCategory(f.name, f.isDirectory))
                })
            }
            val parent = dir.parentFile?.let {
                val cp = it.canonicalPath
                val bp = baseCanonical.canonicalPath
                if (it.canonicalFile != baseCanonical && cp.startsWith("$bp${File.separator}") && dir.canonicalFile != baseCanonical) {
                    it.relativeTo(baseCanonical).path.replace('\\', '/')
                } else null
            }
            val obj = JSONObject().apply {
                put("ok", true)
                put("webVer", WEB_PAGE_VER)
                put("serverVer", WEB_PAGE_VER)
                put("path", dir.relativeTo(baseCanonical).path.replace('\\', '/'))
                put("parent", parent ?: JSONObject.NULL)
                put("items", arr)
            }
            writeJson(req.out, 200, obj.toString())
        } catch (e: Exception) {
            writeJsonError(req.out, 500, "读取目录失败: ${e.message ?: "未知错误"}")
        }
    }

    private fun previewCategory(name: String, isDir: Boolean): String {
        if (isDir) return "dir"
        val ext = FormatUtils.extension(name)
        return when {
            ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "ico", "heic", "heif") -> "image"
            ext in setOf("mp4", "m4v", "webm", "mov", "mkv", "3gp") -> "video"
            ext in setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus") -> "audio"
            ext == "pdf" -> "pdf"
            isPreviewableTextExt(ext) -> "text"
            else -> "other"
        }
    }

    private fun isPreviewableTextExt(ext: String): Boolean {
        return ext in FormatUtils.CODE_EXTS || ext in setOf(
            "text", "readme", "license", "log", "bak", "tmp", "dat", "url", "ini", "cfg", "conf",
            "xml", "json", "yml", "yaml", "ts", "tsx", "jsx", "vue", "kt", "kts", "java"
        )
    }

    private fun handleText(req: Request) {
        val file = resolveSafe(req.query["path"] ?: "")
        if (file == null) { writeJsonError(req.out, 403, "禁止访问共享目录之外的路径"); return }
        if (!file.isFile) { writeJsonError(req.out, 404, "文件不存在"); return }
        val maxBytes = 2L * 1024 * 1024
        try {
            val len = file.length()
            val toRead = minOf(len, maxBytes).toInt()
            val buf = ByteArray(toRead)
            var off = 0
            FileInputStream(file).use { fis ->
                while (off < toRead) {
                    val n = fis.read(buf, off, toRead - off)
                    if (n < 0) break
                    off += n
                }
            }
            val text = decodeTextSmart(buf, off)
            val obj = JSONObject()
                .put("ok", true)
                .put("name", file.name)
                .put("size", len)
                .put("truncated", len > maxBytes)
                .put("text", text)
            writeJson(req.out, 200, obj.toString())
        } catch (e: Exception) {
            writeJsonError(req.out, 500, "读取文件失败: ${e.message}")
        }
    }

    private fun decodeTextSmart(bytes: ByteArray, len: Int): String {
        var start = 0
        if (len >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            start = 3 // UTF-8 BOM
        }
        if (isValidUtf8(bytes, start, len)) {
            return String(bytes, start, len - start, StandardCharsets.UTF_8)
        }
        return try {
            String(bytes, start, len - start, Charset.forName("GB18030"))
        } catch (_: Exception) {
            String(bytes, start, len - start, StandardCharsets.ISO_8859_1)
        }
    }

    private fun isValidUtf8(b: ByteArray, start: Int, end: Int): Boolean {
        var i = start
        while (i < end) {
            val c = b[i].toInt() and 0xFF
            val count = when {
                c < 0x80 -> 1
                c and 0xE0 == 0xC0 -> 2
                c and 0xF0 == 0xE0 -> 3
                c and 0xF8 == 0xF0 -> 4
                else -> return false
            }
            if (i + count > end) return false
            for (k in 1 until count) {
                if (b[i + k].toInt() and 0xC0 != 0x80) return false
            }
            i += count
        }
        return true
    }

    private fun handleDelete(req: Request) {
        val raw = req.query["path"] ?: ""
        if (raw.trim().trim('/').isEmpty() || raw.trim() == ".") {
            writeJsonError(req.out, 400, "不能删除共享根目录本身")
            return
        }
        val target = resolveSafe(raw)
        if (target == null) {
            writeJsonError(req.out, 403, "禁止删除共享目录之外的路径")
            return
        }
        if (target.canonicalFile == rootDir.canonicalFile) {
            writeJsonError(req.out, 400, "不能删除共享根目录本身")
            return
        }
        // Lstat existence: a broken symlink still exists as a link
        val isLink = Files.isSymbolicLink(target.toPath())
        if (!target.exists() && !isLink) {
            writeJsonError(req.out, 404, "目标不存在（可能已被删除）")
            return
        }
        return try {
            if (isLink || !target.isDirectory) {
                if (!target.delete()) throw IOException("删除失败（权限不足或被占用）")
            } else {
                val ok = deleteTreeNoFollow(target, 0)
                if (!ok) throw IOException("部分子文件删除失败（权限不足或被占用）")
            }
            writeJson(req.out, 200, JSONObject().put("ok", true).put("deleted", raw).toString())
        } catch (e: Exception) {
            writeJsonError(req.out, 500, e.message ?: "删除失败")
        }
    }

    private fun deleteTreeNoFollow(f: File, depth: Int): Boolean {
        if (depth > 64) return false
        if (Files.isSymbolicLink(f.toPath())) {
            return f.delete()
        }
        var allOk = true
        if (f.isDirectory) {
            val children = f.listFiles() ?: return f.delete()
            for (c in children) {
                if (!deleteTreeNoFollow(c, depth + 1)) allOk = false
            }
        }
        if (!f.delete() && f.exists()) allOk = false
        return allOk
    }

    private fun handleMkdir(req: Request) {
        val dir = resolveSafe(req.query["dir"] ?: "")
        if (dir == null) { writeJsonError(req.out, 403, "禁止在共享目录之外创建文件夹"); return }
        if (!dir.isDirectory) { writeJsonError(req.out, 400, "目标目录不存在"); return }
        val name = (req.query["name"] ?: "").filter { it.code >= 32 }.trim()
        if (name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) {
            writeJsonError(req.out, 400, "文件夹名称无效（不能包含路径分隔符）")
            return
        }
        val target = File(dir, name)
        if (target.exists()) { writeJsonError(req.out, 400, "已存在同名文件或文件夹"); return }
        try {
            val ok = target.mkdir()
            if (!ok) throw IOException("创建失败（权限不足）")
            writeJson(req.out, 200, JSONObject().put("ok", true).put("name", name).toString())
        } catch (e: Exception) {
            writeJsonError(req.out, 500, "新建文件夹失败：${e.message}")
        }
    }

    private fun handleUpload(req: Request) {
        val out = req.out
        val dirRel = req.query["dir"] ?: ""
        val rawName = req.query["name"] ?: "upload.bin"
        val name = rawName.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.code >= 32 }.trim()
        if (name.isEmpty() || name == "." || name == "..") {
            writeJsonError(out, 400, "非法文件名: $rawName")
            return
        }
        val dir = resolveSafe(dirRel)
        if (dir == null) { writeJsonError(out, 403, "禁止上传到共享目录之外"); return }
        if (!dir.isDirectory) { writeJsonError(out, 400, "目标目录不存在") ; return }
        if (!dir.canWrite()) { writeJsonError(out, 500, "目标目录不可写（请在手机上开启「所有文件访问」权限）"); return }

        val len = req.headers["content-length"]?.toLongOrNull() ?: -1L
        if (len < 0L) { writeJsonError(out, 411, "需要 Content-Length（不支持分块上传）"); return }

        val target = FileOpsSafe.uniqueFile(dir, name)
        try {
            BufferedOutputStream(FileOutputStream(target)).use { fos ->
                val buf = ByteArray(64 * 1024)
                var remaining = len
                while (remaining > 0) {
                    val n = req.input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    remaining -= n
                }
                if (remaining > 0) {
                    // Incomplete body: never leave a half-written file looking like a success
                    throw IOException("上传中断，数据不完整（缺少 $remaining 字节）")
                }
            }
            writeJson(out, 200, JSONObject().put("ok", true).put("name", target.name).put("size", target.length()).toString())
        } catch (e: Exception) {
            try { if (target.exists()) target.delete() } catch (_: Exception) {}
            writeJsonError(out, 500, "上传失败：${e.message ?: "磁盘写入错误"}")
        }
    }

    private fun serveFile(req: Request, file: File) {
        val total = file.length()
        val rangeHeader = req.headers["range"]
        var start = 0L
        var end = (total - 1).coerceAtLeast(0L)
        var status = 200
        if (rangeHeader != null && rangeHeader.startsWith("bytes=") && total > 0) {
            val spec = rangeHeader.removePrefix("bytes=").split(',')[0].trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val s = spec.substring(0, dash).toLongOrNull()
                val e = spec.substring(dash + 1).toLongOrNull()
                if (s != null) { start = s; end = (e ?: (total - 1)).coerceAtMost(total - 1) }
                else if (e != null) { start = (total - e).coerceAtLeast(0); end = total - 1 }
                else { writeRangeNotSatisfiable(req, total); return }
                if (start !in 0 until total || end < start) {
                    writeRangeNotSatisfiable(req, total)
                    return
                }
                status = 206
            }
        }
        if (total == 0L) { start = 0; end = -1 }
        val contentLength = (end - start + 1).coerceAtLeast(0)
        val dispositionType = if (req.query["dl"] == "1") "attachment" else "inline"
        val encodedName = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        val mime = FormatUtils.mimeType(file.name).let { m ->
            if ((m.startsWith("text/") || m in setOf("application/json", "application/xml")) && !m.contains("charset")) "$m; charset=utf-8" else m
        }
        val headers = StringBuilder()
            .append("HTTP/1.1 $status ${reasonPhrase(status)}\r\n")
            .append("Content-Type: $mime\r\n")
            .append("Content-Length: $contentLength\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Content-Disposition: $dispositionType; filename*=UTF-8''$encodedName\r\n")
        if (status == 206) headers.append("Content-Range: bytes $start-$end/$total\r\n")
        headers.append("Connection: close\r\n\r\n")
        req.out.write(headers.toString().toByteArray(StandardCharsets.ISO_8859_1))
        req.out.flush()
        if (req.method != "HEAD" && contentLength > 0) {
            BufferedInputStream(FileInputStream(file)).use { fis ->
                var skipped = 0L
                while (skipped < start) {
                    val sk = fis.skip(start - skipped)
                    if (sk <= 0) { if (fis.read() < 0) break else skipped++ } else skipped += sk
                }
                val buf = ByteArray(64 * 1024)
                var remaining = contentLength
                while (remaining > 0) {
                    val n = fis.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    req.out.write(buf, 0, n)
                    remaining -= n
                }
            }
            req.out.flush()
        }
    }

    private fun writeRangeNotSatisfiable(req: Request, total: Long) {
        val body = "416 Range Not Satisfiable".toByteArray(StandardCharsets.UTF_8)
        val hdr = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        req.out.write(hdr.toByteArray(StandardCharsets.ISO_8859_1))
        req.out.write(body)
        req.out.flush()
    }

    private fun writeText(req: Request, status: Int, body: String) {
        writeBytes(req.out, status, "text/plain; charset=utf-8", body.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeJson(out: OutputStream, status: Int, json: String) {
        writeBytes(out, status, "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun reasonPhrase(status: Int): String = when (status) {
        200 -> "OK"
        206 -> "Partial Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        411 -> "Length Required"
        416 -> "Range Not Satisfiable"
        500 -> "Internal Server Error"
        else -> "Status"
    }

    private fun writeBytes(
        out: OutputStream,
        status: Int,
        contentType: String,
        bytes: ByteArray,
        extraHeaders: String = "",
        cacheControl: String = "no-store"
    ) {
        val hdr = "HTTP/1.1 $status ${reasonPhrase(status)}\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\n$extraHeaders" +
            "Cache-Control: $cacheControl\r\nConnection: close\r\n\r\n"
        out.write(hdr.toByteArray(StandardCharsets.ISO_8859_1))
        out.write(bytes)
    }

    private object FileOpsSafe {
        fun uniqueFile(dir: File, name: String): File {
            val first = File(dir, name)
            if (!first.exists()) return first
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var i = 1
            while (true) {
                val c = File(dir, "$base ($i)$ext")
                if (!c.exists()) return c
                i++
            }
        }
    }

    private fun buildHtmlPage(tokenParam: String): String {
        val webVer = WEB_PAGE_VER
        return """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Cache-Control" content="no-store, no-cache, must-revalidate, max-age=0">
<meta http-equiv="Pragma" content="no-cache">
<title>Bifiler · Wi-Fi 文件传输</title>
<style>
:root{--bg:#101318;--panel:#171C24;--hdr:#1E2530;--cyan:#33B5E5;--red:#E57373;--green:#81C784;--txt:#ECF0F5;--sub:#95A1B2}
*{box-sizing:border-box} body{margin:0;background:var(--bg);color:var(--txt);font-family:system-ui,-apple-system,"Microsoft YaHei",sans-serif}
header{background:var(--hdr);padding:14px 20px;display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;border-bottom:2px solid var(--cyan)}
h1{font-size:18px;margin:0;color:var(--cyan)}
.top-sub{font-size:12px;color:var(--sub);margin-top:3px}
.wrap{max-width:1150px;margin:0 auto;padding:16px}
.toolbar{display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:12px}
.btn{background:var(--hdr);color:var(--txt);border:1px solid #2c3645;border-radius:8px;padding:7px 12px;cursor:pointer;font-size:13px}
.btn:hover{border-color:var(--cyan);color:var(--cyan)}
.btn-danger{color:var(--red);border-color:#4a2f35}
.btn-danger:hover{border-color:var(--red);color:var(--red);background:#2a1b20}
.btn-primary{background:var(--cyan);color:#0B1017;border-color:var(--cyan);font-weight:600}
.crumbs{font-size:14px;color:var(--sub);flex:1;min-width:200px}
.crumbs a{color:var(--cyan);cursor:pointer;text-decoration:none;margin-right:6px}
.upload-box{background:var(--panel);border:1px dashed #3b4a5f;border-radius:10px;padding:12px 16px;margin-bottom:14px;font-size:13px;color:var(--sub)}
#progWrap{height:6px;background:#283240;border-radius:4px;overflow:hidden;margin-top:8px;display:none}
#progBar{height:100%;width:0;background:var(--cyan);transition:width .15s}
#banner{display:none;background:#222b37;border-left:4px solid var(--cyan);padding:10px 14px;border-radius:6px;margin-bottom:12px;font-size:13px;white-space:pre-wrap}
input[type=checkbox]{width:16px;height:16px;accent-color:var(--cyan);cursor:pointer}
table{width:100%;border-collapse:collapse;background:var(--panel);border-radius:10px;overflow:hidden}
th,td{padding:10px 12px;text-align:left;border-bottom:1px solid #222b37;font-size:14px}
th{color:var(--sub);font-weight:normal;font-size:12px;background:var(--hdr)}
tbody tr:hover{background:#1d2532}
.name{cursor:pointer;color:var(--txt);text-decoration:none}
.name:hover{color:var(--cyan)}
.dir{color:#F5C542}
.actions{display:flex;gap:8px;flex-wrap:wrap}
.ops-empty{color:var(--sub);font-size:12px}
.modal-mask{position:fixed;inset:0;background:rgba(0,0,0,.78);z-index:999;display:none;align-items:center;justify-content:center;padding:20px}
.modal-mask.show{display:flex}
.modal-card{background:var(--panel);border:1px solid #334155;border-radius:12px;width:min(960px,96vw);max-height:90vh;display:flex;flex-direction:column;overflow:hidden;box-shadow:0 20px 60px rgba(0,0,0,.6)}
.modal-head{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 16px;background:var(--hdr);border-bottom:1px solid #2b3645}
.modal-title{font-size:14px;font-weight:600;word-break:break-all;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.modal-body{padding:16px;overflow:auto;text-align:center}
.modal-body img{max-width:100%;max-height:72vh;object-fit:contain;border-radius:6px}
.modal-body video{width:100%;max-height:72vh;background:#000;border-radius:6px}
.modal-body audio{width:100%;margin-top:16px}
.modal-body iframe{width:100%;height:74vh;border:none;background:#fff;border-radius:6px}
.modal-body pre{text-align:left;background:#0d1117;padding:14px;border-radius:8px;font-size:13px;line-height:1.55;white-space:pre-wrap;word-break:break-all;max-height:70vh;overflow:auto;color:#d8e2ef}
</style>
</head>
<body>
<header>
  <div><h1>Bifiler · Wi-Fi 文件传输 <span id="verBadge" style="font-size:12px;color:#95A1B2;font-weight:normal">网页 v$webVer</span></h1><div class="top-sub">电脑与手机无线互传 · 支持图片 / 音视频 / 文本代码 / PDF 在线预览、上传、下载、删除与新建文件夹</div></div>
  <div><input type="text" id="q" placeholder="筛选当前目录文件名" oninput="render()" style="background:#101318;color:#ECF0F5;border:1px solid #2c3645;border-radius:6px;padding:7px 12px"></div>
</header>
<div class="wrap">
  <div id="banner"></div>
  <div class="toolbar">
    <button class="btn" onclick="goUp()">上一级</button>
    <button class="btn" onclick="reloadCurrent()">刷新列表</button>
    <button class="btn" onclick="hardReload()" title="绕过缓存重新加载网页程序">彻底刷新网页</button>
    <button class="btn" onclick="mkdirPrompt()">新建文件夹</button>
    <button class="btn btn-danger" id="batchDelBtn" style="display:none" onclick="deleteSelected()">批量删除</button>
    <button class="btn" id="batchZipBtn" style="display:none" onclick="zipSelected()">打包选中为ZIP</button>
    <div class="crumbs" id="crumbs"></div>
  </div>
  <div class="upload-box" id="dropZone">
    <b>上传到当前目录：</b><label class="btn" style="display:inline-block;padding:4px 10px">选择文件<input type="file" id="fileInput" multiple style="display:none"></label>
    或将电脑里的文件拖拽到此处上传
    <div id="progWrap"><div id="progBar"></div></div>
    <div id="upStatus" style="margin-top:6px"></div>
  </div>
  <table>
    <thead><tr>
      <th style="width:38px"><input type="checkbox" id="checkAll" title="全选" onchange="toggleAll(this.checked)"></th>
      <th>名称</th><th style="width:110px">大小</th><th style="width:150px">修改时间</th><th style="width:240px">操作</th>
    </tr></thead>
    <tbody id="tbody"></tbody>
  </table>
  <div id="emptyHint" style="text-align:center;color:var(--sub);padding:26px;font-size:14px"></div>
  <div id="diagLine" style="color:#7d8a9c;font-size:12px;padding:10px 2px;word-break:break-all">网页版本 v$webVer · 正在连接服务…</div>
</div>

<div class="modal-mask" id="modalMask" onclick="onMaskClick(event)">
  <div class="modal-card">
    <div class="modal-head">
      <div class="modal-title" id="modalTitle">预览</div>
      <div style="display:flex;gap:8px;flex-shrink:0">
        <a class="btn" id="modalDownload" href="#" download style="text-decoration:none">下载原文件</a>
        <button class="btn" onclick="closeModal()">关闭 ✕</button>
      </div>
    </div>
    <div class="modal-body" id="modalBody"></div>
  </div>
</div>

<script>
var TOKEN = '$tokenParam';
var TQ = TOKEN ? ('t=' + encodeURIComponent(TOKEN)) : '';
var WEB_VER = '$webVer';
var curPath = '';
var lastRawSample = '';
var items = [];
var filteredItems = [];
var selectedPaths = {};
var activeObjectUrls = [];
var TEXT_EXTS = ['txt','text','log','md','markdown','json','xml','yaml','yml','toml','ini','cfg','conf','properties','sh','bash','zsh','bat','cmd','ps1','py','kt','kts','java','js','ts','jsx','tsx','html','htm','css','scss','c','cpp','h','hpp','cs','go','rs','rb','php','sql','csv','tsv','srt','ass','lua','dart','vue','readme','license','gitignore','dockerfile'];

function byId(id){ return document.getElementById(id); }
function esc(s){ return String(s).replace(/[&<>"']/g, function(c){ return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]; }); }
function fmtSize(b){ if(b<1024)return b+' B'; if(b<1048576)return (b/1024).toFixed(1)+' KB'; if(b<1073741824)return (b/1048576).toFixed(1)+' MB'; return (b/1073741824).toFixed(2)+' GB'; }
function fmtTime(ts){ if(!ts) return '-'; var d = new Date(ts); function p(n){ return n<10?'0'+n:''+n; } return d.getFullYear()+'-'+p(d.getMonth()+1)+'-'+p(d.getDate())+' '+p(d.getHours())+':'+p(d.getMinutes()); }
function apiUrl(path, params){
  var url = path;
  var sep = url.indexOf('?') >= 0 ? '&' : '?';
  var q = [];
  if (params) { for (var k in params) { if (Object.prototype.hasOwnProperty.call(params, k)) q.push(encodeURIComponent(k)+'='+encodeURIComponent(params[k])); } }
  if (TQ) q.push(TQ);
  if (q.length) url += sep + q.join('&');
  return url;
}
function showBanner(msg, isError){
  var b = byId('banner');
  b.style.display = msg ? 'block' : 'none';
  b.style.borderLeftColor = isError ? '#E57373' : '#33B5E5';
  b.style.color = isError ? '#FFD1D1' : '#ECF0F5';
  b.textContent = msg || '';
}

async function requestJson(url, options){
  var r = await fetch(url, options || {});
  var data = null;
  try { data = await r.json(); } catch (e) { data = null; }
  if (!r.ok || !data || data.ok === false || data.error) {
    var msg = (data && data.error) ? data.error : ('HTTP ' + r.status + ' 请求失败（令牌可能已变化，请用手机上的最新二维码重新扫码）');
    throw new Error(msg);
  }
  return data;
}

async function loadList(p, keepSelection){
  try {
    var target = (p === undefined || p === null) ? curPath : p;
    var data = await requestJson(apiUrl('api/list', { path: target }));
    curPath = data.path || '';
    items = data.items || [];
    lastRawSample = items.length ? JSON.stringify(items[0]).slice(0, 260) : '';
    var badge = byId('verBadge');
    if (badge) badge.textContent = '网页 v' + WEB_VER + (data.serverVer ? ' / 服务 v' + data.serverVer : '');
    var verWarn = (data.webVer && String(data.webVer) !== String(WEB_VER));
    if (verWarn) {
      showBanner('⚠️ 网页与服务端版本不一致：当前网页 v' + WEB_VER + '，服务端为 v' + data.webVer + '。请点上方「彻底刷新网页」，或在手机上停止并重新启动 Wi-Fi 共享。', true);
    }
    if (!keepSelection) selectedPaths = {};
    if (!verWarn) showBanner('', false);
    renderCrumbs(curPath);
    render();
  } catch (e) {
    showBanner('加载目录失败：' + e.message, true);
  }
}
function reloadCurrent(){ loadList(curPath, true); }

function renderCrumbs(p){
  var html = '<a href="javascript:void(0)" onclick="loadList(\'\')">根目录（共享根目录）</a>';
  if(p){
    var acc='';
    var segs = p.split('/');
    for (var i=0;i<segs.length;i++){
      var seg = segs[i];
      if(!seg) continue;
      acc = acc ? (acc + '/' + seg) : seg;
      html += ' / <a href="javascript:void(0)" data-idx="'+i+'">'+esc(seg)+'</a>';
    }
  }
  var box = byId('crumbs');
  box.innerHTML = html;
  var links = box.querySelectorAll('a[data-idx]');
  for (var j=0;j<links.length;j++){
    links[j].onclick = function(){
      var idx = parseInt(this.getAttribute('data-idx'), 10);
      var segs = curPath ? curPath.split('/') : [];
      loadList(segs.slice(0, idx + 1).join('/'));
    };
  }
}

function previewKind(it){
  if (it.preview) return it.preview;
  var ext = (it.ext || '').toLowerCase();
  if (['jpg','jpeg','png','gif','webp','bmp','svg','ico'].indexOf(ext) >= 0) return 'image';
  if (['mp4','m4v','webm','mov','mkv','3gp'].indexOf(ext) >= 0) return 'video';
  if (['mp3','flac','wav','ogg','m4a','aac','opus'].indexOf(ext) >= 0) return 'audio';
  if (ext === 'pdf') return 'pdf';
  if (TEXT_EXTS.indexOf(ext) >= 0) return 'text';
  return 'other';
}

function itemName(itm){
  if (itm && itm.name !== undefined && itm.name !== null && String(itm.name) !== '') return String(itm.name);
  if (itm && itm.path) { var parts = String(itm.path).split('/'); var last = parts[parts.length-1]; if (last) return last; }
  return '(未命名)';
}
function isDirItem(itm){ return !!(itm && (itm.dir === true || itm.dir === 1 || itm.isDir === true)); }
function hardReload(){
  try {
    var u = new URL(window.location.href);
    u.searchParams.set('_ts', String(Date.now()));
    window.location.replace(u.toString());
  } catch (e) { window.location.reload(); }
}
function render(){
  var qEl = byId('q');
  var q = (qEl && qEl.value ? qEl.value : '').toLowerCase();
  var tb = byId('tbody');
  tb.innerHTML = '';
  filteredItems = [];
  var dirCount = 0;
  for (var i=0;i<items.length;i++){
    var it = items[i];
    var nm = itemName(it);
    var isDir = isDirItem(it);
    if (isDir) dirCount++;
    if(q && nm.toLowerCase().indexOf(q) < 0) continue;
    filteredItems.push(it);
    (function(idx, itm, nameText, dirFlag){
      try {
      var tr = document.createElement('tr');
      var tdChk = document.createElement('td');
      var cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = !!selectedPaths[itm.path];
      cb.onchange = function(){ selectedPaths[itm.path] = cb.checked; updateBatchBar(); };
      tdChk.appendChild(cb);

      var tdName = document.createElement('td');
      var nameEl = document.createElement('a');
      nameEl.className = 'name' + (dirFlag ? ' dir' : '');
      nameEl.href = 'javascript:void(0)';
      nameEl.textContent = (dirFlag ? (itm.isLink ? '🔗 ' : '📁 ') : '📄 ') + nameText;
      nameEl.onclick = function(){ if (dirFlag) loadList(itm.path); else previewAt(idx); };
      tdName.appendChild(nameEl);

      var tdSize = document.createElement('td');
      tdSize.style.color = 'var(--sub)';
      tdSize.textContent = dirFlag ? '文件夹' : fmtSize(itm.size);

      var tdTime = document.createElement('td');
      tdTime.style.color = 'var(--sub)';
      tdTime.style.fontSize = '12px';
      tdTime.textContent = fmtTime(itm.mtime);

      var tdOps = document.createElement('td');
      var ops = document.createElement('div');
      ops.className = 'actions';
      if (dirFlag) {
        var enterBtn = mkBtn('进入目录', function(){ loadList(itm.path); });
        ops.appendChild(enterBtn);
        var zipBtn = document.createElement('a');
        zipBtn.className = 'btn';
        zipBtn.href = apiUrl('zip', { path: itm.path });
        zipBtn.setAttribute('download', '');
        zipBtn.style.textDecoration = 'none';
        zipBtn.textContent = '打包ZIP';
        zipBtn.title = '将整个文件夹压缩成 ZIP 下载（手机边压缩边传，不占额外存储）';
        ops.appendChild(zipBtn);
      } else {
        var kind = previewKind(itm);
        var pvBtn = mkBtn(kind === 'other' ? '查看/下载' : '预览', function(){ previewAt(idx); });
        var dlUrl = apiUrl('dl', { path: itm.path, dl: '1' });
        var dlBtn = document.createElement('a');
        dlBtn.className = 'btn';
        dlBtn.href = dlUrl;
        dlBtn.download = nameText;
        dlBtn.textContent = '下载';
        dlBtn.style.textDecoration = 'none';
        ops.appendChild(pvBtn);
        ops.appendChild(dlBtn);
      }
      var delBtn = mkBtn('删除', function(){ deleteOne(itm); }, true);
      ops.appendChild(delBtn);

      tdOps.appendChild(ops);
      tr.appendChild(tdChk);
      tr.appendChild(tdName);
      tr.appendChild(tdSize);
      tr.appendChild(tdTime);
      tr.appendChild(tdOps);
      tb.appendChild(tr);
      } catch (rowErr) {
        var errTr = document.createElement('tr');
        var errTd = document.createElement('td');
        errTd.colSpan = 5;
        errTd.style.color = '#E57373';
        errTd.textContent = '第 ' + (idx+1) + ' 行渲染异常：' + rowErr.message + ' · 原始：' + nameText;
        errTr.appendChild(errTd);
        tb.appendChild(errTr);
      }
    })(filteredItems.length - 1, it, nm, isDir);
  }
  byId('emptyHint').textContent = filteredItems.length === 0 ? (q ? '没有匹配筛选条件的文件' : '当前目录为空，可拖拽文件到上方区域上传') : '';
  var diag = byId('diagLine');
  if (diag) diag.textContent = '网页 v' + WEB_VER + ' · 当前目录「' + (curPath || '根目录') + '」共 ' + items.length + ' 项（文件夹 ' + dirCount + ' 个）' + (items.length ? ' · 首条原始数据: ' + lastRawSample : '');
  updateBatchBar();
}

function mkBtn(label, fn, danger){
  var b = document.createElement('button');
  b.className = 'btn' + (danger ? ' btn-danger' : '');
  b.textContent = label;
  b.onclick = fn;
  return b;
}

function updateBatchBar(){
  var n = 0;
  for (var k in selectedPaths) if (selectedPaths[k]) n++;
  var btn = byId('batchDelBtn');
  btn.style.display = n > 0 ? 'inline-block' : 'none';
  var zbtn = byId('batchZipBtn');
  if (zbtn) zbtn.style.display = n > 0 ? 'inline-block' : 'none';
  btn.textContent = '删除选中 (' + n + ')';
  byId('checkAll').checked = (filteredItems.length > 0 && n === filteredItems.length);
}

function toggleAll(checked){
  selectedPaths = {};
  if (checked) { for (var i=0;i<filteredItems.length;i++) selectedPaths[filteredItems[i].path] = true; }
  render();
}

async function doDelete(paths){
  var okCount = 0, errs = [];
  for (var i=0;i<paths.length;i++){
    var p = paths[i];
    try {
      await requestJson(apiUrl('api/delete', { path: p }), { method: 'POST' });
      okCount++;
    } catch (e) {
      errs.push(p.split('/').pop() + '：' + e.message);
    }
  }
  selectedPaths = {};
  reloadCurrent();
  var msg = '已删除 ' + okCount + '/' + paths.length + ' 项';
  if (errs.length) msg += '\n失败详情：\n' + errs.join('\n');
  showBanner(msg, errs.length > 0);
  byId('upStatus').textContent = msg;
  return okCount;
}

async function deleteOne(itm){
  var tip = isDirItem(itm) ? ('确定删除文件夹「' + itemName(itm) + '」吗？\n\n注意：文件夹内的所有子文件和子目录都会被一并删除！') : ('确定删除文件「' + itemName(itm) + '」吗？\n\n删除后将从手机存储中移除，不会进回收站。');
  if (!window.confirm(tip)) return;
  closeModal();
  await doDelete([itm.path]);
}

async function deleteSelected(){
  var paths = [];
  for (var k in selectedPaths) if (selectedPaths[k]) paths.push(k);
  if (!paths.length) return;
  if (!window.confirm('确定删除选中的 ' + paths.length + ' 个项目吗？（含文件夹内的全部内容，不可恢复）')) return;
  closeModal();
  await doDelete(paths);
}

async function mkdirPrompt(){
  var name = window.prompt('输入新文件夹名称（创建在当前目录）：', '');
  if (!name) return;
  try {
    await requestJson(apiUrl('api/mkdir', { dir: curPath, name: name }), { method: 'POST' });
    reloadCurrent();
  } catch (e) {
    showBanner('新建文件夹失败：' + e.message, true);
  }
}

var activePdfDoc = null;
var pdfRenderGen = 0;
var pdfJsPromise = null;
function clearPreviewMedia(){
  pdfRenderGen++;
  if (activePdfDoc) { try { activePdfDoc.destroy(); } catch(e){} activePdfDoc = null; }
  var body = byId('modalBody');
  var media = body.querySelectorAll('video,audio');
  for (var i=0;i<media.length;i++){ try { media[i].pause(); } catch(e){} }
}
function ensurePdfJs(){
  if (window.pdfjsLib) return Promise.resolve(window.pdfjsLib);
  if (pdfJsPromise) return pdfJsPromise;
  pdfJsPromise = new Promise(function(resolve, reject){
    var sc = document.createElement('script');
    sc.src = apiUrl('static/pdfjs/pdf.min.js', {});
    sc.onload = function(){
      if (window.pdfjsLib) {
        window.pdfjsLib.GlobalWorkerOptions.workerSrc = 'static/pdfjs/pdf.worker.min.js';
        resolve(window.pdfjsLib);
      } else reject(new Error('PDF 引擎脚本未正确初始化'));
    };
    sc.onerror = function(){ pdfJsPromise = null; reject(new Error('无法从手机加载 PDF 引擎脚本')); };
    document.head.appendChild(sc);
  });
  return pdfJsPromise;
}
function renderPdfPreview(it, fileUrl, body){
  var myGen = ++pdfRenderGen;
  var bar = document.createElement('div');
  bar.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:8px;margin-bottom:10px;flex-wrap:wrap';
  var st = document.createElement('span');
  st.style.cssText = 'color:var(--sub);font-size:13px';
  st.textContent = '正在加载 PDF 引擎…';
  var ctrls = document.createElement('div');
  ctrls.style.cssText = 'display:flex;gap:6px;align-items:center';
  var zoomLabel = '1.2';
  var scale = 1.2;
  var minus = mkBtn('－', function(){ scale = Math.max(0.6, +(scale - 0.2).toFixed(2)); zoomLabel = scale; startRender(); });
  var plus = mkBtn('＋', function(){ scale = Math.min(3.0, +(scale + 0.2).toFixed(2)); zoomLabel = scale; startRender(); });
  ctrls.appendChild(minus); ctrls.appendChild(plus);
  bar.appendChild(st); bar.appendChild(ctrls);
  body.appendChild(bar);

  var wrap = document.createElement('div');
  wrap.style.cssText = 'background:#3c424b;padding:12px;border-radius:8px;max-height:74vh;overflow:auto;text-align:center';
  body.appendChild(wrap);

  var docPromise = null;
  function startRender(){
    myGen = ++pdfRenderGen;
    wrap.innerHTML = '';
    if (!docPromise) return;
    st.textContent = '正在打开 PDF…（缩放 ' + zoomLabel + 'x）';
    docPromise.then(function(pdf){
      if (myGen !== pdfRenderGen) return;
      activePdfDoc = pdf;
      var total = pdf.numPages;
      var maxPages = Math.min(total, 150);
      var chain = Promise.resolve();
      for (var p = 1; p <= maxPages; p++) {
        (function(pageNum){
          chain = chain.then(function(){
            if (myGen !== pdfRenderGen) return;
            return pdf.getPage(pageNum).then(function(page){
              if (myGen !== pdfRenderGen) return;
              var vp = page.getViewport({ scale: scale });
              var cv = document.createElement('canvas');
              cv.width = vp.width; cv.height = vp.height;
              cv.style.cssText = 'display:block;margin:0 auto 12px;max-width:100%;height:auto;background:#fff;box-shadow:0 2px 8px rgba(0,0,0,.35)';
              wrap.appendChild(cv);
              st.textContent = '第 ' + pageNum + ' / ' + total + ' 页 · 正在渲染…（可点右上角下载原文件）';
              return page.render({ canvasContext: cv.getContext('2d'), viewport: vp }).promise;
            }).catch(function(e){
              if (myGen === pdfRenderGen) {
                var warn = document.createElement('p');
                warn.style.color = '#F5C542';
                warn.textContent = '第 ' + pageNum + ' 页渲染跳过：' + (e && e.message ? e.message : e);
                wrap.appendChild(warn);
              }
            });
          });
        })(p);
      }
      return chain.then(function(){
        if (myGen !== pdfRenderGen) return;
        st.textContent = '共 ' + total + ' 页' + (total > maxPages ? '（页面预览仅显示前 ' + maxPages + ' 页，完整请下载）' : ' · 已全部加载，可滚动查看');
      });
    }).catch(function(err){
      if (myGen !== pdfRenderGen) return;
      wrap.innerHTML = '';
      var msg = document.createElement('p');
      msg.style.cssText = 'color:#FFD1D1;text-align:left';
      msg.textContent = 'PDF 引擎预览失败（' + (err && err.message ? err.message : String(err)) + '）。已尝试调用浏览器内置阅读器，若下方仍空白请点击右上角「下载原文件」查看。';
      var f = document.createElement('iframe');
      f.src = fileUrl;
      f.style.cssText = 'width:100%;height:60vh;border:none;background:#fff;border-radius:6px';
      wrap.appendChild(msg);
      wrap.appendChild(f);
    });
  }

  ensurePdfJs().then(function(pdfjsLib){
    if (myGen !== pdfRenderGen) return;
    st.textContent = '正在读取 PDF 文件…';
    docPromise = pdfjsLib.getDocument({
      url: fileUrl,
      cMapUrl: 'static/pdfjs/cmaps/',
      cMapPacked: true,
      standardFontDataUrl: 'static/pdfjs/standard_fonts/',
      rangeChunkSize: 65536
    }).promise;
    startRender();
  }).catch(function(err){
    if (myGen !== pdfRenderGen) return;
    st.textContent = 'PDF.js 不可用：' + (err && err.message ? err.message : err) + '，已切换浏览器内置阅读器（若空白请下载后查看）';
    var f = document.createElement('iframe');
    f.src = fileUrl;
    wrap.appendChild(f);
  });
}
function zipSelected(){
  var paths = [];
  for (var k in selectedPaths) if (selectedPaths[k]) paths.push(k);
  if (!paths.length) { showBanner('请先勾选要打包下载的文件夹或文件', true); return; }
  if (paths.length > 100) { showBanner('一次最多打包 100 个顶层项目，请分批打包', true); return; }
  var q = [];
  for (var i=0;i<paths.length;i++) q.push('path=' + encodeURIComponent(paths[i]));
  var url = 'zip?' + q.join('&') + (TQ ? '&' + TQ : '');
  triggerDownloadUrl(url);
}
function triggerDownloadUrl(url){
  var a = document.createElement('a');
  a.href = url;
  a.download = 'download.zip';
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  setTimeout(function(){ if (a.parentNode) a.parentNode.removeChild(a); }, 1000);
}

function closeModal(){
  clearPreviewMedia();
  byId('modalMask').className = 'modal-mask';
  byId('modalBody').innerHTML = '';
}

function onMaskClick(ev){ if (ev.target === byId('modalMask')) closeModal(); }

function openModalBase(title, fileUrl){
  clearPreviewMedia();
  byId('modalTitle').textContent = title;
  byId('modalDownload').href = fileUrl;
  byId('modalBody').innerHTML = '';
  byId('modalMask').className = 'modal-mask show';
}

async function previewAt(idx){
  var it = filteredItems[idx];
  if (!it) return;
  if (it.dir) { loadList(it.path); return; }
  var kind = previewKind(it);
  var url = apiUrl('dl', { path: it.path });
  openModalBase(it.name + '  (' + fmtSize(it.size) + ')', url);
  var body = byId('modalBody');

  if (kind === 'image') {
    var img = document.createElement('img');
    img.src = url;
    img.onerror = function(){
      body.innerHTML = '';
      var p = document.createElement('p');
      p.style.color = 'var(--sub)';
      p.textContent = '浏览器无法解码此图片格式（如 HEIC 原片），请点击右上角「下载原文件」查看。';
      body.appendChild(p);
    };
    body.appendChild(img);
  } else if (kind === 'video') {
    var v = document.createElement('video');
    v.controls = true;
    v.autoplay = true;
    v.src = url;
    v.onerror = function(){ showBanner('此视频编码浏览器不支持直接解码（如部分 MKV/AC3 音轨），请点击「下载原文件」本地播放。', true); };
    body.appendChild(v);
  } else if (kind === 'audio') {
    var a = document.createElement('audio');
    a.controls = true;
    a.autoplay = true;
    a.src = url;
    body.appendChild(a);
    var tip = document.createElement('p');
    tip.style.color = 'var(--sub)';
    tip.style.fontSize = '12px';
    tip.textContent = '正在播放：' + it.name;
    body.appendChild(tip);
  } else if (kind === 'pdf') {
    renderPdfPreview(it, url, body);
  } else if (kind === 'text') {
    body.innerHTML = '<p style="color:var(--sub)">正在读取文本…</p>';
    try {
      var data = await requestJson(apiUrl('api/text', { path: it.path }));
      body.innerHTML = '';
      if (data.truncated) {
        var warn = document.createElement('div');
        warn.style.cssText = 'text-align:left;color:#F5C542;font-size:12px;margin-bottom:8px';
        warn.textContent = '文件较大，仅预览前 2 MB 内容（完整内容请点「下载原文件」）';
        body.appendChild(warn);
      }
      var pre = document.createElement('pre');
      pre.textContent = data.text || '（空文件）';
      body.appendChild(pre);
    } catch (e) {
      body.innerHTML = '';
      var err = document.createElement('p');
      err.style.color = '#E57373';
      err.textContent = '读取预览失败：' + e.message;
      body.appendChild(err);
    }
  } else {
    body.innerHTML = '<p style="color:var(--sub)">此文件类型（.' + esc(it.ext || '') + '）不支持浏览器内嵌预览。<br>你可以点击右上角「下载原文件」后用电脑软件打开。</p>';
  }
}

document.addEventListener('keydown', function(ev){ if (ev.key === 'Escape') closeModal(); });

function goUp(){
  if(!curPath) return;
  var parts = curPath.split('/');
  parts.pop();
  loadList(parts.join('/'));
}

async function uploadFiles(files){
  var wrap = byId('progWrap');
  var bar = byId('progBar');
  var st = byId('upStatus');
  wrap.style.display = 'block';
  bar.style.width = '0%';
  var okCount = 0, failMsgs = [];
  for (var i=0;i<files.length;i++){
    var f = files[i];
    st.textContent = '正在上传 ('+(i+1)+'/'+files.length+')：'+f.name;
    await new Promise(function(resolve){
      var xhr = new XMLHttpRequest();
      xhr.open('POST', apiUrl('upload', { dir: curPath, name: f.name }));
      xhr.upload.onprogress = function(e){ if(e.lengthComputable) bar.style.width = (e.loaded/e.total*100).toFixed(1)+'%'; };
      xhr.onload = function(){
        var parsed = null;
        try { parsed = JSON.parse(xhr.responseText); } catch(err){}
        if (xhr.status >= 200 && xhr.status < 300 && parsed && parsed.ok) {
          okCount++;
        } else {
          failMsgs.push(f.name + '：' + ((parsed && parsed.error) ? parsed.error : ('HTTP ' + xhr.status)));
        }
        resolve();
      };
      xhr.onerror = function(){ failMsgs.push(f.name + '：网络连接中断'); resolve(); };
      xhr.ontimeout = function(){ failMsgs.push(f.name + '：上传超时'); resolve(); };
      xhr.timeout = 10 * 60 * 1000;
      xhr.send(f);
    });
  }
  bar.style.width = '100%';
  var msg = '上传完成：成功 ' + okCount + ' 个，失败 ' + failMsgs.length + ' 个';
  if (failMsgs.length) msg += '\n' + failMsgs.join('\n');
  st.textContent = msg;
  setTimeout(function(){ wrap.style.display='none'; }, 1500);
  reloadCurrent();
}

byId('fileInput').addEventListener('change', function(e){ if(e.target.files.length)uploadFiles(e.target.files); e.target.value=''; });
var dz = byId('dropZone');
dz.addEventListener('dragover', function(e){ e.preventDefault(); dz.style.borderColor='#33B5E5'; });
dz.addEventListener('dragleave', function(e){ dz.style.borderColor='#3b4a5f'; });
dz.addEventListener('drop', function(e){ e.preventDefault(); dz.style.borderColor='#3b4a5f'; if(e.dataTransfer.files.length)uploadFiles(e.dataTransfer.files); });
loadList('');
</script>
</body>
</html>
"""
    }
}
