package com.xavi.mitv

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.util.Locale

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var overlay: TextView
    private lateinit var errorText: TextView
    private lateinit var tracksBtn: TextView

    private var index = 0
    private var triedAltFormat = false
    private var currentFormat = "ts"
    private var http: DefaultHttpDataSource.Factory? = null
    /** Identificaciones que probamos si el servidor rechaza la reproducción. */
    private val userAgents = listOf(
        Xtream.USER_AGENT,
        "IPTVSmartersPlayer",
        "VLC/3.0.20 LibVLC/3.0.20",
        "okhttp/4.12.0",
        "Mozilla/5.0 (Linux; Android 9; AFTMM) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36",
    )
    private var uaIndex = 0
    private var resumePositionMs = 0L
    private var askedResume = false
    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }
    private val saveTicker = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 10_000)
        }
    }

    companion object { const val TAG = "MiTV" }

    private val current: PlayItem? get() = Store.playlist.getOrNull(index)
    private val isLive: Boolean get() = current?.live == true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        if (Store.playlist.isEmpty()) { finish(); return }
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.player)
        overlay = findViewById(R.id.overlay)
        errorText = findViewById(R.id.error)
        tracksBtn = findViewById(R.id.tracks_btn)
        tracksBtn.setOnClickListener { showTracksDialog() }
        index = intent.getIntExtra("index", 0).coerceIn(0, Store.playlist.size - 1)

        if (!isLive) {
            // Películas y series: barra con pausa, avance, retroceso, idioma y subtítulos
            playerView.useController = true
            playerView.controllerShowTimeoutMs = 4000
            playerView.setShowSubtitleButton(true)
            playerView.setShowNextButton(false)
            playerView.setShowPreviousButton(false)
            playerView.isFocusable = true
            playerView.requestFocus()
            // Botón "Idioma y subtítulos" visible junto a la barra de progreso
            playerView.setControllerVisibilityListener(
                PlayerView.ControllerVisibilityListener { v -> tracksBtn.visibility = v }
            )
        }
    }

    override fun onStart() {
        super.onStart()
        createPlayer()
        val item = current ?: return
        val saved = Progress.get(this, item.key)
        if (!isLive && !askedResume && saved?.resumable == true) {
            askedResume = true
            AlertDialog.Builder(this)
                .setTitle(item.title)
                .setItems(
                    arrayOf(
                        getString(R.string.resume_from, Progress.format(saved.pos)),
                        getString(R.string.start_over),
                    )
                ) { _, which -> play(Prefs.format(this), if (which == 0) saved.pos else 0L) }
                .setOnCancelListener { finish() }
                .show()
            return
        }
        askedResume = true
        play(Prefs.format(this), resumePositionMs)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacksAndMessages(null)
        saveProgress()
        player?.let { if (!isLive) resumePositionMs = it.currentPosition }
        player?.release()
        player = null
    }

    private fun saveProgress() {
        val p = player ?: return
        val item = current ?: return
        val key = item.key ?: return
        if (item.live) return
        Progress.save(this, key, p.currentPosition, p.duration)
    }

    private fun createPlayer() {
        // Empieza con la identificación que funcionó la última vez
        uaIndex = userAgents.indexOf(Prefs.userAgent(this)).coerceAtLeast(0)
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgents[uaIndex])
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)

        // Usa decodificadores del sistema y, si hace falta, alternativos
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)

        val p = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .also { this.http = http }
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()

        // Idiomas preferidos (los últimos que elegiste; por defecto español)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(Prefs.audioLang(this) ?: "es")
            .apply {
                val sub = Prefs.subLang(this@PlayerActivity)
                if (sub == Prefs.SUBS_OFF) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                else if (sub != null) setPreferredTextLanguage(sub)
            }
            .build()

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    p.seekToDefaultPosition()
                    p.prepare()
                    return
                }
                val detail = (error.cause?.message ?: error.message ?: "").take(160)
                Log.w(TAG, "error ${error.errorCodeName} ua=${userAgents[uaIndex]} url=${current?.url}: $detail", error)
                if (isLive && !triedAltFormat) {
                    triedAltFormat = true
                    play(if (currentFormat == "ts") "m3u8" else "ts")
                } else if (uaIndex < userAgents.size - 1) {
                    // Probamos con otra identificación de reproductor
                    uaIndex++
                    http?.setUserAgent(userAgents[uaIndex])
                    triedAltFormat = false
        uaIndex = userAgents.indexOf(Prefs.userAgent(this)).coerceAtLeast(0)
        http?.setUserAgent(userAgents[uaIndex])
                    play(Prefs.format(this@PlayerActivity), if (isLive) 0L else p.currentPosition)
                } else {
                    errorText.text = getString(if (isLive) R.string.play_error else R.string.play_error_vod) +
                        "\n\n" + error.errorCodeName + "\n" + detail
                    errorText.visibility = View.VISIBLE
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                tracks.groups.forEach { g ->
                    for (i in 0 until g.length) if (g.isTrackSelected(i)) {
                        val f = g.getTrackFormat(i)
                        Log.i(TAG, "selected type=${g.type} lang=${f.language} mime=${f.sampleMimeType}")
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    errorText.visibility = View.GONE
                    Prefs.setUserAgent(this@PlayerActivity, userAgents[uaIndex])
                }
                if (state == Player.STATE_ENDED && !isLive) {
                    current?.key?.let { Progress.save(this@PlayerActivity, it, p.duration, p.duration) }
                    if (index < Store.playlist.size - 1) change(+1) else finish()
                }
            }
        })
        playerView.player = p
        player = p
        handler.postDelayed(saveTicker, 10_000)
    }

    private fun play(format: String, startMs: Long = 0L) {
        val p = player ?: return
        val item = current ?: return
        val ch = item.liveChannel
        currentFormat = format
        val url = if (ch != null) Xtream.streamUrl(creds, ch, format) else item.url ?: return
        val builder = MediaItem.Builder().setUri(url)
        if (url.endsWith(".m3u8")) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(builder.build())
        if (startMs > 0) p.seekTo(startMs)
        p.prepare()
        p.playWhenReady = true
        item.seriesId?.let { sid -> item.key?.let { Progress.markSeries(this, sid, it) } }
        showOverlay(item)
    }

    private fun change(delta: Int) {
        val size = Store.playlist.size
        if (size == 0) return
        saveProgress()
        index = if (isLive) (index + delta).mod(size) else (index + delta).coerceIn(0, size - 1)
        triedAltFormat = false
        resumePositionMs = 0L
        errorText.visibility = View.GONE
        play(Prefs.format(this))
    }

    private fun showOverlay(item: PlayItem) {
        val base = if (item.subtitle.isEmpty()) item.title else "${item.title}\n${item.subtitle}"
        overlay.text = if (item.live) base else base + "\n" + getString(R.string.menu_hint)
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 4000)
    }

    // ---------- Idioma y subtítulos ----------

    private fun langName(code: String?): String {
        if (code.isNullOrBlank() || code == "und") return getString(R.string.lang_unknown)
        val name = Locale(code).getDisplayLanguage(Locale("es"))
        return if (name.isBlank() || name == code) code.uppercase()
        else name.replaceFirstChar { it.titlecase(Locale("es")) }
    }

    /** Aplica el cambio y vuelve a cargar desde el mismo punto para que se note al momento. */
    private fun applyTracks(p: ExoPlayer, build: (androidx.media3.common.TrackSelectionParameters.Builder) -> Unit) {
        val b = p.trackSelectionParameters.buildUpon()
        build(b)
        p.trackSelectionParameters = b.build()
        if (!isLive) p.seekTo(p.currentPosition)
    }

    private fun codecName(mime: String?): String = when {
        mime == null -> ""
        mime.contains("ac3", true) && mime.contains("e", true) && mime.contains("eac3", true) -> "E-AC3"
        mime.contains("ac3", true) -> "AC3"
        mime.contains("dts", true) -> "DTS"
        mime.contains("mp4a", true) || mime.contains("aac", true) -> "AAC"
        mime.contains("mpeg", true) -> "MP3"
        mime.contains("opus", true) -> "Opus"
        mime.contains("subrip", true) -> "SRT"
        mime.contains("ssa", true) -> "ASS"
        mime.contains("pgs", true) -> "PGS"
        mime.contains("dvbsubs", true) -> "DVB"
        mime.contains("vtt", true) -> "VTT"
        else -> mime.substringAfter('/')
    }

    private fun showTracksDialog() {
        val p = player ?: return
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        val groups = p.currentTracks.groups

        // ----- Audio -----
        groups.filter { it.type == C.TRACK_TYPE_AUDIO }.forEach { g ->
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val supported = g.isTrackSupported(i)
                Log.i(TAG, "audio lang=${f.language} label=${f.label} mime=${f.sampleMimeType} ch=${f.channelCount} supported=$supported selected=${g.isTrackSelected(i)}")
                val extra = listOfNotNull(
                    f.label,
                    codecName(f.sampleMimeType).ifBlank { null },
                    if (f.channelCount > 2) "${f.channelCount} canales" else null,
                    if (!supported) getString(R.string.track_unsupported) else null,
                ).joinToString(" · ")
                val mark = if (g.isTrackSelected(i)) "✓ " else "    "
                labels += mark + getString(R.string.track_audio, langName(f.language)) +
                    if (extra.isNotEmpty()) "  ($extra)" else ""
                actions += {
                    if (!supported) {
                        Toast.makeText(this, R.string.track_unsupported_msg, Toast.LENGTH_LONG).show()
                    } else {
                        applyTracks(p) {
                            it.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                            it.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                        }
                        f.language?.let { l -> Prefs.setAudioLang(this, l) }
                        Toast.makeText(this, getString(R.string.track_changing, langName(f.language)), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // ----- Subtítulos -----
        val textGroups = groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val subsOff = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) ||
            textGroups.none { it.isSelected }
        labels += (if (subsOff) "✓ " else "    ") + getString(R.string.subs_off)
        actions += {
            applyTracks(p) { it.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true) }
            Prefs.setSubLang(this, Prefs.SUBS_OFF)
        }
        textGroups.forEach { g ->
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val supported = g.isTrackSupported(i)
                Log.i(TAG, "text lang=${f.language} label=${f.label} mime=${f.sampleMimeType} codecs=${f.codecs} supported=$supported selected=${g.isTrackSelected(i)}")
                val extra = listOfNotNull(
                    f.label,
                    codecName(f.sampleMimeType).ifBlank { null },
                    if (!supported) getString(R.string.track_unsupported) else null,
                ).joinToString(" · ")
                val mark = if (!subsOff && g.isTrackSelected(i)) "✓ " else "    "
                labels += mark + getString(R.string.track_subs, langName(f.language)) +
                    if (extra.isNotEmpty()) "  ($extra)" else ""
                actions += {
                    applyTracks(p) {
                        it.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        it.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                    }
                    f.language?.let { l -> Prefs.setSubLang(this, l) }
                }
            }
        }
        if (textGroups.isEmpty()) labels[labels.size - 1] = labels.last() + "   " + getString(R.string.no_subs_in_file)

        AlertDialog.Builder(this)
            .setTitle(R.string.tracks_title)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    // ---------- Mando ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            // Botón de menú (☰): idioma y subtítulos
            if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_CAPTIONS) {
                showTracksDialog()
                return true
            }
            if (isLive) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> { change(-1); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP -> { change(+1); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO -> {
                        current?.let { showOverlay(it) }
                        return true
                    }
                }
            } else if (!playerView.isControllerFullyVisible) {
                // Con la barra oculta: izquierda/derecha saltan, OK pausa
                val p = player
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        p?.seekBack(); playerView.showController(); return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        playerView.showController()
                        tracksBtn.visibility = View.VISIBLE
                        tracksBtn.requestFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        p?.seekForward(); playerView.showController(); return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        p?.let { it.playWhenReady = !it.playWhenReady }
                        playerView.showController()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
