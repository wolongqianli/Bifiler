package com.bifiler.files.viewer

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import com.bifiler.files.ui.Ui
import com.bifiler.files.util.FormatUtils
import com.bifiler.files.util.OpenHelper
import java.io.File

class MediaPlayerActivity : AppCompatActivity() {
    private lateinit var videoView: VideoView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("extra_path") ?: run { finish(); return }
        val file = File(path)
        if (!file.exists()) { finish(); return }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Ui.BG_HEADER) }
        bar.addView(Ui.textBtn(this, "‹ 返回", Ui.TEXT_PRIMARY, Ui.BG_HEADER) { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 78f), Ui.dp(this, 44f)))
        bar.addView(Ui.text(this, file.name, 14f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(8, 0, 8, 0) })
        bar.addView(Ui.textBtn(this, "系统播放器", Ui.ACCENT_LEFT, Ui.BG_HEADER) {
            try { OpenHelper.openExternal(this, file) } catch (e: Throwable) {
                android.widget.Toast.makeText(this, "调起失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(Ui.dp(this, 100f), Ui.dp(this, 40f)).apply { rightMargin = Ui.dp(this@MediaPlayerActivity, 6f) })
        root.addView(bar)

        val kind = FormatUtils.kindOf(file.name, false)
        if (kind == FormatUtils.Kind.AUDIO) {
            val cover = TextView(this).apply {
                text = "♫\n\n正在播放音频\n${file.name}\n\n点击屏幕显示/隐藏播放控制"
                gravity = Gravity.CENTER
                textSize = 18f
                setTextColor(Ui.TEXT_PRIMARY)
                setBackgroundColor(Color.parseColor("#141A24"))
                setOnClickListener { toggleControls() }
            }
            root.addView(cover, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        videoView = VideoView(this).apply {
            setVideoPath(file.absolutePath)
        }
        root.addView(videoView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, if (kind == FormatUtils.Kind.AUDIO) Ui.dp(this, 80f) else 0, if (kind == FormatUtils.Kind.AUDIO) 0f else 1f))
        val controller = MediaController(this)
        controller.setAnchorView(videoView)
        videoView.setMediaController(controller)
        videoView.setOnPreparedListener { mp -> mp.isLooping = false; try { videoView.start() } catch (_: Throwable) {} }
        videoView.setOnErrorListener { _, _, _ ->
            android.widget.Toast.makeText(this, "内置播放器无法解码该媒体，可点右上角「系统播放器」打开", android.widget.Toast.LENGTH_LONG).show()
            true
        }
        setContentView(root)
    }

    private fun toggleControls() {
        // MediaController hides/shows on touch
        videoView.performClick()
    }

    override fun onPause() {
        if (::videoView.isInitialized && videoView.isPlaying) videoView.pause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::videoView.isInitialized) videoView.stopPlayback()
        super.onDestroy()
    }
}
