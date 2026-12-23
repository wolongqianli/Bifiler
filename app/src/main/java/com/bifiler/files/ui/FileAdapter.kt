package com.bifiler.files.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bifiler.files.R
import com.bifiler.files.model.FileItem
import com.bifiler.files.util.FormatUtils

class FileAdapter(
    private val context: android.content.Context,
    private val onItemClick: (FileItem) -> Unit,
    private val onItemLongClick: (FileItem) -> Boolean,
    private val onItemMore: (FileItem) -> Unit
) : RecyclerView.Adapter<FileAdapter.VH>() {

    var items: List<FileItem> = emptyList()
    var selected: Set<String> = emptySet()
    var selectionMode: Boolean = false
    var gridMode: Boolean = false
    var accentColor: Int = Ui.ACCENT_LEFT

    class VH(val root: LinearLayout) : RecyclerView.ViewHolder(root) {
        lateinit var icon: ImageView
        lateinit var name: TextView
        lateinit var detail: TextView
        lateinit var check: TextView
        lateinit var more: ImageView
        var boundItem: FileItem? = null
    }

    override fun getItemViewType(position: Int): Int = if (gridMode) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val root = LinearLayout(ctx).apply {
            orientation = if (viewType == 1) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (viewType == 1) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val vh = VH(root)

        vh.icon = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER }
        vh.name = Ui.text(ctx, "", if (viewType == 1) 12.5f else 14.5f, Ui.TEXT_PRIMARY)
        vh.detail = Ui.text(ctx, "", 11.5f, Ui.TEXT_SECONDARY)
        vh.check = Ui.text(ctx, "", 16f, accentColor).apply { gravity = Gravity.CENTER }
        vh.more = Ui.iconBtn(ctx, R.drawable.ic_more, Ui.TEXT_SECONDARY, "更多") {
            vh.boundItem?.let { onItemMore(it) }
        }

        if (viewType == 1) {
            vh.root.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            vh.icon.layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 44f), Ui.dp(ctx, 44f)).apply { topMargin = Ui.dp(ctx, 10f) }
            vh.name.apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = Ui.dp(ctx, 6f); leftMargin = Ui.dp(ctx, 4f); rightMargin = Ui.dp(ctx, 4f)
                }
            }
            vh.detail.gravity = Gravity.CENTER
            vh.detail.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(ctx, 2f); bottomMargin = Ui.dp(ctx, 6f)
            }
            vh.check.layoutParams = LinearLayout.LayoutParams(0, 0)
            vh.more.visibility = View.GONE
            root.addView(vh.check)
            root.addView(vh.icon)
            root.addView(vh.name)
            root.addView(vh.detail)
        } else {
            vh.icon.layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 40f), Ui.dp(ctx, 40f)).apply {
                leftMargin = Ui.dp(ctx, 6f); rightMargin = Ui.dp(ctx, 10f)
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            vh.name.maxLines = 1
            vh.name.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            vh.detail.maxLines = 1
            vh.detail.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(ctx, 3f) }
            vh.check.layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 30f), Ui.dp(ctx, 30f))
            vh.more.layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 40f), Ui.dp(ctx, 40f))
            textCol.addView(vh.name)
            textCol.addView(vh.detail)
            root.addView(vh.icon)
            root.addView(textCol)
            root.addView(vh.check)
            root.addView(vh.more)
        }

        root.setOnClickListener { vh.boundItem?.let { onItemClick(it) } }
        root.setOnLongClickListener { vh.boundItem?.let { onItemLongClick(it) } ?: false }
        return vh
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.boundItem = item
        val ctx = holder.root.context
        val kind = FormatUtils.kindOf(item.name, item.isDir)
        holder.icon.setImageDrawable(Ui.tintDrawable(ctx, Ui.iconResForItem(item), Ui.colorForItem(item)))
        holder.name.text = item.name
        val date = FormatUtils.formatDate(item.modified)
        holder.detail.text = if (item.isDir) {
            when {
                item.childCount >= 0 -> "${item.childCount} 项"
                else -> item.locator
            }
        } else "$date  ·  ${FormatUtils.formatSize(item.size)}"

        val isSelected = selected.contains(item.locator)
        val bg = when {
            isSelected -> Ui.roundedBg(Ui.BG_SELECTED, 8f, ctx, accentColor, 1.5f)
            else -> Ui.rippleBg(Color.TRANSPARENT, 8f, ctx)
        }
        holder.root.background = bg
        if (holder.itemViewType == 1) {
            holder.root.setPadding(Ui.dp(ctx, 4f), Ui.dp(ctx, 4f), Ui.dp(ctx, 4f), Ui.dp(ctx, 4f))
        } else {
            holder.root.setPadding(Ui.dp(ctx, 4f), Ui.dp(ctx, 8f), Ui.dp(ctx, 2f), Ui.dp(ctx, 8f))
        }
        holder.check.text = when {
            isSelected -> "●"
            selectionMode -> "○"
            else -> ""
        }
        holder.check.setTextColor(if (isSelected) accentColor else Ui.TEXT_SECONDARY)
        holder.more.visibility = if (selectionMode || holder.itemViewType == 1) View.GONE else View.VISIBLE
    }

    override fun getItemCount(): Int = items.size

    @SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<FileItem>, selectedSet: Set<String>, inSelection: Boolean, grid: Boolean, accent: Int) {
        items = list
        selected = selectedSet
        selectionMode = inSelection
        gridMode = grid
        accentColor = accent
        notifyDataSetChanged()
    }
}
