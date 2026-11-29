package com.xavi.mitv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private lateinit var categoriesRv: RecyclerView
    private lateinit var channelsRv: RecyclerView
    private lateinit var header: TextView
    private lateinit var loading: TextView
    private lateinit var catAdapter: RowAdapter<Category>
    private lateinit var chAdapter: RowAdapter<Channel>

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
        channelsRv = findViewById(R.id.channels)
        header = findViewById(R.id.header)
        loading = findViewById(R.id.loading)

        catAdapter = RowAdapter(
            label = { it.name },
            onFocus = { if (it.id != SETTINGS) showCategory(it) },
            onClick = { cat, _ ->
                if (cat.id == SETTINGS) {
                    startActivity(Intent(this, LoginActivity::class.java).putExtra("edit", true))
                } else {
                    showCategory(cat)
                    focusChannels()
                }
            },
        )

        chAdapter = RowAdapter(
            label = { (if (it.id in favs) "★ " else "") + "${it.num}   ${it.name}" },
            onClick = { _, pos ->
                Store.playlist = chAdapter.items
                startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", pos))
            },
            onLongClick = { ch, pos ->
                val added = Prefs.toggleFavorite(this, ch.id)
                favs = Prefs.favorites(this)
                Toast.makeText(
                    this,
                    if (added) getString(R.string.fav_added, ch.name) else getString(R.string.fav_removed, ch.name),
                    Toast.LENGTH_SHORT
                ).show()
                if (currentCat?.id == FAV) currentCat?.let { showCategory(it, force = true) }
                else chAdapter.notifyItemChanged(pos)
            },
        )

        categoriesRv.layoutManager = LinearLayoutManager(this)
        categoriesRv.adapter = catAdapter
        channelsRv.layoutManager = LinearLayoutManager(this)
        channelsRv.adapter = chAdapter

        loading.setOnClickListener { load() }
        load()
    }

    override fun onResume() {
        super.onResume()
        if (!::chAdapter.isInitialized) return
        val newFavs = Prefs.favorites(this)
        if (newFavs != favs) {
            favs = newFavs
            if (currentCat?.id == FAV) currentCat?.let { showCategory(it, force = true) }
            else chAdapter.notifyItemRangeChanged(0, chAdapter.itemCount)
        }
    }

    private fun load() {
        loading.visibility = View.VISIBLE
        loading.text = getString(R.string.loading)
        lifecycleScope.launch {
            try {
                val cats = Xtream.categories(creds)
                val chs = Xtream.channels(creds)
                Store.channels = chs
                Store.categoryNames.clear()
                cats.forEach { Store.categoryNames[it.id] = it.name }

                val used = chs.map { it.categoryId }.toHashSet()
                val list = mutableListOf(
                    Category(FAV, getString(R.string.cat_favorites)),
                    Category(ALL, getString(R.string.cat_all)),
                )
                list += cats.filter { it.id in used }
                list += Category(SETTINGS, getString(R.string.cat_settings))
                catAdapter.items = list

                loading.visibility = View.GONE
                val startIndex = if (favs.isNotEmpty()) 0 else 1
                showCategory(list[startIndex], force = true)
                categoriesRv.post {
                    categoriesRv.findViewHolderForAdapterPosition(startIndex)?.itemView?.requestFocus()
                }
            } catch (e: Exception) {
                loading.text = getString(R.string.load_error, e.message ?: "?")
                loading.requestFocus()
            }
        }
    }

    private fun showCategory(cat: Category, force: Boolean = false) {
        if (!force && cat.id == currentCat?.id) return
        currentCat = cat
        val list = when (cat.id) {
            FAV -> Store.channels.filter { it.id in favs }
            ALL -> Store.channels
            else -> Store.channels.filter { it.categoryId == cat.id }
        }
        chAdapter.items = list
        header.text = getString(R.string.header, cat.name, list.size)
        channelsRv.scrollToPosition(0)
    }

    private fun focusChannels() {
        if (chAdapter.itemCount == 0) return
        channelsRv.scrollToPosition(0)
        channelsRv.post {
            channelsRv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    companion object {
        const val FAV = "__fav"
        const val ALL = "__all"
        const val SETTINGS = "__settings"
    }
}
