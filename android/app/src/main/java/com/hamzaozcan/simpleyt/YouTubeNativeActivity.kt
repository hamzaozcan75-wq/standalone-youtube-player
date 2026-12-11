package com.hamzaozcan.simpleyt

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Web oynatıcı dublaj seslerini listeleyemediğinde devreye giren yerel oynatıcı.
 * İki ExoPlayer birlikte çalışır: sessiz video oynatıcı + seçilen dilde ses
 * oynatıcı. Konumları sürekli senkronize edilir, böylece dublaj seçimi gerçek
 * anlamda çalışır.
 */
class YouTubeNativeActivity : AppCompatActivity() {

    private lateinit var videoId: String
    private var trackId: String = ""
    private var startMs: Long = 0L
    private lateinit var title: String

    private var info: YTStreamInfo? = null
    private var currentTrack: YTAudioTrack? = null

    private var videoPlayer: ExoPlayer? = null
    private var audioPlayer: ExoPlayer? = null
    private var playerView: PlayerView? = null

    private lateinit var statusView: TextView
    private lateinit var controls: LinearLayout
    private lateinit var seekBar: SeekBar
    private lateinit var playButton: TextView
    private lateinit var timeLabel: TextView
    private lateinit var durationLabel: TextView
    private lateinit var audioButton: TextView

