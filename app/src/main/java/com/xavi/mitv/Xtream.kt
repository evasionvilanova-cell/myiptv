package com.xavi.mitv

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

enum class Mode { LIVE, VOD, SERIES }

data class Creds(val server: String, val user: String, val pass: String)
data class Category(val id: String, val name: String)
data class Channel(val id: Int, val num: Int, val name: String, val categoryId: String, val icon: String)
data class Vod(
    val id: Int, val name: String, val categoryId: String, val icon: String, val ext: String,
    val added: Long = 0, val rating: String = "",
)
data class Series(
    val id: Int, val name: String, val categoryId: String, val cover: String, val plot: String,
    val added: Long = 0, val rating: String = "", val genre: String = "",
)
data class Episode(
    val id: String, val season: Int, val num: Int, val title: String,
    val ext: String, val image: String, val plot: String,
)
data class SeriesInfo(val plot: String, val episodes: List<Episode>)

/** Lo que se reproduce: un canal en directo o un vídeo (película / episodio). */
data class PlayItem(
    val title: String,
    val subtitle: String,
    val liveChannel: Channel? = null,
    val url: String? = null,
    /** Clave para guardar el progreso (películas y episodios). */
    val key: String? = null,
    /** Si es un episodio, la serie a la que pertenece. */
    val seriesId: Int? = null,
) {
    val live: Boolean get() = liveChannel != null
}

/** Datos en memoria compartidos entre pantallas. */
object Store {
    var channels: List<Channel> = emptyList()
    var vod: List<Vod> = emptyList()
    var series: List<Series> = emptyList()
    var liveCats: List<Category> = emptyList()
    var vodCats: List<Category> = emptyList()
    var seriesCats: List<Category> = emptyList()
    val liveCatNames = HashMap<String, String>()
    val vodCatNames = HashMap<String, String>()
    val seriesCatNames = HashMap<String, String>()
    val loaded = mutableSetOf<Mode>()

    var playlist: List<PlayItem> = emptyList()
    var currentSeries: Series? = null

    fun reset() {
        channels = emptyList(); vod = emptyList(); series = emptyList()
        liveCats = emptyList(); vodCats = emptyList(); seriesCats = emptyList()
        liveCatNames.clear(); vodCatNames.clear(); seriesCatNames.clear(); loaded.clear()
        playlist = emptyList(); currentSeries = null
    }
}

/** Ajustes guardados en el dispositivo (nunca en el código). */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("mitv", Context.MODE_PRIVATE)

    fun creds(c: Context): Creds? {
        val s = sp(c)
        val server = s.getString("server", null) ?: return null
        val user = s.getString("user", null) ?: return null
        val pass = s.getString("pass", null) ?: return null
        return Creds(server, user, pass)
    }

    fun saveCreds(c: Context, cr: Creds) {
        sp(c).edit()
            .putString("server", cr.server)
            .putString("user", cr.user)
            .putString("pass", cr.pass)
            .apply()
    }

    fun format(c: Context): String = sp(c).getString("format", "ts") ?: "ts"
    fun setFormat(c: Context, f: String) = sp(c).edit().putString("format", f).apply()

    const val SUBS_OFF = "off"
    fun audioLang(c: Context): String? = sp(c).getString("audioLang", null)
    fun setAudioLang(c: Context, l: String) = sp(c).edit().putString("audioLang", l).apply()
    fun subLang(c: Context): String? = sp(c).getString("subLang", null)
    fun setSubLang(c: Context, l: String) = sp(c).edit().putString("subLang", l).apply()

    fun favorites(c: Context): Set<Int> =
        (sp(c).getStringSet("favs", emptySet()) ?: emptySet()).mapNotNull { it.toIntOrNull() }.toSet()

    /** Devuelve true si se ha añadido, false si se ha quitado. */
    fun toggleFavorite(c: Context, id: Int): Boolean {
        val f = favorites(c).toMutableSet()
        val added = if (id in f) { f.remove(id); false } else { f.add(id); true }
        sp(c).edit().putStringSet("favs", f.map { it.toString() }.toSet()).apply()
        return added
    }
}

/** Cliente mínimo de la API Xtream Codes (player_api.php). */
object Xtream {
    const val USER_AGENT = "MiTV/1.0"

