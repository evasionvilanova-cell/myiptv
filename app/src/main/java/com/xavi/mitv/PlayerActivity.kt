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
    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        creds = Prefs.creds(this) ?: run { finish(); return }
        if (Store.playlist.isEmpty()) { finish(); return }
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.player)
        overlay = findViewById(R.id.overlay)
        errorText = findViewById(R.id.error)
        index = intent.getIntExtra("index", 0).coerceIn(0, Store.playlist.size - 1)
    }

    override fun onStart() {
        super.onStart()
        createPlayer()
        play(Prefs.format(this))
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(hideOverlay)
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
                if (!triedAltFormat) {
                    // Si falla un formato, probamos el otro (TS <-> HLS)
                    triedAltFormat = true
                    play(if (Prefs.format(this@PlayerActivity) == "ts") "m3u8" else "ts")
                } else {
                    errorText.text = getString(R.string.play_error)
                    errorText.visibility = View.VISIBLE
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) errorText.visibility = View.GONE
            }
        })
        playerView.player = p
        player = p
    }

    private fun play(format: String) {
        val p = player ?: return
        val ch = Store.playlist.getOrNull(index) ?: return
        val builder = MediaItem.Builder().setUri(Xtream.streamUrl(creds, ch, format))
        if (format == "m3u8") builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(builder.build())
        p.prepare()
        p.playWhenReady = true
        showOverlay(ch)
    }

    private fun change(delta: Int) {
        val size = Store.playlist.size
        if (size == 0) return
        index = (index + delta).mod(size)
        triedAltFormat = false
        errorText.visibility = View.GONE
        play(Prefs.format(this))
    }

    private fun showOverlay(ch: Channel) {
        val cat = Store.categoryNames[ch.categoryId].orEmpty()
        overlay.text = if (cat.isEmpty()) "${ch.num}   ${ch.name}" else "${ch.num}   ${ch.name}\n$cat"
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 4000)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> { change(-1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP -> { change(+1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO -> {
                    Store.playlist.getOrNull(index)?.let { showOverlay(it) }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
