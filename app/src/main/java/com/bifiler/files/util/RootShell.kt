package com.bifiler.files.util

import com.bifiler.files.model.FileItem
import com.bifiler.files.model.Locators
import java.util.Calendar
import java.util.concurrent.TimeUnit

object RootShell {
    private val LS_LINE = Regex("""^(\S+)\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\S+\s+\d+\s+\S+)\s+(.*)$""")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun shellEscape(path: String): String = "'" + path.replace("'", "'\\''") + "'"

    fun runSu(command: String, timeoutSec: Long = 15): Pair<Int, String> {
        return try {
            val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                -1 to "Root 命令超时"
            } else p.exitValue() to out
        } catch (e: Exception) {
            -1 to (e.message ?: "无法执行 su")
        }
    }

    fun isRootAvailable(): Boolean {
        val (code, out) = runSu("id -u", 8)
        return code == 0 && out.trim().lines().firstOrNull()?.trim() == "0"
    }

    fun parseLsOutput(parentPath: String, output: String, showHidden: Boolean): List<FileItem> {
        val result = mutableListOf<FileItem>()
        for (line in output.lines()) {
            if (line.isBlank() || line.startsWith("total ")) continue
            val m = LS_LINE.find(line.trimEnd()) ?: continue
            val mode = m.groupValues[1]
            if (mode.length < 10) continue
            val size = m.groupValues[2].toLongOrNull() ?: 0L
            val nameRaw = m.groupValues[4]
            val name = nameRaw.split(" -> ").firstOrNull().orEmpty()
            if (name.isEmpty() || name == "." || name == "..") continue
            val isHidden = name.startsWith(".")
            if (isHidden && !showHidden) continue
            val path = if (parentPath == "/") "/$name" else parentPath.trimEnd('/') + "/" + name
            val dateParts = m.groupValues[3].trim().split(Regex("\\s+"))
            val modified = if (dateParts.size == 3) parseLsDate(dateParts[0], dateParts[1], dateParts[2]) else 0L
            val isDir = mode[0] == 'd'
            result.add(
                FileItem(
                    locator = Locators.local(path),
                    name = name,
                    isDir = isDir,
                    size = size,
                    modified = modified,
                    isHidden = isHidden,
                    readable = mode.length > 3,
                    writable = mode.length > 2,
                    iconTag = if (mode[0] == 'l') "link" else null
                )
            )
        }
        return result
    }

    private fun parseLsDate(month: String, day: String, timeOrYear: String): Long {
        return try {
            val m = MONTHS.indexOf(month).takeIf { it >= 0 }?.plus(1) ?: return 0L
            val d = day.toIntOrNull() ?: return 0L
            val cal = Calendar.getInstance()
            val currentYear = cal.get(Calendar.YEAR)
            val year = if (timeOrYear.contains(":")) currentYear else timeOrYear.toIntOrNull() ?: currentYear
            val hm = if (timeOrYear.contains(":")) timeOrYear.split(":") else listOf("0", "0")
            cal.set(year, m - 1, d, hm[0].toIntOrNull() ?: 0, hm.getOrNull(1)?.toIntOrNull() ?: 0, 0)
            cal.timeInMillis
        } catch (_: Exception) {
            0L
        }
    }

    fun listDirectory(path: String, showHidden: Boolean): List<FileItem> {
        val (code, out) = runSu("ls -la " + shellEscape(path), 15)
        if (code != 0) throw Exception(out.ifBlank { "Root 目录读取失败" })
        return parseLsOutput(path, out, showHidden)
    }

    fun delete(paths: List<String>): Boolean {
        val cmd = paths.joinToString(" ; ") { "rm -rf " + shellEscape(it) }
        return runSu(cmd, 60).first == 0
    }

    fun mkdir(path: String): Boolean =
        runSu("mkdir -p " + shellEscape(path), 10).first == 0

    fun rename(oldPath: String, newPath: String): Boolean =
        runSu("mv " + shellEscape(oldPath) + " " + shellEscape(newPath), 15).first == 0

    fun chmod(path: String, mode: String): Boolean =
        runSu("chmod " + shellEscape(mode) + " " + shellEscape(path), 10).first == 0
}
