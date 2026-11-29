package com.xavi.mitv

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load

/** Lista o rejilla navegable con el mando (D-pad), con imagen opcional. */
class ItemAdapter<T>(
    @LayoutRes private val layout: Int,
    private val label: (T) -> String,
    private val image: ((T) -> String?)? = null,
    private val onFocus: (T) -> Unit = {},
    private val onClick: (T, Int) -> Unit,
    private val onLongClick: ((T, Int) -> Unit)? = null,
    private val zoom: Boolean = false,
) : RecyclerView.Adapter<ItemAdapter.VH>() {

    var items: List<T> = emptyList()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.text)
        val img: ImageView? = view.findViewById(R.id.image)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(layout, parent, false))

    override fun getItemCount(): Int = items.size

    // El tipo de vista es el layout: así las filas pueden compartir el pool sin mezclar tarjetas
    override fun getItemViewType(position: Int): Int = layout

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.text.text = label(item)

        holder.img?.let { iv ->
            val url = image?.invoke(item)
            if (url.isNullOrBlank()) {
                iv.dispose()
                iv.setImageResource(R.drawable.ic_placeholder)
            } else {
                iv.load(url) {
                    crossfade(false)
                    placeholder(R.drawable.ic_placeholder)
                    error(R.drawable.ic_placeholder)
                }
            }
        }

        val v = holder.itemView
        v.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onClick(items[p], p)
        }
        if (onLongClick != null) {
            v.setOnLongClickListener {
                val p = holder.bindingAdapterPosition
                if (p != RecyclerView.NO_POSITION) onLongClick.invoke(items[p], p)
                true
            }
        } else {
            v.setOnLongClickListener(null)
            v.isLongClickable = false
        }
        v.setOnFocusChangeListener { _, hasFocus ->
            val p = holder.bindingAdapterPosition
            if (zoom) {
                val scale = if (hasFocus) 1.1f else 1f
                v.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
                v.elevation = if (hasFocus) 8f else 0f
            }
            if (hasFocus && p != RecyclerView.NO_POSITION) onFocus(items[p])
        }
    }
}
