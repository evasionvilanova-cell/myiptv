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

/** Buscador estilo Netflix: teclado propio en pantalla (mando) + resultados a la derecha. */
class SearchActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var queryView: TextView
    private lateinit var status: TextView
    private lateinit var keysRv: RecyclerView
    private lateinit var results: RecyclerView
    private lateinit var adapter: ItemAdapter<Any>
    private var searchJob: Job? = null
    private var ready = false
    private var query = ""

    // Índices normalizados (sin acentos, minúsculas) para buscar rápido
    private var vodIndex: List<Pair<String, Vod>> = emptyList()
    private var seriesIndex: List<Pair<String, Series>> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        setContentView(R.layout.activity_search)

        queryView = findViewById(R.id.query)
        status = findViewById(R.id.status)
        keysRv = findViewById(R.id.keys)
        results = findViewById(R.id.results)

        // ----- Teclado -----
        val letters = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZ1234567890".map { it.toString() }
        val keys = letters + listOf(KEY_SPACE, KEY_DEL, KEY_CLEAR)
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
            override fun getSpanSize(position: Int): Int =
                if (keys[position].length > 1) KEY_COLUMNS / 3 else 1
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
                    else -> ""
                }
            },
            image = {
                when (it) {
                    is Vod -> it.icon
                    is Series -> it.cover
                    else -> null
                }
            },
            zoom = true,
            onClick = { item, _ ->
                when (item) {
                    is Vod -> Nav.playVod(this, creds, item)
                    is Series -> Nav.openSeries(this, item)
                }
            },
        )
        results.layoutManager = GridLayoutManager(this, 4)
        results.adapter = adapter

        updateQueryView()
        status.text = getString(R.string.search_loading)
        lifecycleScope.launch {
            try {
                Repo.ensure(creds, Mode.VOD) { n ->
                    status.text = getString(R.string.loading_count, getString(R.string.mode_vod), n)
                }
                Repo.ensure(creds, Mode.SERIES) { n ->
                    status.text = getString(R.string.loading_count, getString(R.string.mode_series), n)
                }
                withContext(Dispatchers.Default) {
                    vodIndex = Store.vod.map { normalize(it.name) to it }
                    seriesIndex = Store.series.map { normalize(it.name) to it }
                }
                ready = true
                scheduleSearch(0)
            } catch (e: Exception) {
                status.text = getString(R.string.load_error, e.message ?: "?")
            }
        }
        keysRv.post { keysRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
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
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()

    private fun scheduleSearch(delayMs: Long = 250) {
        if (!ready) return
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            delay(delayMs)
            val q = normalize(query.trim())
            if (q.length < 2) {
                adapter.items = emptyList()
                status.text = getString(R.string.search_ready, Store.vod.size, Store.series.size)
                return@launch
            }
            val words = q.split(" ").filter { it.isNotBlank() }
            val found: List<Any> = withContext(Dispatchers.Default) {
                val s = seriesIndex.filter { (n, _) -> words.all { it in n } }.map { it.second }
                val v = vodIndex.filter { (n, _) -> words.all { it in n } }.map { it.second }
                (s + v).take(300)
            }
            adapter.items = found
            results.scrollToPosition(0)
            status.text = if (found.isEmpty()) getString(R.string.search_none)
            else getString(R.string.search_count, found.size)
        }
    }

    companion object {
        const val KEY_COLUMNS = 6
        const val KEY_SPACE = "__space"
        const val KEY_DEL = "__del"
        const val KEY_CLEAR = "__clear"
    }
}
