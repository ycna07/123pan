package com.ycna.pan123

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient
import java.io.File

/**
 * 全屏 Media3 播放页。媒体通过 HTTP 直链播放，并写入 512MB LRU 缓存。
 */
class PlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private var playerView: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        if (url.isBlank()) {
            Toast.makeText(this, "视频地址为空", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())

        val view = PlayerView(this)
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        view.setControllerShowTimeoutMs(3000)
        root.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        if (title.isNotBlank()) {
            val titleView = TextView(this).apply {
                text = title
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 15f
                setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
                gravity = Gravity.START
                setPadding(42, 44, 42, 24)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            root.addView(
                titleView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        setContentView(root)
        playerView = view

        val cacheFactory = CacheDataSource.Factory()
            .setCache(mediaCache(this))
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(OkHttpClient()))
        val mediaSource = DefaultMediaSourceFactory(cacheFactory)
            .createMediaSource(MediaItem.fromUri(url))

        val exoPlayer = ExoPlayer.Builder(this).build()
        exoPlayer.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        player = exoPlayer
        view.player = exoPlayer
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    this@PlayerActivity,
                    "播放失败：${error.errorCodeName}",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        playerView?.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        private const val CACHE_BYTES = 512L * 1024L * 1024L
        private var cache: SimpleCache? = null

        @Synchronized
        private fun mediaCache(context: android.content.Context): SimpleCache {
            cache?.let { return it }
            val directory = File(context.cacheDir, "media")
            directory.mkdirs()
            val created = SimpleCache(
                directory,
                LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
                StandaloneDatabaseProvider(context)
            )
            cache = created
            return created
        }
    }
}
