package com.xavi.mitv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.launch

/** Ficha de una serie: portada, sinopsis, temporadas y episodios. */
class SeriesActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var series: Series
    private lateinit var seasonsRv: RecyclerView
    private lateinit var episodesRv: RecyclerView
    private lateinit var header: TextView
    private lateinit var plot: TextView
    private lateinit var loading: TextView
    private lateinit var seasonAdapter: ItemAdapter<Int>
    private lateinit var epAdapter: ItemAdapter<Episode>

    private var episodes: List<Episode> = emptyList()
    private var currentSeason: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        series = Store.currentSeries ?: run { finish(); return }
        setContentView(R.layout.activity_series)

        seasonsRv = findViewById(R.id.seasons)
        episodesRv = findViewById(R.id.episodes)
        header = findViewById(R.id.header)
        plot = findViewById(R.id.plot)
        loading = findViewById(R.id.loading)

        findViewById<TextView>(R.id.title).text = series.name
        plot.text = series.plot
        findViewById<ImageView>(R.id.cover).load(series.cover.ifBlank { null }) {
            placeholder(R.drawable.ic_placeholder)
            error(R.drawable.ic_placeholder)
        }

        seasonAdapter = ItemAdapter(
            R.layout.item_row,
            label = { getString(R.string.season, it) },
            onFocus = { showSeason(it) },
            onClick = { s, _ ->
                showSeason(s)
                focusEpisodes()
            },
        )
        epAdapter = ItemAdapter(
            R.layout.item_episode,
            label = { ep -> if (ep.title.isBlank()) getString(R.string.episode, ep.num) else "${ep.num}. ${ep.title}" },
            image = { ep -> ep.image.ifBlank { series.cover } },
            onClick = { _, pos -> play(pos) },
        )

        seasonsRv.layoutManager = LinearLayoutManager(this)
        seasonsRv.adapter = seasonAdapter
        episodesRv.layoutManager = LinearLayoutManager(this)
        episodesRv.adapter = epAdapter

        loading.setOnClickListener { load() }
        load()
    }

    private fun load() {
        loading.visibility = View.VISIBLE
        loading.text = getString(R.string.loading_series)
        lifecycleScope.launch {
            try {
                val info = Xtream.seriesInfo(creds, series.id)
                episodes = info.episodes
                if (info.plot.isNotBlank()) plot.text = info.plot
                val seasons = episodes.map { it.season }.distinct().sorted()
                if (seasons.isEmpty()) {
                    loading.text = getString(R.string.no_episodes)
                    return@launch
                }
                loading.visibility = View.GONE
                seasonAdapter.items = seasons
                showSeason(seasons.first())
                seasonsRv.post { seasonsRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            } catch (e: Exception) {
                loading.text = getString(R.string.load_error, e.message ?: "?")
                loading.requestFocus()
            }
        }
    }

    private fun showSeason(s: Int) {
        if (s == currentSeason) return
        currentSeason = s
        val list = episodes.filter { it.season == s }.sortedBy { it.num }
        epAdapter.items = list
        header.text = getString(R.string.header, getString(R.string.season, s), list.size)
        episodesRv.scrollToPosition(0)
    }

    private fun focusEpisodes() {
        if (epAdapter.itemCount == 0) return
        episodesRv.post { episodesRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun play(pos: Int) {
        Store.playlist = epAdapter.items.map { ep ->
            val title = if (ep.title.isBlank()) getString(R.string.episode, ep.num) else ep.title
            PlayItem(title, "${series.name} · T${ep.season} E${ep.num}", url = Xtream.episodeUrl(creds, ep))
        }
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", pos))
    }
}
