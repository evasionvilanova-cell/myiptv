package com.xavi.mitv

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import android.util.JsonReader
import android.util.JsonToken
import java.io.BufferedInputStream
import java.io.InputStreamReader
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
    /** Cuándo se cargó cada sección (para refrescar el catálogo solo). */
    val loadedAt = HashMap<Mode, Long>()
    /** Idioma del catálogo elegido en Ajustes (ES, EN, FR o ALL). */
    var lang: String = "ALL"

    var playlist: List<PlayItem> = emptyList()
    var currentSeries: Series? = null

    fun reset() {
        channels = emptyList(); vod = emptyList(); series = emptyList()
        liveCats = emptyList(); vodCats = emptyList(); seriesCats = emptyList()
        liveCatNames.clear(); vodCatNames.clear(); seriesCatNames.clear(); loaded.clear(); loadedAt.clear()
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

    fun userAgent(c: Context): String? = sp(c).getString("ua", null)
    fun setUserAgent(c: Context, ua: String) = sp(c).edit().putString("ua", ua).apply()

    const val SUBS_OFF = "off"
    fun audioLang(c: Context): String? = sp(c).getString("audioLang", null)
    fun setAudioLang(c: Context, l: String) = sp(c).edit().putString("audioLang", l).apply()
    fun subLang(c: Context): String? = sp(c).getString("subLang", null)
    fun setSubLang(c: Context, l: String) = sp(c).edit().putString("subLang", l).apply()

    fun catalogLang(c: Context): String = sp(c).getString("catalogLang", "ALL") ?: "ALL"
    fun setCatalogLang(c: Context, l: String) = sp(c).edit().putString("catalogLang", l).apply()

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

    /** Una fila de la lista: solo los campos simples (texto y números). */
    private class Row(val m: HashMap<String, String>) {
        fun str(k: String) = m[k]?.trim().orEmpty()
        fun int(k: String, def: Int = -1) = m[k]?.trim()?.toDoubleOrNull()?.toInt() ?: def
        fun long(k: String) = m[k]?.trim()?.toDoubleOrNull()?.toLong() ?: 0L
    }

    private fun readRow(r: JsonReader, keep: Set<String>): Row {
        val m = HashMap<String, String>(keep.size * 2)
        r.beginObject()
        while (r.hasNext()) {
            val name = r.nextName()
            if (name !in keep) { r.skipValue(); continue }
            when (r.peek()) {
                JsonToken.STRING, JsonToken.NUMBER -> m[name] = r.nextString()
                JsonToken.BOOLEAN -> m[name] = r.nextBoolean().toString()
                else -> r.skipValue()
            }
        }
        r.endObject()
        return Row(m)
    }

    /**
     * Descarga y lee la lista poco a poco (sin cargarla entera en memoria).
     * Así funcionan catálogos enormes en el Fire Stick.
     */
    private suspend fun <T> stream(
        url: String,
        keep: Set<String>,
        progress: ((Int) -> Unit)? = null,
        map: (Row, Int) -> T?,
    ): List<T> = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 120_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw Exception("HTTP $code")
            val out = ArrayList<T>()
            JsonReader(InputStreamReader(BufferedInputStream(conn.inputStream, 64 * 1024), Charsets.UTF_8)).use { r ->
                r.isLenient = true
                fun each() {
                    when (r.peek()) {
                        JsonToken.BEGIN_OBJECT -> {
                            map(readRow(r, keep), out.size)?.let { out += it }
                            if (out.size % 1000 == 0) progress?.invoke(out.size)
                        }
                        else -> r.skipValue()
                    }
                }
                when (r.peek()) {
                    JsonToken.BEGIN_ARRAY -> {
                        r.beginArray(); while (r.hasNext()) each(); r.endArray()
                    }
                    // Algunos paneles devuelven un objeto {"1": {...}, "2": {...}}
                    JsonToken.BEGIN_OBJECT -> {
                        r.beginObject(); while (r.hasNext()) { r.nextName(); each() }; r.endObject()
                    }
                    else -> {}
                }
            }
            progress?.invoke(out.size)
            out
        } finally {
            conn.disconnect()
        }
    }

    suspend fun login(c: Creds): Boolean {
        val o = JSONObject(get(api(c)))
        val ui = o.optJSONObject("user_info") ?: return false
        return ui.optInt("auth", 0) == 1
    }

    suspend fun categories(c: Creds, action: String): List<Category> =
        stream(api(c, action), setOf("category_id", "category_name")) { o, _ ->
            Category(o.str("category_id"), o.str("category_name"))
        }

    suspend fun channels(c: Creds, progress: ((Int) -> Unit)? = null): List<Channel> =
        stream(
            api(c, "get_live_streams"),
            setOf("stream_id", "num", "name", "category_id", "stream_icon"), progress,
        ) { o, i ->
            val id = o.int("stream_id")
            if (id < 0) null
            else Channel(id, o.int("num", i + 1), o.str("name"), o.str("category_id"), o.str("stream_icon"))
        }

    suspend fun vod(c: Creds, progress: ((Int) -> Unit)? = null): List<Vod> =
        stream(
            api(c, "get_vod_streams"),
            setOf("stream_id", "name", "category_id", "stream_icon", "container_extension", "added", "rating"),
            progress,
        ) { o, _ ->
            val id = o.int("stream_id")
            if (id < 0) null
            else Vod(
                id, o.str("name"), o.str("category_id"), o.str("stream_icon"),
                o.str("container_extension").ifBlank { "mp4" },
                o.long("added"), o.str("rating"),
            )
        }

    suspend fun series(c: Creds, progress: ((Int) -> Unit)? = null): List<Series> =
        stream(
            api(c, "get_series"),
            setOf("series_id", "name", "category_id", "cover", "plot", "last_modified", "rating", "genre"),
            progress,
        ) { o, _ ->
            val id = o.int("series_id")
            if (id < 0) null
            else Series(
                id, o.str("name"), o.str("category_id"), o.str("cover"), o.str("plot").take(400),
                o.long("last_modified"), o.str("rating"), o.str("genre"),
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
