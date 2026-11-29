package com.xavi.mitv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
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

/** Buscador de películas y series. */
class SearchActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var query: EditText
    private lateinit var status: TextView
    private lateinit var results: RecyclerView
    private lateinit var adapter: ItemAdapter<Any>
    private var searchJob: Job? = null
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        setContentView(R.layout.activity_search)

        query = findViewById(R.id.query)
        status = findViewById(R.id.status)
        results = findViewById(R.id.results)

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
            onClick = { item, _ -> open(item) },
        )
        results.layoutManager = GridLayoutManager(this, 7)
        results.adapter = adapter

        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = scheduleSearch()
        })
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard()
                results.post { results.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
                true
            } else false
        }

        status.text = getString(R.string.loading)
        lifecycleScope.launch {
            try {
                Repo.ensure(creds, Mode.VOD)
                Repo.ensure(creds, Mode.SERIES)
                ready = true
                status.text = getString(R.string.search_hint_status)
                scheduleSearch()
            } catch (e: Exception) {
                status.text = getString(R.string.load_error, e.message ?: "?")
            }
        }
        query.requestFocus()
    }

    private fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()

    private fun scheduleSearch() {
        if (!ready) return
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            delay(300)
            val q = normalize(query.text.toString().trim())
            if (q.length < 2) {
                adapter.items = emptyList()
                status.text = getString(R.string.search_hint_status)
                return@launch
            }
            val words = q.split(" ").filter { it.isNotBlank() }
            val found = withContext(Dispatchers.Default) {
                val vods = Store.vod.filter { v -> normalize(v.name).let { n -> words.all { it in n } } }
                val series = Store.series.filter { s -> normalize(s.name).let { n -> words.all { it in n } } }
                (series + vods).take(300)
            }
            adapter.items = found
            status.text = if (found.isEmpty()) getString(R.string.search_none)
            else getString(R.string.search_count, found.size)
        }
    }

    private fun open(item: Any) {
        when (item) {
            is Vod -> {
                Store.playlist = listOf(
                    PlayItem(item.name, "", url = Xtream.vodUrl(creds, item), key = Progress.vodKey(item.id))
                )
                startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", 0))
            }
            is Series -> {
                Store.currentSeries = item
                startActivity(Intent(this, SeriesActivity::class.java))
            }
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(query.windowToken, 0)
    }
}
