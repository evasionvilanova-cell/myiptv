package com.xavi.mitv

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Creds(val server: String, val user: String, val pass: String)
data class Category(val id: String, val name: String)
data class Channel(val id: Int, val num: Int, val name: String, val categoryId: String)

/** Datos en memoria compartidos entre pantallas. */
object Store {
    var channels: List<Channel> = emptyList()
    var playlist: List<Channel> = emptyList()
    val categoryNames = HashMap<String, String>()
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
        conn.readTimeout = 60_000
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

    suspend fun login(c: Creds): Boolean {
        val o = JSONObject(get(api(c)))
        val ui = o.optJSONObject("user_info") ?: return false
        return ui.optInt("auth", 0) == 1
    }

    suspend fun categories(c: Creds): List<Category> {
        val body = get(api(c, "get_live_categories"))
        return withContext(Dispatchers.Default) {
            val arr = JSONArray(body)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
                Category(it.optString("category_id"), it.optString("category_name").trim())
            }
        }
    }

    suspend fun channels(c: Creds): List<Channel> {
        val body = get(api(c, "get_live_streams"))
        return withContext(Dispatchers.Default) {
            val arr = JSONArray(body)
            val out = ArrayList<Channel>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optInt("stream_id", -1)
                if (id < 0) continue
                out += Channel(id, o.optInt("num", i + 1), o.optString("name").trim(), o.optString("category_id"))
            }
            out
        }
    }

    fun streamUrl(c: Creds, ch: Channel, format: String): String =
        "${c.server}/live/${Uri.encode(c.user)}/${Uri.encode(c.pass)}/${ch.id}.$format"
}
