package com.bifiler.files.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.PointF
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.bifiler.files.R
import com.bifiler.files.ui.Ui
import com.bifiler.files.util.FormatUtils
import com.bifiler.files.util.OpenHelper
import java.io.File
import kotlin.math.max
import kotlin.math.min

class ImageViewerActivity : AppCompatActivity() {

    class ZoomImageView(context: Context) : AppCompatImageView(context) {
        private val matrixValue = Matrix()
        private var baseScale = 1f
        private var userScale = 1f
        private var initSize = PointF(0f, 0f)
        private var lastTouch = PointF()
        private var startMid = PointF()
        private var mode = 0
        private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val next = (userScale * detector.scaleFactor).coerceIn(0.5f, 8f)
                val realScale = next / userScale
                userScale = next
                postScaleAt(realScale, detector.focusX, detector.focusY)
                return true
            }
        })

        init {
            scaleType = ScaleType.MATRIX
        }

        override fun setImageBitmap(bm: Bitmap?) {
            super.setImageBitmap(bm)
            post { fitToScreen() }
        }

        private fun fitToScreen() {
            val d = drawable ?: return
            val vw = width.toFloat()
            val vh = height.toFloat()
            if (vw <= 0 || vh <= 0) return
            val s = min(vw / d.intrinsicWidth.toFloat(), vh / d.intrinsicHeight.toFloat())
            baseScale = s
            userScale = 1f
            val dx = (vw - d.intrinsicWidth * s) / 2f
            val dy = (vh - d.intrinsicHeight * s) / 2f
            matrixValue.reset()
            matrixValue.postScale(s, s)
            matrixValue.postTranslate(dx, dy)
            imageMatrix = matrixValue
            initSize.set(dx, dy)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            fitToScreen()
        }

        private fun postScaleAt(scale: Float, px: Float, py: Float) {
            matrixValue.postScale(scale, scale, px, py)
            imageMatrix = matrixValue
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouch.set(event.x, event.y)
                    mode = 1
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    startMid.set(
                        (event.getX(0) + event.getX(1)) / 2,
                        (event.getY(0) + event.getY(1)) / 2
                    )
                    mode = 2
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mode == 1 && !scaleDetector.isInProgress && userScale > 1.02f) {
                        val dx = event.x - lastTouch.x
                        val dy = event.y - lastTouch.y
                        matrixValue.postTranslate(dx, dy)
                        imageMatrix = matrixValue
                    }
                    lastTouch.set(event.x, event.y)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    mode = 0
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        // Double-tap zoom toggle
                        val now = event.eventTime
                        if (now - lastTapTime < 300) {
                            if (userScale > 1.05f) {
                                val target = 1f / userScale
                                postScaleAt(target, width / 2f, height / 2f)
                                userScale = 1f
                            } else {
                                postScaleAt(2f, event.x, event.y)
                                userScale = 2f
                            }
                        }
                        lastTapTime = now
                    }
                }
            }
            return true
        }

        private var lastTapTime = 0L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("extra_path") ?: run { finish(); return }
        val file = File(path)
        if (!file.exists()) { finish(); return }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG_DARK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Ui.BG_HEADER) }
        bar.addView(Ui.iconBtn(this, R.drawable.ic_back, Ui.TEXT_PRIMARY, "返回") { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(Ui.text(this, file.name, 15f))
        val infoLabel = Ui.text(this, "加载中...", 11f, Ui.TEXT_SECONDARY)
        titleCol.addView(infoLabel)
        bar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Ui.textBtn(this, "系统打开") { OpenHelper.openExternal(this, file) }, LinearLayout.LayoutParams(Ui.dp(this, 90f), Ui.dp(this, 38f)).apply { rightMargin = Ui.dp(this@ImageViewerActivity, 6f) })
        root.addView(bar)

        val imageView = ZoomImageView(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        root.addView(imageView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        Thread {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                val vw = resources.displayMetrics.widthPixels
                val vh = resources.displayMetrics.heightPixels
                var sample = 1
                while (opts.outWidth / sample > vw * 2 && opts.outHeight / sample > vh * 2) sample *= 2
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                runOnUiThread {
                    if (bmp != null) {
                        imageView.setImageBitmap(bmp)
                        infoLabel.text = "${opts.outWidth}×${opts.outHeight}  ·  ${FormatUtils.formatSize(file.length())}  ·  双指缩放/双击放大"
                    } else {
                        infoLabel.text = "无法解码此图片格式"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { infoLabel.text = "加载失败: ${e.message}" }
            }
        }.start()
    }
}
