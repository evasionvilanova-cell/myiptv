package com.xavi.mitv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var categoriesRv: RecyclerView
    private lateinit var listRv: RecyclerView
    private lateinit var gridRv: RecyclerView
    private lateinit var header: TextView
    private lateinit var hint: TextView
    private lateinit var loading: TextView

    private lateinit var catAdapter: ItemAdapter<Category>
    private lateinit var liveAdapter: ItemAdapter<Channel>
    private lateinit var vodAdapter: ItemAdapter<Vod>
    private lateinit var seriesAdapter: ItemAdapter<Series>

    private var mode = Mode.LIVE
    private var currentCat: Category? = null
    private var favs: Set<Int> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        favs = Prefs.favorites(this)

        categoriesRv = findViewById(R.id.categories)
        listRv = findViewById(R.id.list)
        gridRv = findViewById(R.id.grid)
        header = findViewById(R.id.header)
        hint = findViewById(R.id.hint)
        loading = findViewById(R.id.loading)

        catAdapter = ItemAdapter(
            R.layout.item_row,
            label = { it.name },
            onFocus = { if (!it.id.startsWith(MODE_PREFIX) && it.id != SETTINGS) showCategory(it) },
            onClick = { cat, _ ->
                when {
                    cat.id == SETTINGS ->
                        startActivity(Intent(this, LoginActivity::class.java).putExtra("edit", true))
                    cat.id.startsWith(MODE_PREFIX) ->
                        switchMode(Mode.valueOf(cat.id.removePrefix(MODE_PREFIX)))
                    else -> {
                        showCategory(cat)
                        focusContent()
                    }
                }
            },
        )

        liveAdapter = ItemAdapter(
            R.layout.item_channel,
            label = { (if (it.id in favs) "★ " else "") + "${it.num}   ${it.name}" },
            image = { it.icon },
            onClick = { _, pos -> playLive(pos) },
            onLongClick = { ch, pos ->
                val added = Prefs.toggleFavorite(this, ch.id)
                favs = Prefs.favorites(this)
                Toast.makeText(
                    this,
                    if (added) getString(R.string.fav_added, ch.name) else getString(R.string.fav_removed, ch.name),
                    Toast.LENGTH_SHORT,
                ).show()
                if (currentCat?.id == FAV) currentCat?.let { showCategory(it, force = true) }
                else liveAdapter.notifyItemChanged(pos)
            },
        )

        vodAdapter = ItemAdapter(
            R.layout.item_poster,
            label = { it.name },
            image = { it.icon },
            onClick = { v, _ ->
                Store.playlist = listOf(PlayItem(v.name, "", url = Xtream.vodUrl(creds, v)))
                startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", 0))
            },
        )

        seriesAdapter = ItemAdapter(
            R.layout.item_poster,
            label = { it.name },
            image = { it.cover },
            onClick = { s, _ ->
                Store.currentSeries = s
                startActivity(Intent(this, SeriesActivity::class.java))
            },
        )

        categoriesRv.layoutManager = LinearLayoutManager(this)
        categoriesRv.adapter = catAdapter
        listRv.layoutManager = LinearLayoutManager(this)
        listRv.adapter = liveAdapter
        gridRv.layoutManager = GridLayoutManager(this, GRID_COLUMNS)
        gridRv.adapter = vodAdapter

        loading.setOnClickListener { loadMode(mode) }
        loadMode(Mode.LIVE)
    }

    override fun onResume() {
        super.onResume()
        if (!::liveAdapter.isInitialized) return
        val newFavs = Prefs.favorites(this)
        if (newFavs != favs) {
            favs = newFavs
            if (mode == Mode.LIVE && currentCat?.id == FAV) currentCat?.let { showCategory(it, force = true) }
            else liveAdapter.notifyItemRangeChanged(0, liveAdapter.itemCount)
        }
    }

    private fun switchMode(m: Mode) {
        if (m == mode && m in Store.loaded) return
        mode = m
        currentCat = null
        loadMode(m)
    }

    private fun loadMode(m: Mode) {
        if (m in Store.loaded) {
            buildCategories()
            return
        }
        loading.visibility = View.VISIBLE
        loading.text = getString(R.string.loading)
        lifecycleScope.launch {
            try {
                when (m) {
                    Mode.LIVE -> {
                        Store.liveCats = Xtream.categories(creds, "get_live_categories")
                        Store.channels = Xtream.channels(creds)
                        Store.liveCatNames.clear()
                        Store.liveCats.forEach { Store.liveCatNames[it.id] = it.name }
                    }
                    Mode.VOD -> {
                        Store.vodCats = Xtream.categories(creds, "get_vod_categories")
                        Store.vod = Xtream.vod(creds)
                    }
                    Mode.SERIES -> {
                        Store.seriesCats = Xtream.categories(creds, "get_series_categories")
                        Store.series = Xtream.series(creds)
                    }
                }
                Store.loaded += m
                if (mode == m) buildCategories()
            } catch (e: Exception) {
                if (mode == m) {
                    loading.text = getString(R.string.load_error, e.message ?: "?")
                    loading.requestFocus()
                }
            }
        }
    }

    private fun modeName(m: Mode) = getString(
        when (m) {
            Mode.LIVE -> R.string.mode_live
            Mode.VOD -> R.string.mode_vod
            Mode.SERIES -> R.string.mode_series
        }
    )

    private fun buildCategories() {
        loading.visibility = View.GONE
        val (cats, used) = when (mode) {
            Mode.LIVE -> Store.liveCats to Store.channels.map { it.categoryId }.toHashSet()
            Mode.VOD -> Store.vodCats to Store.vod.map { it.categoryId }.toHashSet()
            Mode.SERIES -> Store.seriesCats to Store.series.map { it.categoryId }.toHashSet()
        }

        val list = Mode.values().map {
            Category(MODE_PREFIX + it.name, (if (it == mode) "▶  " else "     ") + modeName(it))
        }.toMutableList()
        val favIndex = list.size
        if (mode == Mode.LIVE) list += Category(FAV, getString(R.string.cat_favorites))
        val allIndex = list.size
        list += Category(ALL, getString(R.string.cat_all))
        list += cats.filter { it.id in used }
        list += Category(SETTINGS, getString(R.string.cat_settings))
        catAdapter.items = list

        if (mode == Mode.LIVE) {
            listRv.visibility = View.VISIBLE
            gridRv.visibility = View.GONE
            hint.text = getString(R.string.hint_live)
        } else {
            listRv.visibility = View.GONE
            gridRv.visibility = View.VISIBLE
            gridRv.adapter = if (mode == Mode.VOD) vodAdapter else seriesAdapter
            hint.text = getString(R.string.hint_vod)
        }

        val start = if (mode == Mode.LIVE && favs.isNotEmpty()) favIndex else allIndex
        showCategory(list[start], force = true)
        categoriesRv.scrollToPosition(start)
        categoriesRv.post {
            categoriesRv.findViewHolderForAdapterPosition(start)?.itemView?.requestFocus()
        }
    }

    private fun showCategory(cat: Category, force: Boolean = false) {
        if (!force && cat.id == currentCat?.id) return
        currentCat = cat
        val count = when (mode) {
            Mode.LIVE -> {
                val l = when (cat.id) {
                    FAV -> Store.channels.filter { it.id in favs }
                    ALL -> Store.channels
                    else -> Store.channels.filter { it.categoryId == cat.id }
                }
                liveAdapter.items = l
                listRv.scrollToPosition(0)
                l.size
            }
            Mode.VOD -> {
                val l = if (cat.id == ALL) Store.vod else Store.vod.filter { it.categoryId == cat.id }
                vodAdapter.items = l
                gridRv.scrollToPosition(0)
                l.size
            }
            Mode.SERIES -> {
                val l = if (cat.id == ALL) Store.series else Store.series.filter { it.categoryId == cat.id }
                seriesAdapter.items = l
                gridRv.scrollToPosition(0)
                l.size
            }
        }
        header.text = getString(R.string.header, cat.name, count)
    }

    private fun focusContent() {
        val rv = if (mode == Mode.LIVE) listRv else gridRv
        if ((rv.adapter?.itemCount ?: 0) == 0) return
        rv.scrollToPosition(0)
        rv.post { rv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun playLive(pos: Int) {
        Store.playlist = liveAdapter.items.map {
            PlayItem("${it.num}   ${it.name}", Store.liveCatNames[it.categoryId].orEmpty(), liveChannel = it)
        }
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", pos))
    }

    companion object {
        const val MODE_PREFIX = "__mode_"
        const val FAV = "__fav"
        const val ALL = "__all"
        const val SETTINGS = "__settings"
        const val GRID_COLUMNS = 5
    }
}
