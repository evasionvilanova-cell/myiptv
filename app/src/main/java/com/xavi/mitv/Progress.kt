package com.xavi.mitv

import android.content.Context

/** Progreso de películas y episodios (para "Seguir viendo"). Se guarda en el dispositivo. */
object Progress {
    /** Sube cada vez que cambia algo, para saber si hay que refrescar las filas. */
    var version = 0
        private set

    data class Entry(val pos: Long, val dur: Long, val ts: Long) {
        val finished: Boolean get() = dur > 0 && pos >= dur * 0.95
        val resumable: Boolean get() = pos > 30_000 && !finished
    }

    private fun sp(c: Context) = c.getSharedPreferences("progress", Context.MODE_PRIVATE)

    fun save(c: Context, key: String, pos: Long, dur: Long) {
        if (dur <= 0 || pos < 0) return
        sp(c).edit().putString(key, "$pos,$dur,${System.currentTimeMillis()}").apply()
        version++
    }

    fun get(c: Context, key: String?): Entry? {
        if (key == null) return null
        val parts = sp(c).getString(key, null)?.split(",") ?: return null
        if (parts.size < 3) return null
        return Entry(parts[0].toLongOrNull() ?: 0, parts[1].toLongOrNull() ?: 0, parts[2].toLongOrNull() ?: 0)
    }

    /** Recuerda el último episodio visto de una serie. */
    fun markSeries(c: Context, seriesId: Int, episodeId: String) {
        sp(c).edit().putString("series:$seriesId", "$episodeId,${System.currentTimeMillis()}").apply()
        version++
    }

    /** (id del último episodio, cuándo) */
    fun seriesLast(c: Context, seriesId: Int): Pair<String, Long>? {
        val parts = sp(c).getString("series:$seriesId", null)?.split(",") ?: return null
        if (parts.size < 2) return null
        return parts[0] to (parts[1].toLongOrNull() ?: 0)
    }

    fun vodKey(id: Int) = "vod:$id"
    fun episodeKey(id: String) = "ep:$id"

    fun format(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
