package com.bifiler.files.viewer

import android.annotation.SuppressLint
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.bifiler.files.R
import com.bifiler.files.ui.Ui
import java.io.File

@SuppressLint("SetTextI18n")
class SqliteViewerActivity : AppCompatActivity() {
    private var db: SQLiteDatabase? = null
    private var tables: List<String> = emptyList()
    private var currentTable: String = ""
    private var offset = 0
    private val pageSize = 80
    private lateinit var infoText: TextView
    private lateinit var tableContainer: TableLayout
    private lateinit var spinner: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("extra_path") ?: run { finish(); return }
        val file = File(path)
        if (!file.exists()) { finish(); return }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG_DARK) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Ui.BG_HEADER) }
        bar.addView(Ui.iconBtn(this, R.drawable.ic_back, Ui.TEXT_PRIMARY, "返回") { finish() }, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
        bar.addView(Ui.text(this, "SQLite: ${file.name}", 14.5f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar)

        val selectorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.BG_PANEL)
            setPadding(Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 6f), Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 6f))
        }
        spinner = Spinner(this)
        selectorRow.addView(spinner, LinearLayout.LayoutParams(0, Ui.dp(this, 42f), 1f))
        infoText = Ui.text(this, "", 12f, Ui.TEXT_SECONDARY).apply { setPadding(Ui.dp(this@SqliteViewerActivity, 8f), 0, 0, 0) }
        selectorRow.addView(infoText)
        root.addView(selectorRow)

        val hScroll = HorizontalScrollView(this).apply { isFillViewport = false }
        val vScroll = ScrollView(this)
        tableContainer = TableLayout(this).apply { setPadding(Ui.dp(this@SqliteViewerActivity, 6f), Ui.dp(this@SqliteViewerActivity, 6f), Ui.dp(this@SqliteViewerActivity, 6f), Ui.dp(this@SqliteViewerActivity, 6f)) }
        vScroll.addView(tableContainer)
        hScroll.addView(vScroll)
        root.addView(hScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BG_PANEL)
            setPadding(Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 8f))
        }
        controls.addView(Ui.textBtn(this, "上一页") {
            offset = (offset - pageSize).coerceAtLeast(0)
            loadPage()
        }, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply { rightMargin = Ui.dp(this@SqliteViewerActivity, 6f) })
        controls.addView(Ui.textBtn(this, "下一页") {
            offset += pageSize
            loadPage()
        }, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f).apply { leftMargin = Ui.dp(this@SqliteViewerActivity, 6f) })
        root.addView(controls)
        setContentView(root)

        try {
            val database = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)
            db = database
            val tList = ArrayList<String>()
            database.rawQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name", null).use { c ->
                while (c.moveToNext()) tList.add(c.getString(0))
            }
            tables = tList
            if (tables.isEmpty()) {
                infoText.text = "数据库内没有表"
            } else {
                val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, tables).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                spinner.adapter = adapter
                spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                        val t = tables.getOrNull(position) ?: return
                        if (t != currentTable) {
                            currentTable = t
                            offset = 0
                            loadPage()
                        }
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                }
            }
        } catch (e: Exception) {
            infoText.text = "无法打开数据库: ${e.message}"
        }
    }

    override fun onDestroy() {
        try { db?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun loadPage() {
        val database = db ?: return
        tableContainer.removeAllViews()
        try {
            val countCursor = database.rawQuery("SELECT COUNT(*) FROM \"$currentTable\"", null)
            var total = 0L
            if (countCursor.moveToFirst()) total = countCursor.getLong(0)
            countCursor.close()
            infoText.text = "${total} 行"
            database.rawQuery("SELECT * FROM \"$currentTable\" LIMIT $pageSize OFFSET $offset", null).use { cursor ->
                val colNames = cursor.columnNames
                // Header row
                val header = TableRow(this)
                header.addView(cell("#", isHeader = true))
                for (name in colNames) header.addView(cell(name, isHeader = true))
                tableContainer.addView(header)
                var rowNum = offset + 1
                while (cursor.moveToNext()) {
                    val row = TableRow(this)
                    row.addView(cell((rowNum++).toString(), isRowNum = true))
                    for (i in colNames.indices) {
                        val value = when (cursor.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> "NULL"
                            android.database.Cursor.FIELD_TYPE_BLOB -> "<BLOB ${cursor.getBlob(i).size}B>"
                            else -> cursor.getString(i) ?: ""
                        }
                        row.addView(cell(value))
                    }
                    tableContainer.addView(row)
                }
            }
        } catch (e: Exception) {
            infoText.text = "查询失败: ${e.message}"
        }
    }

    private fun cell(text: String, isHeader: Boolean = false, isRowNum: Boolean = false): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(when {
                isHeader -> Ui.ACCENT_LEFT
                text == "NULL" -> Color.parseColor("#78909C")
                else -> Ui.TEXT_PRIMARY
            })
            maxLines = 4
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 8f), Ui.dp(this@SqliteViewerActivity, 8f))
            minWidth = Ui.dp(this@SqliteViewerActivity, if (isRowNum) 48f else 120f)
            background = Ui.roundedBg(if (isHeader) Ui.BG_HEADER else if (isRowNum) Ui.BG_PANEL else Ui.BG_DARK, 2f, context, Ui.BG_DIVIDER, 1f)
            val params = TableRow.LayoutParams(TableRow.LayoutParams.WRAP_CONTENT, TableRow.LayoutParams.WRAP_CONTENT)
            params.setMargins(2, 2, 2, 2)
            layoutParams = params
        }
    }
}
