package com.xavi.mitv

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var creds: Creds
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var overlay: TextView
    private lateinit var errorText: TextView

    private var index = 0
    private var triedAltFormat = false
    private var resumePositionMs = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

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
        index = intent.getIntExtra("index", 0).coerceIn(0, Store.playlist.size - 1)

        if (!isLive) {
            // Películas y series: controles de pausa / avance / retroceso
            playerView.useController = true
            playerView.controllerShowTimeoutMs = 4000
            playerView.isFocusable = true
            playerView.requestFocus()
        }
    }

    override fun onStart() {
        super.onStart()
        createPlayer()
        play(Prefs.format(this), resumePositionMs)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(hideOverlay)
        player?.let { if (!isLive) resumePositionMs = it.currentPosition }
        player?.release()
        player = null
    }

    private fun createPlayer() {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Xtream.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)

        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    p.seekToDefaultPosition()
                    p.prepare()
                    return
                }
                if (isLive && !triedAltFormat) {
                    // Si falla un formato, probamos el otro (TS <-> HLS)
                    triedAltFormat = true
                    play(if (Prefs.format(this@PlayerActivity) == "ts") "m3u8" else "ts")
                } else {
                    errorText.text = getString(if (isLive) R.string.play_error else R.string.play_error_vod)
                    errorText.visibility = View.VISIBLE
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) errorText.visibility = View.GONE
                // Al acabar un episodio, pasa al siguiente
                if (state == Player.STATE_ENDED && !isLive && index < Store.playlist.size - 1) change(+1)
            }
        })
        playerView.player = p
        player = p
    }

    private fun play(format: String, startMs: Long = 0L) {
        val p = player ?: return
        val item = current ?: return
        val ch = item.liveChannel
        val url = if (ch != null) Xtream.streamUrl(creds, ch, format) else item.url ?: return
        val builder = MediaItem.Builder().setUri(url)
        if (url.endsWith(".m3u8")) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(builder.build())
        if (startMs > 0) p.seekTo(startMs)
        p.prepare()
        p.playWhenReady = true
        showOverlay(item)
    }

    private fun change(delta: Int) {
        val size = Store.playlist.size
        if (size == 0) return
        index = if (isLive) (index + delta).mod(size) else (index + delta).coerceIn(0, size - 1)
        triedAltFormat = false
        resumePositionMs = 0L
        errorText.visibility = View.GONE
        play(Prefs.format(this))
    }

    private fun showOverlay(item: PlayItem) {
        overlay.text = if (item.subtitle.isEmpty()) item.title else "${item.title}\n${item.subtitle}"
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 4000)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isLive && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> { change(-1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP -> { change(+1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO -> {
                    current?.let { showOverlay(it) }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
