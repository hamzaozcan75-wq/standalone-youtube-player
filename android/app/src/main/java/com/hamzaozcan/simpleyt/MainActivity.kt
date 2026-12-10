package com.hamzaozcan.simpleyt

import android.app.AlertDialog
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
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

            // DÜZELTME 1: BufferedReader okuma hatası giderildi
            val json = conn.inputStream.bufferedReader().use { it.readText() }

            val root = JsonParser.parseString(json).asJsonObject
            val streaming = root.getAsJsonObject("streamingData")
                ?: throw IOException("Video akışı bulunamadı.")
            val formats = streaming.getAsJsonArray("adaptiveFormats")
                ?: throw IOException("Format listesi bulunamadı.")

            var videoUrl: String? = null
            val videoPriority = listOf(136, 137, 135, 134, 133, 160)
            val videoUrls = mutableMapOf<Int, String>()

            val audioTracks = mutableListOf<YTAudioTrack>()
            val bestAudio = mutableMapOf<String, Pair<String, Int>>()
            val bestAudioTrack = mutableMapOf<String, JsonObject>()
            var fallbackDurationMs = 0L

            for (i in 0 until formats.size()) {
                val fmt = formats.get(i).asJsonObject
                val mime = fmt.get("mimeType")?.asString ?: continue
                val directUrl = fmt.get("url")?.asString ?: ""
                if (directUrl.isEmpty()) continue

                if (mime.startsWith("audio/")) {
                    val track = fmt.getAsJsonObject("audioTrack")
                    // DÜZELTME 2: Null-safety ve ifBlank sözdizimi düzeltildi
                    val id = track?.get("id")?.asString?.takeIf { it.isNotBlank() } ?: "default"
                    val itag = fmt.get("itag")?.asInt ?: 0
                    val bitrate = fmt.get("bitrate")?.asInt ?: 0
                    val score = (if (itag == 140) 1_000_000 else 0) + bitrate
                    val cur = bestAudio[id]
                    if (cur == null || cur.second < score) {
                        bestAudio[id] = directUrl to score
                        bestAudioTrack[id] = track ?: JsonObject()
                    }
                    if (fallbackDurationMs <= 0L) {
                        fallbackDurationMs = fmt.get("approxDurationMs")?.asString?.toLongOrNull() ?: 0L
                    }
                } else if (mime.startsWith("video/mp4")) {
                    val itag = fmt.get("itag")?.asInt ?: 0
                    videoUrls[itag] = directUrl
                }
            }

            // En öncelikli video itagını bul
            for (itag in videoPriority) {
                val cand = videoUrls[itag]
                if (cand != null) {
                    videoUrl = cand
                    break
                }
            }
            // DÜZELTME 3: values() yerine values özelliği kullanıldı
            videoUrl = videoUrl ?: videoUrls.values.firstOrNull()

            // Ses track'lerini oluştur
            for ((id, pair) in bestAudio) {
                val track = bestAudioTrack[id] ?: JsonObject()
                val name = track.get("displayName")?.asString?.takeIf { it.isNotBlank() } ?: "Ses"
                val isDefault = track.get("audioIsDefault")?.asBoolean ?: false
                audioTracks.add(YTAudioTrack(id, name, pair.first, isDefault))
            }
            if (audioTracks.isEmpty()) throw IOException("Bu videonun ses akışı bulunamadı.")

            val details = root.getAsJsonObject("videoDetails")
            val title = details?.get("title")?.asString ?: "YouTube"
            val durStr = details?.get("lengthSeconds")?.asString?.toLongOrNull() ?: 0L
            val durationMs = if (durStr > 0L) durStr * 1000L else fallbackDurationMs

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

        videoId = intent.getStringExtra("youtube_video_id") ?: ""
        if (videoId.isEmpty()) {
            finish()
            return
        }

        loadAndPlay()
    }

    private fun loadAndPlay() {
        // Ağ isteği ana iş parçacığını (UI) kilitlememesi için arka planda çalıştırılıyor
        Thread {
            try {
                val info = YouTubeStreamService.load(videoId)
                Log.d("YTPlayer", "Title: ${info.title} \vert{} Video:${info.videoUrl}")

                runOnUiThread {
                    audioTracks = info.audioTracks
                    currentTrack = audioTracks.firstOrNull { it.isDefault } ?: audioTracks.firstOrNull()

                    if (info.videoUrl.isNotEmpty()) {
                        val mediaItem = MediaItem.fromUri(info.videoUrl)
                        player.setMediaItem(mediaItem)
                        player.prepare()
                        player.playWhenReady = true

                        showAudioMenu()
                    } else {
                        Log.e("YTPlayer", "Video URL bulunamadı")
                        // DÜZELTME 4: Tanımsız statusView yerine Toast kullanıldı
                        Toast.makeText(this, "Video URL'si bulunamadı", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                Log.e("YTPlayer", "Yükleme hatası", e)
                runOnUiThread {
                    Toast.makeText(this, "Akış alınamadı: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun showAudioMenu() {
        if (audioTracks.size <= 1) {
            Toast.makeText(this, "Bu videoda fazla ses seçeneği yok", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = audioTracks.map { track ->
            (if (track.id == currentTrack?.id) "✓ " else "") + track.name
        }.toTypedArray()

        // DÜZELTME 5: setItems lambdasına (dialog, which) parametreleri eklendi
        AlertDialog.Builder(this)
            .setTitle("Ses")
            .setItems(labels) { _, which ->
                switchTrack(audioTracks[which])
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun switchTrack(track: YTAudioTrack) {
        currentTrack = track
        player.volume = 0f
