package com.bifiler.files.net

import android.content.Context
import com.bifiler.files.model.FileItem
import com.bifiler.files.model.Locators
import com.bifiler.files.util.FileOps
import com.bifiler.files.util.FormatUtils
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap

data class FtpConfig(
    val id: String,
    val host: String,
    val port: Int = 21,
    val user: String = "anonymous",
    val password: String = "",
    val encoding: String = "UTF-8",
    val passive: Boolean = true
) {
    val label: String get() = if (port == 21) "$host (${user})" else "$host:$port ($user)"
}

object FtpManager {
    private val configs = ConcurrentHashMap<String, FtpConfig>()
    private const val PREFS_NAME = "ftp_configs"

    fun register(config: FtpConfig) {
        configs[config.id] = config
    }

    fun getConfig(id: String): FtpConfig? = configs[id] ?: loadSaved().find { it.id == id }?.also { configs[it.id] = it }

    fun saveRecent(context: Context, config: FtpConfig) {
        configs[config.id] = config
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = JSONArray()
        val all = listOf(config) + loadSaved(context).filter { it.id != config.id }.take(9)
        for (c in all) {
            arr.put(JSONObject().apply {
                put("id", c.id); put("host", c.host); put("port", c.port)
                put("user", c.user); put("password", c.password)
                put("encoding", c.encoding); put("passive", c.passive)
            })
        }
        sp.edit().putString("recent", arr.toString()).apply()
    }

