package com.hamzaozcan.simpleyt

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.JsonElement
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class YouTubeSearchItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val duration: String
)

/**
 * Web arayüzü açılamadığında (eski WebView / ağ sorunu) kullanılabilen yedek
 * arama ekranı. Innertube arama API'sini kullanır; sonuç seçilince dublaj
 * seçilebilen yerel oynatıcı açılır.
 */
class SearchActivity : AppCompatActivity() {

    private lateinit var input: EditText
    private lateinit var listView: ListView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val adapter = VideoAdapter()
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F0F0F.toInt())
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(this@SearchActivity, 8f), Ui.dp(this@SearchActivity, 8f),
                Ui.dp(this@SearchActivity, 8f), Ui.dp(this@SearchActivity, 8f))
        }

        bar.addView(Ui.text(this, "‹", 26f, Ui.TextPrimary, bold = true).apply {
            setPadding(Ui.dp(this@SearchActivity, 12f), 0,
                Ui.dp(this@SearchActivity, 12f), 0)
            setOnClickListener { finish() }
        })

        input = EditText(this).apply {
            hint = "YouTube'da ara"
            setHintTextColor(0xFF8A8A8A.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            setBackgroundColor(0xFF212121.toInt())
            setPadding(Ui.dp(this@SearchActivity, 12f), Ui.dp(this@SearchActivity, 8f),
                Ui.dp(this@SearchActivity, 12f), Ui.dp(this@SearchActivity, 8f))
        }
        bar.addView(input, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = Ui.dp(this@SearchActivity, 6f)
            marginEnd = Ui.dp(this@SearchActivity, 6f)
        })

        bar.addView(Ui.text(this, "Ara", 14f, Ui.TextPrimary, bold = true).apply {
            background = Ui.rounded(this@SearchActivity, 0xFFCC0000.toInt(), 6f)
            setPadding(Ui.dp(this@SearchActivity, 16f), Ui.dp(this@SearchActivity, 10f),
                Ui.dp(this@SearchActivity, 16f), Ui.dp(this@SearchActivity, 10f))
            setOnClickListener { doSearch() }
        })

        root.addView(bar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        progress = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progress, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        status = Ui.text(this, "Aramak istediğiniz videoyu yazın.", 14f, Ui.TextSecondary).apply {
            setPadding(Ui.dp(this@SearchActivity, 16f), Ui.dp(this@SearchActivity, 16f),
                Ui.dp(this@SearchActivity, 16f), Ui.dp(this@SearchActivity, 8f))
        }
        root.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        listView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            adapter = this@SearchActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                val item = this@SearchActivity.adapter.items.getOrNull(position)
                    ?: return@setOnItemClickListener
                openPlayer(item)
            }
        }
        root.addView(listView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    private fun openPlayer(item: YouTubeSearchItem) {
        startActivity(Intent(this, YouTubeNativeActivity::class.java)
            .putExtra("videoId", item.videoId)
            .putExtra("title", item.title))
    }

    private fun doSearch() {
        val query = input.text.toString().trim()
        if (query.isEmpty()) {
            Ui.toast(this, "Arama metni girin.")
            return
        }
        val directId = YouTubeLinkParser.videoId(query)
        if (directId != null) {
            openPlayer(YouTubeSearchItem(directId, query, "", ""))
            return
        }
        progress.visibility = View.VISIBLE
        status.text = "Aranıyor…"
        listView.visibility = View.GONE
        executor.execute {
            var results: List<YouTubeSearchItem> = emptyList()
            var error: String? = null
            try {
                results = YouTubeSearchService.search(query)
            } catch (e: Exception) {
                error = e.message
            }
            val found = results
            val failure = error
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                if (failure != null) {
                    status.text = "Arama başarısız: $failure"
                    return@runOnUiThread
                }
                adapter.submit(found)
                if (found.isEmpty()) {
                    status.text = "Sonuç bulunamadı."
                    listView.visibility = View.GONE
                } else {
                    status.text = "${found.size} sonuç"
                    listView.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private inner class VideoAdapter : BaseAdapter() {
        val items = mutableListOf<YouTubeSearchItem>()

        fun submit(newItems: List<YouTubeSearchItem>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): YouTubeSearchItem = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@SearchActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(this@SearchActivity, 16f), Ui.dp(this@SearchActivity, 12f),
                    Ui.dp(this@SearchActivity, 16f), Ui.dp(this@SearchActivity, 12f))
                addView(Ui.text(this@SearchActivity, "", 15f, Ui.TextPrimary, bold = true),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(Ui.text(this@SearchActivity, "", 12f, Ui.TextSecondary),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                setBackgroundColor(0xFF0F0F0F.toInt())
            }
            val item = items[position]
            (row.getChildAt(0) as TextView).apply {
                text = item.title
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.START
            }
            (row.getChildAt(1) as TextView).apply {
                val meta = listOf(item.channel, item.duration)
                    .filter { it.isNotBlank() }
                    .joinToString("  •  ")
                text = meta.ifBlank { "YouTube" }
                gravity = Gravity.START
            }
            return row
        }
    }
}

object YouTubeSearchService {
    private const val YOUTUBE_API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    fun search(query: String): List<YouTubeSearchItem> {
        val url = "https://www.youtube.com/youtubei/v1/search?key=$YOUTUBE_API_KEY&prettyPrint=false"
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
          "query": ${jsonEscape(query)}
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
        val root = com.google.gson.JsonParser.parseString(json)
        val out = mutableListOf<YouTubeSearchItem>()
        val seen = mutableSetOf<String>()
        collect(root, out, seen)
        return out
    }

    private fun jsonEscape(value: String): String {
        val builder = StringBuilder("\"")
        for (ch in value) {
            when (ch) {
                '"' -> builder.append("\\\"")
                '\\' -> builder.append("\\\\")
                '\n' -> builder.append("\\n")
                '\r' -> builder.append("\\r")
                '\t' -> builder.append("\\t")
                else -> builder.append(ch)
            }
        }
        builder.append("\"")
        return builder.toString()
    }

    private fun collect(
        element: JsonElement?,
        out: MutableList<YouTubeSearchItem>,
        seen: MutableSet<String>
    ) {
        if (element == null || out.size >= 40) return
        when {
            element.isJsonObject -> {
                val obj = element.asJsonObject
                val video = obj.getAsJsonObject("videoRenderer")
                if (video != null) {
                    val id = video.get("videoId")?.takeIf { it.isJsonPrimitive }?.asString
                    if (!id.isNullOrBlank() && seen.add(id)) {
                        out.add(
                            YouTubeSearchItem(
                                videoId = id,
                                title = textOf(video.getAsJsonObject("title")) ?: "Video",
                                channel = textOf(video.getAsJsonObject("ownerText"))
                                    ?: textOf(video.getAsJsonObject("longBylineText")) ?: "",
                                duration = textOf(video.getAsJsonObject("lengthText")) ?: ""
                            )
                        )
                    }
                }
                for ((_, value) in obj.entrySet()) {
                    collect(value, out, seen)
                }
            }

            element.isJsonArray -> {
                for (value in element.asJsonArray) {
                    collect(value, out, seen)
                }
            }
        }
    }

    private fun textOf(obj: com.google.gson.JsonObject?): String? {
        if (obj == null) return null
        obj.get("simpleText")?.takeIf { it.isJsonPrimitive }?.asString?.let { return it }
        val runs = obj.getAsJsonArray("runs") ?: return null
        val builder = StringBuilder()
        for (run in runs) {
            val text = run.takeIf { it.isJsonObject }
                ?.asJsonObject?.get("text")
                ?.takeIf { it.isJsonPrimitive }?.asString
            if (!text.isNullOrEmpty()) builder.append(text)
        }
        return builder.toString().ifBlank { null }
    }
}

object YouTubeLinkParser {
    private val patterns = listOf(
        Regex("""[?&]v=([A-Za-z0-9_-]{6,})"""),
        Regex("""youtu\.be/([A-Za-z0-9_-]{6,})"""),
        Regex("""youtube\.com/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{6,})""")
    )

    fun videoId(text: String): String? {
        val trimmed = text.trim()
        if (Regex("""^[A-Za-z0-9_-]{11}$""").matches(trimmed)) return trimmed
        for (pattern in patterns) {
            val match = pattern.find(trimmed)
            if (match != null) return match.groupValues.getOrNull(1)
        }
        return null
    }
}
