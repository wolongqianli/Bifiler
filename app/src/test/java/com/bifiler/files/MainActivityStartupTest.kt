package com.bifiler.files

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.bifiler.files.util.Prefs
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityStartupTest {

    @Before
    fun setup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Prefs.init(ctx)
        Prefs.dualPane = true
        Prefs.lastLeftPath = "local:/storage/emulated/0"
        Prefs.lastRightPath = "local:/storage/emulated/0/Download"
    }

    @Test
    fun mainActivity_onCreateResume_andRecreation_doNotCrash() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.setup().get()
        assertNotNull(activity.window.decorView)
        shadowOf(Looper.getMainLooper()).idle()

        // Switch focus to right pane, then trigger selection bar updates
        val right = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
        assertNotNull(right)

        // Simulate config / process recreation
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()

        val c2 = Robolectric.buildActivity(MainActivity::class.java)
        c2.setup()
        shadowOf(Looper.getMainLooper()).idle()
        c2.pause().stop().destroy()
    }

    @Test
    fun mainActivity_singlePaneMode_startsCleanly() {
        Prefs.dualPane = false
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.setup()
        shadowOf(Looper.getMainLooper()).idle()
        controller.pause().stop().destroy()
    }

    @Test
    fun mainActivity_uiButtonsAndDialogs_smokeTest() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        // Click all TextView buttons with common labels in the bottom/top bars (non-destructive ones)
        val labels = listOf("取消选择", "清空剪贴板", "排序:名称 ↑", "排序:名称 ↓")
        for (label in labels) {
            val tv = findTextView(activity.window.decorView, label)
            if (tv != null) {
                tv.performClick()
                shadowOf(Looper.getMainLooper()).idle()
                dismissAllDialogs(activity)
            }
        }

        // Navigate both panes to zip:/// and root paths to exercise pathScroll and adapters
        val panes = findPaneViews(activity.window.decorView)
        for (p in panes) {
            p.navigateTo("local:/system")
            shadowOf(Looper.getMainLooper()).idle()
            p.reload()
            shadowOf(Looper.getMainLooper()).idle()
        }

        // Rotation-like recreate
        controller.pause().stop().destroy()
    }

    private fun dismissAllDialogs(activity: android.app.Activity) {
        val sm = shadowOf(Looper.getMainLooper())
        sm.idle()
        org.robolectric.shadows.ShadowDialog.getLatestDialog()?.let { d ->
            if (d.isShowing) d.dismiss()
        }
    }

    private fun findTextView(root: android.view.View, text: String): android.widget.TextView? {
        if (root is android.widget.TextView && root.text.toString() == text) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                findTextView(root.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun findPaneViews(root: android.view.View): List<com.bifiler.files.ui.FilePaneView> {
        val out = mutableListOf<com.bifiler.files.ui.FilePaneView>()
        fun walk(v: android.view.View) {
            if (v is com.bifiler.files.ui.FilePaneView) out.add(v)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }
}
