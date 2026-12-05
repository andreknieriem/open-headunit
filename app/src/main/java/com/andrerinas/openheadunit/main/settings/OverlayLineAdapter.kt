package com.andrerinas.openheadunit.main.settings

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.view.PerformanceOverlayField
import com.andrerinas.openheadunit.view.PerformanceOverlayPolicy

data class OverlayLine(val field: PerformanceOverlayField, val nameResId: Int, val summaryResId: Int?)

/** One row per overlay line, in print order, with a toggle, a drag handle and up and down buttons. */
class OverlayLineAdapter(
    private var order: List<PerformanceOverlayField>,
    private val lines: Map<PerformanceOverlayField, OverlayLine>,
    private val isOn: (PerformanceOverlayField) -> Boolean,
    private val onToggle: (PerformanceOverlayField, Boolean) -> Unit,
    private val onOrderChanged: (List<PerformanceOverlayField>) -> Unit
) : RecyclerView.Adapter<OverlayLineAdapter.ViewHolder>() {

    // A field with no line row is skipped, not looked up, and keeps its slot in [order].
    private var rows = PerformanceOverlayPolicy.rowsWithLine(order, lines.keys)

    var itemTouchHelper: ItemTouchHelper? = null

    /** False while the overlay is off: the rows stay visible but cannot be changed. */
    var rowsEnabled = true
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val dragHandle: ImageView = view.findViewById(R.id.drag_handle)
        val priorityNumber: TextView = view.findViewById(R.id.priority_number)
        val name: TextView = view.findViewById(R.id.method_name)
        val description: TextView = view.findViewById(R.id.method_description)
        val btnMoveUp: ImageButton = view.findViewById(R.id.btn_move_up)
        val btnMoveDown: ImageButton = view.findViewById(R.id.btn_move_down)
        val toggle: Switch = view.findViewById(R.id.method_toggle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_auto_connect, parent, false))

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val field = rows[position]
        val line = lines.getValue(field)

        holder.priorityNumber.visibility = View.GONE
        holder.name.setText(line.nameResId)
        if (line.summaryResId == null) {
            holder.description.visibility = View.GONE
        } else {
            holder.description.visibility = View.VISIBLE
            holder.description.setText(line.summaryResId)
        }

        holder.btnMoveUp.visibility = if (position == 0) View.INVISIBLE else View.VISIBLE
        holder.btnMoveDown.visibility = if (position == rows.size - 1) View.INVISIBLE else View.VISIBLE
        holder.btnMoveUp.isEnabled = rowsEnabled
        holder.btnMoveDown.isEnabled = rowsEnabled
        holder.toggle.isEnabled = rowsEnabled

        holder.toggle.setOnCheckedChangeListener(null)
        holder.toggle.isChecked = isOn(field)
        holder.toggle.setOnCheckedChangeListener { _, isChecked -> onToggle(field, isChecked) }

        holder.btnMoveUp.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos > 0) swapItems(pos, pos - 1)
        }
        holder.btnMoveDown.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos in 0 until rows.size - 1) swapItems(pos, pos + 1)
        }
        holder.dragHandle.setOnTouchListener { _, event ->
            if (rowsEnabled && event.actionMasked == MotionEvent.ACTION_DOWN) {
                itemTouchHelper?.startDrag(holder)
            }
            false
        }

        val bgRes = when {
            rows.size == 1 -> R.drawable.bg_setting_single
            position == 0 -> R.drawable.bg_setting_top
            position == rows.size - 1 -> R.drawable.bg_setting_bottom
            else -> R.drawable.bg_setting_middle
        }
        holder.itemView.setBackgroundResource(bgRes)
    }

    override fun getItemCount() = rows.size

    fun swapItems(from: Int, to: Int) {
        if (!rowsEnabled) return
        val next = PerformanceOverlayPolicy.movedAmong(order, lines.keys, from, to)
        if (next == order) return
        order = next
        rows = PerformanceOverlayPolicy.rowsWithLine(order, lines.keys)
        notifyItemMoved(from, to)
        notifyItemChanged(from)
        notifyItemChanged(to)
        onOrderChanged(order)
    }
}

class OverlayLineTouchCallback(
    private val adapter: OverlayLineAdapter
) : ItemTouchHelper.Callback() {

    override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
        makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)

    // The ConcatAdapter also holds the settings rows above the lines, which a line must not pass.
    override fun canDropOver(
        recyclerView: RecyclerView,
        current: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean = target.bindingAdapter === adapter

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean {
        if (target.bindingAdapter !== adapter) return false
        adapter.swapItems(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
        // No swipe
    }

    override fun isLongPressDragEnabled() = false
}
