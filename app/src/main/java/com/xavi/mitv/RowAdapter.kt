package com.xavi.mitv

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Lista sencilla navegable con el mando (D-pad). */
class RowAdapter<T>(
    private val label: (T) -> String,
    private val onFocus: (T) -> Unit = {},
    private val onClick: (T, Int) -> Unit,
    private val onLongClick: (T, Int) -> Unit = { _, _ -> },
) : RecyclerView.Adapter<RowAdapter.VH>() {

    var items: List<T> = emptyList()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class VH(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_row, parent, false) as TextView)

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.text.text = label(items[position])
        holder.text.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onClick(items[p], p)
        }
        holder.text.setOnLongClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onLongClick(items[p], p)
            true
        }
        holder.text.setOnFocusChangeListener { _, hasFocus ->
            val p = holder.bindingAdapterPosition
            if (hasFocus && p != RecyclerView.NO_POSITION) onFocus(items[p])
        }
    }
}
