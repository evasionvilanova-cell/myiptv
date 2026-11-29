package com.xavi.mitv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Carga cada sección una sola vez (aunque la pidan dos pantallas a la vez) y la deja en Store. */
object Repo {
    /** Pasado este tiempo, el catálogo se vuelve a descargar solo. */
    const val MAX_AGE_MS = 6 * 60 * 60 * 1000L

    /** Aplica el idioma del catálogo: quita categorías (y su contenido) de otros idiomas. */
    private fun <T> filtered(
        allCats: List<Category>, allItems: List<T>, catOf: (T) -> String,
    ): Pair<List<Category>, List<T>> {
        val cats = LangFilter.apply(Store.lang, allCats)
        if (Store.lang == LangFilter.ALL) return cats to allItems
        val keep = cats.map { it.id }.toHashSet()
        val known = allCats.map { it.id }.toHashSet()
        // Se queda lo de categorías visibles y lo que no tiene categoría conocida
        return cats to allItems.filter { catOf(it).let { c -> c in keep || c !in known } }
    }

    fun isStale(): Boolean {
        val oldest = Store.loadedAt.values.minOrNull() ?: return false
        return System.currentTimeMillis() - oldest > MAX_AGE_MS
    }

    private val locks = Mode.values().associateWith { Mutex() }

    /** progress recibe textos tipo "Cargando películas… 12000" (en el hilo principal). */
    suspend fun ensure(creds: Creds, m: Mode, progress: ((Int) -> Unit)? = null) {
        if (m in Store.loaded) return
        locks.getValue(m).withLock {
            if (m in Store.loaded) return
            val onMain: ((Int) -> Unit)? = progress?.let { cb ->
                { n: Int -> android.os.Handler(android.os.Looper.getMainLooper()).post { cb(n) } }
            }
            when (m) {
                Mode.LIVE -> {
                    val (cats, items) = filtered(
                        Xtream.categories(creds, "get_live_categories"), Xtream.channels(creds, onMain),
                    ) { it.categoryId }
                    withContext(Dispatchers.Main) {
                        Store.liveCats = cats
                        Store.channels = items
                        Store.liveCatNames.clear()
                        cats.forEach { Store.liveCatNames[it.id] = it.name }
                    }
                }
                Mode.VOD -> {
                    val (cats, items) = filtered(
                        Xtream.categories(creds, "get_vod_categories"), Xtream.vod(creds, onMain),
                    ) { it.categoryId }
                    withContext(Dispatchers.Main) {
                        Store.vodCats = cats
                        Store.vod = items
                        Store.vodCatNames.clear()
                        cats.forEach { Store.vodCatNames[it.id] = it.name }
                    }
                }
                Mode.SERIES -> {
                    val (cats, items) = filtered(
                        Xtream.categories(creds, "get_series_categories"), Xtream.series(creds, onMain),
                    ) { it.categoryId }
                    withContext(Dispatchers.Main) {
                        Store.seriesCats = cats
                        Store.series = items
                        Store.seriesCatNames.clear()
                        cats.forEach { Store.seriesCatNames[it.id] = it.name }
                    }
                }
            }
            Store.loaded += m
            Store.loadedAt[m] = System.currentTimeMillis()
        }
    }
}
