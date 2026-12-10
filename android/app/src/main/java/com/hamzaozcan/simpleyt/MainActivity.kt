package com.hamzaozcan.simpleyt

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class YTAudioTrack(
    val id: String,
    val name: String,
    val url: String,
    val isDefault: Boolean
)

data class YTStreamInfo(
    val videoId: String,
    val title: String,
    val durationMs: Long,
    val videoUrl: String,
    val audioTracks: List<YTAudioTrack>
)

object YouTubeStreamService {
    private const val YOUTUBE_API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    fun load(videoId: String): YTStreamInfo {
        val url = "https://www.youtube.com/youtubei/v1/player?key=$YOUTUBE_API_KEY&prettyPrint=false"
        val body = """{
          "context": {
            "client": {
              "clientName": "IOS",
              "clientVersion": "20.10.4",
              "hl": "tr",
              "gl": "TR",
              "deviceMake": "Apple",
              "deviceModel": "iPhone16,2",
              "osName": "iPhone",
              "osVersion": "18.1.0.22B83"
            }
          },
          "videoId": "$videoId",
          "contentCheckOk": true,
          "racyCheckOk": true
        }""".trimIndent()

        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Origin", "https://www.youtube.com")
            conn.setRequestProperty("X-Youtube-Client-Name", "5")
            conn.setRequestProperty("X-Youtube-Client-Version", "20.10.4")
            conn.setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9")
            conn.doOutput = true
            conn.outputStream.write(body.toByteArray())
            conn.connect()

            val reader = BufferedReader(InputStreamReader(conn.inputStream))
            val sb = StringBuilder()
            var line: String?
            while (line != null) { sb.append(line).readLine().also { line = it } }
            val json = sb.toString()

            val root = JsonParser.parseString(json).asJsonObject
            val streaming = root.getAsJsonObject("streamingData")
                ?: throw IOException("Video akışı bulunamadı.")
            val formats = streaming.getAsJsonArray("adaptiveFormats")

            var videoUrl: String? = null
            val videoPriority = listOf(136, 137, 135, 134, 133, 160)
            val videoUrls = mutableMapOf<Int, String>()

            val audioTracks = mutableListOf<YTAudioTrack>()
            val bestAudio = mutableMapOf<String, Pair<String, Int>>()
            val bestAudioTrack = mutableMapOf<String, JsonObject>()

            for (i in 0 until formats.size()) {
                val fmt = formats.get(i).asJsonObject
                val mime = fmt.get("mimeType").asString
                val directUrl = fmt.get("url").asString
                if (directUrl.isEmpty()) continue

                if (mime.startsWith("audio/")) {
                    val track = fmt.getAsJsonObject("audioTrack")
                    val id = track?.get("id").asString?.orEmpty().ifBlank("default")
                    if (audioTracks.any { it.id == id }) { /* already added */ }
                    val itag = fmt.get("itag").asInt
                    val score = (if (itag == 140) 1_000_000 else 0) + fmt.get("bitrate").asInt
                    val cur = bestAudio[id]
                    if (cur == null || cur.second < score) {
                        bestAudio[id] = directUrl to score
                        bestAudioTrack[id] = track ?: JsonObject()
                    }
                    if (durationMs <= 0) {
                        durationMs = fmt.get("approxDurationMs").asString?.toLongOrNull() ?: 0L
                    }
                } else if (mime.startsWith("video/mp4")) {
                    videoUrls[fmt.get("itag").asInt] = directUrl
                }
            }

            // En önceliği olan video itagını bul
            for (itag in videoPriority) {
                val cand = videoUrls[itag]
                if (cand != null) { videoUrl = cand; break }
            }
            videoUrl = videoUrl ?: videoUrls.values().firstOrNull()

            // Ses track'lerini finalize et
            for ((id, pair) in bestAudio) {
                val track = bestAudioTrack[id] ?: JsonObject()
                val name = track.get("displayName").asString?.takeIf { it.isNotBlank() } ?: "Ses"
                val isDefault = track.get("audioIsDefault").asBoolean
                audioTracks.add(YTAudioTrack(id, name, pair.first, isDefault))
            }
            if (audioTracks.isEmpty()) throw IOException("Bu videonun ses akışı bulunamadı.")

            val details = root.getAsJsonObject("videoDetails")
            val title = details?.get("title").asString ?: "YouTube"
            val durStr = details?.get("lengthSeconds").asString?.toLongOrNull() ?: 0L
            val durationMs = durStr * 1000L

            return YTStreamInfo(
                videoId = videoId,
                title = title,
                durationMs = durationMs,
                videoUrl = videoUrl ?: "",
                audioTracks = audioTracks
            )
        } catch (e: Exception) {
            throw IOException(e.message ?: "YouTube akışı alınamadı")
        }
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private var videoId: String = ""
    private var audioTracks: List<YTAudioTrack> = emptyList()
    private var currentTrack: YTAudioTrack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        playerView = findViewById(R.id.playerView)
        player = ExoPlayer.Builder(this).build()
        playerView.player = player

        // Intent'den video ID'sini al
        videoId = intent.getStringExtra("youtube_video_id") ?: ""
        if (videoId.isEmpty()) {
            finish()
            return
        }

        // Akışı yükle
        loadAndPlay()
    }

    private fun loadAndPlay() {
        try {
            val info = YouTubeStreamService.load(videoId)
            Log.d("YTPlayer", "Title: ${info.title} | Video: ${info.videoUrl}")

            audioTracks = info.audioTracks

            // Varsayılan (default) ses track'ini seç
            currentTrack = audioTracks.firstOrNull { it.isDefault }
            if (currentTrack == null) currentTrack = audioTracks.firstOrNull()

            // Video URL'si varsa player'a ata
            if (info.videoUrl.isNotEmpty()) {
                val mediaItem = MediaItem.fromUri(info.videoUrl)
                player.setMediaItem(mediaItem)
                player.prepare()
                player.playWhenReady = true

                // Audio track seçimini göster
                showAudioMenu()
            } else {
                Log.e("YTPlayer", "Video URL bulunamadı")
                statusView.text = "Video URL'si bulunamadı"
            }
        } catch (e: Exception) {
            Log.e("YTPlayer", "Yükleme hatası", e)
            statusView.text = "Akış alınamadı: ${e.message}"
        }
    }

    private fun showAudioMenu() {
        if (audioTracks.size <= 1) {
            Ui.toast(this, "Bu videoda fazla ses seçeneği yok")
            return
        }
        val labels = audioTracks.map { track ->
            (if (track.id == currentTrack?.id) "✓ " else "") + track.name
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Ses")
            .setItems(labels) { which ->
                switchTrack(audioTracks[which])
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun switchTrack(track: YTAudioTrack) {
        currentTrack = track
        // Video player'ı muted yap
        player.setVolume(0f)
        Ui.toast(this, "Ses: ${track.name}")
        // TODO: Gerçek uygulamada ayrı audio player başlatılıp sync edilmeli
        // Şimdilik video muted kalacak
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
    }
}