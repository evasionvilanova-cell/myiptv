package com.xavi.mitv

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Una fila estilo Netflix: título + tarjetas en horizontal. */
class RowData(val key: String, val title: String, val adapter: ItemAdapter<*>)

class RowsAdapter : RecyclerView.Adapter<RowsAdapter.VH>() {

    private val pool = RecyclerView.RecycledViewPool()

    var rows: MutableList<RowData> = mutableListOf()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class VH(view: android.view.View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.row_title)
        val list: RecyclerView = view.findViewById(R.id.row_list)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_rowgroup, parent, false)
        val vh = VH(v)
        vh.list.layoutManager = LinearLayoutManager(parent.context, LinearLayoutManager.HORIZONTAL, false).apply {
            initialPrefetchItemCount = 6
        }
        vh.list.setRecycledViewPool(pool)
        vh.list.setHasFixedSize(true)
        return vh
    }

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = rows[position]
        holder.title.text = holder.itemView.context.getString(R.string.row_title, row.title, row.adapter.itemCount)
        if (holder.list.adapter !== row.adapter) {
            holder.list.adapter = row.adapter
            holder.list.scrollToPosition(0)
        }
    }
}