    fun loadSaved(context: Context? = null): List<FtpConfig> {
        val sp = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return configs.values.toList()
        val raw = sp.getString("recent", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val result = ArrayList<FtpConfig>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isNotBlank()) result.add(
                FtpConfig(
                    id = id,
                    host = o.optString("host"),
                    port = o.optInt("port", 21),
                    user = o.optString("user", "anonymous"),
                    password = o.optString("password", ""),
                    encoding = o.optString("encoding", "UTF-8"),
                    passive = o.optBoolean("passive", true)
                )
            )
        }
        return result
    }

    private fun newConnectedClient(config: FtpConfig): FTPClient {
        val client = FTPClient()
        try {
            client.connectTimeout = 10000
            client.defaultTimeout = 20000
            client.controlEncoding = config.encoding
            client.connect(config.host, config.port)
            client.soTimeout = 30000
            if (!client.login(config.user, config.password)) {
                throw IOException("FTP 登录失败: ${client.replyString.trim()}")
            }
            if (config.passive) client.enterLocalPassiveMode() else client.enterLocalActiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            return client
        } catch (e: Exception) {
            try { client.disconnect() } catch (_: Exception) {}
            throw e
        }
    }

    fun <T> withClient(connId: String, block: (FTPClient) -> T): T {
        val cfg = getConfig(connId) ?: throw IOException("FTP 连接配置不存在: $connId")
        val client = newConnectedClient(cfg)
        return try {
            block(client)
        } finally {
            try {
                if (client.isConnected) client.logout()
                client.disconnect()
            } catch (_: Exception) {}
        }
    }

    fun testConnection(config: FtpConfig) {
        val client = newConnectedClient(config)
        try {
            client.logout()
        } finally {
            try { client.disconnect() } catch (_: Exception) {}
        }
    }

    fun list(connId: String, remotePath: String, showHidden: Boolean): List<FileItem> {
        return withClient(connId) { client ->
            val files = client.listFiles(if (remotePath.isBlank()) "/" else remotePath)
            val result = ArrayList<FileItem>()
            for (f in files) {
                if (f.name == "." || f.name == "..") continue
                val isHidden = f.name.startsWith(".")
                if (isHidden && !showHidden) continue
                val fullPath = if (remotePath.endsWith("/")) remotePath + f.name else "$remotePath/${f.name}"
                result.add(
                    FileItem(
                        locator = Locators.ftp(connId, fullPath),
                        name = f.name,
                        isDir = f.type == FTPFile.DIRECTORY_TYPE,
                        size = if (f.type == FTPFile.DIRECTORY_TYPE) 0L else f.size,
                        modified = f.timestamp?.timeInMillis ?: 0L,
                        isHidden = isHidden,
                        writable = true
                    )
                )
            }
            result
        }
    }

    fun uploadLocalToFtp(localFile: File, connId: String, remoteDir: String, cb: FileOps.ProgressCallback? = null) {
        withClient(connId) { client ->
            val cleanDir = if (remoteDir.endsWith("/")) remoteDir.trimEnd('/').ifEmpty { "" } else remoteDir
            if (localFile.isDirectory) {
                val targetDir = "$cleanDir/${localFile.name}"
                client.makeDirectory(targetDir)
                for (child in localFile.listFiles() ?: emptyArray()) {
                    if (cb?.isCancelled() == true) throw InterruptedException("用户取消")
                    uploadLocalToFtp(child, connId, targetDir, cb)
                }
            } else {
                val targetPath = "$cleanDir/${localFile.name}"
                val total = localFile.length()
                BufferedInputStream(FileInputStream(localFile)).use { input ->
                    val out: OutputStream = client.storeFileStream(targetPath)
                        ?: throw IOException("FTP 无法写入: $targetPath (${client.replyString})")
                    out.use { o ->
                        val buf = ByteArray(64 * 1024)
                        var n: Int
                        var done = 0L
                        while (input.read(buf).also { n = it } != -1) {
                            o.write(buf, 0, n)
                            done += n
                            cb?.onProgress(localFile.name, done, total, 0, 1)
                            if (cb?.isCancelled() == true) throw InterruptedException("用户取消")
                        }
                    }
                    if (!client.completePendingCommand()) throw IOException("FTP 上传未完成: ${client.replyString}")
                }
            }
        }
    }

    fun downloadFtpToLocal(connId: String, remotePath: String, localTarget: File, isDir: Boolean, cb: FileOps.ProgressCallback? = null) {
        if (isDir) {
            localTarget.mkdirs()
            val entries = withClient(connId) { client -> client.listFiles(remotePath).filter { it.name != "." && it.name != ".." } }
            for (e in entries) {
                if (cb?.isCancelled() == true) throw InterruptedException("用户取消")
                val childRemote = if (remotePath.endsWith("/")) remotePath + e.name else "$remotePath/${e.name}"
                val childLocal = File(localTarget, e.name)
                downloadFtpToLocal(connId, childRemote, childLocal, e.isDirectory, cb)
            }
        } else {
            localTarget.parentFile?.mkdirs()
            withClient(connId) { client ->
                val input: InputStream = client.retrieveFileStream(remotePath)
                    ?: throw IOException("FTP 无法读取: $remotePath")
                input.use { inp ->
                    BufferedOutputStream(FileOutputStream(localTarget)).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var n: Int
                        while (inp.read(buf).also { n = it } != -1) {
                            out.write(buf, 0, n)
                            cb?.onProgress(remotePath, n.toLong(), 0L, 0, 1)
                            if (cb?.isCancelled() == true) throw InterruptedException("用户取消")
                        }
                    }
                }
                if (!client.completePendingCommand()) throw IOException("FTP 下载未完成: ${client.replyString}")
            }
        }
    }

    fun downloadToFile(connId: String, remotePath: String, out: File) {
        withClient(connId) { client ->
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { fos -> client.retrieveFile(remotePath, fos) }
        }
    }

    fun deleteFtp(connId: String, remotePath: String, isDir: Boolean) {
        withClient(connId) { client ->
            if (isDir) {
                val children = client.listFiles(remotePath).filter { it.name != "." && it.name != ".." }
                for (c in children) {
                    val p = if (remotePath.endsWith("/")) remotePath + c.name else "$remotePath/${c.name}"
                    deleteFtp(connId, p, c.isDirectory)
                }
                client.removeDirectory(remotePath)
            } else {
                if (!client.deleteFile(remotePath)) throw IOException("FTP 删除失败: $remotePath")
            }
            Unit
        }
    }

    fun renameFtp(connId: String, from: String, to: String) {
        withClient(connId) { client ->
            if (!client.rename(from, to)) throw IOException("FTP 重命名失败: ${client.replyString}")
            Unit
        }
    }

    fun mkdirFtp(connId: String, remotePath: String) {
        withClient(connId) { client ->
            if (!client.makeDirectory(remotePath)) throw IOException("FTP 创建目录失败: ${client.replyString}")
            Unit
        }
    }

    fun readableSizeOfFtp(connId: String, path: String): Long {
        return withClient(connId) { client -> client.size(path).toLong() }
    }
}