    fun normalizeServer(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        return s
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 90_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw Exception("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun api(c: Creds, action: String? = null): String = buildString {
        append(c.server).append("/player_api.php?username=").append(Uri.encode(c.user))
        append("&password=").append(Uri.encode(c.pass))
        if (action != null) append("&action=").append(action)
    }

    /** Algunos paneles devuelven "" o null en los campos de imagen. */
    private fun JSONObject.str(key: String): String {
        if (isNull(key)) return ""
        return optString(key).trim()
    }

    private suspend fun <T> parseArray(body: String, map: (JSONObject, Int) -> T?): List<T> =
        withContext(Dispatchers.Default) {
            val arr = try { JSONArray(body) } catch (e: Exception) { JSONArray() }
            val out = ArrayList<T>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                map(o, i)?.let { out += it }
            }
            out
        }

    suspend fun login(c: Creds): Boolean {
        val o = JSONObject(get(api(c)))
        val ui = o.optJSONObject("user_info") ?: return false
        return ui.optInt("auth", 0) == 1
    }

    suspend fun categories(c: Creds, action: String): List<Category> =
        parseArray(get(api(c, action))) { o, _ -> Category(o.str("category_id"), o.str("category_name")) }

    suspend fun channels(c: Creds): List<Channel> =
        parseArray(get(api(c, "get_live_streams"))) { o, i ->
            val id = o.optInt("stream_id", -1)
            if (id < 0) null
            else Channel(id, o.optInt("num", i + 1), o.str("name"), o.str("category_id"), o.str("stream_icon"))
        }

    suspend fun vod(c: Creds): List<Vod> =
        parseArray(get(api(c, "get_vod_streams"))) { o, _ ->
            val id = o.optInt("stream_id", -1)
            if (id < 0) null
            else Vod(
                id, o.str("name"), o.str("category_id"), o.str("stream_icon"),
                o.str("container_extension").ifBlank { "mp4" },
                o.str("added").toLongOrNull() ?: 0, o.str("rating"),
            )
        }

    suspend fun series(c: Creds): List<Series> =
        parseArray(get(api(c, "get_series"))) { o, _ ->
            val id = o.optInt("series_id", -1)
            if (id < 0) null
            else Series(
                id, o.str("name"), o.str("category_id"), o.str("cover"), o.str("plot"),
                o.str("last_modified").toLongOrNull() ?: 0, o.str("rating"), o.str("genre"),
            )
        }

    suspend fun seriesInfo(c: Creds, seriesId: Int): SeriesInfo {
        val body = get(api(c, "get_series_info") + "&series_id=$seriesId")
        return withContext(Dispatchers.Default) {
            val o = JSONObject(body)
            val plot = o.optJSONObject("info")?.str("plot").orEmpty()
            val out = ArrayList<Episode>()

            fun parseEp(e: JSONObject, seasonKey: Int) {
                val id = e.str("id")
                if (id.isEmpty()) return
                val info = e.optJSONObject("info")
                out += Episode(
                    id = id,
                    season = e.optInt("season", seasonKey),
                    num = e.optInt("episode_num", out.size + 1),
                    title = e.str("title"),
                    ext = e.str("container_extension").ifBlank { "mp4" },
                    image = info?.str("movie_image").orEmpty(),
                    plot = info?.str("plot").orEmpty(),
                )
            }

            when (val eps = o.opt("episodes")) {
                is JSONObject -> eps.keys().forEach { key ->
                    val arr = eps.optJSONArray(key) ?: return@forEach
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { parseEp(it, key.toIntOrNull() ?: 0) }
                }
                is JSONArray -> for (s in 0 until eps.length()) {
                    val arr = eps.optJSONArray(s) ?: continue
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { parseEp(it, s + 1) }
                }
            }
            SeriesInfo(plot, out)
        }
    }

    private fun creds(c: Creds) = "${Uri.encode(c.user)}/${Uri.encode(c.pass)}"

    fun streamUrl(c: Creds, ch: Channel, format: String): String =
        "${c.server}/live/${creds(c)}/${ch.id}.$format"

    fun vodUrl(c: Creds, v: Vod): String = "${c.server}/movie/${creds(c)}/${v.id}.${v.ext}"

    fun episodeUrl(c: Creds, e: Episode): String = "${c.server}/series/${creds(c)}/${e.id}.${e.ext}"
}
