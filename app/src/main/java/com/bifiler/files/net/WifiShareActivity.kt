package com.bifiler.files.net

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.bifiler.files.R
import com.bifiler.files.network.WifiHttpServer
import com.bifiler.files.network.WifiServerService
import com.bifiler.files.ui.Ui
import com.bifiler.files.util.Prefs
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

class WifiShareActivity : AppCompatActivity() {
    private lateinit var rootDirView: TextView
    private lateinit var rootChangeBtn: TextView
    private lateinit var portInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var toggleBtn: TextView
    private lateinit var statusView: TextView
    private lateinit var urlView: TextView
    private lateinit var qrView: ImageView
    private var shareDir: File = File("/storage/emulated/0")
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshRunningState()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(this)
        super.onCreate(savedInstanceState)
        shareDir = intent.getStringExtra("extra_root")?.let { File(it) } ?: File("/storage/emulated/0")
        if (WifiServerService.isRunning) shareDir = File(WifiServerService.activeRoot)

        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG_DARK) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@WifiShareActivity, 16f), Ui.dp(this@WifiShareActivity, 12f), Ui.dp(this@WifiShareActivity, 16f), Ui.dp(this@WifiShareActivity, 24f))
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(Ui.textBtn(this, "‹ 返回", Ui.TEXT_PRIMARY, Ui.BG_HEADER) { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 78f), Ui.dp(this, 42f)))
        bar.addView(Ui.text(this, "Wi-Fi 无线文件传输", 17f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(12, 0, 0, 0) })
        root.addView(bar)

        root.addView(Ui.text(this, "在同一局域网/Wi-Fi 下，用电脑或平板浏览器扫码/输入网址即可浏览、预览图片/音视频/文本/PDF、上传、下载、新建文件夹和删除文件。删除操作会直接删除手机上的文件，请谨慎使用。", 13f, Ui.TEXT_SECONDARY).apply {
            setPadding(0, Ui.dp(this@WifiShareActivity, 10f), 0, Ui.dp(this@WifiShareActivity, 12f))
            setLineSpacing(0f, 1.3f)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.roundedBg(Ui.BG_PANEL, 14f, context)
            setPadding(Ui.dp(this@WifiShareActivity, 14f), Ui.dp(this@WifiShareActivity, 14f), Ui.dp(this@WifiShareActivity, 14f), Ui.dp(this@WifiShareActivity, 14f))
        }
        card.addView(Ui.text(this, "共享目录（电脑可访问的根目录）", 12.5f, Ui.TEXT_SECONDARY))
        val rootRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        rootDirView = Ui.text(this, shareDir.absolutePath, 14f, Ui.ACCENT_LEFT).apply {
            setPadding(0, Ui.dp(this@WifiShareActivity, 8f), 0, Ui.dp(this@WifiShareActivity, 8f))
        }
        rootRow.addView(rootDirView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rootChangeBtn = Ui.textBtn(this, "更改") { showRootInput() }
        rootRow.addView(rootChangeBtn, LinearLayout.LayoutParams(Ui.dp(this, 68f), Ui.dp(this, 36f)))
        card.addView(rootRow)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val portCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        portCol.addView(Ui.text(this, "端口", 12.5f, Ui.TEXT_SECONDARY))
        portInput = EditText(this).apply {
            setText(Prefs.wifiPort.toString())
            setTextColor(Ui.TEXT_PRIMARY)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, context)
            setPadding(Ui.dp(this@WifiShareActivity, 10f), 0, Ui.dp(this@WifiShareActivity, 10f), 0)
        }
        portCol.addView(portInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 42f)).apply { topMargin = Ui.dp(this@WifiShareActivity, 6f) })
        row2.addView(portCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = Ui.dp(this@WifiShareActivity, 10f) })

        val tokenCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tokenCol.addView(Ui.text(this, "访问令牌（留空关闭验证）", 12.5f, Ui.TEXT_SECONDARY))
        tokenInput = EditText(this).apply {
            setText(if (WifiServerService.isRunning) WifiServerService.activeToken else "xp" + (1000..9999).random())
            setTextColor(Ui.TEXT_PRIMARY)
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, context)
            setPadding(Ui.dp(this@WifiShareActivity, 10f), 0, Ui.dp(this@WifiShareActivity, 10f), 0)
        }
        tokenCol.addView(tokenInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 42f)).apply { topMargin = Ui.dp(this@WifiShareActivity, 6f) })
        row2.addView(tokenCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        card.addView(row2)

        toggleBtn = Ui.textBtn(this, "启动 Wi-Fi 服务", Ui.BG_DARK, Ui.ACCENT_LEFT) { toggleServer() }.apply {
            textSize = 15f
            setPadding(0, Ui.dp(this@WifiShareActivity, 13f), 0, Ui.dp(this@WifiShareActivity, 13f))
        }
        card.addView(toggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = Ui.dp(this@WifiShareActivity, 16f)
        })
        root.addView(card)

        statusView = Ui.text(this, "", 13f, Ui.TEXT_SECONDARY).apply { setPadding(0, Ui.dp(this@WifiShareActivity, 16f), 0, 0) }
        root.addView(statusView)

        urlView = Ui.text(this, "", 15f, Ui.ACCENT_LEFT).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@WifiShareActivity, 10f), 0, Ui.dp(this@WifiShareActivity, 10f))
            setTextIsSelectable(true)
        }
        root.addView(urlView)

        qrView = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(qrView, LinearLayout.LayoutParams(Ui.dp(this, 230f), Ui.dp(this, 230f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = Ui.dp(this@WifiShareActivity, 8f)
        })

        root.addView(Ui.textBtn(this, "复制网址到剪贴板") {
            val text = urlView.text.toString().trim()
            if (text.startsWith("http")) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Wi-Fi URL", text))
                android.widget.Toast.makeText(this, "已复制网址", android.widget.Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 44f)).apply {
            topMargin = Ui.dp(this@WifiShareActivity, 12f)
        })

        scroll.addView(root)
        setContentView(scroll)
        refreshRunningState()
    }

    private fun showRootInput() {
        val input = EditText(this).apply {
            setText(shareDir.absolutePath)
            setTextColor(Ui.TEXT_PRIMARY)
            setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle("设置共享根目录").setView(input)
            .setPositiveButton("确定") { _, _ ->
                val f = File(input.text.toString().trim())
                if (f.exists() && f.isDirectory) { shareDir = f; rootDirView.text = f.absolutePath }
                else android.widget.Toast.makeText(this, "目录不存在", android.widget.Toast.LENGTH_SHORT).show()
            }.setNegativeButton("取消", null).show()
    }

    private fun toggleServer() {
        if (WifiServerService.isRunning) {
            WifiServerService.stop(this)
            handler.postDelayed({ refreshRunningState() }, 300)
            return
        }
        val port = portInput.text.toString().toIntOrNull() ?: 8080
        if (port !in 1024..65535) {
            android.widget.Toast.makeText(this, "端口需在 1024~65535 之间", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (!shareDir.isDirectory) {
            android.widget.Toast.makeText(this, "共享目录无效", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        Prefs.wifiPort = port
        WifiServerService.lastError = null
        try {
            WifiServerService.start(this, shareDir.absolutePath, port, tokenInput.text.toString().trim())
        } catch (e: Throwable) {
            android.widget.Toast.makeText(this, "启动被系统限制：请在系统设置中允许本应用自启动和后台运行后重试（${e.message}）", android.widget.Toast.LENGTH_LONG).show()
            refreshRunningState()
            return
        }
        handler.postDelayed({ refreshRunningState() }, 800)
    }

    private fun refreshRunningState() {
        val running = WifiServerService.isRunning
        toggleBtn.text = if (running) "停止 Wi-Fi 服务" else "启动 Wi-Fi 服务"
        toggleBtn.background = if (running) Ui.roundedBg(Ui.DANGER, 8f, this) else Ui.roundedBg(Ui.ACCENT_LEFT, 8f, this)
        portInput.isEnabled = !running
        tokenInput.isEnabled = !running
        rootChangeBtn.isEnabled = !running
        rootDirView.text = (if (running) File(WifiServerService.activeRoot) else shareDir).absolutePath

        if (running) {
            val ip = localIpv4() ?: "无法获取局域网IP"
            val encToken = java.net.URLEncoder.encode(WifiServerService.activeToken, "UTF-8")
            val url = "http://$ip:${WifiServerService.activePort}/" + (if (WifiServerService.activeToken.isNotEmpty()) "?t=$encToken&v=${WifiHttpServer.WEB_BUILD}" else "?v=${WifiHttpServer.WEB_BUILD}")
            urlView.text = url
            statusView.text = "状态：运行中  |  共享根目录：${WifiServerService.activeRoot}\n最近请求：${WifiServerService.lastRequest.ifBlank { "等待电脑连接..." }}"
            if (ip != "无法获取局域网IP") drawQr(url)
        } else {
            statusView.text = if (WifiServerService.lastError != null) "启动失败：${WifiServerService.lastError}（端口可能被占用，请换一个端口）" else "状态：未启动（建议保持屏幕亮屏并连接充电器使用）"
            urlView.text = "点击上方按钮启动服务"
            qrView.setImageBitmap(null)
            lastQrContent = ""
        }
    }

    private var lastQrContent: String = ""

    private fun drawQr(content: String) {
        if (content == lastQrContent && qrView.drawable != null) return
        try {
            val size = 480
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) pixels[y * size + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
            bmp.setPixels(pixels, 0, size, 0, 0, size, size)
            qrView.setImageBitmap(bmp)
            qrView.setBackgroundColor(Color.WHITE)
            qrView.setPadding(Ui.dp(this, 12f), Ui.dp(this, 12f), Ui.dp(this, 12f), Ui.dp(this, 12f))
            lastQrContent = content
        } catch (_: Throwable) {}
    }

    private fun localIpv4(): String? {
        try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                .filter { ni -> try { ni.isUp && !ni.isLoopback } catch (_: Exception) { false } }
            // Prefer Wi-Fi STA / hotspot interfaces over cellular (rmnet/ccmni) or VPN interfaces
            val sorted = interfaces.sortedBy { ni ->
                val n = ni.name.lowercase()
                when {
                    n.startsWith("wlan") || n.startsWith("swlan") -> 0
                    n.startsWith("ap") -> 1
                    n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") -> 3
                    n.startsWith("tun") || n.startsWith("ppp") -> 3
                    else -> 2
                }
            }
            for (ni in sorted) {
                for (addr in Collections.list(ni.inetAddresses)) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) return addr.hostAddress
                }
            }
        } catch (_: Exception) {}
        return null
    }

    override fun onResume() {
        super.onResume()
        handler.post(pollRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(pollRunnable)
        super.onPause()
    }
}
