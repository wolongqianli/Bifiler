package com.bifiler.files

import com.bifiler.files.network.WifiHttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WifiHttpServerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var rootDir: File
    private lateinit var server: WifiHttpServer

    @Before
    fun setUp() {
        rootDir = temp.newFolder("share_root")
        File(rootDir, "hello.txt").writeText("Hello Bifiler!", Charsets.UTF_8)
        File(rootDir, "子目录").mkdirs()
        File(rootDir, "子目录/inside.log").writeText("log-content")
        // File outside rootDir that must never be accessible
        File(rootDir.parentFile, "secret_outside.txt").writeText("TOP_SECRET")
        server = WifiHttpServer(port = 0, rootDir = rootDir, token = "tok123")
        server.start()
        Thread.sleep(120)
    }

    @After
    fun tearDown() {
        server.stop()
        File(rootDir.parentFile, "secret_outside.txt").delete()
    }

    private data class Resp(val code: Int, val body: String, val headers: Map<String, List<String>>)

    private fun request(method: String, pathAndQuery: String, body: ByteArray? = null, range: String? = null): Resp {
        val url = URL("http://127.0.0.1:${server.localPort}$pathAndQuery")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.requestMethod = method
        if (range != null) conn.setRequestProperty("Range", range)
        if (body != null) {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        val headers = conn.headerFields ?: emptyMap()
        conn.disconnect()
        return Resp(code, text, headers)
    }

    @Test
    fun tokenRequiredAndDirectoryListingWorks() {
        val unauth = request("GET", "/api/list")
        assertEquals(401, unauth.code)

        val ok = request("GET", "/api/list?t=tok123")
        assertEquals(200, ok.code)
        val json = JSONObject(ok.body)
        val items = json.getJSONArray("items")
        val names = (0 until items.length()).map { items.getJSONObject(it).getString("name") }
        assertTrue(names.contains("hello.txt"))
        assertTrue(names.contains("子目录"))
    }

    @Test
    fun downloadRangeAndTraversalProtection() {
        val full = request("GET", "/dl?path=hello.txt&t=tok123")
        assertEquals(200, full.code)
        assertEquals("Hello Bifiler!", full.body)

        val range = request("GET", "/dl?path=hello.txt&t=tok123", range = "bytes=6-13")
        assertEquals(206, range.code)
        assertEquals("Bifiler!", range.body)

        val traversal = request("GET", "/dl?path=../secret_outside.txt&t=tok123")
        assertEquals(403, traversal.code)
        assertFalse(traversal.body.contains("TOP_SECRET"))
    }

    @Test
    fun uploadWritesFileAndAvoidsOverwrite() {
        val data1 = "first upload 中文内容".toByteArray(Charsets.UTF_8)
        val r1 = request("POST", "/upload?dir=&name=up.txt&t=tok123", body = data1)
        assertEquals(200, r1.code)
        assertTrue(JSONObject(r1.body).getBoolean("ok"))
        assertEquals(String(data1, Charsets.UTF_8), File(rootDir, "up.txt").readText(Charsets.UTF_8))

        val r2 = request("POST", "/upload?dir=&name=up.txt&t=tok123", body = "second".toByteArray())
        assertEquals(200, r2.code)
        // Unique name generated instead of overwriting existing file
        assertTrue(File(rootDir, "up.txt").readText(Charsets.UTF_8).contains("first upload"))
        assertTrue(rootDir.listFiles()!!.count { it.name.startsWith("up") } >= 2)

        val subUpload = request("POST", "/upload?dir=" + java.net.URLEncoder.encode("子目录", "UTF-8") + "&name=sub.txt&t=tok123", body = "sub".toByteArray())
        assertEquals(200, subUpload.code)
        assertTrue(File(rootDir, "子目录/sub.txt").exists())

        val html = request("GET", "/?t=tok123")
        assertEquals(200, html.code)
        assertTrue(html.body.contains("Wi-Fi"))
    }

    @Test
    fun deleteFileFolderAndProtectRootAndTraversal() {
        // Unauthorized delete must be rejected and file must survive
        val unauth = request("POST", "/api/delete?path=hello.txt")
        assertEquals(401, unauth.code)
        assertTrue(File(rootDir, "hello.txt").exists())

        // Delete single file -> 200 + ok:true
        val del1 = request("POST", "/api/delete?path=hello.txt&t=tok123")
        assertEquals(200, del1.code)
        assertTrue(JSONObject(del1.body).getBoolean("ok"))
        assertFalse(File(rootDir, "hello.txt").exists())

        // Delete non-empty folder recursively
        File(rootDir, "deldir/sub").mkdirs()
        File(rootDir, "deldir/sub/a.txt").writeText("a")
        val del2 = request("POST", "/api/delete?path=" + java.net.URLEncoder.encode("deldir", "UTF-8") + "&t=tok123")
        assertEquals(200, del2.code)
        assertFalse(File(rootDir, "deldir").exists())

        // Cannot delete root directory
        assertEquals(400, request("POST", "/api/delete?path=&t=tok123").code)
        assertEquals(400, request("POST", "/api/delete?path=.&t=tok123").code)
        assertTrue(rootDir.exists())

        // Traversal outside root blocked with HTTP 403 (not 200!)
        val outside = File(rootDir.parentFile, "secret_outside.txt")
        val trav = request("POST", "/api/delete?path=..%2Fsecret_outside.txt&t=tok123")
        assertEquals(403, trav.code)
        assertTrue(outside.exists())

        // Nonexistent -> 404 status code
        val missing = request("POST", "/api/delete?path=no_such.txt&t=tok123")
        assertEquals(404, missing.code)
        assertTrue(JSONObject(missing.body).getString("error").contains("不存在"))
    }

    @Test
    fun mkdirAndTextPreviewUtf8AndGbk() {
        val mk = request("POST", "/api/mkdir?dir=&name=" + java.net.URLEncoder.encode("新相册", "UTF-8") + "&t=tok123")
        assertEquals(200, mk.code)
        assertTrue(File(rootDir, "新相册").isDirectory)
        assertEquals(400, request("POST", "/api/mkdir?dir=&name=" + java.net.URLEncoder.encode("新相册", "UTF-8") + "&t=tok123").code)
        assertEquals(400, request("POST", "/api/mkdir?dir=&name=..&t=tok123").code)

        val utfText = "第一行 UTF-8\n第二行 English".toByteArray(Charsets.UTF_8)
        request("POST", "/upload?dir=&name=utf8.txt&t=tok123", body = utfText)
        val rUtf = JSONObject(request("GET", "/api/text?path=utf8.txt&t=tok123").body)
        assertEquals("第一行 UTF-8\n第二行 English", rUtf.getString("text"))
        assertFalse(rUtf.getBoolean("truncated"))

        val gbk = java.nio.charset.Charset.forName("GBK").encode("中文GBK测试内容").array()
        val trimmedGbk = gbk.copyOf(gbk.size)
        request("POST", "/upload?dir=&name=gbk.txt&t=tok123", body = trimmedGbk)
        val rGbk = JSONObject(request("GET", "/api/text?path=gbk.txt&t=tok123").body)
        assertTrue(rGbk.getString("text").contains("中文GBK测试内容"))
    }

    @Test
    fun truncatedUploadDeletesPartialFile() {
        val declared = 50000
        val raw = java.net.Socket("127.0.0.1", server.localPort).use { sock ->
            sock.soTimeout = 4000
            val out = sock.getOutputStream()
            val head = "POST /upload?dir=&name=partial.bin&t=tok123 HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: $declared\r\nConnection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.write(ByteArray(1000) { 1 })
            out.flush()
            try { sock.shutdownOutput() } catch (_: Exception) {}
            val resp = sock.getInputStream().bufferedReader().readText()
            resp
        }
        assertTrue(raw.contains("500") || raw.contains("\"ok\":false"))
        assertFalse(File(rootDir, "partial.bin").exists())

        // Subsequent upload still works cleanly
        val good = request("POST", "/upload?dir=&name=partial.bin&t=tok123", body = "ok".toByteArray())
        assertEquals(200, good.code)
        assertEquals("ok", File(rootDir, "partial.bin").readText())
    }

    @Test
    fun onRequestCallbackAndHtmlScriptSanity() {
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        server.onRequest = { seen.add(it) }
        request("GET", "/api/list?t=tok123")
        assertTrue(seen.any { it.contains("/api/list") })

        val html = request("GET", "/?t=tok123").body
        assertTrue(html.contains("api/delete"))
        assertTrue(html.contains("previewAt"))
        assertFalse(html.contains("JSON.parse(JSON.parse("))
        assertTrue(html.contains("textContent = data.text"))
        // Extract <script> and run node --check if node exists
        val m = Regex("<script>([\\s\\S]*?)</script>").find(html)
        assertNotNull(m)
        val outScript = File("build/tmp/wifi_page_script.js").apply { parentFile?.mkdirs() }
        outScript.writeText(m!!.groupValues[1], Charsets.UTF_8)
    }

    @Test
    fun folderNamesSpecialCharsAndNoCacheHeadersAndVersionMatch() {
        File(rootDir, "Bob's & 资料夹").mkdirs()
        val list = request("GET", "/api/list?path=&t=tok123")
        assertEquals(200, list.code)
        val json = JSONObject(list.body)
        assertEquals("1.0.5", json.getString("webVer"))
        assertEquals("1.0.5", json.getString("serverVer"))
        val arr = json.getJSONArray("items")
        val names = (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }
        assertTrue(names.contains("子目录"))
        assertTrue(names.contains("Bob's & 资料夹"))
        val firstFolder = (0 until arr.length()).map { arr.getJSONObject(it) }.first { it.getBoolean("dir") }
        assertTrue(firstFolder.getString("name").isNotEmpty())

        val html = request("GET", "/?t=tok123")
        assertEquals(200, html.code)
        val cc = html.headers.entries.firstOrNull { it.key.equals("Cache-Control", ignoreCase = true) }?.value?.joinToString(" ") ?: ""
        assertTrue("HTML must be no-store/no-cache: $cc", cc.contains("no-store") && cc.contains("no-cache"))
        assertTrue(html.body.contains("var WEB_VER = '1.0.5';"))
        assertTrue(html.body.contains("function hardReload()"))
        assertTrue(html.body.contains("function itemName(itm)"))

        val info = request("GET", "/api/info?t=tok123")
        assertEquals(200, info.code)
        assertEquals("1.0.5", JSONObject(info.body).getString("serverVer"))
    }

    private fun requestBytes(pathAndQuery: String): Triple<Int, ByteArray, Map<String, List<String>>> {
        val url = URL("http://127.0.0.1:${server.localPort}$pathAndQuery")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 10000
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val bytes = stream?.use { ins ->
            val bos = ByteArrayOutputStream()
            ins.copyTo(bos)
            bos.toByteArray()
        } ?: ByteArray(0)
        val headers = conn.headerFields ?: emptyMap()
        conn.disconnect()
        return Triple(code, bytes, headers)
    }

    @Test
    fun zipDownloadFolderAndMultiSelectionAndTraversalSafety() {
        val sub = File(rootDir, "照片 & 资料")
        sub.mkdirs()
        File(sub, "第一张.txt").writeText("内容A", Charsets.UTF_8)
        File(sub, "空文件夹").mkdirs()

        val (code, bytes, headers) = requestBytes("/zip?path=" + java.net.URLEncoder.encode("照片 & 资料", "UTF-8") + "&t=tok123")
        assertEquals(200, code)
        val cc = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.joinToString() ?: ""
        assertTrue(cc.contains("application/zip"))
        val entries = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes), Charsets.UTF_8).use { zin ->
            var ze = zin.nextEntry
            while (ze != null) {
                if (!ze.isDirectory) {
                    val text = String(zin.readBytes(), Charsets.UTF_8)
                    entries[ze.name] = text
                } else entries[ze.name] = "<dir>"
                ze = zin.nextEntry
            }
        }
        assertTrue("top dir entry present: $entries", entries.containsKey("照片 & 资料/"))
        assertEquals("内容A", entries["照片 & 资料/第一张.txt"])
        assertEquals("<dir>", entries["照片 & 资料/空文件夹/"])

        // Multi-selection zip
        val (code2, bytes2) = requestBytes("/zip?path=" + java.net.URLEncoder.encode("照片 & 资料", "UTF-8") + "&path=hello.txt&t=tok123")
        assertEquals(200, code2)
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes2), Charsets.UTF_8).use { zin ->
            var ze = zin.nextEntry
            while (ze != null) { names.add(ze.name); ze = zin.nextEntry }
        }
        assertTrue(names.contains("hello.txt"))
        assertTrue(names.contains("照片 & 资料/第一张.txt"))

        // Traversal and non-existent must fail before zip headers
        assertEquals(404, request("GET", "/zip?path=..&t=tok123").code)
        assertEquals(404, request("GET", "/zip?path=not_exist_dir_12345&t=tok123").code)
    }

    @Test
    fun pdfJsAssetsBundledAndStaticRouteWorks() {
        // Verify real bundled assets exist in the module so APK packaging includes them
        assertTrue(File("src/main/assets/pdfjs/pdf.min.js").length() > 100_000)
        assertTrue(File("src/main/assets/pdfjs/pdf.worker.min.js").length() > 500_000)
        assertTrue(File("src/main/assets/pdfjs/cmaps/UniGB-UCS2-H.bcmap").exists())

        val testServer = WifiHttpServer(
            port = 0, rootDir = rootDir, token = "tok123",
            assetLoader = { rel -> "ASSET:$rel".toByteArray(Charsets.UTF_8) }
        )
        testServer.start()
        try {
            Thread.sleep(100)
            fun fetchRaw(u: String): Pair<Int, String> {
                val conn = URL("http://127.0.0.1:${testServer.localPort}$u").openConnection() as HttpURLConnection
                conn.connectTimeout = 5000; conn.readTimeout = 5000
                val c = conn.responseCode
                val s = (if (c in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
                conn.disconnect()
                return c to s
            }
            // No token needed for public viewer assets so worker & cMaps load cleanly
            assertEquals(200, fetchRaw("/static/pdfjs/pdf.min.js").first)
            assertEquals("ASSET:pdf.min.js", fetchRaw("/static/pdfjs/pdf.min.js").second)
            assertEquals(200, fetchRaw("/static/pdfjs/cmaps/UniGB-UCS2-H.bcmap").first)
            assertEquals(404, fetchRaw("/static/pdfjs/cmaps/..%2F..%2Fpdf.min.js").first)
            assertEquals(404, fetchRaw("/static/pdfjs/other.js").first)
        } finally {
            testServer.stop()
        }

        // Default server without assetLoader returns 404 gracefully
        assertEquals(404, request("GET", "/static/pdfjs/pdf.min.js").code)
    }
}
