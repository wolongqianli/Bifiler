package com.bifiler.files

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.bifiler.files.ui.Ui
import java.io.File

class CrashReportActivity : AppCompatActivity() {
    private var reportText: String = ""
    private var reportFilePath: String = ""

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) writeReportToUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reportFilePath = intent.getStringExtra("extra_crash_file") ?: ""
        reportText = intent.getStringExtra("extra_report_inline") ?: reportFilePath.takeIf { it.isNotEmpty() }?.let {
            try { File(it).readText(Charsets.UTF_8) } catch (_: Exception) { null }
        } ?: intent.getStringExtra("extra_report_text") ?: "暂无详细堆栈文本。"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG_DARK)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@CrashReportActivity, 14f), Ui.dp(this@CrashReportActivity, 10f), Ui.dp(this@CrashReportActivity, 14f), Ui.dp(this@CrashReportActivity, 10f))
        }
        header.addView(Ui.text(this, "错误详情已捕获（未丢失）", 16f, Ui.ACCENT_LEFT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        val tip = Ui.text(
            this,
            "App 没有静默闪退，下面就是具体出错原因。\n请点击「复制报错」把内容发给我，或「导出文件」保存日志。",
            13f, Ui.TEXT_SECONDARY
        ).apply { setPadding(Ui.dp(this@CrashReportActivity, 14f), Ui.dp(this@CrashReportActivity, 10f), Ui.dp(this@CrashReportActivity, 14f), Ui.dp(this@CrashReportActivity, 6f)) }
        root.addView(tip)

        val scroll = ScrollView(this)
        val body = TextView(this).apply {
            text = reportText
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E6EDF3"))
            setTextIsSelectable(true)
            setPadding(Ui.dp(this@CrashReportActivity, 14f), Ui.dp(this@CrashReportActivity, 8f), Ui.dp(this@CrashReportActivity, 14f), Ui.dp(this@CrashReportActivity, 20f))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val btnRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@CrashReportActivity, 8f), Ui.dp(this@CrashReportActivity, 8f), Ui.dp(this@CrashReportActivity, 8f), 0)
        }
        btnRow1.addView(Ui.textBtn(this, "复制报错", Color.WHITE, Ui.ACCENT_LEFT) { copyReport() }, LinearLayout.LayoutParams(0, Ui.dp(this, 44f), 1f).apply { rightMargin = Ui.dp(this@CrashReportActivity, 6f) })
        btnRow1.addView(Ui.textBtn(this, "导出日志文件", Ui.TEXT_PRIMARY, Ui.BG_PANEL) { exportLauncher.launch(defaultFileName()) }, LinearLayout.LayoutParams(0, Ui.dp(this, 44f), 1f).apply { leftMargin = Ui.dp(this@CrashReportActivity, 6f) })
        root.addView(btnRow1)

        val btnRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@CrashReportActivity, 8f), Ui.dp(this@CrashReportActivity, 8f), Ui.dp(this@CrashReportActivity, 8f), Ui.dp(this@CrashReportActivity, 10f))
        }
        btnRow2.addView(Ui.textBtn(this, "重新打开应用", Color.WHITE, Ui.ACCENT_RIGHT) {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            startActivity(i)
            finish()
        }, LinearLayout.LayoutParams(0, Ui.dp(this, 44f), 1f).apply { rightMargin = Ui.dp(this@CrashReportActivity, 6f) })
        btnRow2.addView(Ui.textBtn(this, "关闭", Ui.TEXT_PRIMARY, Ui.BG_PANEL) { finish() }, LinearLayout.LayoutParams(0, Ui.dp(this, 44f), 1f).apply { leftMargin = Ui.dp(this@CrashReportActivity, 6f) })
        root.addView(btnRow2)

        setContentView(root)
    }

    private fun defaultFileName(): String {
        val n = reportFilePath.substringAfterLast('/')
        return if (n.endsWith(".txt")) n else "bifiler_crash.txt"
    }

    private fun copyReport() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Bifiler crash log", reportText))
            Toast.makeText(this, "已复制全部报错信息，直接粘贴发给我即可", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "复制失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun writeReportToUri(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(reportText.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("无法打开输出流")
            Toast.makeText(this, "日志已导出保存", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "导出失败: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
