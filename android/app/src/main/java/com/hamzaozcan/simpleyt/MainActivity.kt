package com.hamzaozcan.simpleyt

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import org.json.JSONTokener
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

/**
 * YouTube akışını (video + ses parçaları) Innertube üzerinden çözer.
 * Web oynatıcı dublaj seslerini göstermediğinde yerel oynatıcı bu bilgiyi kullanır.
 */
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
        conn.connectTimeout = 20000
        conn.readTimeout = 20000
        conn.outputStream.write(body.toByteArray())

        val json = conn.inputStream.bufferedReader().use { it.readText() }
        val root = com.google.gson.JsonParser.parseString(json).asJsonObject
        val streaming = root.getAsJsonObject("streamingData")
            ?: throw Exception("Video akışı bulunamadı (video kullanılamıyor olabilir).")
        val formats = streaming.getAsJsonArray("adaptiveFormats")
            ?: throw Exception("Format bulunamadı.")

        var videoUrl: String? = null
        val videoPriority = listOf(136, 137, 135, 134, 133, 160, 18, 22)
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
            if (cand != null) {
                videoUrl = cand
                break
            }
        }
        videoUrl = videoUrl ?: videoUrls.values.firstOrNull()

        for ((id, pair) in bestAudio) {
            val track = bestAudioTrack[id] ?: com.google.gson.JsonObject()
            val name = track.get("displayName")?.asString?.takeIf { it.isNotBlank() } ?: "Ses"
            val isDefault = track.get("audioIsDefault")?.asBoolean ?: (id == "default")
            audioTracks.add(YTAudioTrack(id, name, pair.first, isDefault))
        }
        audioTracks.sortByDescending { it.isDefault }

        val details = root.getAsJsonObject("videoDetails")
        val title = details?.get("title")?.asString ?: "YouTube"
        val durStr = details?.get("lengthSeconds")?.asString?.toLongOrNull() ?: 0L
        val durationMs = if (durStr > 0L) durStr * 1000L else fallbackDurationMs

        return YTStreamInfo(videoId, title, durationMs, videoUrl ?: "", audioTracks)
    }
}

