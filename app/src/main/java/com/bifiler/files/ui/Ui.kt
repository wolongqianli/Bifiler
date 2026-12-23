package com.bifiler.files.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.bifiler.files.R
import com.bifiler.files.util.FormatUtils

object Ui {
    val BG_DARK = Color.parseColor("#101318")
    val BG_PANEL = Color.parseColor("#171C24")
    val BG_HEADER = Color.parseColor("#1E2530")
    val BG_SELECTED = Color.parseColor("#2A3B50")
    val BG_DIVIDER = Color.parseColor("#252D39")
    val ACCENT_LEFT = Color.parseColor("#33B5E5")
    val ACCENT_RIGHT = Color.parseColor("#FFAB40")
    val TEXT_PRIMARY = Color.parseColor("#ECF0F5")
    val TEXT_SECONDARY = Color.parseColor("#95A1B2")
    val DANGER = Color.parseColor("#EF5350")

    fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    fun ViewGroup.dp(value: Float): Int = Ui.dp(context, value)

    fun roundedBg(color: Int, radiusDp: Float, context: Context, strokeColor: Int = Color.TRANSPARENT, strokeDp: Float = 0f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(color)
            if (strokeColor != Color.TRANSPARENT) setStroke(dp(context, strokeDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun rippleBg(baseColor: Int, radiusDp: Float, context: Context, strokeColor: Int = Color.TRANSPARENT): RippleDrawable {
        val content = roundedBg(baseColor, radiusDp, context, strokeColor)
        val rippleColor = Color.argb(45, 255, 255, 255)
        return RippleDrawable(android.content.res.ColorStateList.valueOf(rippleColor), content, null)
    }

    fun text(context: Context, value: CharSequence = "", sizeSp: Float = 14f, color: Int = TEXT_PRIMARY): TextView {
        return TextView(context).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            includeFontPadding = false
        }
    }

    fun iconBtn(context: Context, iconRes: Int, tint: Int = TEXT_PRIMARY, desc: String = "", onClick: ((View) -> Unit)? = null): ImageView {
        return ImageView(context).apply {
            setImageDrawable(tintDrawable(context, iconRes, tint))
            contentDescription = desc
            scaleType = ImageView.ScaleType.CENTER
            setPadding(dp(context, 10f), dp(context, 10f), dp(context, 10f), dp(context, 10f))
            background = rippleBg(Color.TRANSPARENT, 8f, context)
            isClickable = true
            isFocusable = true
            if (onClick != null) setOnClickListener { v -> onClick.invoke(v) }
        }
    }

    fun textBtn(context: Context, label: String, color: Int = TEXT_PRIMARY, bgColor: Int = BG_HEADER, onClick: ((View) -> Unit)? = null): TextView {
        return text(context, label, 13f, color).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(dp(context, 12f), dp(context, 8f), dp(context, 12f), dp(context, 8f))
            background = rippleBg(bgColor, 8f, context)
            isClickable = true
            isFocusable = true
            if (onClick != null) setOnClickListener { v -> onClick.invoke(v) }
        }
    }

    fun tintDrawable(context: Context, resId: Int, color: Int): Drawable {
        return try {
            val d = ContextCompat.getDrawable(context, resId)?.mutate()
            if (d != null) {
                d.setTint(color)
                d
            } else {
                android.graphics.drawable.ColorDrawable(color)
            }
        } catch (_: Throwable) {
            android.graphics.drawable.ColorDrawable(color)
        }
    }

    fun iconForKind(kind: FormatUtils.Kind): Int = when (kind) {
        FormatUtils.Kind.DIR -> R.drawable.ic_folder
        FormatUtils.Kind.IMAGE -> R.drawable.ic_image
        FormatUtils.Kind.VIDEO -> R.drawable.ic_video
        FormatUtils.Kind.AUDIO -> R.drawable.ic_audio
        FormatUtils.Kind.ZIP -> R.drawable.ic_zip
        FormatUtils.Kind.APK -> R.drawable.ic_apk
        FormatUtils.Kind.CODE -> R.drawable.ic_code
        FormatUtils.Kind.DB -> R.drawable.ic_database
        FormatUtils.Kind.PDF -> R.drawable.ic_pdf
        FormatUtils.Kind.OTHER -> R.drawable.ic_file
    }

    fun colorForKind(kind: FormatUtils.Kind): Int = when (kind) {
        FormatUtils.Kind.DIR -> Color.parseColor("#F5C542")
        FormatUtils.Kind.IMAGE -> Color.parseColor("#CE93D8")
        FormatUtils.Kind.VIDEO -> Color.parseColor("#FF8A65")
        FormatUtils.Kind.AUDIO -> Color.parseColor("#66BB6A")
        FormatUtils.Kind.ZIP -> Color.parseColor("#FFB74D")
        FormatUtils.Kind.APK -> Color.parseColor("#4DD0E1")
        FormatUtils.Kind.CODE -> Color.parseColor("#64B5F6")
        FormatUtils.Kind.DB -> Color.parseColor("#4DB6AC")
        FormatUtils.Kind.PDF -> Color.parseColor("#E57373")
        FormatUtils.Kind.OTHER -> Color.parseColor("#B0BEC5")
    }

    fun iconResForItem(item: com.bifiler.files.model.FileItem): Int {
        if (item.iconTag == "ftp_root") return R.drawable.ic_ftp
        if (item.iconTag == "storage") return R.drawable.ic_storage
        return iconForKind(FormatUtils.kindOf(item.name, item.isDir))
    }

    fun colorForItem(item: com.bifiler.files.model.FileItem): Int {
        if (item.iconTag == "ftp_root") return ACCENT_LEFT
        if (item.iconTag == "storage") return ACCENT_LEFT
        return colorForKind(FormatUtils.kindOf(item.name, item.isDir))
    }
}
