package com.bifiler.files

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import androidx.appcompat.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.bifiler.files.model.FileItem
import com.bifiler.files.model.Locators
import com.bifiler.files.net.AppsActivity
import com.bifiler.files.net.FtpConfig
import com.bifiler.files.net.FtpManager
import com.bifiler.files.net.TransferManager
import com.bifiler.files.net.WifiShareActivity
import com.bifiler.files.ui.FilePaneView
import com.bifiler.files.ui.Ui
import com.bifiler.files.util.CrashHandler
import com.bifiler.files.util.FileOps
import com.bifiler.files.util.FormatUtils
import com.bifiler.files.util.OpenHelper
import com.bifiler.files.util.Prefs
import com.bifiler.files.util.RootShell
import com.bifiler.files.util.UiGuard
import com.bifiler.files.viewer.HexViewerActivity
import com.bifiler.files.viewer.ImageViewerActivity
import com.bifiler.files.viewer.MediaPlayerActivity
import com.bifiler.files.viewer.SqliteViewerActivity
import com.bifiler.files.viewer.TextEditorActivity
import java.io.File
import java.nio.charset.Charset
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), FilePaneView.Listener {
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var drawerContent: LinearLayout
    private lateinit var paneContainer: LinearLayout
    private lateinit var paneDivider: View
    private lateinit var paneLeft: FilePaneView
    private lateinit var paneRight: FilePaneView
    private lateinit var activePane: FilePaneView
    private lateinit var bottomSelectionText: TextView
    private lateinit var pasteHintView: TextView
    private lateinit var sortButton: TextView

    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootAvailableCache: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(this)
        super.onCreate(savedInstanceState)

        drawerLayout = DrawerLayout(this).apply { setBackgroundColor(Ui.BG_DARK) }
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG_DARK)
        }
        mainColumn.addView(buildTopBar())
        mainColumn.addView(buildBreadcrumbStrip())

        paneContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        paneLeft = FilePaneView(this, 0, this)
        paneRight = FilePaneView(this, 1, this)
        activePane = paneLeft
        paneLeft.setActive(true)
        paneRight.setActive(false)
        paneDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 2f), ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Ui.BG_DARK)
        }
        paneContainer.addView(paneLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        paneContainer.addView(paneDivider)
        paneContainer.addView(paneRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        mainColumn.addView(paneContainer)

        mainColumn.addView(buildSelectionBar())
        mainColumn.addView(buildBottomBar())
        com.bifiler.files.util.UiGuard.applySystemBarInsets(this, mainColumn)
        drawerLayout.addView(mainColumn, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        drawerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG_PANEL)
        }
        val drawerScroll = ScrollView(this).apply {
            addView(drawerContent)
        }
        val drawerParams = DrawerLayout.LayoutParams(Ui.dp(this, 296f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
            gravity = GravityCompat.START
        }
        drawerLayout.addView(drawerScroll, drawerParams)
        setContentView(drawerLayout)

        applyDualPane()

        // Restore previous locations (stored as full locator strings)
        val fallback = Locators.local(Environment.getExternalStorageDirectory().absolutePath)
        fun validStart(loc: String): String {
            val p = Locators.localPath(loc)
            return if (p != null && !File(p).isDirectory) fallback else loc
        }
        paneLeft.navigateTo(validStart(Prefs.lastLeftPath), addToHistory = false)
        paneRight.navigateTo(validStart(Prefs.lastRightPath), addToHistory = false)
        rebuildDrawer()

        CrashHandler.recordBreadcrumb("MainActivity 首屏初始化完成")
        mainHandler.post {
            if (!isFinishing && !isDestroyed) {
                try { ensureStoragePermission(false) } catch (e: Throwable) { toast("权限请求提示异常: ${e.message}") }
            }
        }
        try { handleIntent(intent) } catch (e: Throwable) { toast("启动参数处理失败: ${e.message}") }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let { handleIntent(it) }
    }

    private fun handleIntent(intent: Intent) {
        // Handle "Open in folder" or SEND intents lightly
        if (intent.action == Intent.ACTION_VIEW) {
            val data = intent.data
            if (data != null && data.scheme == "file") {
                val p = data.path
                if (p != null && File(p).isDirectory) activePane.navigateTo(Locators.local(p))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        rebuildDrawer()
        updateClipboardHint()
        paneLeft.reload()
        paneRight.reload()
    }

    override fun onPause() {
        super.onPause()
        if (Locators.isLocal(paneLeft.locator)) Prefs.lastLeftPath = paneLeft.locator
        if (Locators.isLocal(paneRight.locator)) Prefs.lastRightPath = paneRight.locator
    }

    private fun ensureStoragePermission(forceExplain: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val granted = try { Environment.isExternalStorageManager() } catch (_: Throwable) { false }
            if (!granted) {
                AlertDialog.Builder(this)
                    .setTitle("授予文件管理权限")
                    .setMessage("Bifiler需要「所有文件访问权限」才能浏览和管理手机全部目录（Android/data、压缩包、根目录等）。\n\n下一步请在系统设置中打开本应用的权限开关。")
                    .setPositiveButton("去授权") { _, _ ->
                        try {
                            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                        } catch (_: Exception) {
                            try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e: Exception) { toast("跳转失败: ${e.message}") }
                        }
                    }
                    .setNegativeButton("暂不授权", null)
                    .show()
            }
        } else {
            val perms = arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            val need = perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (need) requestPermissions(perms, 101)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        paneLeft.reload()
        paneRight.reload()
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 4f))
        }
        val menu = Ui.iconBtn(this, R.drawable.ic_menu, Ui.TEXT_PRIMARY, "主菜单") { drawerLayout.openDrawer(GravityCompat.START) }
        bar.addView(menu, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = Ui.text(this, "Bifiler", 16.5f, Ui.TEXT_PRIMARY)
        val subtitle = Ui.text(this, "双栏文件管理 · Bifiler", 10.5f, Ui.TEXT_SECONDARY)
        titleCol.addView(title)
        titleCol.addView(subtitle)
        bar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val dual = Ui.iconBtn(this, R.drawable.ic_dual, if (Prefs.dualPane) Ui.ACCENT_LEFT else Ui.TEXT_SECONDARY, "切换双栏") {
            Prefs.dualPane = !Prefs.dualPane
            applyDualPane()
            toast(if (Prefs.dualPane) "已开启双栏模式" else "已切换为单栏模式")
        }.also { it.setTag("dualBtn") }
        bar.addView(dual, LinearLayout.LayoutParams(Ui.dp(this, 42f), Ui.dp(this, 42f)))
        bar.addView(Ui.iconBtn(this, R.drawable.ic_search, Ui.TEXT_PRIMARY, "搜索") { showSearchDialog() }, LinearLayout.LayoutParams(Ui.dp(this, 42f), Ui.dp(this, 42f)))
        bar.addView(Ui.iconBtn(this, R.drawable.ic_more, Ui.TEXT_PRIMARY, "更多") { showTopOverflow(it) }, LinearLayout.LayoutParams(Ui.dp(this, 42f), Ui.dp(this, 42f)))
        return bar
    }

    private fun buildBreadcrumbStrip(): View {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_PANEL)
            setPadding(Ui.dp(this@MainActivity, 8f), Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 8f), Ui.dp(this@MainActivity, 4f))
        }
        val label = Ui.text(this, "当前焦点：左栏（点按栏位切换）", 11f, Ui.TEXT_SECONDARY).also { it.tag = "focusLabel" }
        strip.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sortButton = Ui.textBtn(this, sortLabel(), Ui.ACCENT_LEFT, Ui.BG_PANEL) { showSortDialog() }
        strip.addView(sortButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 30f)))
        return strip
    }

    private fun sortLabel(): String {
        val field = when (Prefs.sortBy) { 1 -> "大小"; 2 -> "时间"; 3 -> "类型"; else -> "名称" }
        return "排序:$field " + (if (Prefs.sortAsc) "↑" else "↓")
    }

    private fun buildSelectionBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 4f))
        }
        bottomSelectionText = Ui.text(this, "", 12f, Ui.ACCENT_LEFT).apply {
            setPadding(0, 0, Ui.dp(this@MainActivity, 8f), 0)
        }
        bar.addView(bottomSelectionText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pasteHintView = Ui.text(this, "", 12f, Ui.ACCENT_RIGHT).apply { setPadding(Ui.dp(this@MainActivity, 8f), 0, 0, 0) }
        bar.addView(pasteHintView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bar.addView(Ui.textBtn(this, "取消选择") {
            paneLeft.exitSelection(); paneRight.exitSelection()
        }, LinearLayout.LayoutParams(Ui.dp(this, 76f), Ui.dp(this, 30f)).apply { leftMargin = Ui.dp(this@MainActivity, 4f) })
        bar.addView(Ui.textBtn(this, "清空剪贴板") {
            TransferManager.clearClipboard(); updateClipboardHint()
        }, LinearLayout.LayoutParams(Ui.dp(this, 92f), Ui.dp(this, 30f)).apply { leftMargin = Ui.dp(this@MainActivity, 4f) })
        updateClipboardHint()
        return bar
    }

    private fun buildBottomBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@MainActivity, 3f), Ui.dp(this@MainActivity, 5f), Ui.dp(this@MainActivity, 3f), Ui.dp(this@MainActivity, 6f))
        }
        val labels = listOf("复制", "移动", "粘贴", "删除", "重命名", "更多")
        for (l in labels) {
            val color = when (l) { "删除" -> Ui.DANGER; "粘贴" -> Ui.ACCENT_RIGHT; else -> Ui.TEXT_PRIMARY }
            val btn = Ui.textBtn(this, l, color, Ui.BG_HEADER) {
                when (l) {
                    "复制" -> putSelectionToClipboard(false)
                    "移动" -> putSelectionToClipboard(true)
                    "粘贴" -> pasteWithProgress(activePane.locator)
                    "删除" -> confirmDelete(activePane.selectedItems())
                    "重命名" -> activePane.selectedItems().let { sel -> if (sel.size == 1) showRenameDialog(sel[0]) else toast("请选择 1 个项目进行重命名") }
                    "更多" -> showBottomMore(it)
                }
            }
            bar.addView(btn, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply {
                leftMargin = Ui.dp(this@MainActivity, 3f); rightMargin = Ui.dp(this@MainActivity, 3f)
            })
        }
        return bar
    }

    private fun applyDualPane() {
        val dual = Prefs.dualPane
        paneRight.visibility = if (dual) View.VISIBLE else View.GONE
        paneDivider.visibility = if (dual) View.VISIBLE else View.GONE
        paneContainer.updateViewLayout(paneLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        paneContainer.updateViewLayout(paneRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, if (dual) 1f else 0f))
        paneLeft.setHalfWidth(dual)
        paneRight.setHalfWidth(dual)
        paneLeft.invalidate()
        rebuildDrawerSafe()
        updateFocusLabel()
    }

    private fun rebuildDrawerSafe() {
        if (::drawerContent.isInitialized && drawerContent.childCount > 0) rebuildDrawer()
    }

    private fun updateFocusLabel() {
        if (!::activePane.isInitialized || !::paneContainer.isInitialized) return
        if (isFinishing || isDestroyed) return
        val root = findViewById<ViewGroup>(android.R.id.content)
        // Find the focusLabel via traversal-free tag lookup on decorView
        val tv = window.decorView.findViewWithTag<TextView>("focusLabel") ?: (paneContainer.parent as? ViewGroup)?.let { searchTag(it, "focusLabel") }
        tv?.text = if (activePane === paneLeft) "当前焦点：左栏 (青色)  ·  点击右栏任意位置切换" else "当前焦点：右栏 (橙色)  ·  点击左栏任意位置切换"
        val dualBtn = window.decorView.findViewWithTag<ImageView>("dualBtn")
        dualBtn?.setImageDrawable(Ui.tintDrawable(this, R.drawable.ic_dual, if (Prefs.dualPane) Ui.ACCENT_LEFT else Ui.TEXT_SECONDARY))
    }

    private fun searchTag(group: ViewGroup, tag: String): TextView? {
        for (i in 0 until group.childCount) {
            val c = group.getChildAt(i)
            if (c.tag == tag && c is TextView) return c
            if (c is ViewGroup) searchTag(c, tag)?.let { return it }
        }
        return null
    }

    private fun rebuildDrawer() {
        if (!::drawerContent.isInitialized) return
        drawerContent.removeAllViews()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(this@MainActivity, 18f), Ui.dp(this@MainActivity, 22f), Ui.dp(this@MainActivity, 14f), Ui.dp(this@MainActivity, 16f))
        }
        header.addView(Ui.text(this, "Bifiler", 21f, Ui.ACCENT_LEFT))
        header.addView(Ui.text(this, "Bifiler 双栏文件管理器  v1.0.5", 11.5f, Ui.TEXT_SECONDARY).apply { setPadding(0, Ui.dp(this@MainActivity, 4f), 0, 0) })
        drawerContent.addView(header)

        addDrawerSection("常用位置")
        val storage = Environment.getExternalStorageDirectory().absolutePath
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        addDrawerItem("内部存储", R.drawable.ic_storage, storage) { navActive(Locators.local(storage)) }
        addDrawerItem("根目录 /", R.drawable.ic_root, "/") { navActive(Locators.local("/")) }
        addDrawerItem("下载目录", R.drawable.ic_folder, downloads) { navActive(Locators.local(downloads)) }
        addDrawerItem("图片", R.drawable.ic_image, "图片") { navActive(Locators.local(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath)) }
        addDrawerItem("视频", R.drawable.ic_video, "视频") { navActive(Locators.local(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES).absolutePath)) }
        addDrawerItem("音乐", R.drawable.ic_audio, "音乐") { navActive(Locators.local(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath)) }
        addDrawerItem("系统应用目录 /data", R.drawable.ic_apps, "/data") { navActive(Locators.local("/data")) }

        addDrawerSection("收藏夹（长按移除）")
        val favs = Prefs.favorites
        if (favs.isEmpty()) {
            val empty = Ui.text(this, "暂无收藏。在文件夹点 ☆ 即可收藏", 12f, Ui.TEXT_SECONDARY).apply {
                setPadding(Ui.dp(this@MainActivity, 18f), Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 14f), Ui.dp(this@MainActivity, 6f))
            }
            drawerContent.addView(empty)
        } else {
            for (fav in favs.toList()) {
                val name = favDisplayName(fav)
                val row = makeDrawerRow(name, R.drawable.ic_star, subtitle = fav)
                row.setOnClickListener { closeDrawer(); activePane.navigateTo(fav) }
                row.setOnLongClickListener {
                    Prefs.favorites = Prefs.favorites.filter { it != fav }.toMutableList()
                    rebuildDrawer()
                    paneLeft.refreshPathAndMeta(); paneRight.refreshPathAndMeta()
                    toast("已移除收藏")
                    true
                }
                drawerContent.addView(row)
            }
        }

        addDrawerSection("网络与传输")
        addDrawerItem("Wi-Fi 无线传输", R.drawable.ic_wifi, "电脑浏览器互传") {
            closeDrawer()
            val localDir = Locators.localPath(activePane.locator) ?: "/storage/emulated/0"
            val dir = if (File(localDir).isDirectory) localDir else "/storage/emulated/0"
            startActivity(Intent(this, WifiShareActivity::class.java).putExtra("extra_root", dir))
        }
        addDrawerItem("FTP 远程服务器", R.drawable.ic_ftp, "连接 FTP 站点") {
            closeDrawer(); showFtpConnectDialog()
        }

        addDrawerSection("设置与工具")
        addDrawerSwitch("双栏并排模式", Prefs.dualPane) { checked ->
            Prefs.dualPane = checked; applyDualPane()
        }
        addDrawerSwitch("显示隐藏文件 (.开头)", Prefs.showHidden) { checked ->
            Prefs.showHidden = checked; paneLeft.reload(); paneRight.reload()
        }
        addDrawerSwitch("Root 超级权限模式", Prefs.rootMode) { checked ->
            if (!checked) { Prefs.rootMode = false; paneLeft.reload(); paneRight.reload() }
            else toggleRootMode()
        }
        addDrawerItem("应用管理", R.drawable.ic_apps, "提取/卸载/备份 APK") { closeDrawer(); startActivity(Intent(this, AppsActivity::class.java)) }
        addDrawerItem("文件访问权限", R.drawable.ic_storage, if (hasStorageAccess()) "已授予所有文件权限" else "点击授权") {
            closeDrawer(); ensureStoragePermission(true)
        }
        addDrawerItem("列表 / 网格视图切换", R.drawable.ic_apps, if (Prefs.gridView) "当前：网格" else "当前：列表") {
            Prefs.gridView = !Prefs.gridView; paneLeft.reload(); paneRight.reload(); closeDrawer()
        }
        addDrawerItem("诊断与崩溃日志", R.drawable.ic_hex, "查看设备信息与历史异常记录") {
            closeDrawer(); showDiagnosticsDialog()
        }
        addDrawerItem("关于 Bifiler", R.drawable.ic_code, "") {
            closeDrawer()
            AlertDialog.Builder(this).setTitle("Bifiler 1.0.5")
                .setMessage("Bifiler 双栏文件管理器。\n\n支持：双栏/单栏、复制/移动/删除、ZIP 浏览与解压/压缩、文本编辑、Hex 十六进制查看、图片缩放、SQLite 查看、APK 信息安装、Wi-Fi 网页互传、FTP 远程目录、Root su 模式。\n\n提示：Root 模式下请谨慎操作系统目录。")
                .setPositiveButton("知道了", null).show()
        }
    }

    private fun favDisplayName(locator: String): String {
        return when {
            Locators.isLocal(locator) -> Locators.localPath(locator)?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { "/" } ?: locator
            Locators.zipParts(locator) != null -> "ZIP:" + File(Locators.zipParts(locator)!!.first).name
            Locators.ftpParts(locator) != null -> {
                val (id, p) = Locators.ftpParts(locator)!!
                "FTP:${FtpManager.getConfig(id)?.host ?: id}$p"
            }
            else -> locator
        }
    }

    private fun addDrawerSection(title: String) {
        drawerContent.addView(Ui.text(this, title, 11.5f, Ui.ACCENT_LEFT).apply {
            setPadding(Ui.dp(this@MainActivity, 18f), Ui.dp(this@MainActivity, 14f), 0, Ui.dp(this@MainActivity, 5f))
        })
    }

    private fun makeDrawerRow(label: String, iconRes: Int, subtitle: String = ""): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(this@MainActivity, 18f), Ui.dp(this@MainActivity, 9f), Ui.dp(this@MainActivity, 14f), Ui.dp(this@MainActivity, 9f))
            background = Ui.rippleBg(Color.TRANSPARENT, 0f, context)
        }
        row.addView(ImageView(this).apply {
            setImageDrawable(Ui.tintDrawable(this@MainActivity, iconRes, Ui.ACCENT_LEFT))
        }, LinearLayout.LayoutParams(Ui.dp(this, 22f), Ui.dp(this, 22f)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(this@MainActivity, 14f), 0, 0, 0) }
        col.addView(Ui.text(this, label, 13.5f, Ui.TEXT_PRIMARY))
        if (subtitle.isNotEmpty()) col.addView(Ui.text(this, subtitle, 10.5f, Ui.TEXT_SECONDARY).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun addDrawerItem(label: String, iconRes: Int, subtitle: String, action: () -> Unit) {
        val row = makeDrawerRow(label, iconRes, subtitle)
        row.setOnClickListener { action() }
        drawerContent.addView(row)
    }

    private fun addDrawerSwitch(label: String, checkedInit: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(this@MainActivity, 18f), Ui.dp(this@MainActivity, 8f), Ui.dp(this@MainActivity, 14f), Ui.dp(this@MainActivity, 8f))
        }
        row.addView(Ui.text(this, label, 13.5f, Ui.TEXT_PRIMARY), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = SwitchCompat(this).apply {
            isChecked = checkedInit
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.addView(sw)
        drawerContent.addView(row)
    }

    private fun navActive(locator: String) {
        closeDrawer()
        activePane.navigateTo(locator)
    }

    private fun closeDrawer() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) drawerLayout.closeDrawer(GravityCompat.START)
    }

    private fun toggleRootMode() {
        Thread {
            val avail = rootAvailableCache ?: RootShell.isRootAvailable().also { rootAvailableCache = it }
            mainHandler.post {
                if (avail) {
                    Prefs.rootMode = true
                    rebuildDrawer()
                    paneLeft.reload(); paneRight.reload()
                    toast("Root 模式已开启")
                } else {
                    Prefs.rootMode = false
                    rebuildDrawer()
                    toast("本机未检测到可用的 su Root 权限（未 Root 的手机不可用）")
                }
            }
        }.start()
    }

    private fun hasStorageAccess(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
            else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    // ---------- Pane listener callbacks ----------

    override fun onPaneFocused(pane: FilePaneView) {
        if (!::paneLeft.isInitialized || !::paneRight.isInitialized) return
        if (!::activePane.isInitialized || activePane !== pane) {
            activePane = pane
            paneLeft.setActive(pane === paneLeft)
            paneRight.setActive(pane === paneRight)
            updateFocusLabel()
            updateClipboardHint()
        }
    }

    override fun onSelectionChanged(pane: FilePaneView) {
        updateClipboardHint()
    }

    private fun updateClipboardHint() {
        if (!::activePane.isInitialized || !::bottomSelectionText.isInitialized || !::pasteHintView.isInitialized) return
        if (isFinishing || isDestroyed) return
        val pane = activePane
        val sel = pane.selectedItems()
        bottomSelectionText.text = when {
            sel.isNotEmpty() -> "已选 ${sel.size} 项（在${if (pane === paneLeft) "左" else "右"}栏）"
            else -> ""
        }
        val clip = TransferManager.clipItems
        pasteHintView.text = if (clip.isNotEmpty()) "剪贴板:${clip.size}项(${if (TransferManager.clipIsCut) "移动" else "复制"})" else ""
    }

    override fun onNavigate(pane: FilePaneView, locator: String) {
        // no-op besides persistence in onPause
    }

    override fun onItemMoreRequested(pane: FilePaneView, item: FileItem, anchor: View) {
        val popup = PopupMenu(this, anchor)
        val entries = LinkedHashMap<String, () -> Unit>()
        entries["打开 / 进入"] = { if (item.isDir) pane.navigateTo(item.locator) else openFileItem(pane, item) }
        val other = if (pane === paneLeft) paneRight else paneLeft
        entries["复制到另一栏 (${if (other === paneLeft) "左" else "右"})"] = {
            TransferManager.setClipboard(listOf(item), false)
            pasteWithProgress(other.locator)
        }
        entries["移动到另一栏"] = {
            TransferManager.setClipboard(listOf(item), true)
            pasteWithProgress(other.locator)
        }
        entries["复制"] = { TransferManager.setClipboard(listOf(item), false); updateClipboardHint(); toast("已复制到剪贴板") }
        entries["剪切 / 移动"] = { TransferManager.setClipboard(listOf(item), true); updateClipboardHint(); toast("已加入待移动剪贴板") }
        entries["重命名"] = { showRenameDialog(item) }
        entries["删除"] = { confirmDelete(listOf(item)) }
        val kind = FormatUtils.kindOf(item.name, item.isDir)
        if (!item.isDir && (item.name.endsWith(".zip", true) || item.name.endsWith(".jar", true))) {
            entries["解压 ZIP..."] = { showUnzipDialog(item, pane) }
        }
        entries["压缩为 ZIP..."] = { compressItems(listOf(item)) }
        if (item.isDir && Locators.isLocal(item.locator)) {
            entries[if (Prefs.favorites.contains(item.locator)) "取消收藏" else "添加到收藏夹"] = {
                Prefs.toggleFavorite(item.locator); pane.refreshPathAndMeta(); rebuildDrawer()
            }
        }
        entries["文件属性"] = { showPropertiesDialog(item) }
        for (k in entries.keys) popup.menu.add(k)
        popup.setOnMenuItemClickListener { mi -> entries[mi.title.toString()]?.invoke(); true }
        popup.show()
    }

    private fun showTopOverflow(anchor: View) {
        val items = arrayOf("新建文件夹", "新建文本文件", "排序方式 / 升降序", "切换列表 / 网格视图", if (Prefs.showHidden) "隐藏「隐藏文件」" else "显示隐藏文件", "收藏当前目录", "全选当前目录", "跳转到路径")
        val popup = PopupMenu(this, anchor)
        items.forEach { popup.menu.add(it) }
        popup.setOnMenuItemClickListener { mi ->
            when (mi.title.toString()) {
                "新建文件夹" -> showCreateDialog(isDir = true)
                "新建文本文件" -> showCreateDialog(isDir = false)
                "排序方式 / 升降序" -> showSortDialog()
                "切换列表 / 网格视图" -> { Prefs.gridView = !Prefs.gridView; paneLeft.reload(); paneRight.reload() }
                "显示隐藏文件", "隐藏「隐藏文件」" -> { Prefs.showHidden = !Prefs.showHidden; paneLeft.reload(); paneRight.reload() }
                "收藏当前目录" -> { Prefs.toggleFavorite(activePane.locator); activePane.refreshPathAndMeta(); rebuildDrawer(); toast("已切换收藏状态") }
                "全选当前目录" -> activePane.selectAll()
                "跳转到路径" -> showGoToPathDialog()
            }
            true
        }
        popup.show()
    }

    private fun showBottomMore(anchor: View) {
        val sel = activePane.selectedItems()
        val items = arrayListOf("压缩选中项为 ZIP...")
        if (sel.size == 1 && (sel[0].name.endsWith(".zip", true) || sel[0].name.endsWith(".jar", true))) items.add("解压选中的 ZIP...")
        items.add("文件属性 / MD5")
        items.add("分享选中文件")
        items.add("用其他应用打开")
        items.add("跳转到路径")
        val popup = PopupMenu(this, anchor)
        items.forEach { popup.menu.add(it) }
        popup.setOnMenuItemClickListener { mi ->
            when (mi.title.toString()) {
                "压缩选中项为 ZIP..." -> {
                    if (sel.isNotEmpty()) compressItems(sel)
                    else {
                        val lp = Locators.localPath(activePane.locator)
                        if (lp != null) compressItems(listOf(FileItem(activePane.locator, File(lp).name, true, 0, 0))) else toast("请先切换本机目录或选择文件")
                    }
                }
                "解压选中的 ZIP..." -> showUnzipDialog(sel[0], activePane)
                "文件属性 / MD5" -> showPropertiesDialog(if (sel.isNotEmpty()) sel[0] else FileItem(activePane.locator, activePane.locator, true, 0, 0))
                "分享选中文件" -> shareSelection(sel)
                "用其他应用打开" -> { if (sel.size == 1 && Locators.isLocal(sel[0].locator)) OpenHelper.openExternal(this, File(Locators.localPath(sel[0].locator)!!)) else toast("请先选择一个本机文件") }
                "跳转到路径" -> showGoToPathDialog()
            }
            true
        }
        popup.show()
    }

    // ---------- File open dispatch ----------

    override fun onOpenItem(pane: FilePaneView, item: FileItem) = openFileItem(pane, item)

    private fun openFileItem(pane: FilePaneView, item: FileItem) {
        if (item.isDir) { pane.navigateTo(item.locator); return }
        // If non-local file (zip entry or FTP), materialize to cache asynchronously first
        if (!Locators.isLocal(item.locator)) {
            val dlg = ProgressTaskDialog(this, "正在准备文件：${item.name}") {}
            dlg.show()
            executor.execute {
                try {
                    val cacheDir = File(this.cacheDir, "viewer_cache")
                    val out: File
                    if (item.locator.startsWith("zip:")) {
                        val (zipPath, entry) = Locators.zipParts(item.locator)!!
                        out = FileOps.extractZipEntryTo(zipPath, entry, cacheDir)
                    } else {
                        val (connId, remotePath) = Locators.ftpParts(item.locator)!!
                        out = File(cacheDir, item.name)
                        FtpManager.downloadFtpToLocal(connId, remotePath, out, false, object : FileOps.ProgressCallback {
                            override fun onProgress(currentFile: String, doneBytes: Long, totalBytes: Long, doneItems: Int, totalItems: Int) {
                                dlg.update(currentFile, doneBytes, totalBytes, doneItems, totalItems)
                            }
                            override fun isCancelled(): Boolean = dlg.cancelled
                        })
                    }
                    mainHandler.post {
                        dlg.dismissSafe()
                        if (!isFinishing && !isDestroyed) {
                            try { dispatchLocalOpen(pane, out, true) } catch (e: Throwable) { toast("打开失败: ${e.message}") }
                        }
                    }
                } catch (e: Throwable) {
                    mainHandler.post { dlg.dismissSafe(); if (!isFinishing) toast("准备文件失败: ${e.message}") }
                }
            }
            return
        }
        dispatchLocalOpen(pane, File(Locators.localPath(item.locator)!!), false)
    }

    private fun dispatchLocalOpen(pane: FilePaneView, file: File, fromArchiveOrRemote: Boolean) {
        val kind = FormatUtils.kindOf(file.name, false)
        when {
            kind == FormatUtils.Kind.APK -> showApkDialog(file, pane)
            kind == FormatUtils.Kind.ZIP || file.name.endsWith(".zip", true) || file.name.endsWith(".jar", true) -> {
                AlertDialog.Builder(this)
                    .setTitle("压缩包：${file.name}")
                    .setItems(arrayOf("像文件夹一样浏览内部", "解压到当前目录的新建子文件夹", "直接解压到当前目录")) { _, which ->
                        when (which) {
                            0 -> pane.navigateTo(Locators.zip(file.absolutePath, ""))
                            1 -> runUnzip(file.absolutePath, File(file.parentFile, stripZipExt(file.name)))
                            2 -> runUnzip(file.absolutePath, file.parentFile ?: File("/storage/emulated/0"))
                        }
                    }
                    .setNegativeButton("取消", null).show()
            }
            kind == FormatUtils.Kind.IMAGE -> startActivity(Intent(this, ImageViewerActivity::class.java).putExtra("extra_path", file.absolutePath))
            kind == FormatUtils.Kind.VIDEO || kind == FormatUtils.Kind.AUDIO -> startActivity(Intent(this, MediaPlayerActivity::class.java).putExtra("extra_path", file.absolutePath))
            kind == FormatUtils.Kind.DB -> startActivity(Intent(this, SqliteViewerActivity::class.java).putExtra("extra_path", file.absolutePath))
            kind == FormatUtils.Kind.PDF -> OpenHelper.openExternal(this, file)
            kind == FormatUtils.Kind.CODE -> openTextEditor(file, fromArchiveOrRemote)
            else -> {
                Thread {
                    val (prefix, _) = try { FileOps.readPrefix(file, 8192) } catch (_: Throwable) { Pair(ByteArray(0), 0L) }
                    val textLike = FileOps.looksLikeText(prefix)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (textLike) openTextEditor(file, fromArchiveOrRemote)
                        else {
                            AlertDialog.Builder(this)
                                .setTitle(file.name)
                                .setItems(arrayOf("文本编辑器打开", "十六进制查看 (Hex)", "用其他应用打开")) { _, which ->
                                    when (which) {
                                        0 -> openTextEditor(file, fromArchiveOrRemote)
                                        1 -> startActivity(Intent(this, HexViewerActivity::class.java).putExtra("extra_path", file.absolutePath))
                                        2 -> OpenHelper.openExternal(this, file)
                                    }
                                }.setNegativeButton("取消", null).show()
                        }
                    }
                }.start()
            }
        }
    }

    private fun openTextEditor(file: File, readOnly: Boolean) {
        startActivity(Intent(this, TextEditorActivity::class.java).putExtra("extra_path", file.absolutePath).putExtra("extra_readonly", readOnly))
    }

    private fun stripZipExt(name: String): String = name.nameWithoutExtensionOrWhole()

    private fun String.nameWithoutExtensionOrWhole(): String {
        val dot = lastIndexOf('.')
        return if (dot > 0) substring(0, dot) else this
    }

    private fun showApkDialog(file: File, pane: FilePaneView) {
        Thread {
            try {
                val info = packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_PERMISSIONS)
                if (info == null) {
                    mainHandler.post { if (!isFinishing) toast("无法解析 APK 信息") }
                    return@Thread
                }
                info.applicationInfo?.sourceDir = file.absolutePath
                val appLabel = try { info.applicationInfo?.loadLabel(packageManager)?.toString() ?: file.name } catch (_: Throwable) { file.name }
                val icon: Drawable? = try { info.applicationInfo?.loadIcon(packageManager) } catch (_: Throwable) { null }
                val perms = info.requestedPermissions ?: emptyArray()
                val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                val minSdk = info.applicationInfo?.minSdkVersion?.toString() ?: "?"
                val targetSdk = info.applicationInfo?.targetSdkVersion?.toString() ?: "-"
                val text = buildString {
                    append("应用名称：$appLabel\n")
                    append("包名：${info.packageName}\n")
                    append("版本：${info.versionName ?: "-"} ($versionCode)\n")
                    append("最低系统：Android API $minSdk\n")
                    append("目标 API：$targetSdk\n")
                    append("文件大小：${FormatUtils.formatSize(file.length())}\n\n")
                    append("权限（共 ${perms.size} 项）：\n")
                    append(perms.take(20).joinToString("\n") { it.removePrefix("android.permission.") })
                    if (perms.size > 20) append("\n... 其余 ${perms.size - 20} 项省略")
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    try {
                        val dlg = AlertDialog.Builder(this)
                            .setTitle("APK 安装包信息")
                            .setMessage(text)
                            .setPositiveButton("安装 APK") { _, _ -> installApk(file) }
                            .setNeutralButton("浏览内部") { _, _ -> pane.navigateTo(Locators.zip(file.absolutePath, "")) }
                            .setNegativeButton("关闭", null)
                            .create()
                        if (icon != null) dlg.setIcon(icon)
                        dlg.show()
                    } catch (e: Throwable) { toast("显示 APK 信息失败: ${e.message}") }
                }
            } catch (e: Throwable) {
                mainHandler.post { if (!isFinishing) toast("解析 APK 失败: ${e.message}") }
            }
        }.start()
    }

    private fun installApk(file: File) {
        try {
            val uri = OpenHelper.uriFor(this, file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            toast("无法调起安装器: ${e.message}")
        }
    }

    // ---------- File operations ----------

    private fun putSelectionToClipboard(isCut: Boolean) {
        val sel = activePane.selectedItems()
        if (sel.isEmpty()) {
            toast("请先长按选中文件或文件夹（或在「更多」里全选）")
            return
        }
        TransferManager.setClipboard(sel, isCut)
        activePane.exitSelection()
        updateClipboardHint()
        toast(if (isCut) "已标记 ${sel.size} 项待移动，请到目标目录点「粘贴」" else "已复制 ${sel.size} 项，请到目标目录点「粘贴」")
    }

    private fun pasteWithProgress(targetLocator: String) {
        if (TransferManager.clipItems.isEmpty()) { toast("剪贴板为空"); return }
        val dlg = ProgressTaskDialog(this, "正在传输到 ${File(Locators.localPath(targetLocator) ?: targetLocator).name}") { runTransferPaste(targetLocator, it) }
        dlg.show()
    }

    private fun runTransferPaste(targetLocator: String, dlg: ProgressTaskDialog) {
        executor.execute {
            val (count, err) = TransferManager.pasteInto(this, targetLocator, object : FileOps.ProgressCallback {
                override fun onProgress(currentFile: String, doneBytes: Long, totalBytes: Long, doneItems: Int, totalItems: Int) {
                    dlg.update(currentFile, doneBytes, totalBytes, doneItems, totalItems)
                }
                override fun isCancelled(): Boolean = dlg.cancelled
            })
            mainHandler.post {
                dlg.dismissSafe()
                if (isFinishing || isDestroyed) return@post
                paneLeft.reload(); paneRight.reload()
                updateClipboardHint()
                if (err != null) toast("部分或全部失败：$err（已完成 $count 项）") else toast("传输完成，共处理 $count 项")
            }
        }
    }

    private fun confirmDelete(items: List<FileItem>) {
        if (items.isEmpty()) { toast("请先选中要删除的项目"); return }
        val names = items.take(8).joinToString("\n") { "• ${it.name}" } + (if (items.size > 8) "\n... 等共 ${items.size} 项" else "")
        AlertDialog.Builder(this)
            .setTitle("删除 ${items.size} 个项目？")
            .setMessage("此操作将直接删除且不可恢复：\n\n$names")
            .setPositiveButton("删除") { _, _ -> doDelete(items) }
            .setNegativeButton("取消", null).show()
    }

    private fun doDelete(items: List<FileItem>) {
        val dlg = ProgressTaskDialog(this, "正在删除...") {}
        dlg.show()
        executor.execute {
            var okCount = 0
            var lastErr: String? = null
            try {
                for (item in items) {
                    if (dlg.cancelled) break
                    try {
                        val ok = when {
                            Locators.isLocal(item.locator) -> {
                                val p = Locators.localPath(item.locator)!!
                                if (FileOps.deleteLocal(File(p))) true else (Prefs.rootMode && RootShell.delete(listOf(p)))
                            }
                            Locators.ftpParts(item.locator) != null -> {
                                val (connId, rp) = Locators.ftpParts(item.locator)!!
                                FtpManager.deleteFtp(connId, rp, item.isDir); true
                            }
                            else -> false
                        }
                        if (ok) okCount++ else lastErr = "权限不足或文件被占用"
                    } catch (e: Throwable) { lastErr = e.message ?: e.javaClass.simpleName }
                }
            } catch (t: Throwable) { lastErr = t.message }
            mainHandler.post {
                dlg.dismissSafe()
                if (isFinishing || isDestroyed) return@post
                paneLeft.exitSelection()
                paneLeft.reload(); paneRight.reload()
                updateClipboardHint()
                if (okCount == items.size) toast("已删除 $okCount 项") else toast("已删除 $okCount/${items.size} 项${lastErr?.let { ": $it" } ?: "（权限不足可开启 Root 模式）"}")
            }
        }
    }

    private fun showRenameDialog(item: FileItem) {
        val container = paddedContainer()
        val input = EditText(this).apply {
            setText(item.name)
            setTextColor(Ui.TEXT_PRIMARY)
            setSelection(0, if (!item.isDir && item.name.contains('.')) item.name.lastIndexOf('.') else item.name.length)
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 12f), 0, Ui.dp(this@MainActivity, 12f), 0)
        }
        container.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))
        AlertDialog.Builder(this).setTitle("重命名").setView(container)
            .setPositiveButton("确定") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isBlank() || newName.contains('/') || newName.contains('\\')) { toast("文件名无效"); return@setPositiveButton }
                Thread {
                    try {
                        when {
                            Locators.isLocal(item.locator) -> {
                                val oldF = File(Locators.localPath(item.locator)!!)
                                val newF = File(oldF.parentFile, newName)
                                if (newF.exists()) throw Exception("同名文件已存在")
                                if (!oldF.renameTo(newF)) {
                                    if (!(Prefs.rootMode && RootShell.rename(oldF.absolutePath, newF.absolutePath))) throw Exception("重命名失败（权限不足）")
                                }
                            }
                            Locators.ftpParts(item.locator) != null -> {
                                val (connId, rp) = Locators.ftpParts(item.locator)!!
                                val parent = rp.substringBeforeLast('/', "")
                                val newRemote = (if (parent.isEmpty() || parent == "/") "" else "$parent/") + newName
                                FtpManager.renameFtp(connId, rp, newRemote)
                            }
                            else -> throw Exception("压缩包内不支持重命名")
                        }
                        mainHandler.post { paneLeft.exitSelection(); paneLeft.reload(); paneRight.reload() }
                    } catch (e: Throwable) {
                        mainHandler.post { if (!isFinishing) toast(e.message ?: "重命名失败") }
                    }
                }.start()
            }.setNegativeButton("取消", null).show()
    }

    private fun showCreateDialog(isDir: Boolean) {
        val targetDir = Locators.localPath(activePane.locator)
        if (targetDir == null) { toast("请先切换到本机目录再新建"); return }
        val container = paddedContainer()
        val input = EditText(this).apply {
            hint = if (isDir) "文件夹名称" else "文件名，如 note.txt"
            setHintTextColor(Ui.TEXT_SECONDARY)
            setTextColor(Ui.TEXT_PRIMARY)
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 12f), 0, Ui.dp(this@MainActivity, 12f), 0)
        }
        container.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))
        AlertDialog.Builder(this).setTitle(if (isDir) "新建文件夹" else "新建文件").setView(container)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.contains('/') || name.contains('\\')) { toast("名称无效"); return@setPositiveButton }
                val f = File(targetDir, name)
                try {
                    val ok = if (isDir) f.mkdirs() else { if (f.exists()) throw Exception("同名文件已存在"); f.createNewFile() }
                    if (ok) {
                        activePane.reload()
                        if (!isDir) openTextEditor(f, false)
                    } else toast("创建失败（权限不足）")
                } catch (e: Exception) { toast(e.message ?: "创建失败") }
            }.setNegativeButton("取消", null).show()
    }

    private fun compressItems(items: List<FileItem>) {
        if (items.isEmpty()) { toast("请先选择要压缩的内容"); return }
        val container = paddedContainer()
        val input = EditText(this).apply {
            setText(if (items.size == 1) stripZipExt(items[0].name) + ".zip" else "archive.zip")
            setTextColor(Ui.TEXT_PRIMARY)
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 12f), 0, Ui.dp(this@MainActivity, 12f), 0)
        }
        container.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))
        val destDir = Locators.localPath(activePane.locator) ?: "/storage/emulated/0"
        AlertDialog.Builder(this).setTitle("压缩为 ZIP（保存到当前本机目录）").setView(container)
            .setPositiveButton("开始压缩") { _, _ ->
                val name = input.text.toString().trim().let { if (it.endsWith(".zip", true)) it else "$it.zip" }
                if (name.isBlank() || name.contains('/') || name.contains('\\')) { toast("文件名无效"); return@setPositiveButton }
                val outFile = File(destDir, name)
                if (outFile.exists()) { toast("目标 ZIP 已存在，请换个名字"); return@setPositiveButton }
                val dlg = ProgressTaskDialog(this, "正在压缩 $name") {}
                dlg.show()
                executor.execute {
                    var tmpDir: File? = null
                    try {
                        val sources = ArrayList<File>()
                        val nonLocal = items.any { !Locators.isLocal(it.locator) }
                        if (nonLocal) {
                            tmpDir = File(cacheDir, "zip_stage_" + System.currentTimeMillis()).apply { mkdirs() }
                            for (it in items) {
                                if (Locators.zipParts(it.locator) != null) {
                                    val (zp, en) = Locators.zipParts(it.locator)!!
                                    sources.add(FileOps.extractZipEntryTo(zp, en, tmpDir))
                                } else if (Locators.ftpParts(it.locator) != null) {
                                    val (cid, rp) = Locators.ftpParts(it.locator)!!
                                    val t = File(tmpDir, it.name)
                                    FtpManager.downloadFtpToLocal(cid, rp, t, it.isDir)
                                    sources.add(t)
                                }
                            }
                        } else {
                            items.forEach { sources.add(File(Locators.localPath(it.locator)!!)) }
                        }
                        FileOps.zipFiles(sources, outFile, object : FileOps.ProgressCallback {
                            override fun onProgress(currentFile: String, doneBytes: Long, totalBytes: Long, doneItems: Int, totalItems: Int) {
                                dlg.update(currentFile, doneBytes, totalBytes, doneItems, totalItems)
                            }
                            override fun isCancelled(): Boolean = dlg.cancelled
                        })
                        mainHandler.post {
                            dlg.dismissSafe()
                            activePane.exitSelection()
                            paneLeft.reload(); paneRight.reload()
                            toast("压缩完成：${outFile.absolutePath} (${FormatUtils.formatSize(outFile.length())})")
                        }
                    } catch (e: Throwable) {
                        mainHandler.post { dlg.dismissSafe(); if (!isFinishing) toast("压缩失败: ${e.message ?: e.javaClass.simpleName}") }
                    } finally {
                        tmpDir?.deleteRecursively()
                    }
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showUnzipDialog(item: FileItem, pane: FilePaneView) {
        if (!Locators.isLocal(item.locator)) {
            toast("请先将压缩包下载/复制到本机后再解压")
            return
        }
        val zipPath = Locators.localPath(item.locator)!!
        val baseDir = File(Locators.localPath(pane.locator) ?: "/storage/emulated/0")
        AlertDialog.Builder(this).setTitle("解压 ${item.name}")
            .setItems(arrayOf("解压到新建子文件夹（推荐，防散落）", "直接解压到当前目录")) { _, which ->
                runUnzip(zipPath, if (which == 0) File(baseDir, stripZipExt(item.name)) else baseDir)
            }.setNegativeButton("取消", null).show()
    }

    private fun runUnzip(zipPath: String, destDir: File) {
        val dlg = ProgressTaskDialog(this, "正在解压到 ${destDir.name}") {}
        dlg.show()
        executor.execute {
            try {
                val n = FileOps.extractZip(zipPath, destDir, null, object : FileOps.ProgressCallback {
                    override fun onProgress(currentFile: String, doneBytes: Long, totalBytes: Long, doneItems: Int, totalItems: Int) {
                        dlg.update(currentFile, doneBytes, totalBytes, doneItems, totalItems)
                    }
                    override fun isCancelled(): Boolean = dlg.cancelled
                })
                mainHandler.post {
                    dlg.dismissSafe()
                    paneLeft.reload(); paneRight.reload()
                    toast("解压完成，共 $n 个条目 → ${destDir.absolutePath}")
                }
            } catch (e: Throwable) {
                mainHandler.post { dlg.dismissSafe(); if (!isFinishing) toast("解压失败: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    private fun shareSelection(sel: List<FileItem>) {
        val files = sel.filter { Locators.isLocal(it.locator) && !it.isDir }.map { File(Locators.localPath(it.locator)!!) }
        if (files.isEmpty()) { toast("请选择至少一个本机文件来分享") } else OpenHelper.shareFiles(this, files)
    }

    private fun showPropertiesDialog(item: FileItem) {
        val dlg = AlertDialog.Builder(this).setTitle("属性：${item.name}").setMessage("正在计算详情...").setPositiveButton("关闭", null).create()
        UiGuard.showDialogSafely(this, dlg)
        executor.execute {
            val details = try {
                buildString {
                    append("位置：").append(if (Locators.isLocal(item.locator)) Locators.localPath(item.locator) else item.locator).append("\n")
                    append("类型：").append(if (item.isDir) "文件夹" else FormatUtils.extension(item.name).ifEmpty { "未知" }).append("\n")
                    if (item.isDir && Locators.isLocal(item.locator)) {
                        val f = File(Locators.localPath(item.locator)!!)
                        append("占用大小：").append(FormatUtils.formatSize(FileOps.computeSize(f))).append("\n")
                        append("可读/可写：").append("${f.canRead()} / ${f.canWrite()}\n")
                    } else {
                        append("大小：").append(FormatUtils.formatSize(item.size)).append("\n")
                        if (item.modified > 0) append("修改时间：").append(FormatUtils.formatDate(item.modified)).append("\n")
                        if (Locators.isLocal(item.locator) && !item.isDir) {
                            val f = File(Locators.localPath(item.locator)!!)
                            append("可读/可写：").append("${f.canRead()} / ${f.canWrite()}\n")
                            if (item.size in 1..100L * 1024 * 1024) {
                                append("MD5：").append(try { FileOps.calculateMd5(f) } catch (_: Exception) { "计算失败" }).append("\n")
                            }
                        }
                    }
                }
            } catch (t: Throwable) { "读取属性失败: ${t.message}" }
            mainHandler.post { if (!isFinishing && !isDestroyed && dlg.isShowing) try { dlg.setMessage(details) } catch (_: Throwable) {} }
        }
    }

    // ---------- Dialogs: sort, search, path, FTP ----------

    private fun showSortDialog() {
        val options = arrayOf("按名称", "按大小", "按修改时间", "按文件类型")
        var selected = Prefs.sortBy
        val dlg = AlertDialog.Builder(this).setTitle("排序方式")
            .setSingleChoiceItems(options, selected) { _, which -> selected = which }
            .setPositiveButton("确定") { _, _ ->
                Prefs.sortBy = selected
                sortButton.text = sortLabel()
                paneLeft.reload(); paneRight.reload()
            }.setNeutralButton(if (Prefs.sortAsc) "切换为降序 ↓" else "切换为升序 ↑") { d, _ ->
                Prefs.sortAsc = !Prefs.sortAsc
                sortButton.text = sortLabel()
                paneLeft.reload(); paneRight.reload()
                d.dismiss()
            }.setNegativeButton("取消", null).show()
    }

    private fun showGoToPathDialog() {
        val localNow = Locators.localPath(activePane.locator) ?: "/storage/emulated/0"
        val container = paddedContainer()
        val input = EditText(this).apply {
            setText(localNow)
            setTextColor(Ui.TEXT_PRIMARY)
            setSelection(text.length)
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 12f), 0, Ui.dp(this@MainActivity, 12f), 0)
        }
        container.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))
        container.addView(Ui.text(this, "提示：FTP 地址格式 ftp://连接ID/路径；ZIP 可用压缩包浏览进入", 11f, Ui.TEXT_SECONDARY).apply { setPadding(0, 8, 0, 0) })
        AlertDialog.Builder(this).setTitle("跳转到路径").setView(container)
            .setPositiveButton("跳转") { _, _ ->
                var p = input.text.toString().trim()
                if (p.isEmpty()) return@setPositiveButton
                if (p.startsWith("ftp://") || p.startsWith("zip:")) activePane.navigateTo(p)
                else {
                    if (!p.startsWith("/")) p = "/$p"
                    activePane.navigateTo(Locators.local(p))
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showDiagnosticsDialog() {
        val logs = CrashHandler.listCrashLogs(this)
        val msg = buildString {
            append("设备信息：\n").append(CrashHandler.deviceSummary(this@MainActivity)).append("\n\n")
            append("本机保存的异常日志：${logs.size} 份\n")
            if (logs.isNotEmpty()) append("最近一份：${logs.first().name}\n路径：${logs.first().absolutePath}")
            else append("暂无崩溃/异常日志。如刚才安装的旧版本闪退，请安装 v1.0.3 后重试复现，App 会自动捕获并显示报错。")
        }
        val opts = mutableListOf<String>()
        if (logs.isNotEmpty()) opts.add("查看最近一次报错详情")
        if (logs.isNotEmpty()) opts.add("复制最近一次报错到剪贴板")
        opts.add("复制设备信息")
        if (logs.isNotEmpty()) opts.add("清空历史错误日志")
        AlertDialog.Builder(this).setTitle("诊断与崩溃日志")
            .setMessage(msg)
            .setItems(opts.toTypedArray()) { _, which ->
                when (opts[which]) {
                    "查看最近一次报错详情" -> {
                        val f = logs.first()
                        val txt = try { f.readText(Charsets.UTF_8) } catch (_: Exception) { "读取失败" }
                        startActivity(Intent(this, CrashReportActivity::class.java).putExtra("extra_report_text", txt))
                    }
                    "复制最近一次报错到剪贴板" -> {
                        val txt = try { logs.first().readText(Charsets.UTF_8) } catch (_: Exception) { "" }
                        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("crash log", txt))
                        toast("已复制完整报错信息")
                    }
                    "复制设备信息" -> {
                        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("device info", CrashHandler.deviceSummary(this)))
                        toast("已复制设备信息")
                    }
                    "清空历史错误日志" -> {
                        logs.forEach { runCatching { it.delete() } }
                        toast("已清空历史日志")
                    }
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun onPathBarClickedHandler(pane: FilePaneView) {
        val localNow = Locators.localPath(pane.locator) ?: "/storage/emulated/0"
        val opts = mutableListOf("输入路径跳转", "内部存储 (/storage/emulated/0)", "系统根目录 (/)")
        val favList = Prefs.favorites
        opts.addAll(favList.map { "收藏：${favDisplayName(it)}" })
        AlertDialog.Builder(this).setTitle("快速跳转")
            .setItems(opts.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showGoToPathDialog()
                    1 -> pane.navigateTo(Locators.local("/storage/emulated/0"))
                    2 -> pane.navigateTo(Locators.local("/"))
                    else -> pane.navigateTo(favList[which - 3])
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showSearchDialog() {
        val baseDir = Locators.localPath(activePane.locator)
        if (baseDir == null) { toast("搜索目前支持本机目录"); return }
        val container = paddedContainer()
        val input = EditText(this).apply {
            hint = "文件名关键词（忽略大小写）"
            setHintTextColor(Ui.TEXT_SECONDARY)
            setTextColor(Ui.TEXT_PRIMARY)
            background = Ui.roundedBg(Ui.BG_HEADER, 8f, this@MainActivity)
            setPadding(Ui.dp(this@MainActivity, 12f), 0, Ui.dp(this@MainActivity, 12f), 0)
        }
        val recursiveBox = CheckBox(this).apply {
            text = "包含所有子文件夹（递归搜索）"
            isChecked = true
            setTextColor(Ui.TEXT_PRIMARY)
        }
        container.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)))
        container.addView(recursiveBox)
        AlertDialog.Builder(this).setTitle("搜索：$baseDir").setView(container)
            .setPositiveButton("搜索") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isEmpty()) { toast("请输入关键词"); return@setPositiveButton }
                val recursive = recursiveBox.isChecked
                val pd = ProgressTaskDialog(this, "正在搜索 \"$q\"...") {}
                pd.show()
                executor.execute {
                    try {
                        val found = FileOps.searchLocal(File(baseDir), q, recursive, 500)
                        mainHandler.post {
                            pd.dismissSafe()
                            if (isFinishing || isDestroyed) return@post
                            if (found.isEmpty()) toast("没有找到匹配「$q」的文件")
                            else showSearchResults(found)
                        }
                    } catch (t: Throwable) {
                        mainHandler.post { pd.dismissSafe(); if (!isFinishing) toast("搜索失败: ${t.message}") }
                    }
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showSearchResults(found: List<File>) {
        val labels = found.map { "${it.name}\n${it.parent}" }
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Ui.TEXT_PRIMARY)
                v.textSize = 12.5f
                v.setBackgroundColor(Ui.BG_PANEL)
                v.setPadding(Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 8f), Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 8f))
                return v
            }
        }
        val listView = ListView(this).apply {
            this.adapter = adapter
            setBackgroundColor(Ui.BG_PANEL)
            dividerHeight = 2
        }
        val dlg = AlertDialog.Builder(this).setTitle("找到 ${found.size} 项（最多500）").setView(listView).setNegativeButton("关闭", null).create()
        listView.setOnItemClickListener { _, _, position, _ ->
            dlg.dismiss()
            val f = found[position]
            if (f.isDirectory) activePane.navigateTo(Locators.local(f.absolutePath))
            else {
                val parent = f.parent ?: "/storage/emulated/0"
                activePane.navigateTo(Locators.local(parent))
                mainHandler.postDelayed({
                    val match = activePane.items.firstOrNull { it.name == f.name }
                    if (match != null) {
                        activePane.selectedLocators.add(match.locator)
                        activePane.enterSelection(listOf(match))
                    }
                }, 600)
            }
        }
        dlg.show()
    }

    private fun showFtpConnectDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 20f), Ui.dp(this@MainActivity, 10f), Ui.dp(this@MainActivity, 20f), 0)
        }
        val saved = FtpManager.loadSaved(this)
        fun field(label: String, default: String, isPass: Boolean = false): EditText {
            container.addView(Ui.text(this, label, 12f, Ui.TEXT_SECONDARY).apply { setPadding(0, Ui.dp(this@MainActivity, 6f), 0, 0) })
            val e = EditText(this).apply {
                setText(default)
                setTextColor(Ui.TEXT_PRIMARY)
                setHintTextColor(Ui.TEXT_SECONDARY)
                if (isPass) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                background = Ui.roundedBg(Ui.BG_HEADER, 8f, context)
                setPadding(Ui.dp(this@MainActivity, 10f), 0, Ui.dp(this@MainActivity, 10f), 0)
            }
            container.addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 42f)))
            return e
        }
        val hostE = field("主机地址（如 192.168.1.100 或 nas.local）", saved.firstOrNull()?.host ?: "")
        val portE = field("端口", (saved.firstOrNull()?.port ?: 21).toString())
        val userE = field("用户名（默认 anonymous 匿名）", saved.firstOrNull()?.user ?: "anonymous")
        val passE = field("密码", saved.firstOrNull()?.password ?: "", true)
        val gbkBox = CheckBox(this).apply {
            text = "中文乱码时使用 GBK 编码"
            isChecked = saved.firstOrNull()?.encoding?.contains("GB") == true
            setTextColor(Ui.TEXT_PRIMARY)
        }
        val passiveBox = CheckBox(this).apply {
            text = "被动模式 PASV（推荐）"
            isChecked = saved.firstOrNull()?.passive ?: true
            setTextColor(Ui.TEXT_PRIMARY)
        }
        container.addView(gbkBox)
        container.addView(passiveBox)

        if (saved.size > 1) {
            val names = saved.map { "${it.label}" }.toTypedArray()
            container.addView(Ui.textBtn(this, "填入最近连接 (${saved.size})") { showRecentPicker(saved, hostE, portE, userE, passE) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 36f)).apply { topMargin = 8 })
        }

        val dialog = AlertDialog.Builder(this).setTitle("连接 FTP 服务器").setView(container)
            .setPositiveButton("连接", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val host = hostE.text.toString().trim()
                val port = portE.text.toString().toIntOrNull() ?: 21
                if (host.isEmpty()) { toast("请填写 FTP 主机地址"); return@setOnClickListener }
                val user = userE.text.toString().trim().ifEmpty { "anonymous" }
                val id = "${host}_${port}_${user}"
                val cfg = FtpConfig(
                    id = id, host = host, port = port, user = user,
                    password = passE.text.toString(), encoding = if (gbkBox.isChecked) "GBK" else "UTF-8",
                    passive = passiveBox.isChecked
                )
                val pd = ProgressTaskDialog(this, "正在连接 FTP：$host") {}
                pd.show()
                executor.execute {
                    try {
                        FtpManager.testConnection(cfg)
                        FtpManager.saveRecent(this, cfg)
                        FtpManager.register(cfg)
                        mainHandler.post {
                            pd.dismissSafe()
                            dialog.dismiss()
                            activePane.navigateTo(Locators.ftp(cfg.id, "/"))
                            toast("FTP 已连接：$host")
                        }
                    } catch (e: Exception) {
                        mainHandler.post { pd.dismissSafe(); toast("FTP 连接失败: ${e.message}") }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showRecentPicker(saved: List<FtpConfig>, hostE: EditText, portE: EditText, userE: EditText, passE: EditText) {
        AlertDialog.Builder(this).setTitle("选择历史连接")
            .setItems(saved.map { it.label }.toTypedArray()) { _, which ->
                val c = saved[which]
                hostE.setText(c.host); portE.setText(c.port.toString()); userE.setText(c.user); passE.setText(c.password)
            }.show()
    }

    override fun onPathBarClicked(pane: FilePaneView) = onPathBarClickedHandler(pane)

    // ---------- Generic progress dialog + back handling ----------

    private inner class ProgressTaskDialog(context: android.content.Context, title: String, private val onStart: (ProgressTaskDialog) -> Unit) {
        @Volatile var cancelled = false
        private val bar: ProgressBar
        private val label: TextView
        private val dialog: AlertDialog
        private var lastUpdate = 0L

        init {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(context, 24f), Ui.dp(context, 20f), Ui.dp(context, 24f), Ui.dp(context, 10f))
            }
            label = Ui.text(context, "准备中...", 13f, Ui.TEXT_PRIMARY)
            label.setLineSpacing(0f, 1.25f)
            bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                setPadding(0, Ui.dp(context, 10f), 0, Ui.dp(context, 8f))
            }
            box.addView(label)
            box.addView(bar)
            dialog = AlertDialog.Builder(context).setTitle(title).setView(box).setCancelable(false)
                .setNegativeButton("取消") { _, _ -> cancelled = true }
                .create()
            dialog.setOnShowListener {
                try { onStart(this) } catch (t: Throwable) {
                    cancelled = true
                    CrashHandler.recordBreadcrumb("后台任务启动异常: ${t.message}")
                    dismissSafe()
                    toast("任务启动失败: ${t.message}")
                }
            }
        }

        fun show() {
            if (isFinishing || isDestroyed) return
            try { dialog.show() } catch (e: Throwable) {
                toast("无法显示进度窗口: ${e.message}")
            }
        }

        fun update(currentFile: String, doneBytes: Long, totalBytes: Long, doneItems: Int, totalItems: Int) {
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 120) return
            lastUpdate = now
            mainHandler.post {
                if (isFinishing || isDestroyed || !dialog.isShowing) return@post
                if (totalBytes > 0) bar.progress = ((doneBytes.toDouble() / totalBytes) * 1000).toInt().coerceIn(0, 1000)
                val pct = if (totalBytes > 0) " (${doneBytes * 100 / totalBytes}%)" else ""
                label.text = "正在处理：$currentFile\n进度：${FormatUtils.formatSize(doneBytes)} / ${if (totalBytes > 0) FormatUtils.formatSize(totalBytes) else "计算中"}$pct"
            }
        }

        fun dismissSafe() {
            try { if (dialog.isShowing) dialog.dismiss() } catch (_: Exception) {}
        }
    }

    private fun paddedContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 20f), Ui.dp(this@MainActivity, 12f), Ui.dp(this@MainActivity, 20f), 0)
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    override fun onBackPressed() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) { closeDrawer(); return }
        if (activePane.selectionMode) { activePane.exitSelection(); return }
        if (activePane.goBack()) return
        if (Prefs.dualPane && activePane === paneRight) {
            onPaneFocused(paneLeft); return
        }
        moveTaskToBack(true)
    }
}
