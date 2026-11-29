package com.xavi.mitv

import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Una categoría completa en cuadrícula, con la lista de categorías a la izquierda. */
class CategoryActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var mode: Mode
    private lateinit var catsRv: RecyclerView
    private lateinit var gridRv: RecyclerView
    private lateinit var header: TextView
    private lateinit var catAdapter: ItemAdapter<Category>
    private lateinit var liveAdapter: ItemAdapter<Channel>
    private lateinit var vodAdapter: ItemAdapter<Vod>
    private lateinit var seriesAdapter: ItemAdapter<Series>
    private var currentCat: String? = null
    private var currentCatName = ""
    private var favs: Set<Int> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        mode = runCatching { Mode.valueOf(intent.getStringExtra("mode") ?: "") }.getOrNull() ?: run { finish(); return }
        if (mode !in Store.loaded) { finish(); return }
        setContentView(R.layout.activity_category)
        favs = Prefs.favorites(this)

        catsRv = findViewById(R.id.categories)
        gridRv = findViewById(R.id.grid)
        header = findViewById(R.id.header)
        findViewById<TextView>(R.id.search_btn).setOnClickListener {
            startActivity(
                android.content.Intent(this, SearchActivity::class.java)
                    .putExtra("mode", mode.name)
                    .putExtra("cat", currentCat)
                    .putExtra("catName", currentCatName)
            )
        }

        catAdapter = ItemAdapter(
            R.layout.item_row,
            label = { it.name },
            onFocus = { show(it) },
            onClick = { c, _ -> show(c); focusGrid() },
        )
        liveAdapter = ItemAdapter(
            R.layout.card_live,
            label = { (if (it.id in favs) "★ " else "") + "${it.num}  ${it.name}" },
            image = { it.icon },
            zoom = true,
            onClick = { _, pos -> Nav.playLive(this, liveAdapter.items, pos) },
            onLongClick = { ch, pos ->
                val added = Prefs.toggleFavorite(this, ch.id)
                favs = Prefs.favorites(this)
                Toast.makeText(
                    this,
                    if (added) getString(R.string.fav_added, ch.name) else getString(R.string.fav_removed, ch.name),
                    Toast.LENGTH_SHORT,
                ).show()
                liveAdapter.notifyItemChanged(pos)
            },
        )
        vodAdapter = ItemAdapter(
            R.layout.card_poster, label = { it.name }, image = { it.icon }, zoom = true,
            onClick = { v, _ -> Nav.playVod(this, creds, v) },
        )
        seriesAdapter = ItemAdapter(
            R.layout.card_poster, label = { it.name }, image = { it.cover }, zoom = true,
            onClick = { s, _ -> Nav.openSeries(this, s) },
        )

        catsRv.layoutManager = LinearLayoutManager(this)
        catsRv.adapter = catAdapter
        gridRv.layoutManager = GridLayoutManager(this, if (mode == Mode.LIVE) 3 else 5)
        gridRv.adapter = when (mode) {
            Mode.LIVE -> liveAdapter
            Mode.VOD -> vodAdapter
            Mode.SERIES -> seriesAdapter
        }

        val cats = categoriesFor(mode)
        catAdapter.items = cats
        val start = cats.indexOfFirst { it.id == intent.getStringExtra("cat") }.coerceAtLeast(0)
        if (cats.isNotEmpty()) show(cats[start])
        catsRv.scrollToPosition(start)
        focusGrid()
    }

    override fun onResume() {
        super.onResume()
        if (::liveAdapter.isInitialized && mode == Mode.LIVE) {
            favs = Prefs.favorites(this)
            liveAdapter.notifyItemRangeChanged(0, liveAdapter.itemCount)
        }
    }

    private fun show(c: Category) {
        if (c.id == currentCat) return
        currentCat = c.id
        currentCatName = c.name
        val n = when (mode) {
            Mode.LIVE -> {
                liveAdapter.items = if (c.id == ALL) Store.channels else Store.channels.filter { it.categoryId == c.id }
                liveAdapter.itemCount
            }
            Mode.VOD -> {
                vodAdapter.items = if (c.id == ALL) Store.vod else Store.vod.filter { it.categoryId == c.id }
                vodAdapter.itemCount
            }
            Mode.SERIES -> {
                seriesAdapter.items = if (c.id == ALL) Store.series else Store.series.filter { it.categoryId == c.id }
                seriesAdapter.itemCount
            }
        }
        header.text = getString(R.string.header, c.name, n)
        gridRv.scrollToPosition(0)
    }

    private fun focusGrid(attempt: Int = 0) {
        gridRv.post {
            val v = gridRv.findViewHolderForAdapterPosition(0)?.itemView
            if (v != null) v.requestFocus() else if (attempt < 5) focusGrid(attempt + 1)
        }
    }

    companion object {
        const val ALL = "__all"

        /** Categorías con contenido, en el orden del proveedor. */
        fun categoriesFor(mode: Mode): List<Category> {
            val (cats, used) = when (mode) {
                Mode.LIVE -> Store.liveCats to Store.channels.map { it.categoryId }.toHashSet()
                Mode.VOD -> Store.vodCats to Store.vod.map { it.categoryId }.toHashSet()
                Mode.SERIES -> Store.seriesCats to Store.series.map { it.categoryId }.toHashSet()
            }
            return listOf(Category(ALL, "Todo")) + cats.filter { it.id in used }
        }

        fun countFor(mode: Mode, catId: String): Int = when (mode) {
            Mode.LIVE -> if (catId == ALL) Store.channels.size else Store.channels.count { it.categoryId == catId }
            Mode.VOD -> if (catId == ALL) Store.vod.size else Store.vod.count { it.categoryId == catId }
            Mode.SERIES -> if (catId == ALL) Store.series.size else Store.series.count { it.categoryId == catId }
        }
    }
}