/**
 * Uygulamanın ana ekranı: gerçek YouTube mobil arayüzü (arama, oturum açma,
 * öneriler) WebView içinde çalışır. "Ses" düğmesi hem YouTube'un kendi ses
 * parçalarını hem de Innertube üzerinden çözülen dublajları seçmeyi sağlar.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var audioPill: TextView
    private val executor = Executors.newSingleThreadExecutor()
    private val popups = mutableListOf<WebView>()

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var desktopMode = false
    private var fetchingNative = false
    private var lastErrorUrl: String? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        // Telefon görüşmesi veya başka bir uygulama sesi: web videosunu duraklat.
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pauseWebPlayback()
        }
    }

    private val mobileHome = "https://m.youtube.com/"
    private val desktopHome = "https://www.youtube.com/"

    private val playerLookupScript = """
      function findPlayer(){
        var direct = [document.getElementById('movie_player'),
                      document.querySelector('.html5-video-player')];
        for (var i = 0; i < direct.length; i++) {
          var c = direct[i];
          if (c && typeof c.getAvailableAudioTracks === 'function') { return c; }
        }
        var hosts = [document.querySelector('ytd-player'),
                     document.querySelector('ytm-player')];
        for (var j = 0; j < hosts.length; j++) {
          var h = hosts[j];
          if (!h) { continue; }
          var p = null;
          try {
            p = (typeof h.getPlayer === 'function') ? h.getPlayer() : (h.player_ || null);
          } catch (e) {}
          if (p && typeof p.getAvailableAudioTracks === 'function') { return p; }
        }
        return null;
      }
      function audioTrackName(t){
        var name = '';
        try { name = t.displayName || t.name || ''; } catch (e) {}
        if (!name) {
          try {
            var info = t.getLanguageInfo();
            if (info && info.name) { name = info.name; }
          } catch (e) {}
        }
        if (!name) { try { name = t.languageCode || t.language || ''; } catch (e) {} }
        return name;
      }
    """

    private val audioTracksScript = """
    (function(){
      $playerLookupScript
      try {
        var p = findPlayer();
        var v = document.querySelector('video');
        var muted = v ? !!v.muted : false;
        var playing = v ? !v.paused : false;
        if (p) {
          var tracks = p.getAvailableAudioTracks() || [];
          var current = null;
          try { current = p.getAudioTrack(); } catch (e) {}
          var out = [];
          for (var i = 0; i < tracks.length; i++) {
            var selected = false;
            try {
              selected = !!(current && (current === tracks[i] ||
                         (current.id != null && current.id === tracks[i].id)));
            } catch (e) {}
            out.push({index: i, name: audioTrackName(tracks[i]) || ('Ses ' + (i + 1)),
                      selected: selected});
          }
          return JSON.stringify({mode: 'player', tracks: out, muted: muted, playing: playing});
        }
        if (v && v.audioTracks && v.audioTracks.length) {
          var native = [];
          for (var j = 0; j < v.audioTracks.length; j++) {
            var t = v.audioTracks[j];
            native.push({index: j, name: t.label || t.language || ('Ses ' + (j + 1)),
                         selected: !!t.enabled});
          }
          return JSON.stringify({mode: 'native', tracks: native, muted: muted, playing: playing});
        }
        return JSON.stringify({mode: 'none', tracks: [], muted: muted, playing: playing});
      } catch (e) {
        return JSON.stringify({mode: 'error', tracks: [], reason: String(e)});
      }
    })();
    """

    private val audioFocusBridgeScript = """
    (function(){
      if (window.__simpleYTBridgeReady) { return; }
      window.__simpleYTBridgeReady = true;
      window.__simpleYTPause = function(){
        try {
          var list = document.querySelectorAll('video');
          for (var i = 0; i < list.length; i++) {
            if (!list[i].paused) { list[i].pause(); }
          }
        } catch (e) {}
      };
      document.addEventListener('play', function(e){
        var t = e.target;
        if (!t || t.tagName !== 'VIDEO') { return; }
        if (t.offsetWidth < 200) { return; }
        try { SimpleYTBridge.onPlaybackStarted(); } catch (err) {}
      }, true);
    })();
    """

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        webView = try {
            createWebView()
        } catch (t: Throwable) {
            showFatal(t)
            return
        }
        root.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.addView(buildToolbar(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        setContentView(root)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        try {
            webView.loadUrl(mobileHome)
        } catch (t: Throwable) {
            showFatal(t)
        }
    }

    private fun showFatal(cause: Throwable) {
        val message = "Uygulama başlatılamadı.\n\n" +
            "Cihaz: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})\n" +
            "WebView: ${runCatching { WebSettings.getDefaultUserAgent(this) }.getOrDefault("?")}\n\n" +
            "Hata: ${cause.javaClass.simpleName}: ${cause.message}"
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.BLACK)
            textSize = 13f
            setPadding(32, 48, 32, 32)
            text = message
        }
        setContentView(view)
    }

    // ------------------------------------------------------------- web view

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(this)
        view.setBackgroundColor(Color.BLACK)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgent()
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
        }
        view.addJavascriptInterface(WebBridge(), "SimpleYTBridge")
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                return handleNavigation(uri)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                if (isFinishing || isDestroyed) return
                val failedUrl = request.url?.toString().orEmpty()
                if (failedUrl == lastErrorUrl) return
                lastErrorUrl = failedUrl
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Sayfa açılamadı")
                    .setMessage(
                        "YouTube sayfası yüklenemedi.\n\n" +
                            (error?.description?.toString().orEmpty())
                    )
                    .setPositiveButton("Yedek arama") { _, _ ->
                        startActivity(Intent(this@MainActivity, SearchActivity::class.java))
                    }
                    .setNegativeButton("Tekrar dene") { _, _ -> view?.reload() }
                    .show()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                lastErrorUrl = null
                // Ses odağı köprüsü: telefon araması veya başka uygulamanın sesi
                // başladığında web videosunu duraklatır (izin gerektirmez).
                view?.evaluateJavascript(audioFocusBridgeScript, null)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                val host = request?.origin?.host.orEmpty().lowercase()
                val trusted = host.endsWith("youtube.com") ||
                    host.endsWith("google.com") ||
                    host.endsWith("youtube-nocookie.com") ||
                    host.endsWith("googlevideo.com")
                if (!trusted) {
                    request?.deny()
                    return
                }
                val allowed = request?.resources?.filter {
                    it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                }?.toTypedArray() ?: emptyArray()
                if (allowed.isNotEmpty()) request?.grant(allowed) else request?.deny()
            }

            override fun onShowCustomView(
                view: View?,
                callback: WebChromeClient.CustomViewCallback?
            ) {
                val target = view ?: return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = target
                customViewCallback = callback
                audioPill.visibility = View.GONE
                root.addView(target, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT))
            }

            override fun onHideCustomView() {
                hideCustomView()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // Google oturum açma pencerelerini burada karşılıyoruz.
                val popup = createWebView()
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val uri = request?.url ?: return false
                        val host = uri.host.orEmpty().lowercase()
                        val staysInside = host.endsWith("youtube.com") ||
                            host.endsWith("google.com") ||
                            host.endsWith("gstatic.com") ||
                            host.endsWith("youtu.be") ||
                            host.endsWith("googleusercontent.com")
                        if (staysInside) return false
                        return try {
                            startActivity(Intent(Intent.ACTION_VIEW, uri))
                            true
                        } catch (e: Exception) {
                            false
                        }
                    }
                }
                popups.add(popup)
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                transport?.webView = popup
                resultMsg?.sendToTarget()
                return true
            }
        }
        return view
    }

    private fun userAgent(): String {
        if (desktopMode) {
            return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        }
        val default = try {
            WebSettings.getDefaultUserAgent(this)
        } catch (e: Exception) {
            ""
        }
        if (default.isBlank()) {
            return "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/100.0.0.0 Mobile Safari/537.36"
        }
        // "wv" imzası bazı Google sayfalarında "güvenli olmayan tarayıcı"
        // uyarısına yol açıyor; kaldırınca oturum açma sayfası açılıyor.
        return default.replace("; wv", "").replace(" wv", "")
    }

    private fun handleNavigation(uri: Uri): Boolean {
        val host = uri.host.orEmpty().lowercase()
        val scheme = uri.scheme.orEmpty().lowercase()
        if (scheme == "intent") {
            return try {
                val fallback = uri.getQueryParameter("S.browser_fallback_url")
                if (!fallback.isNullOrBlank()) {
                    webView.loadUrl(fallback)
                }
                true
            } catch (e: Exception) {
                true
            }
        }
        val internal = host.endsWith("youtube.com") || host.endsWith("youtu.be") ||
            host.endsWith("google.com") || host.endsWith("googleusercontent.com") ||
            host.endsWith("gstatic.com") || host.endsWith("googlevideo.com") ||
            host.endsWith("ggpht.com") || host.endsWith("youtube-nocookie.com")
        if (internal) return false
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        root.removeView(view)
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        audioPill.visibility = View.VISIBLE
    }

    // -------------------------------------------------------------- toolbar

    private fun buildToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            // Galaxy A3 küçük ekran için daha kompakt toolbar
            setPadding(Ui.dp(this@MainActivity, 2f), Ui.dp(this@MainActivity, 1f),
                Ui.dp(this@MainActivity, 2f), Ui.dp(this@MainActivity, 1f))
        }

        // Küçük ekran için daha küçük butonlar
        fun pill(label: String, size: Float, onClick: () -> Unit): TextView =
            Ui.text(this, label, size, Ui.TextPrimary, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 4f),
                    Ui.dp(this@MainActivity, 6f), Ui.dp(this@MainActivity, 4f))
                background = Ui.rounded(this@MainActivity, 0x33000000, 6f)
                setOnClickListener { onClick() }
            }

        bar.addView(pill("‹", 16f) { if (webView.canGoBack()) webView.goBack() })
        bar.addView(pill("›", 16f) { if (webView.canGoForward()) webView.goForward() })
        bar.addView(pill("⟳", 13f) { webView.reload() })
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        audioPill = pill("Ses", 11f) { openAudioMenu() }
        bar.addView(audioPill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = Ui.dp(this@MainActivity, 2f)
        })

        bar.addView(pill("⋮", 16f) { showPageMenu() })
        return bar
    }

    private fun showPageMenu() {
        val options = arrayOf(
            "Ana sayfa",
            "Arama (yedek ekran)",
            "Yerel oynatıcıda aç (dublaj)",
            if (desktopMode) "Mobil görünüme geç" else "Masaüstü görünüme geç",
            "Yenile",
            "Çıkış"
        )
        AlertDialog.Builder(this)
            .setTitle("YouTube")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> webView.loadUrl(if (desktopMode) desktopHome else mobileHome)
                    1 -> startActivity(Intent(this, SearchActivity::class.java))
                    2 -> openNativeForCurrentVideo()
                    3 -> toggleDesktopMode()
                    4 -> webView.reload()
                    5 -> finish()
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun toggleDesktopMode() {
        desktopMode = !desktopMode
        webView.settings.userAgentString = userAgent()
        webView.loadUrl(if (desktopMode) desktopHome else mobileHome)
        Ui.toast(this, if (desktopMode) "Masaüstü görünüm" else "Mobil görünüm")
    }

    // ---------------------------------------------------------------- audio

    private fun resetAudioPill() {
        audioPill.isEnabled = true
        audioPill.alpha = 1f
    }

    private fun openAudioMenu() {
        val url = webView.url
        val videoId = url?.let { extractVideoId(it) }
        if (videoId == null) {
            showMessage("Ses seçenekleri için önce bir YouTube videosu açın.")
            return
        }
        audioPill.isEnabled = false
        audioPill.alpha = 0.5f
        webView.evaluateJavascript(audioTracksScript) { raw ->
            val payload = decodeJsPayload(raw)
            val count = payload?.optJSONArray("tracks")?.length() ?: 0
            if (payload != null && count > 1) {
                resetAudioPill()
                presentWebAudioOptions(payload)
            } else {
                fetchNativeAudio(videoId, payload)
            }
        }
    }

    private fun decodeJsPayload(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return try {
            val value = JSONTokener(raw).nextValue()
            val text = when (value) {
                is String -> value
                is JSONObject -> value.toString()
                else -> return null
            }
            JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    private fun presentWebAudioOptions(payload: JSONObject) {
        val mode = payload.optString("mode", "none")
        val muted = payload.optBoolean("muted", false)
        val tracks = payload.optJSONArray("tracks")
        val count = tracks?.length() ?: 0
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        for (i in 0 until count) {
            val track = tracks?.optJSONObject(i) ?: continue
            val name = track.optString("name", "Ses ${i + 1}")
            val selected = track.optBoolean("selected", false)
            labels.add((if (selected) "✓ " else "") + name)
            actions.add { selectWebAudioTrack(mode, i, name) }
        }
        labels.add(if (muted) "Sesi aç" else "Sesi kapat")
        actions.add { setWebMuted(!muted) }

        AlertDialog.Builder(this)
            .setTitle("Ses")
            .setItems(labels.toTypedArray()) { _, which -> actions.getOrNull(which)?.invoke() }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun fetchNativeAudio(videoId: String, payload: JSONObject?) {
        if (fetchingNative) return
        fetchingNative = true
        currentPlaybackTime { positionMs ->
            executor.execute {
                var info: YTStreamInfo? = null
                var error: String? = null
                try {
                    info = YouTubeStreamService.load(videoId)
                } catch (e: Exception) {
                    error = e.message
                }
                val loaded = info
                val failure = error
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    fetchingNative = false
                    resetAudioPill()
                    when {
                        loaded == null -> showMessage(
                            "Ses bilgisi alınamadı: ${failure ?: "bilinmeyen hata"}")
                        loaded.audioTracks.size > 1 ->
                            presentNativeAudioOptions(loaded, positionMs)
                        else -> showMessage(
                            "Bu videoda tek ses parçası var. " +
                                "Dublajlı videolarda buradan dil seçebilirsiniz.")
                    }
                }
            }
        }
    }

    private fun presentNativeAudioOptions(info: YTStreamInfo, startMs: Long) {
        val labels = info.audioTracks.map { track ->
            (if (track.isDefault) "✓ " else "") + track.name
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Ses / Dublaj")
            .setMessage("Seçtiğiniz dil yerel oynatıcıda video ile eşitlenmiş olarak açılır.")
            .setItems(labels) { _, which ->
                val track = info.audioTracks.getOrNull(which) ?: return@setItems
                openNativePlayer(info, track, startMs)
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun openNativePlayer(info: YTStreamInfo, track: YTAudioTrack, startMs: Long) {
        audioPill.isEnabled = true
        audioPill.alpha = 1f
        // Web oynatıcı ile yerel oynatıcının aynı anda ses vermesini engelle.
        pauseWebPlayback()
        startActivity(Intent(this, YouTubeNativeActivity::class.java)
            .putExtra("videoId", info.videoId)
            .putExtra("trackId", track.id)
            .putExtra("startMs", startMs)
            .putExtra("title", info.title))
    }

    private fun openNativeForCurrentVideo() {
        val videoId = webView.url?.let { extractVideoId(it) }
        if (videoId == null) {
            showMessage("Önce bir YouTube videosu açın.")
            return
        }
        audioPill.isEnabled = false
        currentPlaybackTime { positionMs ->
            executor.execute {
                var info: YTStreamInfo? = null
                var error: String? = null
                try {
                    info = YouTubeStreamService.load(videoId)
                } catch (e: Exception) {
                    error = e.message
                }
                val loaded = info
                val failure = error
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    resetAudioPill()
                    if (loaded == null) {
                        showMessage("Video açılamadı: ${failure ?: "bilinmeyen hata"}")
                    } else if (loaded.audioTracks.isEmpty()) {
                        showMessage("Bu video için ses akışı bulunamadı.")
                    } else {
                        presentNativeAudioOptions(loaded, positionMs)
                    }
                }
            }
        }
    }

    private fun selectWebAudioTrack(mode: String, index: Int, name: String) {
        val script = """
        (function(){
          $playerLookupScript
          try {
            if ('$mode' === 'native') {
              var v = document.querySelector('video');
              if (!v || !v.audioTracks || $index >= v.audioTracks.length) { return 'no'; }
              for (var j = 0; j < v.audioTracks.length; j++) {
                v.audioTracks[j].enabled = (j === $index);
              }
              return 'ok';
            }
            var p = findPlayer();
            if (!p || typeof p.setAudioTrack !== 'function') { return 'no'; }
            var tracks = p.getAvailableAudioTracks() || [];
            if ($index < 0 || $index >= tracks.length) { return 'no'; }
            var v = document.querySelector('video');
            var time = 0;
            try {
              time = (typeof p.getCurrentTime === 'function')
                ? p.getCurrentTime() : (v ? v.currentTime : 0);
            } catch (err) {
              time = v ? v.currentTime : 0;
            }
            if (!isFinite(time) || time < 0) { time = 0; }
            p.setAudioTrack(tracks[$index], time);
            return 'ok';
          } catch (e) { return 'no'; }
        })();
        """
        webView.evaluateJavascript(script) { raw ->
            val ok = raw?.contains("ok") == true
            Ui.toast(this, if (ok) "Ses: $name" else "Ses parçası değiştirilemedi.")
        }
    }

    private fun setWebMuted(muted: Boolean) {
        val script = """
        (function(){
          var v = document.querySelector('video');
          if (!v) { return 'no'; }
          v.muted = ${if (muted) "true" else "false"};
          if (${if (muted) "false" else "true"}) { v.volume = 1; }
          return 'ok';
        })();
        """
        webView.evaluateJavascript(script) { raw ->
            val ok = raw?.contains("ok") == true
            Ui.toast(this, when {
                !ok -> "Ses durumu değiştirilemedi."
                muted -> "Ses kapatıldı."
                else -> "Ses açıldı."
            })
        }
    }

    private fun currentPlaybackTime(onResult: (Long) -> Unit) {
        val script = """
        (function(){
          var v = document.querySelector('video');
          if (!v) { return 0; }
          var t = v.currentTime;
          return (isFinite(t) && t > 0) ? t : 0;
        })();
        """
        webView.evaluateJavascript(script) { raw ->
            val seconds = raw?.trim('"')?.toDoubleOrNull() ?: 0.0
            onResult((seconds * 1000.0).toLong().coerceAtLeast(0L))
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
                    val index = parts.indexOfFirst {
                        it == "shorts" || it == "embed" || it == "live" || it == "v"
                    }
                    if (index >= 0) parts.getOrNull(index + 1) else null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun showMessage(message: String) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("Ses")
            .setMessage(message)
            .setPositiveButton("Tamam", null)
            .show()
    }

    // -------------------------------------------------------------- ses odağı

    @Suppress("DEPRECATION")
    private fun requestAudioFocus() {
        val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
            ?.also { audioManager = it } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            focusRequest = request
            am.requestAudioFocus(request)
        } else {
            am.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            am.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun pauseWebPlayback() {
        if (!this::webView.isInitialized) return
        webView.evaluateJavascript("window.__simpleYTPause && window.__simpleYTPause();", null)
    }

    private inner class WebBridge {
        @android.webkit.JavascriptInterface
        fun onPlaybackStarted() {
            runOnUiThread { requestAudioFocus() }
        }
    }

    // -------------------------------------------------------------- lifecycle

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (customView != null) {
            hideCustomView()
            return
        }
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onPause() {
        // Ses arka planda devam edebilsin diye WebView duraklatılmıyor.
        super.onPause()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            root.removeView(webView)
            webView.destroy()
        } catch (e: Exception) {
        }
        popups.forEach { popup ->
            try {
                popup.destroy()
            } catch (e: Exception) {
            }
        }
        popups.clear()
        abandonAudioFocus()
        super.onDestroy()
    }
}
