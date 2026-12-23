package com.bifiler.files.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "--"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB", "PB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return if (value >= 100) String.format(Locale.US, "%.0f %s", value, units[unit])
        else String.format(Locale.US, "%.1f %s", value, units[unit])
    }

    fun formatDate(ts: Long): String = if (ts <= 0L) "--" else dateFormat.format(Date(ts))

    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "ico")
    val VIDEO_EXTS = setOf("mp4", "mkv", "avi", "mov", "webm", "flv", "wmv", "3gp", "ts", "m4v")
    val AUDIO_EXTS = setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "wma", "opus", "mid")
    val ZIP_EXTS = setOf("zip", "jar", "apk", "ipa", "docx", "xlsx", "pptx")
    val ARCHIVE_EXTS = setOf("zip", "jar", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz", "apk")
    val DB_EXTS = setOf("db", "sqlite", "sqlite3", "db3", "sqlite-wal")
    val CODE_EXTS = setOf(
        "txt", "log", "md", "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties",
        "sh", "bash", "zsh", "bat", "cmd", "ps1", "py", "kt", "java", "js", "ts", "jsx", "tsx",
        "html", "htm", "css", "scss", "c", "cpp", "h", "hpp", "cs", "go", "rs", "rb", "php", "sql",
        "gradle", "kts", "dockerfile", "gitignore", "csv", "tsv", "srt", "ass", "lua", "dart"
    )
    val PDF_EXTS = setOf("pdf")

    enum class Kind { DIR, IMAGE, VIDEO, AUDIO, ZIP, APK, CODE, DB, PDF, OTHER }

    fun kindOf(name: String, isDir: Boolean): Kind {
        if (isDir) return Kind.DIR
        val ext = extension(name)
        return when {
            ext == "apk" -> Kind.APK
            ext in IMAGE_EXTS -> Kind.IMAGE
            ext in VIDEO_EXTS -> Kind.VIDEO
            ext in AUDIO_EXTS -> Kind.AUDIO
            ext in setOf("zip", "jar", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz") -> Kind.ZIP
            ext in DB_EXTS -> Kind.DB
            ext in PDF_EXTS -> Kind.PDF
            ext in CODE_EXTS -> Kind.CODE
            else -> Kind.OTHER
        }
    }

    fun mimeType(name: String): String {
        val ext = extension(name)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "ico" -> "image/x-icon"
            "svg" -> "image/svg+xml"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "ts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "wma" -> "audio/x-ms-wma"
            "mid" -> "audio/midi"
            "txt", "log", "md", "csv", "srt", "yaml", "yml", "ini", "cfg" -> "text/plain"
            "html", "htm" -> "text/html"
            "json" -> "application/json"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "py", "java", "kt", "c", "cpp", "sql", "sh" -> "text/plain"
            "xml" -> "application/xml"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "7z" -> "application/x-7z-compressed"
            "rar" -> "application/vnd.rar"
            "gz" -> "application/gzip"
            else -> "application/octet-stream"
        }
    }
}
