package com.xavi.mitv

import android.os.Bundle
import android.view.KeyEvent
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer

/**
 * Buscador con teclado propio en pantalla.
 * - Con "mode" (y opcionalmente "cat"): busca solo dentro de esa sección/categoría, al instante.
 * - Sin "mode": busca en todo lo que ya esté cargado y carga el resto en segundo plano.
 */
class SearchActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var queryView: TextView
    private lateinit var status: TextView
    private lateinit var keysRv: RecyclerView
    private lateinit var results: RecyclerView
    private lateinit var adapter: ItemAdapter<Any>
    private var searchJob: Job? = null
    private var query = ""

    private var scopeMode: Mode? = null
    private var scopeCat: String? = null
    private var scopeName = ""

    /** (texto normalizado, elemento) */
    private var index: List<Pair<String, Any>> = emptyList()
    private val loadingNow = mutableSetOf<Mode>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        setContentView(R.layout.activity_search)

        scopeMode = intent.getStringExtra("mode")?.let { runCatching { Mode.valueOf(it) }.getOrNull() }
        scopeCat = intent.getStringExtra("cat")?.takeIf { it != CategoryActivity.ALL }
        scopeName = intent.getStringExtra("catName").orEmpty()

        queryView = findViewById(R.id.query)
        status = findViewById(R.id.status)
        keysRv = findViewById(R.id.keys)
        results = findViewById(R.id.results)

        // ----- Teclado -----
        val keys = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZ1234567890".map { it.toString() } +
            listOf(KEY_SPACE, KEY_DEL, KEY_CLEAR)
        val keyAdapter = ItemAdapter<String>(
            R.layout.key_button,
            label = {
                when (it) {
                    KEY_SPACE -> getString(R.string.key_space)
                    KEY_DEL -> getString(R.string.key_delete)
                    KEY_CLEAR -> getString(R.string.key_clear)
                    else -> it
                }
            },
            onClick = { k, _ -> press(k) },
        )
        keyAdapter.items = keys
        val glm = GridLayoutManager(this, KEY_COLUMNS)
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int = if (keys[position].length > 1) KEY_COLUMNS / 3 else 1
        }
        keysRv.layoutManager = glm
        keysRv.adapter = keyAdapter

        // ----- Resultados -----
        adapter = ItemAdapter(
            R.layout.card_poster,
            label = {
                when (it) {
                    is Vod -> it.name
                    is Series -> getString(R.string.series_tag, it.name)
                    is Channel -> getString(R.string.channel_tag, it.name)
                    else -> ""
                }
            },
            image = {
                when (it) {
                    is Vod -> it.icon
                    is Series -> it.cover
                    is Channel -> it.icon
                    else -> null
                }
            },
            zoom = true,
            onClick = { item, _ ->
                when (item) {
                    is Vod -> Nav.playVod(this, creds, item)
                    is Series -> Nav.openSeries(this, item)
                    is Channel -> {
                        val chans = adapter.items.filterIsInstance<Channel>()
                        Nav.playLive(this, chans, chans.indexOf(item).coerceAtLeast(0))
                    }
                }
            },
        )
        results.layoutManager = GridLayoutManager(this, 4)
        results.adapter = adapter

        updateQueryView()
        rebuildIndex()

        // Búsqueda general: carga en segundo plano lo que falte, sin bloquear
        if (scopeMode == null) {
            for (m in listOf(Mode.VOD, Mode.SERIES, Mode.LIVE)) {
                if (m in Store.loaded) continue
                loadingNow += m
                lifecycleScope.launch {
                    try { Repo.ensure(creds, m) } catch (_: Exception) {}
                    loadingNow -= m
                    rebuildIndex()
                }
            }
            updateStatus()
        }
        keysRv.post { keysRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun rebuildIndex() {
        lifecycleScope.launch {
            index = withContext(Dispatchers.Default) {
                val out = ArrayList<Pair<String, Any>>()
                fun want(m: Mode) = (scopeMode == null || scopeMode == m) && m in Store.loaded
                fun inCat(catId: String) = scopeCat == null || catId == scopeCat
                if (want(Mode.SERIES)) Store.series.forEach { if (inCat(it.categoryId)) out += normalize(it.name) to it }
                if (want(Mode.VOD)) Store.vod.forEach { if (inCat(it.categoryId)) out += normalize(it.name) to it }
                if (want(Mode.LIVE)) Store.channels.forEach { if (inCat(it.categoryId)) out += normalize(it.name) to it }
                out
            }
            updateStatus()
            scheduleSearch(0)
        }
    }

    private fun updateStatus(found: Int? = null) {
        val scope = scopeMode
        val base = when {
            found != null && found == 0 -> getString(R.string.search_none)
            found != null -> getString(R.string.search_count, found)
            scope != null -> getString(
                R.string.search_in_scope,
                scopeName.ifBlank { getString(modeLabel(scope)) }, index.size,
            )
            else -> getString(R.string.search_in_all, index.size)
        }
        status.text = if (loadingNow.isEmpty()) base
        else base + "\n" + getString(
            R.string.search_still_loading,
            loadingNow.joinToString(", ") { getString(modeLabel(it)) },
        )
    }

    private fun modeLabel(m: Mode) = when (m) {
        Mode.LIVE -> R.string.mode_live
        Mode.VOD -> R.string.mode_vod
        Mode.SERIES -> R.string.mode_series
    }

    private fun press(k: String) {
        query = when (k) {
            KEY_SPACE -> if (query.isEmpty() || query.endsWith(" ")) query else "$query "
            KEY_DEL -> query.dropLast(1)
            KEY_CLEAR -> ""
            else -> query + k
        }
        updateQueryView()
        scheduleSearch()
    }

    /** También se puede escribir con un teclado físico o desde la app del móvil. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL) { press(KEY_DEL); return true }
        val c = event.unicodeChar
        if (c != 0 && !Character.isISOControl(c)) {
            val ch = c.toChar()
            press(if (ch == ' ') KEY_SPACE else ch.uppercaseChar().toString())
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun updateQueryView() {
        queryView.text = if (query.isEmpty()) getString(R.string.search_hint) else "$query▏"
        queryView.alpha = if (query.isEmpty()) 0.5f else 1f
    }

    private fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    private fun scheduleSearch(delayMs: Long = 200) {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            delay(delayMs)
            val q = normalize(query.trim())
            if (q.isEmpty()) {
                adapter.items = emptyList()
                updateStatus()
                return@launch
            }
            val words = q.split(" ").filter { it.isNotBlank() }
            val idx = index
            val found: List<Any> = withContext(Dispatchers.Default) {
                idx.asSequence().filter { (n, _) -> words.all { it in n } }.map { it.second }.take(300).toList()
            }
            adapter.items = found
            results.scrollToPosition(0)
            updateStatus(found.size)
        }
    }

    companion object {
        const val KEY_COLUMNS = 6
        const val KEY_SPACE = "__space"
        const val KEY_DEL = "__del"
        const val KEY_CLEAR = "__clear"
    }
}
