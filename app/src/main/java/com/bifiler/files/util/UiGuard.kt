package com.bifiler.files.util

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

object UiGuard {
    fun applySystemBarInsets(activity: Activity, root: View) {
        try {
            ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                val bars: Insets = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(v.paddingLeft, bars.top, v.paddingRight, bars.bottom)
                insets
            }
        } catch (_: Throwable) {}
    }

    fun safeShow(activity: Activity, dialog: Dialog, onShown: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            dialog.show()
            onShown?.invoke()
        } catch (_: Throwable) {
            // Window token invalid or activity state already saved
        }
    }

    fun colorSafe(color: Int): Int = if (color == 0) Color.BLACK else color

    fun showDialogSafely(activity: Activity, dialog: Dialog): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        return try {
            dialog.show()
            true
        } catch (_: Throwable) { false }
    }
}
