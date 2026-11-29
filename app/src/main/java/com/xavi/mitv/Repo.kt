package com.xavi.mitv

/** Carga cada sección una sola vez y la deja en Store. */
object Repo {
    suspend fun ensure(creds: Creds, m: Mode) {
        if (m in Store.loaded) return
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
                Store.vodCatNames.clear()
                Store.vodCats.forEach { Store.vodCatNames[it.id] = it.name }
            }
            Mode.SERIES -> {
                Store.seriesCats = Xtream.categories(creds, "get_series_categories")
                Store.series = Xtream.series(creds)
                Store.seriesCatNames.clear()
                Store.seriesCats.forEach { Store.seriesCatNames[it.id] = it.name }
            }
        }
        Store.loaded += m
    }
}
