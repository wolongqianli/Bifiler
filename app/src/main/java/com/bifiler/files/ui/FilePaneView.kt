package com.bifiler.files.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.bifiler.files.R
import com.bifiler.files.model.FileItem
import com.bifiler.files.model.Locators
import com.bifiler.files.net.FtpManager
import com.bifiler.files.util.FileOps
import com.bifiler.files.util.FormatUtils
import com.bifiler.files.util.Prefs
import com.bifiler.files.util.RootShell
import java.io.File
import java.util.concurrent.Executors

@SuppressLint("ViewConstructor")
class FilePaneView(
    context: Context,
    val paneIndex: Int,
    private val listener: Listener
) : LinearLayout(context) {

    interface Listener {
        fun onPaneFocused(pane: FilePaneView)
        fun onOpenItem(pane: FilePaneView, item: FileItem)
        fun onSelectionChanged(pane: FilePaneView)
        fun onItemMoreRequested(pane: FilePaneView, item: FileItem, anchor: View)
        fun onPathBarClicked(pane: FilePaneView)
        fun onNavigate(pane: FilePaneView, locator: String)
    }

    private val ioExecutor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())

    val accentColor = if (paneIndex == 0) Ui.ACCENT_LEFT else Ui.ACCENT_RIGHT
    private val topIndicator = View(context)
    private val backBtn: ImageView
    private val upBtn: ImageView
    private val homeBtn: ImageView
    private val pathText: TextView
    private val pathScroll: HorizontalScrollView
    private val favBtn: ImageView
    private val refreshBtn: ImageView
    private val summaryText: TextView
    private val progressBar: ProgressBar
    private val swipeRefresh: SwipeRefreshLayout
    private val recyclerView: RecyclerView
    private val emptyText: TextView
    private val adapter: FileAdapter
    private val layoutManager: LinearLayoutManager = LinearLayoutManager(context)
    private val gridManager: GridLayoutManager = GridLayoutManager(context, 2)

    var locator: String = Locators.local(Environment.getExternalStorageDirectory().absolutePath)
        private set
    private val backStack = ArrayList<String>()
    val selectedLocators: MutableSet<String> = LinkedHashSet()
    var selectionMode: Boolean = false
        private set
    var items: List<FileItem> = emptyList()
        private set
    private var loadGen = 0
    private var isHalfWidth = true

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.BG_DARK)
        setPadding(Ui.dp(context, 3f), 0, Ui.dp(context, 3f), 0)

        topIndicator.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(context, 3f))
        addView(topIndicator)

        // Header bar
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_HEADER)
            setPadding(Ui.dp(context, 2f), Ui.dp(context, 2f), Ui.dp(context, 2f), Ui.dp(context, 2f))
        }
        backBtn = Ui.iconBtn(context, R.drawable.ic_back, Ui.TEXT_SECONDARY, "后退") { goBack() }
        upBtn = Ui.iconBtn(context, R.drawable.ic_up, accentColor, "上一级") { goUp() }
        homeBtn = Ui.iconBtn(context, R.drawable.ic_home, Ui.TEXT_SECONDARY, "主存储") { goHome() }
        backBtn.layoutParams = LayoutParams(Ui.dp(context, 36f), Ui.dp(context, 36f))
        upBtn.layoutParams = LayoutParams(Ui.dp(context, 36f), Ui.dp(context, 36f))
        homeBtn.layoutParams = LayoutParams(Ui.dp(context, 36f), Ui.dp(context, 36f))

        pathText = Ui.text(context, "", 13f, Ui.TEXT_PRIMARY).apply {
            maxLines = 1
            setTextIsSelectable(false)
            setPadding(Ui.dp(context, 6f), Ui.dp(context, 8f), Ui.dp(context, 6f), Ui.dp(context, 8f))
            setOnClickListener { listener.onPathBarClicked(this@FilePaneView) }
        }
        pathScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(pathText)
            setOnClickListener { listener.onPathBarClicked(this@FilePaneView) }
        }
        pathScroll.layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)

        favBtn = Ui.iconBtn(context, R.drawable.ic_star_border, Ui.TEXT_SECONDARY, "收藏当前目录") { toggleFavorite() }
        favBtn.layoutParams = LayoutParams(Ui.dp(context, 36f), Ui.dp(context, 36f))
        refreshBtn = Ui.iconBtn(context, R.drawable.ic_refresh, Ui.TEXT_SECONDARY, "刷新") { reload() }
        refreshBtn.layoutParams = LayoutParams(Ui.dp(context, 36f), Ui.dp(context, 36f))

        header.addView(backBtn)
        header.addView(upBtn)
        header.addView(homeBtn)
        header.addView(pathScroll)
        header.addView(favBtn)
        header.addView(refreshBtn)
        addView(header)

        summaryText = Ui.text(context, "", 11f, Ui.TEXT_SECONDARY).apply {
            setPadding(Ui.dp(context, 10f), Ui.dp(context, 5f), Ui.dp(context, 10f), Ui.dp(context, 5f))
            setBackgroundColor(Ui.BG_PANEL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        addView(summaryText)

        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(context, 2f))
        }
        addView(progressBar)

        val contentFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        swipeRefresh = SwipeRefreshLayout(context).apply {
            setBackgroundColor(Ui.BG_DARK)
            setColorSchemeColors(accentColor)
            setProgressBackgroundColorSchemeColor(Ui.BG_HEADER)
            setOnRefreshListener { reload() }
        }
        recyclerView = RecyclerView(context).apply {
            layoutManager = this@FilePaneView.layoutManager
            setHasFixedSize(false)
            clipToPadding = false
            setPadding(Ui.dp(context, 4f), Ui.dp(context, 4f), Ui.dp(context, 4f), Ui.dp(context, 12f))
        }
        adapter = FileAdapter(
            context,
            onItemClick = { item ->
                listener.onPaneFocused(this)
                handleItemClick(item)
            },
            onItemLongClick = { item ->
                listener.onPaneFocused(this)
                if (!selectionMode) {
                    selectionMode = true
                    selectedLocators.add(item.locator)
                } else {
                    toggleSelect(item)
                }
                refreshSelectionUi()
                listener.onSelectionChanged(this)
                true
            },
            onItemMore = { item ->
                listener.onPaneFocused(this)
                listener.onItemMoreRequested(this, item, recyclerView)
            }
        )
        recyclerView.adapter = adapter
        emptyText = Ui.text(context, "", 13.5f, Ui.TEXT_SECONDARY).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(context, 20f), Ui.dp(context, 20f), Ui.dp(context, 20f), Ui.dp(context, 20f))
            visibility = View.GONE
        }
        swipeRefresh.addView(recyclerView)
        contentFrame.addView(swipeRefresh)
        contentFrame.addView(emptyText, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(contentFrame)

        setOnTouchListener { _, _ ->
            listener.onPaneFocused(this)
            false
        }
        refreshPathAndMeta()
        refreshSelectionUi()
    }

    fun setActive(active: Boolean) {
        topIndicator.setBackgroundColor(if (active) accentColor else Color.parseColor("#2A3342"))
    }

    fun setHalfWidth(half: Boolean) {
        isHalfWidth = half
        gridManager.spanCount = if (half) 2 else 4
        refreshLayoutManager()
    }

    private fun refreshLayoutManager() {
        recyclerView.layoutManager = if (Prefs.gridView) gridManager else layoutManager
    }

    private fun toggleFavorite() {
        val added = Prefs.toggleFavorite(locator)
        android.widget.Toast.makeText(context, if (added) "已加入收藏夹" else "已移出收藏夹", android.widget.Toast.LENGTH_SHORT).show()
        refreshPathAndMeta()
    }

    fun refreshPathAndMeta() {
        pathText.text = when {
            Locators.isLocal(locator) -> Locators.localPath(locator) ?: locator
            Locators.zipParts(locator) != null -> {
                val (zp, ep) = Locators.zipParts(locator)!!
                "ZIP:${java.io.File(zp).name}!/$ep"
            }
            Locators.ftpParts(locator) != null -> {
                val (id, p) = Locators.ftpParts(locator)!!
                val cfg = FtpManager.getConfig(id)
                "FTP:${cfg?.host ?: id}$p"
            }
            else -> locator
        }
        pathText.post {
            try { pathScroll.scrollTo(Int.MAX_VALUE, 0) } catch (_: Throwable) {}
        }
        favBtn.setImageDrawable(Ui.tintDrawable(context, if (Prefs.favorites.contains(locator)) R.drawable.ic_star else R.drawable.ic_star_border, if (Prefs.favorites.contains(locator)) accentColor else Ui.TEXT_SECONDARY))

        summaryText.text = buildSummary()
    }

    private fun buildSummary(): String {
        val countStr = "${items.size} 项" + if (selectionMode && selectedLocators.isNotEmpty()) "  |  已选 ${selectedLocators.size}" else ""
        return try {
            when {
                Locators.isLocal(locator) -> {
                    val path = Locators.localPath(locator) ?: "/"
                    val stat = StatFs(if (File(path).exists()) path else "/")
                    val free = stat.availableBytes
                    val total = stat.totalBytes
                    "$countStr  |  存储可用 ${FormatUtils.formatSize(free)} / ${FormatUtils.formatSize(total)}"
                }
                Locators.zipParts(locator) != null -> "$countStr  |  ZIP 压缩包内浏览"
                Locators.ftpParts(locator) != null -> "$countStr  |  FTP 远程目录"
                else -> countStr
            }
        } catch (_: Exception) {
            countStr
        }
    }

    fun navigateTo(newLocator: String, addToHistory: Boolean = true) {
        listener.onPaneFocused(this)
        clearSelectionInternal()
        if (addToHistory && this.locator != newLocator) {
            backStack.add(this.locator)
            if (backStack.size > 50) backStack.removeAt(0)
        }
        this.locator = newLocator
        refreshPathAndMeta()
        listener.onNavigate(this, newLocator)
        reload()
    }

    fun goBack(): Boolean {
        if (backStack.isNotEmpty()) {
            val prev = backStack.removeAt(backStack.size - 1)
            locator = prev
            clearSelectionInternal()
            refreshPathAndMeta()
            listener.onNavigate(this, prev)
            reload()
            return true
        }
        return false
    }

    fun canGoBack(): Boolean = backStack.isNotEmpty()

    fun goUp(): Boolean {
        val parent = Locators.parentOf(locator)
        return if (parent != null) {
            navigateTo(parent)
            true
        } else {
            // Local root "/" up goes to storage overview handled by listener via path dialog? Just reload
            false
        }
    }

    fun goHome() {
        navigateTo(Locators.local(Environment.getExternalStorageDirectory().absolutePath))
    }

    private fun handleItemClick(item: FileItem) {
        if (selectionMode) {
            toggleSelect(item)
            refreshSelectionUi()
            listener.onSelectionChanged(this)
        } else {
            if (item.isDir) navigateTo(item.locator)
            else listener.onOpenItem(this, item)
        }
    }

    private fun toggleSelect(item: FileItem) {
        if (!selectedLocators.remove(item.locator)) selectedLocators.add(item.locator)
        if (selectionMode && selectedLocators.isEmpty()) selectionMode = false
    }

    fun enterSelection(itemsToSelect: Collection<FileItem>? = null) {
        selectionMode = true
        if (itemsToSelect != null) itemsToSelect.forEach { selectedLocators.add(it.locator) }
        refreshSelectionUi()
        listener.onSelectionChanged(this)
    }

    fun exitSelection() {
        clearSelectionInternal()
        refreshSelectionUi()
        listener.onSelectionChanged(this)
    }

    private fun clearSelectionInternal() {
        selectionMode = false
        selectedLocators.clear()
    }

    private fun refreshSelectionUi() {
        adapter.submit(items, selectedLocators, selectionMode, Prefs.gridView, accentColor)
        summaryText.text = buildSummary()
    }

    fun selectedItems(): List<FileItem> = items.filter { selectedLocators.contains(it.locator) }

    fun selectAll() {
        if (!selectionMode) selectionMode = true
        val allSelected = items.isNotEmpty() && items.all { selectedLocators.contains(it.locator) }
        selectedLocators.clear()
        if (!allSelected) items.forEach { selectedLocators.add(it.locator) }
        if (selectedLocators.isEmpty()) selectionMode = false
        refreshSelectionUi()
        listener.onSelectionChanged(this)
    }

    fun reload() {
        refreshLayoutManager()
        val gen = ++loadGen
        val target = locator
        progressBar.visibility = View.VISIBLE
        emptyText.visibility = View.GONE
        ioExecutor.execute {
            var result: List<FileItem>? = null
            var error: String? = null
            try {
                result = loadItems(target)
                val cmp = buildComparator()
                result = result.sortedWith(cmp)
            } catch (e: Throwable) {
                error = e.message ?: e.toString()
            }
            val finalList = result
            val finalError = error
            mainHandler.post {
                if (gen != loadGen) return@post
                try {
                progressBar.visibility = View.GONE
                swipeRefresh.isRefreshing = false
                if (finalError != null) {
                    items = emptyList()
                    adapter.submit(emptyList(), selectedLocators, selectionMode, Prefs.gridView, accentColor)
                    emptyText.visibility = View.VISIBLE
                    emptyText.text = "无法读取目录\n\n$finalError"
                    summaryText.text = "读取失败"
                } else {
                    items = finalList ?: emptyList()
                    // Keep only still-existing selected items
                    val validLocators = items.mapTo(HashSet()) { it.locator }
                    selectedLocators.retainAll(validLocators)
                    adapter.submit(items, selectedLocators, selectionMode, Prefs.gridView, accentColor)
                    emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                    emptyText.text = if (Prefs.showHidden) "此文件夹为空" else "此文件夹为空（可开启显示隐藏文件）"
                    refreshPathAndMeta()
                }
                } catch (_: Throwable) {}
            }
        }
    }

    private fun loadItems(target: String): List<FileItem> {
        val showHidden = Prefs.showHidden
        if (Locators.isLocal(target)) {
            val path = Locators.localPath(target) ?: "/"
            val dir = File(path)
            if (!dir.exists()) throw Exception("路径不存在: $path")
            if (Prefs.rootMode && path.startsWith("/")) {
                try {
                    return RootShell.listDirectory(path, showHidden)
                } catch (_: Exception) {
                    // Fall back to Java File API
                }
            }
            val files = dir.listFiles() ?: throw SecurityException("无读取权限 ($path)。请授予「所有文件访问权限」或开启 Root 模式。")
            return files.filter { showHidden || !it.name.startsWith(".") }.map { f ->
                FileItem(
                    locator = Locators.local(f.absolutePath),
                    name = f.name,
                    isDir = f.isDirectory,
                    size = if (f.isDirectory) 0L else try { f.length() } catch (_: Exception) { 0L },
                    modified = try { f.lastModified() } catch (_: Exception) { 0L },
                    isHidden = f.name.startsWith("."),
                    readable = f.canRead(),
                    writable = f.canWrite()
                )
            }
        }
        Locators.zipParts(target)?.let { (zipPath, entry) ->
            return FileOps.listZip(zipPath, entry, showHidden)
        }
        Locators.ftpParts(target)?.let { (connId, remotePath) ->
            return FtpManager.list(connId, remotePath, showHidden)
        }
        throw Exception("不支持的地址: $target")
    }

    private fun buildComparator(): Comparator<FileItem> {
        val base: Comparator<FileItem> = when (Prefs.sortBy) {
            1 -> compareBy<FileItem> { it.size }
            2 -> compareBy<FileItem> { it.modified }
            3 -> compareBy<FileItem> { FormatUtils.kindOf(it.name, it.isDir).name }.thenBy { it.name.lowercase() }
            else -> compareBy<FileItem> { it.name.lowercase() }
        }
        val ordered = if (Prefs.sortAsc) base else base.reversed()
        return compareBy<FileItem> { if (it.isDir) 0 else 1 }.then(ordered)
    }
}
