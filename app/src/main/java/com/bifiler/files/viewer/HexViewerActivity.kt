package com.bifiler.files.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.bifiler.files.R
import com.bifiler.files.ui.Ui
import com.bifiler.files.util.FormatUtils
import java.io.File
import java.io.RandomAccessFile

class HexViewerActivity : AppCompatActivity() {
    private lateinit var hexView: HexView
    private lateinit var posLabel: TextView
    private var filePath: String = ""
    private var fileSize: Long = 0

    inner class HexView(context: Context) : View(context) {
        var offset: Long = 0L
        var data: ByteArray = ByteArray(0)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f, resources.displayMetrics)
        }
        private val lineHeight = paint.textSize * 1.45f

        fun pageSize(): Long {
            val lines = ((height.takeIf { it > 0 } ?: 900) / lineHeight).toInt().coerceIn(16, 512)
            return (lines * 16).toLong()
        }

        fun loadPage() {
            try {
                fileSize = File(filePath).length()
                if (fileSize <= 0L) {
                    data = ByteArray(0)
                    invalidate()
                    posLabel.text = "文件为空 (0 B)"
                    return
                }
                val maxLen = pageSize()
                offset = offset.coerceIn(0L, (fileSize - 1).coerceAtLeast(0L))
                val len = minOf(maxLen, fileSize - offset).toInt()
                val arr = ByteArray(len)
                RandomAccessFile(File(filePath), "r").use { raf ->
                    raf.seek(offset)
                    raf.readFully(arr)
                }
                data = arr
                invalidate()
                posLabel.text = "偏移 0x%08X  (%s / %s)".format(offset, FormatUtils.formatSize(offset), FormatUtils.formatSize(fileSize))
            } catch (e: Throwable) {
                data = ByteArray(0)
                invalidate()
                posLabel.text = "读取失败: ${e.message ?: "文件被占用或无权限"}"
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val charW = paint.measureText("0")
            val minW = (Ui.dp(context, 10f) + charW * (10 + 16 * 3 + 3 + 18)).toInt()
            super.onMeasure(resolveSize(minW, widthMeasureSpec), heightMeasureSpec)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (data.isEmpty() && fileSize > 0) loadPage() else invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.parseColor("#101318"))
            val charW = paint.measureText("0")
            val padL = Ui.dp(context, 10f).toFloat()
            val hexStart = padL + charW * 10
            val asciiStart = hexStart + charW * (16 * 3 + 3)
            val topPad = Ui.dp(context, 14f).toFloat()
            paint.color = Color.parseColor("#33B5E5")
            canvas.drawText("OFFSET      00 01 02 03 04 05 06 07  08 09 0A 0B 0C 0D 0E 0F  |ASCII", padL, topPad, paint)
            paint.color = Color.parseColor("#2A3342")
            canvas.drawLine(0f, topPad + lineHeight * 0.4f, width.toFloat(), topPad + lineHeight * 0.4f, paint)

            val rows = (data.size + 15) / 16
            for (r in 0 until rows) {
                val y = topPad + (r + 1.6f) * lineHeight
                if (y > height) break
                if (r % 2 == 1) {
                    paint.color = Color.parseColor("#141922")
                    canvas.drawRect(0f, y - lineHeight * 0.85f, width.toFloat(), y + lineHeight * 0.35f, paint)
                }
                val addr = offset + r * 16
                paint.color = Color.parseColor("#4DD0E1")
                canvas.drawText("%08X".format(addr), padL, y, paint)
                val ascii = StringBuilder()
                for (c in 0 until 16) {
                    val idx = r * 16 + c
                    if (idx >= data.size) break
                    val b = data[idx].toInt() and 0xFF
                    val x = hexStart + c * charW * 3 + (if (c >= 8) charW else 0f)
                    paint.color = when {
                        b == 0 -> Color.parseColor("#4E5968")
                        b < 32 || b > 126 -> Color.parseColor("#FFB74D")
                        else -> Color.parseColor("#ECF0F5")
                    }
                    canvas.drawText("%02X".format(b), x, y, paint)
                    ascii.append(if (b in 32..126) b.toChar() else '·')
                }
                paint.color = Color.parseColor("#81C784")
                canvas.drawText(ascii.toString(), asciiStart + charW * 0.5f, y, paint)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        filePath = intent.getStringExtra("extra_path") ?: run { finish(); return }
        val file = File(filePath)
        if (!file.exists()) { finish(); return }
        fileSize = file.length()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG_DARK)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
        }
        bar.addView(Ui.iconBtn(this, R.drawable.ic_back, Ui.TEXT_PRIMARY, "返回") { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(Ui.text(this, file.name, 15f, Ui.TEXT_PRIMARY))
        posLabel = Ui.text(this, "Hex Viewer", 11f, Ui.TEXT_SECONDARY)
        titleCol.addView(posLabel)
        bar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar)

        val hexScroll = android.widget.HorizontalScrollView(this).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = true
        }
        hexView = HexView(this)
        hexScroll.addView(hexView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(hexScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(Ui.BG_PANEL)
            setPadding(Ui.dp(this@HexViewerActivity, 4f), Ui.dp(this@HexViewerActivity, 6f), Ui.dp(this@HexViewerActivity, 4f), Ui.dp(this@HexViewerActivity, 6f))
        }
        val btnParams = LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply {
            leftMargin = Ui.dp(this@HexViewerActivity, 3f); rightMargin = Ui.dp(this@HexViewerActivity, 3f)
        }
        controls.addView(Ui.textBtn(this, "首页") { hexView.offset = 0; hexView.loadPage() }, btnParams)
        controls.addView(Ui.textBtn(this, "上一页") {
            hexView.offset = (hexView.offset - hexView.pageSize()).coerceAtLeast(0); hexView.loadPage()
        }, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply { leftMargin = Ui.dp(this@HexViewerActivity, 3f); rightMargin = Ui.dp(this@HexViewerActivity, 3f) })
        controls.addView(Ui.textBtn(this, "下一页") {
            hexView.offset = (hexView.offset + hexView.pageSize()).coerceAtMost(fileSize); hexView.loadPage()
        }, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply { leftMargin = Ui.dp(this@HexViewerActivity, 3f); rightMargin = Ui.dp(this@HexViewerActivity, 3f) })
        controls.addView(Ui.textBtn(this, "跳转") { showJumpDialog() }, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply { leftMargin = Ui.dp(this@HexViewerActivity, 3f); rightMargin = Ui.dp(this@HexViewerActivity, 3f) })
        controls.addView(Ui.textBtn(this, "搜索") { showSearchDialog() }, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply { leftMargin = Ui.dp(this@HexViewerActivity, 3f); rightMargin = Ui.dp(this@HexViewerActivity, 3f) })
        root.addView(controls)
        setContentView(root)

        hexView.post { hexView.loadPage() }
    }

    private fun showJumpDialog() {
        val input = EditText(this).apply {
            hint = "偏移量，如 4096 或 0x1000"
            setHintTextColor(Ui.TEXT_SECONDARY)
            setTextColor(Ui.TEXT_PRIMARY)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this).setTitle("跳转到偏移").setView(input)
            .setPositiveButton("跳转") { _, _ ->
                val s = input.text.toString().trim()
                try {
                    val value = if (s.startsWith("0x", true)) s.substring(2).toLong(16) else s.toLong()
                    hexView.offset = value.coerceIn(0, fileSize)
                    hexView.loadPage()
                } catch (e: Exception) {
                    android.widget.Toast.makeText(this, "无效偏移量", android.widget.Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showSearchDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@HexViewerActivity, 20f), Ui.dp(this@HexViewerActivity, 10f), Ui.dp(this@HexViewerActivity, 20f), 0)
        }
        val input = EditText(this).apply {
            hint = "文本内容，或十六进制如 4D5A"
            setTextColor(Ui.TEXT_PRIMARY)
            setHintTextColor(Ui.TEXT_SECONDARY)
        }
        val hexCheck = android.widget.CheckBox(this).apply {
            text = "按十六进制字节搜索"
            setTextColor(Ui.TEXT_PRIMARY)
        }
        box.addView(input)
        box.addView(hexCheck)
        AlertDialog.Builder(this).setTitle("搜索（从当前偏移向后 64MB 内）").setView(box)
            .setPositiveButton("搜索") { _, _ ->
                val q = input.text.toString()
                val pattern: ByteArray = if (hexCheck.isChecked) {
                    try {
                        val clean = q.replace(" ", "").replace("0x", "")
                        ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
                    } catch (_: Exception) { ByteArray(0) }
                } else q.toByteArray(Charsets.UTF_8)
                if (pattern.isEmpty()) return@setPositiveButton
                android.widget.Toast.makeText(this, "正在搜索...", android.widget.Toast.LENGTH_SHORT).show()
                Thread {
                    val found = try { searchBytes(hexView.offset + 1, pattern) } catch (_: Throwable) { -2L }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (found == -2L) {
                            android.widget.Toast.makeText(this, "搜索出错（文件可能被移动或占用）", android.widget.Toast.LENGTH_SHORT).show()
                        } else if (found >= 0) {
                            hexView.offset = found
                            hexView.loadPage()
                        } else {
                            android.widget.Toast.makeText(this, "当前范围未找到匹配字节", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }.setNegativeButton("取消", null).show()
    }

    private fun searchBytes(startAt: Long, pattern: ByteArray): Long {
        val limit = minOf(fileSize, startAt + 64L * 1024 * 1024)
        RandomAccessFile(File(filePath), "r").use { raf ->
            var pos = startAt
            val chunkSize = 256 * 1024
            val overlap = pattern.size - 1
            val buf = ByteArray(chunkSize + overlap)
            while (pos < limit) {
                raf.seek(pos)
                val readLen = minOf(buf.size.toLong(), limit - pos).toInt()
                val n = raf.read(buf, 0, readLen)
                if (n <= 0) break
                for (i in 0..(n - pattern.size).coerceAtLeast(-1)) {
                    var match = true
                    for (j in pattern.indices) {
                        if (buf[i + j] != pattern[j]) { match = false; break }
                    }
                    if (match) return pos + i
                }
                pos += chunkSize.toLong()
            }
        }
        return -1
    }
}
