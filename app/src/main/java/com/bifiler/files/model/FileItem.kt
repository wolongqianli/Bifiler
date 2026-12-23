package com.bifiler.files.model

object Locators {
    const val LOCAL_PREFIX = "local:"
    const val FTP_PREFIX = "ftp://"
    const val ROOT_DIR_LOCATOR = "local:/"

    fun local(path: String): String {
        val p = if (path.startsWith("/")) path else "/$path"
        return LOCAL_PREFIX + p
    }

    fun isLocal(locator: String): Boolean = locator.startsWith(LOCAL_PREFIX)

    fun localPath(locator: String): String? =
        if (locator.startsWith(LOCAL_PREFIX)) locator.removePrefix(LOCAL_PREFIX) else null

    /** locator format: zip:<zipFileAbsPath>!/<entryPath> */
    fun zip(zipFilePath: String, entryPath: String = ""): String {
        val clean = entryPath.trimStart('/')
        return "zip:$zipFilePath!/$clean"
    }

    fun zipParts(locator: String): Pair<String, String>? {
        if (!locator.startsWith("zip:")) return null
        val body = locator.removePrefix("zip:")
        val idx = body.indexOf("!/")
        return if (idx < 0) null else body.substring(0, idx) to body.substring(idx + 2)
    }

    /** locator format: ftp://<connId>/<remotePathWithoutLeadingSlash> */
    fun ftp(connId: String, remotePath: String = "/"): String {
        val clean = remotePath.trimStart('/')
        return FTP_PREFIX + connId + "/" + clean
    }

    fun ftpParts(locator: String): Pair<String, String>? {
        if (!locator.startsWith(FTP_PREFIX)) return null
        val body = locator.removePrefix(FTP_PREFIX)
        val idx = body.indexOf('/')
        return if (idx < 0) body to "/" else body.substring(0, idx) to "/" + body.substring(idx + 1)
    }

    /** Parent directory locator, or null when at root of current scope. */
    fun parentOf(locator: String): String? {
        if (locator.startsWith(LOCAL_PREFIX)) {
            val p = localPath(locator) ?: return null
            if (p == "/" || p.isEmpty()) return null
            val parent = p.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
            return local(parent)
        }
        zipParts(locator)?.let { (zipFile, entry) ->
            if (entry.isEmpty()) return local((java.io.File(zipFile).parent ?: "/").replace('\\', '/'))
            val trimmed = entry.trimEnd('/')
            val idx = trimmed.lastIndexOf('/')
            val parentEntry = if (idx < 0) "" else trimmed.substring(0, idx + 1)
            return zip(zipFile, parentEntry)
        }
        ftpParts(locator)?.let { (id, path) ->
            if (path == "/" || path.isEmpty()) return null
            val trimmed = path.trimEnd('/')
            val idx = trimmed.lastIndexOf('/')
            val parent = if (idx <= 0) "/" else trimmed.substring(0, idx)
            return ftp(id, parent)
        }
        return null
    }
}

data class FileItem(
    val locator: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val isHidden: Boolean = false,
    val readable: Boolean = true,
    val writable: Boolean = true,
    /** Direct children count for zip virtual folders or item count summary */
    val childCount: Int = -1,
    val iconTag: String? = null
) {
    val displaySize: String
        get() = when {
            isDir && childCount >= 0 -> "$childCount 项"
            isDir -> "文件夹"
            else -> com.bifiler.files.util.FormatUtils.formatSize(size)
        }
}
