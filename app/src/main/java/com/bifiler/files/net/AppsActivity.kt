package com.bifiler.files.net

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bifiler.files.R
import com.bifiler.files.ui.Ui
import com.bifiler.files.util.FormatUtils
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors

class AppsActivity : AppCompatActivity() {
    private data class AppLite(
        val label: String,
        val packageName: String,
        val sourceDir: String,
        val apkSize: Long,
        val versionName: String,
        val isSystem: Boolean
    )

    private val executor = Executors.newSingleThreadExecutor()
    private var allApps: List<AppLite> = emptyList()
    private val icons = HashMap<String, Drawable?>()
    private lateinit var countText: TextView
    private lateinit var searchInput: EditText
    private lateinit var simpleAdapter: AppsAdapter

    private inner class AppsAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var shown: List<AppLite> = emptyList()
        fun submit(list: List<AppLite>) { shown = list; notifyDataSetChanged() }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(ctx, 10f), Ui.dp(ctx, 10f), Ui.dp(ctx, 6f), Ui.dp(ctx, 10f))
                background = Ui.rippleBg(Ui.BG_DARK, 0f, ctx)
            }
            row.addView(ImageView(ctx), LinearLayout.LayoutParams(Ui.dp(ctx, 42f), Ui.dp(ctx, 42f)))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 12f), 0, 0, 0) }
            col.addView(TextView(ctx).apply { tag = "title"; textSize = 14f; setTextColor(Ui.TEXT_PRIMARY); maxLines = 1 })
            col.addView(TextView(ctx).apply { tag = "sub"; textSize = 11.5f; setTextColor(Ui.TEXT_SECONDARY); maxLines = 1 })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val moreBtn = Ui.iconBtn(ctx, R.drawable.ic_more, Ui.TEXT_SECONDARY, "更多")
            row.addView(moreBtn, LinearLayout.LayoutParams(Ui.dp(ctx, 40f), Ui.dp(ctx, 40f)))
            row.tag = moreBtn
            return object : RecyclerView.ViewHolder(row) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = shown[position]
            val row = holder.itemView as LinearLayout
            val moreBtn = row.tag as View
            val iconView = row.getChildAt(0) as ImageView
            if (icons.containsKey(item.packageName)) iconView.setImageDrawable(icons[item.packageName])
            else {
                iconView.setImageDrawable(Ui.tintDrawable(holder.itemView.context, R.drawable.ic_apk, Ui.ACCENT_LEFT))
                iconView.tag = item.packageName
                val pkg = item.packageName
                executor.execute {
                    val d = try { packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }
                    icons[pkg] = d
                    runOnUiThread {
                        if (!isFinishing && iconView.tag == pkg) iconView.setImageDrawable(d)
                    }
                }
            }
            row.findViewWithTag<TextView>("title").text = item.label + (if (item.isSystem) "  [系统]" else "")
            row.findViewWithTag<TextView>("sub").text = "${item.packageName} · ${FormatUtils.formatSize(item.apkSize)} · v${item.versionName}"
            row.setOnClickListener { showAppMenu(item, row) }
            moreBtn.setOnClickListener { showAppMenu(item, moreBtn) }
        }

        override fun getItemCount() = shown.size
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG_DARK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Ui.BG_HEADER) }
        bar.addView(Ui.iconBtn(this, R.drawable.ic_back, Ui.TEXT_PRIMARY, "返回") { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
        bar.addView(Ui.text(this, "应用管理", 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar)

        searchInput = EditText(this).apply {
            hint = "搜索应用名称或包名..."
            setHintTextColor(Ui.TEXT_SECONDARY)
            setTextColor(Ui.TEXT_PRIMARY)
            background = Ui.roundedBg(Ui.BG_PANEL, 10f, context)
            setPadding(Ui.dp(this@AppsActivity, 14f), 0, Ui.dp(this@AppsActivity, 14f), 0)
        }
        root.addView(searchInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44f)).apply {
            setMargins(Ui.dp(this@AppsActivity, 10f), Ui.dp(this@AppsActivity, 10f), Ui.dp(this@AppsActivity, 10f), Ui.dp(this@AppsActivity, 4f))
        })
        countText = Ui.text(this, "正在加载已安装应用...", 12f, Ui.TEXT_SECONDARY).apply {
            setPadding(Ui.dp(this@AppsActivity, 14f), Ui.dp(this@AppsActivity, 4f), 0, Ui.dp(this@AppsActivity, 6f))
        }
        root.addView(countText)

        val recycler = RecyclerView(this).apply { layoutManager = LinearLayoutManager(this@AppsActivity) }
        root.addView(recycler, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        simpleAdapter = AppsAdapter()
        recycler.adapter = simpleAdapter

        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = applyFilter()
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        loadApps()
    }

    private fun loadApps() {
        Thread {
            try {
                val pm = packageManager
                val list = pm.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull { ai ->
                    try {
                        val label = try { pm.getApplicationLabel(ai).toString() } catch (_: Throwable) { ai.packageName }
                        val src = ai.sourceDir ?: ""
                        val pkgInfo = try { pm.getPackageInfo(ai.packageName, 0) } catch (_: Throwable) { null }
                        AppLite(
                            label = label,
                            packageName = ai.packageName,
                            sourceDir = src,
                            apkSize = try { if (src.isNotEmpty()) File(src).length() else 0L } catch (_: Throwable) { 0L },
                            versionName = pkgInfo?.versionName ?: "",
                            isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        )
                    } catch (_: Throwable) { null }
                }.sortedBy { it.label.lowercase() }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    allApps = list
                    applyFilter()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    if (!isFinishing) countText.text = "读取应用列表失败: ${e.message}"
                }
            }
        }.start()
    }

    private fun applyFilter() {
        val q = searchInput.text.toString().trim().lowercase()
        val filtered = if (q.isEmpty()) allApps else allApps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        simpleAdapter.submit(filtered)
        countText.text = "共 ${filtered.size} 个可启动应用（点击应用查看操作）"
    }

    private fun showAppMenu(app: AppLite, anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add("打开应用")
        popup.menu.add("提取 APK 安装包")
        popup.menu.add("卸载应用")
        popup.menu.add("应用信息详情")
        popup.setOnMenuItemClickListener { item ->
            try {
                when (item.title) {
                    "打开应用" -> {
                        val intent = packageManager.getLaunchIntentForPackage(app.packageName)
                        if (intent != null) startActivity(intent) else android.widget.Toast.makeText(this, "该应用没有可启动的界面", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    "提取 APK 安装包" -> extractApk(app)
                    "卸载应用" -> {
                        AlertDialog.Builder(this).setTitle("卸载应用").setMessage("确定卸载 ${app.label} 吗？")
                            .setPositiveButton("卸载") { _, _ ->
                                try { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))) } catch (e: Throwable) {
                                    android.widget.Toast.makeText(this, "无法启动卸载: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }.setNegativeButton("取消", null).show()
                    }
                    "应用信息详情" -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
                }
            } catch (e: Throwable) {
                android.widget.Toast.makeText(this, "操作失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
            true
        }
        popup.show()
    }

    private fun extractApk(app: AppLite) {
        Thread {
            try {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BifilerApps")
                dir.mkdirs()
                val safeLabel = app.label.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val out = File(dir, "$safeLabel-${app.versionName}.apk")
                FileInputStream(File(app.sourceDir)).use { input -> FileOutputStream(out).use { output -> input.copyTo(output) } }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    try {
                        AlertDialog.Builder(this).setTitle("提取成功")
                            .setMessage("已保存到：\n${out.absolutePath}\n大小：${FormatUtils.formatSize(out.length())}")
                            .setPositiveButton("好的", null).show()
                    } catch (_: Throwable) {}
                }
            } catch (e: Throwable) {
                runOnUiThread { if (!isFinishing) android.widget.Toast.makeText(this, "提取失败: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
            }
        }.start()
    }
}
