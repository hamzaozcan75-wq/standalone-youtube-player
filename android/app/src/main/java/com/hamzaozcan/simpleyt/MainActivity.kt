package com.hamzaozcan.simpleyt

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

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

        val json = conn.inputStream.bufferedReader().use { it.readText() }
        val root = com.google.gson.JsonParser.parseString(json).asJsonObject
        val streaming = root.getAsJsonObject("streamingData") ?: throw Exception("Video akışı bulunamadı.")
        val formats = streaming.getAsJsonArray("adaptiveFormats") ?: throw Exception("Format bulunamadı.")

        var videoUrl: String? = null
        val videoPriority = listOf(136, 137, 135, 134, 133, 160)
        val videoUrls = mutableMapOf<Int, String>()
        val audioTracks = mutableListOf<YTAudioTrack>()
        val bestAudio = mutableMapOf<String, Pair<String, Int>>()
        val bestAudioTrack = mutableMapOf<String, com.google.gson.JsonObject>()
        var fallbackDurationMs = 0L

        for (i in 0 until formats.size()) {
            val fmt = formats.get(i).asJsonObject
            val mime = fmt.get("mimeType")?.asString ?: continue
            val directUrl = fmt.get("url")?.asString ?: ""
            if (directUrl.isEmpty()) continue

            if (mime.startsWith("audio/")) {
                val track = fmt.getAsJsonObject("audioTrack")
                val id = track?.get("id")?.asString?.takeIf { it.isNotBlank() } ?: "default"
                val itag = fmt.get("itag")?.asInt ?: 0
                val bitrate = fmt.get("bitrate")?.asInt ?: 0
                val score = (if (itag == 140) 1_000_000 else 0) + bitrate
                val cur = bestAudio[id]
                if (cur == null || cur.second < score) {
                    bestAudio[id] = directUrl to score
                    bestAudioTrack[id] = track ?: com.google.gson.JsonObject()
                }
                if (fallbackDurationMs <= 0L) {
                    fallbackDurationMs = fmt.get("approxDurationMs")?.asString?.toLongOrNull() ?: 0L
                }
            } else if (mime.startsWith("video/mp4")) {
                videoUrls[fmt.get("itag")?.asInt ?: 0] = directUrl
            }
        }

        for (itag in videoPriority) {
            val cand = videoUrls[itag]
            if (cand != null) { videoUrl = cand; break }
        }
        videoUrl = videoUrl ?: videoUrls.values.firstOrNull()

        for ((id, pair) in bestAudio) {
            val track = bestAudioTrack[id] ?: com.google.gson.JsonObject()
            val name = track.get("displayName")?.asString?.takeIf { it.isNotBlank() } ?: "Ses"
            val isDefault = track.get("audioIsDefault")?.asBoolean ?: false
            audioTracks.add(YTAudioTrack(id, name, pair.first, isDefault))
        }

        val details = root.getAsJsonObject("videoDetails")
        val title = details?.get("title")?.asString ?: "YouTube"
        val durStr = details?.get("lengthSeconds")?.asString?.toLongOrNull() ?: 0L
        val durationMs = if (durStr > 0L) durStr * 1000L else fallbackDurationMs

        return YTStreamInfo(videoId, title, durationMs, videoUrl ?: "", audioTracks)
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var audioPill: TextView
    private val executor = Executors.newSingleThreadExecutor()

    private val audioTracksScript = """
    (function(){
        var v = document.querySelector('video');
        var muted = v ? !!v.muted : false;
        var playing = v ? !v.paused : false;
        return JSON.stringify({muted: muted, playing: playing});
    })();
    """

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                cacheMode = WebSettings.LOAD_DEFAULT
                userAgentString = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val host = uri.host.orEmpty().lowercase()
                    val internal = host.endsWith("youtube.com") || host.endsWith("youtu.be") ||
                            host.endsWith("google.com") || host.endsWith("gstatic.com") ||
                            host.endsWith("googlevideo.com") || host.endsWith("ggpht.com")
                    if (internal) return false
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        return true
                    } catch (e: Exception) {
                        return false
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {}
        }

        android.webkit.CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        root.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.addView(buildToolbar(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        setContentView(root)
        webView.loadUrl("https://m.youtube.com/")
    }

    private fun buildToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 2f),
                Ui.dp(this@MainActivity, 4f), Ui.dp(this@MainActivity, 2f))
        }

        fun pill(label: String, size: Float, onClick: () -> Unit): TextView =
            Ui.text(this, label, size, 0xFFFFFFFF.toInt(), bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(Ui.dp(this@MainActivity, 10f), Ui.dp(this@MainActivity, 6f),
                    Ui.dp(this@MainActivity, 10f), Ui.dp(this@MainActivity, 6f))
                setOnClickListener { onClick() }
            }

        bar.addView(pill("‹", 18f) { if (webView.canGoBack()) webView.goBack() })
        bar.addView(pill("›", 18f) { if (webView.canGoForward()) webView.goForward() })
        bar.addView(pill("⟳", 15f) { webView.reload() })
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        
        audioPill = pill("Ses", 13f) { openAudioMenu() }
        bar.addView(audioPill)

        bar.addView(pill("⌂", 16f) { webView.loadUrl("https://m.youtube.com/") })
        return bar
    }

    private fun openAudioMenu() {
        val url = webView.url ?: return
        val videoId = extractVideoId(url)
        if (videoId == null) {
            AlertDialog.Builder(this)
                .setTitle("Ses")
                .setMessage("Önce bir YouTube videosu açın.")
                .setPositiveButton("Tamam", null)
                .show()
            return
        }

        audioPill.isEnabled = false
        executor.execute {
            try {
                val info = YouTubeStreamService.load(videoId)
                runOnUiThread {
                    audioPill.isEnabled = true
                    if (info.audioTracks.size <= 1) {
                        Toast.makeText(this, "Bu videoda tek ses parçası var.", Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    val labels = info.audioTracks.map { it.name }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("Ses Seçenekleri")
                        .setItems(labels) { _, which ->
                            val track = info.audioTracks[which]
                            Toast.makeText(this, "Seçilen Ses: ${track.name}", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Kapat", null)
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    audioPill.isEnabled = true
                    AlertDialog.Builder(this)
                        .setTitle("Hata")
                        .setMessage("Sesler alınamadı: ${e.message}")
                        .setPositiveButton("Tamam", null)
                        .show()
                }
            }
        }
    }

    private fun extractVideoId(url: String): String? {
        return try {
            val uri = Uri.parse(url)
            uri.getQueryParameter("v")?.takeIf { it.length >= 6 } ?: run {
                val host = uri.host.orEmpty().lowercase()
                val parts = uri.pathSegments
                if (host == "youtu.be" || host.endsWith(".youtu.be")) {
                    parts.firstOrNull()
                } else {
                    val index = parts.indexOfFirst { it == "shorts" || it == "embed" || it == "live" || it == "v" }
                    if (index >= 0) parts.getOrNull(index + 1) else null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
