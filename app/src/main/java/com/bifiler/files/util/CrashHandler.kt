package com.bifiler.files.util

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast
import com.bifiler.files.CrashReportActivity
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object CrashHandler {
    private const val MAX_BREADCRUMBS = 40
    private val breadcrumbs = ArrayDeque<String>()
    private val lastCrashWriteMs = AtomicLong(0L)

    @Volatile
    private var currentActivityName: String = "未启动"

    fun recordBreadcrumb(entry: String) {
        synchronized(breadcrumbs) {
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            breadcrumbs.addLast("$ts  $entry")
            while (breadcrumbs.size > MAX_BREADCRUMBS) breadcrumbs.removeFirst()
        }
    }

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                currentActivityName = activity.javaClass.simpleName
                recordBreadcrumb("Activity 创建: ${activity.javaClass.simpleName} (saved=${savedInstanceState != null})")
            }
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {
                currentActivityName = activity.javaClass.simpleName
            }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {
                recordBreadcrumb("Activity 销毁: ${activity.javaClass.simpleName}")
            }
        })

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                handleUncaught(app, thread, throwable, previous)
            } catch (_: Throwable) {
                // Last resort: never leave a main thread hanging in a broken state
                if (thread === Looper.getMainLooper().thread) {
                    Process.killProcess(Process.myPid())
                }
            }
        }
        recordBreadcrumb("CrashHandler 已安装")
    }

    private fun handleUncaught(app: Application, thread: Thread, t: Throwable, previous: Thread.UncaughtExceptionHandler?) {
        val isMain = thread === Looper.getMainLooper().thread
        val now = System.currentTimeMillis()
        // Debounce cascaded crashes within 1.5s
        val prevWrite = lastCrashWriteMs.get()
        if (now - prevWrite < 1500L && !isMain) return
        lastCrashWriteMs.set(now)

        val report = buildReport(app, thread, t, isMain)
        val savedPath = saveReport(app, report, isMain)

        if (isMain) {
            recordBreadcrumb("主线程崩溃 -> 启动错误详情页")
            try {
                val intent = Intent(app, CrashReportActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("extra_crash_file", savedPath ?: "")
                    putExtra("extra_report_inline", if (savedPath == null) report else null)
                }
                app.startActivity(intent)
            } catch (_: Throwable) {
                // If even launching the report activity fails, show via Toast fallback
            }
            Thread.sleep(400)
            Process.killProcess(Process.myPid())
        } else {
            // Background worker crash: log it and notify user, keep the app alive.
            recordBreadcrumb("后台线程异常被拦截 (${thread.name}): ${t.javaClass.simpleName}: ${t.message}")
            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(
                        app,
                        "已拦截一次后台异常（未闪退）：${t.message ?: t.javaClass.simpleName}\n可在左侧菜单「诊断与崩溃日志」中查看",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (_: Throwable) {}
            }
        }
    }

    fun buildReport(context: Context, thread: Thread, t: Throwable, isMain: Boolean): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        val trace = sw.toString()
        val crumbs = synchronized(breadcrumbs) { breadcrumbs.joinToString("\n") }
        val buildProps = readBuildProps()
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        return buildString {
            append("=== Bifiler 崩溃/异常报告 ===\n")
            append("时间: $ts\n")
            append("异常线程: ${thread.name} (${if (isMain) "主线程" else "后台线程"})  当前页面: $currentActivityName\n")
            append("异常类型: ${t.javaClass.name}\n")
            append("异常信息: ${t.message}\n\n")
            append("--- 设备信息 ---\n")
            append("品牌/型号: ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE})\n")
            append("Android 版本: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("系统构建号: ${Build.VERSION.INCREMENTAL}\n")
            append("HyperOS 版本: ${buildProps.first}  |  MIUI 版本: ${buildProps.second}\n")
            append("屏幕参数: ${context.resources.displayMetrics.widthPixels}x${context.resources.displayMetrics.heightPixels} density=${context.resources.displayMetrics.densityDpi}\n\n")
            append("--- 最近操作轨迹 ---\n")
            append(crumbs).append("\n\n")
            append("--- 完整堆栈 ---\n")
            append(trace)
        }
    }

    fun deviceSummary(context: Context): String {
        val p = readBuildProps()
        return "${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | HyperOS ${p.first} | MIUI ${p.second} | 构建 ${Build.VERSION.INCREMENTAL}"
    }

    private fun readBuildProps(): Pair<String, String> {
        fun prop(key: String): String = try {
            val cls = Class.forName("android.os.SystemProperties")
            val m = cls.getMethod("get", String::class.java)
            (m.invoke(null, key) as? String) ?: ""
        } catch (_: Throwable) { "" }
        return prop("ro.mi.os.version.name") to prop("ro.miui.ui.version.name")
    }

    @Synchronized
    fun saveReport(context: Context, report: String, tagMain: Boolean): String? {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val prefix = if (tagMain) "crash" else "bg_error"
        val fileName = "${prefix}_$ts.txt"
        var saved: File? = null
        val candidates = listOfNotNull(
            context.getExternalFilesDir("crash")?.let { File(it, fileName) },
            File(context.filesDir, "crash/$fileName")
        )
        for (f in candidates) {
            try {
                f.parentFile?.mkdirs()
                f.writeText(report, Charsets.UTF_8)
                saved = f
                break
            } catch (_: Throwable) {}
        }
        // Also try Download/Bifiler so user can find it with any file manager or via USB
        try {
            if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
                val pub = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Bifiler")
                pub.mkdirs()
                File(pub, fileName).writeText(report, Charsets.UTF_8)
            }
        } catch (_: Throwable) {}
        try {
            val latest = File(context.filesDir, "crash/latest.txt")
            latest.parentFile?.mkdirs()
            latest.writeText(report, Charsets.UTF_8)
        } catch (_: Throwable) {}
        return saved?.absolutePath
    }

    fun listCrashLogs(context: Context): List<File> {
        val dirs = listOfNotNull(context.getExternalFilesDir("crash"), File(context.filesDir, "crash"))
        val out = LinkedHashMap<String, File>()
        for (d in dirs) {
            d.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.forEach { out[it.absolutePath] = it }
        }
        return out.values.sortedByDescending { it.lastModified() }
    }
}
