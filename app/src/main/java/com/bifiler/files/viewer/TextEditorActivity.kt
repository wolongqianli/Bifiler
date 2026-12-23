package com.bifiler.files.viewer

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.bifiler.files.R
import com.bifiler.files.ui.Ui
import java.io.File
import java.nio.charset.Charset

class TextEditorActivity : AppCompatActivity() {
    private lateinit var editText: EditText
    private lateinit var titleView: TextView
    private lateinit var encodingBtn: TextView
    private lateinit var file: File
    private var readOnly = false
    private var originalText = ""
    private var charsetName = "UTF-8"
    private val encodings = listOf("UTF-8", "GB18030", "GBK", "UTF-16LE", "ISO-8859-1")
    private val TAG_DIRTY = "dirty"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("extra_path") ?: run { finish(); return }
        readOnly = intent.getBooleanExtra("extra_readonly", false)
        file = File(path)
        if (!file.exists()) { finish(); return }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG_DARK)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@TextEditorActivity, 4f), Ui.dp(this@TextEditorActivity, 4f), Ui.dp(this@TextEditorActivity, 6f), Ui.dp(this@TextEditorActivity, 4f))
        }
        val back = Ui.iconBtn(this, R.drawable.ic_back, Ui.TEXT_PRIMARY, "返回") { tryClose() }
        bar.addView(back, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))

        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@TextEditorActivity, 6f), 0, Ui.dp(this@TextEditorActivity, 6f), 0)
        }
        titleView = Ui.text(this, file.name, 15f, Ui.TEXT_PRIMARY)
        val sub = Ui.text(this, "${file.parent}", 11f, Ui.TEXT_SECONDARY).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        titles.addView(titleView)
        titles.addView(sub)
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        encodingBtn = Ui.textBtn(this, charsetName) { showEncodingDialog() }
        bar.addView(encodingBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 38f)).apply {
            rightMargin = Ui.dp(this@TextEditorActivity, 6f)
        })
        val saveBtn = Ui.textBtn(this, if (readOnly) "只读" else "保存", Ui.ACCENT_LEFT, Ui.BG_HEADER) { save() }
        bar.addView(saveBtn, LinearLayout.LayoutParams(Ui.dp(this, 64f), Ui.dp(this, 38f)))
        root.addView(bar)

        editText = EditText(this).apply {
            setBackgroundColor(Ui.BG_DARK)
            setTextColor(Ui.TEXT_PRIMARY)
            setHintTextColor(Ui.TEXT_SECONDARY)
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            gravity = Gravity.TOP or Gravity.START
            setPadding(Ui.dp(this@TextEditorActivity, 12f), Ui.dp(this@TextEditorActivity, 12f), Ui.dp(this@TextEditorActivity, 12f), Ui.dp(this@TextEditorActivity, 12f))
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = true
            setHorizontallyScrolling(false)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(editText)
        setContentView(root)

        loadContent()
    }

    private fun loadContent() {
        Thread {
            try {
                val maxBytes = if (readOnly || file.length() > 6L * 1024 * 1024) 2 * 1024 * 1024 else 8 * 1024 * 1024
                val (bytes, _) = com.bifiler.files.util.FileOps.readPrefix(file, maxBytes)
                val truncated = bytes.size < file.length()
                var text = String(bytes, Charset.forName(charsetName))
                // Drop trailing half-character replacement when reading prefix cut mid-UTF8 sequence
                if (truncated && text.endsWith("\uFFFD")) text = text.dropLast(1)
                runOnUiThread {
                    originalText = text
                    editText.setText(text)
                    editText.setSelection(0)
                    if (truncated) {
                        readOnly = true
                        AlertDialog.Builder(this).setTitle("大文件预览模式").setMessage("文件较大，仅加载前 2MB 内容，已进入只读预览。").setPositiveButton("知道了", null).show()
                    }
                    updateTitle()
                }
            } catch (e: Exception) {
                runOnUiThread { android.widget.Toast.makeText(this, "读取失败: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun updateTitle() {
        val dirty = if (!readOnly && editText.text.toString() != originalText) " *" else ""
        titleView.text = file.name + dirty
    }

    private fun showEncodingDialog() {
        val checked = encodings.indexOf(charsetName).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("选择文本编码（重新加载）")
            .setSingleChoiceItems(encodings.toTypedArray(), checked) { dlg, which ->
                charsetName = encodings[which]
                encodingBtn.text = charsetName
                readOnly = intent.getBooleanExtra("extra_readonly", false)
                dlg.dismiss()
                loadContent()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun save(onSuccess: (() -> Unit)? = null) {
        if (readOnly) {
            android.widget.Toast.makeText(this, "只读模式无法保存（ZIP 内文件请先解压）", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val content = editText.text.toString()
        Thread {
            try {
                file.parentFile?.mkdirs()
                file.writeText(content, Charset.forName(charsetName))
                originalText = content
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    updateTitle()
                    android.widget.Toast.makeText(this, "已保存 (${com.bifiler.files.util.FormatUtils.formatSize(file.length())})", android.widget.Toast.LENGTH_SHORT).show()
                    onSuccess?.invoke()
                }
            } catch (e: Throwable) {
                runOnUiThread { if (!isFinishing) android.widget.Toast.makeText(this, "保存失败: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun tryClose() {
        if (!readOnly && editText.text.toString() != originalText) {
            AlertDialog.Builder(this)
                .setTitle("文件已修改")
                .setMessage("保存更改后再退出？")
                .setPositiveButton("保存并退出") { _, _ -> save { finish() } }
                .setNegativeButton("放弃修改") { _, _ -> finish() }
                .setNeutralButton("取消", null)
                .show()
        } else finish()
    }

    override fun onBackPressed() {
        tryClose()
    }
}
