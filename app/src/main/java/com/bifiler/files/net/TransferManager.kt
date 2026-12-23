package com.bifiler.files.net

import android.content.Context
import com.bifiler.files.model.FileItem
import com.bifiler.files.model.Locators
import com.bifiler.files.util.FileOps
import com.bifiler.files.util.RootShell
import java.io.File
import java.io.IOException

object TransferManager {
    @Volatile
    var clipItems: List<FileItem> = emptyList()

    @Volatile
    var clipIsCut: Boolean = false

    fun setClipboard(items: List<FileItem>, isCut: Boolean) {
        clipItems = items.toList()
        clipIsCut = isCut
    }

    fun clearClipboard() {
        clipItems = emptyList()
        clipIsCut = false
    }

    fun pasteInto(context: Context, destLocator: String, cb: FileOps.ProgressCallback): Pair<Int, String?> {
        val items = clipItems
        if (items.isEmpty()) return 0 to "剪贴板为空"
        val isCut = clipIsCut
        var count = 0
        var error: String? = null
        val cacheRoot = File(context.cacheDir, "xfer_tmp")
        try {
            when {
                Locators.isLocal(destLocator) -> {
                    val destDir = File(Locators.localPath(destLocator)!!)
                    if (!destDir.exists() && !destDir.mkdirs()) throw IOException("目标目录不可写: $destLocator")
                    for (item in items) {
                        if (cb.isCancelled()) break
                        copyItemToLocal(context, item, destDir, isCut, cacheRoot, cb)
                        count++
                    }
                }
                Locators.ftpParts(destLocator) != null -> {
                    val (connId, remoteDir) = Locators.ftpParts(destLocator)!!
                    for (item in items) {
                        if (cb.isCancelled()) break
                        copyItemToFtp(item, connId, remoteDir, isCut, cacheRoot, cb)
                        count++
                    }
                }
                Locators.zipParts(destLocator) != null -> {
                    return 0 to "不支持直接写入 ZIP 压缩包内部，请解压后操作，或选中文件使用「压缩 ZIP」"
                }
            }
        } catch (e: InterruptedException) {
            return count to "操作已取消"
        } catch (e: Exception) {
            error = e.message ?: "传输失败"
        } finally {
            cacheRoot.deleteRecursively()
        }
        if (count > 0 && error == null) {
            clipItems = emptyList()
        }
        return count to error
    }

    private fun copyItemToLocal(context: Context, item: FileItem, destDir: File, isCut: Boolean, cacheRoot: File, cb: FileOps.ProgressCallback) {
        when {
            Locators.isLocal(item.locator) -> {
                val src = File(Locators.localPath(item.locator)!!)
                val ok: File = try {
                    if (isCut) FileOps.moveLocal(src, destDir, cb) else FileOps.copyLocal(src, destDir, cb)
                } catch (e: Exception) {
                    // Fallback to root shell ONLY when root mode is explicitly enabled by user
                    if (!com.bifiler.files.util.Prefs.rootMode) throw e
                    val destPath = destDir.absolutePath + "/" + src.name
                    val shellCmd = (if (isCut) "mv " else "cp -r ") + RootShell.shellEscape(src.absolutePath) + " " + RootShell.shellEscape(destPath)
                    if (RootShell.runSu(shellCmd, 120).first == 0) File(destPath) else throw e
                }
            }
            Locators.zipParts(item.locator) != null -> {
                val (zipPath, entry) = Locators.zipParts(item.locator)!!
                FileOps.extractZip(zipPath, destDir, entry.ifEmpty { null }, cb)
            }
            Locators.ftpParts(item.locator) != null -> {
                val (connId, remotePath) = Locators.ftpParts(item.locator)!!
                val target = FileOps.uniqueFile(destDir, item.name)
                FtpManager.downloadFtpToLocal(connId, remotePath, target, item.isDir, cb)
                if (isCut) FtpManager.deleteFtp(connId, remotePath, item.isDir)
            }
        }
    }

    private fun copyItemToFtp(item: FileItem, connId: String, remoteDir: String, isCut: Boolean, cacheRoot: File, cb: FileOps.ProgressCallback) {
        val cleanRemote = if (remoteDir.endsWith("/")) remoteDir else "$remoteDir/"
        when {
            Locators.isLocal(item.locator) -> {
                val src = File(Locators.localPath(item.locator)!!)
                FtpManager.uploadLocalToFtp(src, connId, cleanRemote, cb)
                if (isCut) FileOps.deleteLocal(src)
            }
            Locators.zipParts(item.locator) != null -> {
                val (zipPath, entry) = Locators.zipParts(item.locator)!!
                val extracted = FileOps.extractZipEntryTo(zipPath, entry, File(cacheRoot, "z" + System.currentTimeMillis()))
                FtpManager.uploadLocalToFtp(extracted, connId, cleanRemote, cb)
                extracted.deleteRecursively()
            }
            Locators.ftpParts(item.locator) != null -> {
                val (srcConn, srcPath) = Locators.ftpParts(item.locator)!!
                val tmp = File(cacheRoot, "f" + System.currentTimeMillis())
                FtpManager.downloadFtpToLocal(srcConn, srcPath, tmp, item.isDir, cb)
                FtpManager.uploadLocalToFtp(tmp, connId, cleanRemote, cb)
                tmp.deleteRecursively()
                if (isCut) FtpManager.deleteFtp(srcConn, srcPath, item.isDir)
            }
        }
    }
}
