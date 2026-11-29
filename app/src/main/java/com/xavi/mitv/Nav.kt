package com.xavi.mitv

import android.app.Activity
import android.content.Intent

/** Acciones comunes: reproducir y abrir fichas. */
object Nav {
    fun playLive(a: Activity, list: List<Channel>, pos: Int) {
        Store.playlist = list.map {
            PlayItem("${it.num}   ${it.name}", Store.liveCatNames[it.categoryId].orEmpty(), liveChannel = it)
        }
        a.startActivity(Intent(a, PlayerActivity::class.java).putExtra("index", pos))
    }

    fun playVod(a: Activity, creds: Creds, v: Vod) {
        Store.playlist = listOf(PlayItem(v.name, "", url = Xtream.vodUrl(creds, v), key = Progress.vodKey(v.id)))
        a.startActivity(Intent(a, PlayerActivity::class.java).putExtra("index", 0))
    }

    fun openSeries(a: Activity, s: Series) {
        Store.currentSeries = s
        a.startActivity(Intent(a, SeriesActivity::class.java))
    }

    fun openCategory(a: Activity, mode: Mode, catId: String) {
        a.startActivity(
            Intent(a, CategoryActivity::class.java)
                .putExtra("mode", mode.name)
                .putExtra("cat", catId)
        )
    }
}
