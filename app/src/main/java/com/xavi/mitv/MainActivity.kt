package com.xavi.mitv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.launch

/** Pantalla principal estilo Netflix: pestañas arriba, destacado y filas por categoría. */
class MainActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var rowsRv: RecyclerView
    private lateinit var heroImage: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroSub: TextView
    private lateinit var loading: TextView
    private lateinit var tabs: Map<Mode, TextView>
    private lateinit var tabSettings: TextView
    private lateinit var tabSearch: TextView
    private lateinit var tabRefresh: TextView
    private var progressVersion = -1
    private val rowsAdapter = RowsAdapter()

    private var mode = Mode.LIVE
    private var favs: Set<Int> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        Store.lang = Prefs.catalogLang(this)
        favs = Prefs.favorites(this)

        rowsRv = findViewById(R.id.rows)
        heroImage = findViewById(R.id.hero_image)
        heroTitle = findViewById(R.id.hero_title)
        heroSub = findViewById(R.id.hero_sub)
        loading = findViewById(R.id.loading)
        tabs = mapOf(
            Mode.LIVE to findViewById(R.id.tab_live),
            Mode.VOD to findViewById(R.id.tab_vod),
            Mode.SERIES to findViewById(R.id.tab_series),
        )
        tabSettings = findViewById(R.id.tab_settings)
        tabSearch = findViewById(R.id.tab_search)
        tabSearch.setOnClickListener { startActivity(Intent(this, SearchActivity::class.java)) }
        tabRefresh = findViewById(R.id.tab_refresh)
        tabRefresh.setOnClickListener { refreshCatalog() }

        tabs.forEach { (m, tv) -> tv.setOnClickListener { switchMode(m) } }
        tabSettings.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java).putExtra("edit", true))
        }

        rowsRv.layoutManager = LinearLayoutManager(this)
        rowsRv.adapter = rowsAdapter
        rowsRv.setItemViewCacheSize(4)

        loading.setOnClickListener { loadMode(mode) }

        // "Atrás" desde las filas vuelve a las pestañas; desde las pestañas sale de la app
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val focused = currentFocus
                if (focused != null && (tabs.values.any { it == focused } || focused == tabSettings || focused == tabSearch || focused == tabRefresh)) {
                    finish()
                } else {
                    rowsRv.scrollToPosition(0)
                    tabs[mode]?.requestFocus()
                }
            }
        })

        loadMode(Mode.LIVE)
    }

    /** Vuelve a descargar el catálogo (canales, películas y series nuevas). */
    private fun refreshCatalog() {
        Store.reset()
        Toast.makeText(this, R.string.refreshing, Toast.LENGTH_SHORT).show()
        loadMode(mode)
    }

    override fun onResume() {
        super.onResume()
        if (Repo.isStale()) {
            refreshCatalog()
            return
        }
        // Si se ha cambiado el idioma del catálogo en Ajustes, recarga
        if (::rowsRv.isInitialized && mode !in Store.loaded && loading.visibility != View.VISIBLE) {
            loadMode(mode)
            return
        }
        val newFavs = Prefs.favorites(this)
        if (newFavs != favs) {
            favs = newFavs
            if (mode == Mode.LIVE && Mode.LIVE in Store.loaded) refreshFavRow()
        }
        // Al volver de ver algo, actualiza "Seguir viendo"
        if (progressVersion != Progress.version) {
            val changed = progressVersion >= 0
            progressVersion = Progress.version
            if (changed && mode != Mode.LIVE && mode in Store.loaded) buildRows()
        }
    }

    private fun switchMode(m: Mode) {
        if (m == mode && m in Store.loaded && rowsAdapter.itemCount > 0) {
            focusFirstCard()
            return
        }
        mode = m
        loadMode(m)
    }

    private fun updateTabs() {
        tabs.forEach { (m, tv) -> tv.isSelected = m == mode }
    }

    private fun loadMode(m: Mode) {
        updateTabs()
        if (m in Store.loaded) {
            buildRows()
            return
        }
        rowsAdapter.rows = mutableListOf()
        setHero("", "", null)
        loading.visibility = View.VISIBLE
        loading.text = getString(R.string.loading)
        lifecycleScope.launch {
            try {
                Repo.ensure(creds, m) { n ->
                    if (mode == m) loading.text = getString(
                        R.string.loading_count,
                        getString(
                            when (m) {
                                Mode.LIVE -> R.string.mode_live
                                Mode.VOD -> R.string.mode_vod
                                Mode.SERIES -> R.string.mode_series
                            }
                        ),
                        n,
                    )
                }
                if (mode == m) buildRows()
            } catch (e: Exception) {
                if (mode == m) {
                    loading.text = getString(R.string.load_error, e.message ?: "?")
                    loading.requestFocus()
                }
            }
        }
    }

    // ---------- Filas ----------

    private fun buildRows() {
        loading.visibility = View.GONE
        val rows = mutableListOf<RowData>()
        when (mode) {
            Mode.LIVE -> {
                val fav = Store.channels.filter { it.id in favs }
                if (fav.isNotEmpty()) rows += liveRow(FAV_KEY, getString(R.string.cat_favorites), fav)
                rows += categoriesRow()
                val byCat = Store.channels.groupBy { it.categoryId }
                Store.liveCats.forEach { c -> byCat[c.id]?.let { rows += liveRow(c.id, c.name, it) } }
                val orphans = Store.channels.filter { it.categoryId !in Store.liveCatNames }
                if (orphans.isNotEmpty()) rows += liveRow("__other", getString(R.string.cat_other), orphans)
            }
            Mode.VOD -> {
                val cont = Store.vod
                    .mapNotNull { v -> Progress.get(this, Progress.vodKey(v.id))?.takeIf { it.resumable }?.let { v to it.ts } }
                    .sortedByDescending { it.second }.map { it.first }.take(RECENT)
                if (cont.isNotEmpty()) rows += vodRow(getString(R.string.cat_continue), cont)
                rows += categoriesRow()
                val recent = Store.vod.filter { it.added > 0 }.sortedByDescending { it.added }.take(RECENT)
                if (recent.isNotEmpty()) rows += vodRow(getString(R.string.cat_recent), recent)
                val byCat = Store.vod.groupBy { it.categoryId }
                Store.vodCats.forEach { c -> byCat[c.id]?.let { rows += vodRow(c.name, it) } }
            }
            Mode.SERIES -> {
                val cont = Store.series
                    .mapNotNull { s -> Progress.seriesLast(this, s.id)?.let { s to it.second } }
                    .sortedByDescending { it.second }.map { it.first }.take(RECENT)
                if (cont.isNotEmpty()) rows += seriesRow(getString(R.string.cat_continue), cont)
                rows += categoriesRow()
                val recent = Store.series.filter { it.added > 0 }.sortedByDescending { it.added }.take(RECENT)
                if (recent.isNotEmpty()) rows += seriesRow(getString(R.string.cat_recent), recent)
                val byCat = Store.series.groupBy { it.categoryId }
                Store.seriesCats.forEach { c -> byCat[c.id]?.let { rows += seriesRow(c.name, it) } }
            }
        }
        rowsAdapter.rows = rows
        rowsRv.scrollToPosition(0)

        if (rows.isEmpty()) {
            loading.visibility = View.VISIBLE
            loading.text = getString(R.string.empty_section)
            setHero("", "", null)
            tabs[mode]?.requestFocus()
        } else {
            focusFirstCard()
        }
    }

    /** Fila de categorías: al pulsar una se abre entera en cuadrícula. */
    private fun categoriesRow(): RowData {
        val m = mode
        val adapter = ItemAdapter<Category>(
            R.layout.card_category,
            label = { getString(R.string.category_card, it.name, CategoryActivity.countFor(m, it.id)) },
            zoom = true,
            onFocus = { c -> setHero(c.name, getString(R.string.category_hint), null) },
            onClick = { c, _ -> Nav.openCategory(this, m, c.id) },
        )
        adapter.items = CategoryActivity.categoriesFor(m)
        return RowData("__cats", getString(R.string.row_categories), adapter)
    }

    private fun liveRow(key: String, title: String, list: List<Channel>): RowData {
        lateinit var adapter: ItemAdapter<Channel>
        adapter = ItemAdapter(
            R.layout.card_live,
            label = { (if (it.id in favs) "★ " else "") + it.name },
            image = { it.icon },
            zoom = true,
            onFocus = { ch ->
                setHero(ch.name, "${ch.num} · ${Store.liveCatNames[ch.categoryId].orEmpty()}", ch.icon, logo = true)
            },
            onClick = { _, pos -> playLive(adapter.items, pos) },
            onLongClick = { ch, pos -> toggleFav(ch, adapter, pos) },
        )
        adapter.items = list
        return RowData(key, title, adapter)
    }

    private fun vodRow(title: String, list: List<Vod>): RowData {
        val adapter = ItemAdapter<Vod>(
            R.layout.card_poster,
            label = { it.name },
            image = { it.icon },
            zoom = true,
            onFocus = { v ->
                val sub = listOf(Store.vodCatNames[v.categoryId].orEmpty(), ratingText(v.rating))
                    .filter { it.isNotBlank() }.joinToString(" · ")
                setHero(v.name, sub, v.icon)
            },
            onClick = { v, _ ->
                Store.playlist = listOf(
                    PlayItem(v.name, "", url = Xtream.vodUrl(creds, v), key = Progress.vodKey(v.id))
                )
                startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", 0))
            },
        )
        adapter.items = list
        return RowData(title, title, adapter)
    }

    private fun seriesRow(title: String, list: List<Series>): RowData {
        val adapter = ItemAdapter<Series>(
            R.layout.card_poster,
            label = { it.name },
            image = { it.cover },
            zoom = true,
            onFocus = { s ->
                val sub = listOf(s.genre, ratingText(s.rating)).filter { it.isNotBlank() }.joinToString(" · ")
                setHero(s.name, if (s.plot.isNotBlank()) "$sub\n${s.plot}".trim() else sub, s.cover)
            },
            onClick = { s, _ ->
                Store.currentSeries = s
                startActivity(Intent(this, SeriesActivity::class.java))
            },
        )
        adapter.items = list
        return RowData(title, title, adapter)
    }

    private fun ratingText(r: String): String {
        val v = r.toDoubleOrNull() ?: return ""
        return if (v > 0) "★ %.1f".format(v) else ""
    }

    // ---------- Destacado (hero) ----------

    private var heroUrl: String? = null

    private fun setHero(title: String, sub: String, image: String?, logo: Boolean = false) {
        heroTitle.text = title
        heroSub.text = sub
        val url = image?.takeIf { it.isNotBlank() }
        if (url == heroUrl) return
        heroUrl = url
        if (url == null) {
            heroImage.setImageDrawable(null)
            return
        }
        if (logo) {
            heroImage.scaleType = ImageView.ScaleType.FIT_CENTER
            heroImage.setPadding(80, 40, 80, 40)
        } else {
            heroImage.scaleType = ImageView.ScaleType.CENTER_CROP
            heroImage.setPadding(0, 0, 0, 0)
        }
        heroImage.load(url) { crossfade(200) }
    }

    // ---------- Acciones ----------

    private fun playLive(list: List<Channel>, pos: Int) {
        Store.playlist = list.map {
            PlayItem("${it.num}   ${it.name}", Store.liveCatNames[it.categoryId].orEmpty(), liveChannel = it)
        }
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", pos))
    }

    private fun toggleFav(ch: Channel, adapter: ItemAdapter<Channel>, pos: Int) {
        val added = Prefs.toggleFavorite(this, ch.id)
        favs = Prefs.favorites(this)
        Toast.makeText(
            this,
            if (added) getString(R.string.fav_added, ch.name) else getString(R.string.fav_removed, ch.name),
            Toast.LENGTH_SHORT,
        ).show()
        adapter.notifyItemChanged(pos)
        refreshFavRow()
    }

    /** Actualiza solo la fila de favoritos, sin perder el foco. */
    private fun refreshFavRow() {
        val rows = rowsAdapter.rows
        val fav = Store.channels.filter { it.id in favs }
        val idx = rows.indexOfFirst { it.key == FAV_KEY }
        when {
            idx >= 0 && fav.isEmpty() -> {
                rows.removeAt(idx); rowsAdapter.notifyItemRemoved(idx)
            }
            idx >= 0 -> {
                @Suppress("UNCHECKED_CAST")
                (rows[idx].adapter as ItemAdapter<Channel>).items = fav
                rowsAdapter.notifyItemChanged(idx)
            }
            fav.isNotEmpty() -> {
                rows.add(0, liveRow(FAV_KEY, getString(R.string.cat_favorites), fav))
                rowsAdapter.notifyItemInserted(0)
            }
        }
    }

    private fun focusFirstCard(attempt: Int = 0) {
        rowsRv.post {
            val row = rowsRv.findViewHolderForAdapterPosition(0) as? RowsAdapter.VH
            val card = row?.list?.findViewHolderForAdapterPosition(0)?.itemView
            if (card != null) card.requestFocus()
            else if (attempt < 5) focusFirstCard(attempt + 1)
        }
    }

    companion object {
        const val FAV_KEY = "__fav"
        const val RECENT = 30
    }
}