    private var isPlaying = false
    private var isSeeking = false
    private var applyingTrack = false
    private var didApplyStart = false
    private var isInPipMode = false
    private var isFullscreen = false

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            syncAndUpdate()
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Video oynarken ekranın kapanmasını engelle (izin gerektirmez).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        videoId = intent.getStringExtra("videoId").orEmpty()
        trackId = intent.getStringExtra("trackId").orEmpty()
        startMs = intent.getLongExtra("startMs", 0L)
        title = intent.getStringExtra("title").orEmpty().ifBlank { "YouTube" }
        if (videoId.isEmpty()) {
            finish()
            return
        }
        buildUi()
        load()
        handler.postDelayed(ticker, 500L)
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply {
            useController = false
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        root.addView(playerView)

        statusView = Ui.text(this, "YouTube akışı hazırlanıyor…", 15f, Ui.TextPrimary).apply {
            gravity = Gravity.CENTER
        }
        root.addView(statusView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xB3000000.toInt())
            setPadding(Ui.dp(this@YouTubeNativeActivity, 8f),
                Ui.dp(this@YouTubeNativeActivity, 8f),
                Ui.dp(this@YouTubeNativeActivity, 10f),
                Ui.dp(this@YouTubeNativeActivity, 8f))
        }
        val back = Ui.text(this, "‹", 26f, Ui.TextPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@YouTubeNativeActivity, 10f), 0,
                Ui.dp(this@YouTubeNativeActivity, 12f), Ui.dp(this@YouTubeNativeActivity, 2f))
            setOnClickListener { finish() }
        }
        top.addView(back)
        top.addView(Ui.text(this, title, 14f, Ui.TextPrimary, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xC9000000.toInt())
            setPadding(Ui.dp(this@YouTubeNativeActivity, 12f),
                Ui.dp(this@YouTubeNativeActivity, 10f),
                Ui.dp(this@YouTubeNativeActivity, 12f),
                Ui.dp(this@YouTubeNativeActivity, 10f))
        }

        val times = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeLabel = Ui.text(this, "0:00", 12f, Ui.TextSecondary)
        durationLabel = Ui.text(this, "0:00", 12f, Ui.TextSecondary).apply {
            gravity = Gravity.END
        }
        times.addView(timeLabel, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        times.addView(durationLabel)
        controls.addView(times)

        seekBar = SeekBar(this).apply {
            max = 1000
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int,
                                               fromUser: Boolean) {
                    if (fromUser) timeLabel.text = format(progress.toLong())
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {
                    isSeeking = true
                }

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    isSeeking = false
                    seekTo(bar?.progress?.toLong() ?: 0L)
                }
            })
        }
        controls.addView(seekBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        playButton = Ui.button(this, "❚❚", small = true).apply {
            setOnClickListener { togglePlay() }
        }
        row.addView(playButton, LinearLayout.LayoutParams(
            Ui.dp(this@YouTubeNativeActivity, 54f),
            ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(Ui.button(this, "-10 sn", small = true).apply {
            setOnClickListener { seekBy(-10_000L) }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(this@YouTubeNativeActivity, 6f)
        })
        row.addView(Ui.button(this, "+10 sn", small = true).apply {
            setOnClickListener { seekBy(10_000L) }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(this@YouTubeNativeActivity, 6f)
        })
        audioButton = Ui.button(this, "Ses", small = true).apply {
            setOnClickListener { showAudioTracks() }
        }
        row.addView(audioButton, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = Ui.dp(this@YouTubeNativeActivity, 6f)
        })
        row.addView(Ui.button(this, "Döndür", small = true).apply {
            setOnClickListener { toggleOrientation() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(this@YouTubeNativeActivity, 6f)
        })
        
        // Tam ekran butonu
        row.addView(Ui.button(this, "⛶", small = true).apply {
            setOnClickListener { toggleFullscreen() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(this@YouTubeNativeActivity, 6f)
        })
        
        // PiP butonu (Android 8.0+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && 
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            row.addView(Ui.button(this, "PiP", small = true).apply {
                setOnClickListener { enterPipMode() }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Ui.dp(this@YouTubeNativeActivity, 6f)
            })
        }
        controls.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = Ui.dp(this@YouTubeNativeActivity, 8f)
        })

        root.addView(controls, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
    }

    // -------------------------------------------------------------- yükleme

    private fun load() {
        executor.execute {
            var loaded: YTStreamInfo? = null
            var error: String? = null
            try {
                loaded = YouTubeStreamService.load(videoId)
            } catch (e: Exception) {
                error = e.message ?: "Akış çözümlenemedi."
            }
            val result = loaded
            val failure = error
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result == null) {
                    statusView.text = "Açılamadı: ${failure ?: "Bilinmeyen hata"}"
                    Ui.toast(this, "YouTube akışı açılamadı.")
                    return@runOnUiThread
                }
                info = result
                val track = result.audioTracks.firstOrNull { it.id == trackId }
                    ?: result.audioTracks.firstOrNull { it.isDefault }
                    ?: result.audioTracks.firstOrNull()
                if (track == null) {
                    statusView.text = "Bu video için ses akışı bulunamadı."
                    return@runOnUiThread
                }
                currentTrack = track
                startPlayback(result, track)
            }
        }
    }

    private fun dataSource() = DefaultHttpDataSource.Factory()
        .setUserAgent("com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)")
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(20_000)
        .setReadTimeoutMs(20_000)

    private fun buildVideoPlayer(info: YTStreamInfo): ExoPlayer {
        val player = ExoPlayer.Builder(this).build()
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            false)
        player.volume = 0f
        player.setMediaSource(
            ProgressiveMediaSource.Factory(dataSource())
                .createMediaSource(MediaItem.fromUri(info.videoUrl)))
        player.prepare()
        return player
    }

    private fun buildAudioPlayer(track: YTAudioTrack): ExoPlayer {
        val player = ExoPlayer.Builder(this).build()
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true)
        player.setMediaSource(
            ProgressiveMediaSource.Factory(dataSource())
                .createMediaSource(MediaItem.fromUri(track.url)))
        player.prepare()
        return player
    }

    private fun startPlayback(info: YTStreamInfo, track: YTAudioTrack) {
        statusView.visibility = View.VISIBLE
        statusView.text = "Yükleniyor…"

        if (info.videoUrl.isBlank()) {
            statusView.text = "Görüntü akışı bulunamadı, yalnızca ses oynatılacak."
        }

        val video = buildVideoPlayer(info)
        val audio = buildAudioPlayer(track)
        videoPlayer = video
        audioPlayer = audio
        playerView?.player = video

        if (startMs > 0) {
            video.seekTo(startMs)
            audio.seekTo(startMs)
        }

        video.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) {
                    onReadyState()
                }
                if (state == Player.STATE_ENDED && !applyingTrack) {
                    finish()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing || audioPlayer?.isPlaying == true
                updatePlayButton()
            }

            override fun onPlayerError(error: PlaybackException) {
                statusView.visibility = View.VISIBLE
                statusView.text = "Görüntü akışı okunamadı, ses devam ediyor."
            }
        })
        audio.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing || videoPlayer?.isPlaying == true
                updatePlayButton()
            }

            override fun onPlayerError(error: PlaybackException) {
                statusView.visibility = View.VISIBLE
                statusView.text = "Ses akışı okunamadı."
            }
        })

        if (startMs > 0) {
            // Hazır olmadan yapılan seek bazı çıkarıcılarda yutuluyor.
            video.seekTo(startMs)
            audio.seekTo(startMs)
        }
        video.playWhenReady = true
        audio.playWhenReady = true
        isPlaying = true
        updatePlayButton()
    }

    private fun onReadyState() {
        if (statusView.visibility == View.VISIBLE &&
            statusView.text == "Yükleniyor…") {
            statusView.visibility = View.GONE
        }
        if (!didApplyStart && startMs > 0) {
            didApplyStart = true
            videoPlayer?.seekTo(startMs)
            audioPlayer?.seekTo(startMs)
        }
        updateProgress()
    }

    // --------------------------------------------------------------- kontroller

    private fun togglePlay() {
        val video = videoPlayer ?: return
        val audio = audioPlayer ?: return
        if (video.isPlaying || audio.isPlaying) {
            video.pause()
            audio.pause()
            isPlaying = false
        } else {
            video.play()
            audio.play()
            isPlaying = true
        }
        updatePlayButton()
    }

    private fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        videoPlayer?.seekTo(target)
        audioPlayer?.seekTo(target)
        timeLabel.text = format(target)
    }

    private fun seekBy(deltaMs: Long) {
        val duration = info?.durationMs ?: 0L
        var target = currentPosition() + deltaMs
        if (target < 0) target = 0
        if (duration > 0 && target > duration) target = duration
        seekTo(target)
    }

    private fun currentPosition(): Long {
        val video = videoPlayer ?: return 0L
        val audio = audioPlayer
        val videoPos = video.currentPosition.coerceAtLeast(0L)
        if (audio == null) return videoPos
        val audioPos = audio.currentPosition.coerceAtLeast(0L)
        return if (video.playbackState == Player.STATE_READY) videoPos else audioPos
    }

    private fun updatePlayButton() {
        playButton.text = if (isPlaying) "❚❚" else "▶"
    }

    private fun syncAndUpdate() {
        val video = videoPlayer ?: return
        val audio = audioPlayer ?: return
        if (!applyingTrack &&
            video.playbackState == Player.STATE_READY &&
            audio.playbackState == Player.STATE_READY) {
            val videoPos = video.currentPosition
            val audioPos = audio.currentPosition
            if (abs(videoPos - audioPos) > 600L) {
                if (videoPos > audioPos) audio.seekTo(videoPos) else video.seekTo(audioPos)
            }
        }
        updateProgress()
    }

    private fun updateProgress() {
        val duration = info?.durationMs ?: 0L
        if (duration > 0) {
            durationLabel.text = format(duration)
            seekBar.max = duration.toInt().coerceAtLeast(1)
            val position = currentPosition()
            if (!isSeeking) {
                seekBar.progress = position.toInt().coerceIn(0, seekBar.max)
                timeLabel.text = format(position)
            }
        }
    }

    private fun showAudioTracks() {
        val loaded = info ?: return
        if (loaded.audioTracks.isEmpty()) {
            Ui.toast(this, "Bu videoda ses parçası yok.")
            return
        }
        val current = currentTrack
        val labels = loaded.audioTracks.map { track ->
            (if (track.id == current?.id) "✓ " else "") + track.name
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Ses / Dublaj")
            .setItems(labels) { _, which ->
                val track = loaded.audioTracks.getOrNull(which) ?: return@setItems
                switchTrack(track)
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun switchTrack(track: YTAudioTrack) {
        val video = videoPlayer ?: return
        val position = video.currentPosition.coerceAtLeast(0L)
        val wasPlaying = video.isPlaying || audioPlayer?.isPlaying == true
        val old = audioPlayer
        applyingTrack = true
        old?.release()
        audioPlayer = null

        val audio = buildAudioPlayer(track)
        audioPlayer = audio
        audio.seekTo(position)
        audio.playWhenReady = wasPlaying
        audio.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing || videoPlayer?.isPlaying == true
                updatePlayButton()
            }
        })
        currentTrack = track
        applyingTrack = false
        Ui.toast(this, "Ses: ${track.name}")
    }

    private fun toggleOrientation() {
        requestedOrientation =
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
    }

    // -------------------------------------------------------------- yaşam döngüsü

    private fun enableFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.hide(android.view.WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        }
        isFullscreen = true
    }

    private fun disableFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(true)
            window.insetsController?.show(android.view.WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
        isFullscreen = false
    }

    private fun toggleFullscreen() {
        if (isFullscreen) {
            disableFullscreen()
            Ui.toast(this, "Normal görünüm")
        } else {
            enableFullscreen()
            Ui.toast(this, "Tam ekran (çıkmak için ⛶)")
        }
        // Kontroller her zaman görünür kalır; aksi halde tam ekrandan
        // çıkış düğmesine erişilemiyordu.
        controls.visibility = View.VISIBLE
        if (isInPipMode) {
            controls.visibility = View.GONE
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            } catch (e: Exception) {
                Ui.toast(this, "PiP modu kullanılamıyor")
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            // PiP modunda kontrolleri gizle
            controls.visibility = View.GONE
            statusView.visibility = View.GONE
        } else {
            // Normal moda döndüğünde kontrolleri göster
            controls.visibility = View.VISIBLE
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Kullanıcı home tuşuna bastığında PiP moduna geç (Android 8.0+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            isPlaying && !isInPipMode) {
            enterPipMode()
        }
    }

    // -------------------------------------------------------------- yaşam döngüsü

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        playerView?.player = null
        videoPlayer?.release()
        videoPlayer = null
        audioPlayer?.release()
        audioPlayer = null
    }

    private fun format(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }
}
