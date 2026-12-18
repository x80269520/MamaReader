package tw.mama.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private val history by lazy { JSONArray(prefs.getString("history", "[]") ?: "[]") }
    private var tapPages = false
    private val dialogContext: android.content.Context
        get() = if (palette == 2) android.view.ContextThemeWrapper(this, R.style.ReaderNightDialog) else this
    private fun alert() = AlertDialog.Builder(dialogContext,
        if (palette == 2) R.style.ReaderNightDialog else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun historyItem(url: String): JSONObject? =
        (0 until history.length()).asSequence().map { history.getJSONObject(it) }
            .firstOrNull { it.optString("url") == url }

    private fun persistHistory() {
        prefs.edit().putString("history", history.toString()).apply()
    }

    private fun discardClip(entry: JSONObject) {
        val url = entry.getString("url")
        val page = Story.parse(Uri.parse(url)) ?: return
        if (!page.local || book(url) != null || historyItem(url) != null ||
            (0 until removed.length()).any { removed.getJSONObject(it).optString("url") == url }) return
        getSharedPreferences("page_" + page.id, MODE_PRIVATE).edit().clear().apply()
    }

    private fun visit(url: String, name: String) {
        val now = System.currentTimeMillis()
        val b = book(url)
        b?.put("recent", now)
        val index = (0 until history.length()).firstOrNull { history.getJSONObject(it).optString("url") == url }
        val item = if (index == null) JSONObject().put("url", url) else history.remove(index) as JSONObject
        val title = b?.optString("title") ?: name.replace(Regex("""https?://\S+""", RegexOption.IGNORE_CASE), "").trim()
        history.put(item.put("title", title.ifBlank { "未命名網頁" }.take(120)).put("recent", now))
        if (history.length() > 30) discardClip(history.remove(0) as JSONObject)
        persistHistory()
        if (b != null) persistBooks()
    }

    private fun showHistory() {
        if (history.length() == 0) return note("還沒有閱讀紀錄")
        val entries = List(history.length()) { history.getJSONObject(history.length()-1-it) }
        val labels = entries.map { progressLabel(it) }.toTypedArray()
        alert().setTitle("最近閱讀（最多 30 頁）")
            .setItems(labels) { _, i -> openPage(entries[i].getString("url")) }
            .setNegativeButton("關閉", null)
            .setNeutralButton("清空紀錄") { _, _ ->
                alert().setTitle("清空閱讀紀錄？")
                    .setMessage("未存書籤的貼上文字也會刪除。書架不受影響。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空") { _, _ ->
                        while (history.length() > 0) discardClip(history.remove(0) as JSONObject)
                        persistHistory()
                        prefs.edit().remove("last").apply()
                    }.show()
            }.show()
    }

    private fun pasteText(initial: String) {
        val input = EditText(dialogContext).apply {
            hint = "貼上小說文字"
            minLines = 4
            maxLines = 9
            setText(initial)
        }
        val dialog = alert().setTitle("貼文字 · 只存於本機").setView(input)
            .setMessage("按閱讀後會保留在最近閱讀。想長期保留，請存書籤。")
            .setNegativeButton("取消", null).setPositiveButton("閱讀", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val body = input.text.toString().trim()
            if (body.isEmpty() || body.length > 300000) {
                input.error = "請貼上 1 至 30 萬字"
                return@setOnClickListener
            }
            val page = Story("clip-" + java.util.UUID.randomUUID(), 1)
            val title = body.lineSequence().first().substringBefore("://").take(22).trim().ifBlank { "貼上的文字" }
            getSharedPreferences("page_" + page.id, MODE_PRIVATE).edit()
                .putString("url", page.url).putString("body", body).putString("title", title).apply()
            dialog.dismiss()
            showStory(page)
        }
    }

    private fun tapSettings() {
        val hint = TextView(dialogContext).apply {
            text = "點擊翻頁\n點正文上方往前，下方往後。中間留給正常操作，仍可滑動。"
            textSize = 19f
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, 0)
        }
        alert().setCustomTitle(hint)
            .setSingleChoiceItems(arrayOf("開啟", "關閉"), if (tapPages) 0 else 1) { d, i ->
                tapPages = i == 0
                prefs.edit().putBoolean("tapPages", tapPages).apply()
                d.dismiss()
            }.show()
    }

    private var lastWebMovement = -1000L
    private var chapterLoad = false

    // In reading mode the page never receives the finger's down/up events.
    private fun protectWebTouches() {
        val detector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent): Boolean {
                web.flingScroll(0, 0)
                return true
            }

            override fun onScroll(first: android.view.MotionEvent?, e: android.view.MotionEvent,
                                  dx: Float, dy: Float): Boolean {
                web.scrollBy(0, dy.toInt())
                return true
            }

            override fun onFling(first: android.view.MotionEvent?, e: android.view.MotionEvent,
                                 vx: Float, vy: Float): Boolean {
                web.flingScroll(0, -vy.toInt())
                return true
            }

            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                if (!clean || !ready || story != null || web.width == 0 || web.height == 0 ||
                    e.downTime - lastWebMovement < 350 || isDestroyed) return true
                val page = web.url ?: return true
                val ticket = generation
                val x = e.x / web.width
                val y = e.y / web.height
                web.evaluateJavascript("($positionScript)(null,false,[$x,$y])") { raw ->
                    if (!clean || !ready || story != null || page != web.url || ticket != generation ||
                        isDestroyed || reminder != null || resting) return@evaluateJavascript
                    val hit = runCatching { JSONObject(raw) }.getOrNull() ?: return@evaluateJavascript
                    val target = hit.optString("chapterUrl")
                    if (target.isNotEmpty()) {
                        val next = Uri.parse(target)
                        val old = Uri.parse(page)
                        if (!valid(target) || next.scheme != old.scheme || next.authority != old.authority ||
                            next.userInfo != null || next.host.isNullOrBlank() || adHost(next.host.orEmpty()) ||
                            next.host.orEmpty().contains("shopee") || next.host == "shp.ee") return@evaluateJavascript
                        savePosition()
                        ready = false
                        chapterLoad = true
                        web.loadUrl(target)
                    } else if (tapPages && hit.optBoolean("text")) {
                        val dir = if (y < 0.333f) -1 else if (y > 0.667f) 1 else 0
                        web.scrollBy(0, (dir * web.height * 0.82).toInt())
                    }
                }
                return true
            }
        })
        web.setOnTouchListener { _, event ->
            if (!clean) false else {
                if (ready && story == null) detector.onTouchEvent(event)
                true
            }
        }
    }

    private var lastMovement = -1000L

    private fun nativeTaps() {
        val detector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                if (!tapPages || !ready || story == null || !paper.isShown) return false
                if (e.downTime - lastMovement < 350) return false
                if (e.y + paper.scrollY > textView.bottom) return false
                val dir = when {
                    e.y < paper.height / 3 -> -1
                    e.y > paper.height * 2 / 3 -> 1
                    else -> return false
                }
                paper.smoothScrollBy(0, (paper.height * 0.82).toInt() * dir)
                return true
            }
        })
        paper.setOnTouchListener { _, event ->
            if (tapPages) detector.onTouchEvent(event)
            false
        }
    }

    private val prefs by lazy { getSharedPreferences("reader", MODE_PRIVATE) }
    private lateinit var web: WebView
    private var story: Story? = null
    private var storyTitle: String? = null
    private var loaded: Story.Text? = null
    private var ready = false
    private val paper get() = findViewById<ScrollView>(R.id.paper)
    private val saveLater = Runnable { savePosition() }
    private var failedUrl: String? = null
    private var previousFrame: android.graphics.Bitmap? = null
    private val fallback get() = findViewById<ImageView>(R.id.previousFrame)

    private fun captureFrame() {
        if (!ready) return
        val source = if (story == null) web else paper
        if (source.width <= 0 || source.height <= 0 || !source.isShown) return
        val frame = android.graphics.Bitmap.createBitmap(source.width, source.height, android.graphics.Bitmap.Config.RGB_565)
        val canvas = android.graphics.Canvas(frame)
        canvas.drawColor(Color.parseColor(palettes[palette].first))
        canvas.translate(-source.scrollX.toFloat(), -source.scrollY.toFloat())
        source.draw(canvas)
        previousFrame = frame
    }

    private fun clearFailure() {
        failedUrl = null
        fallback.setImageDrawable(null)
        fallback.visibility = View.GONE
        findViewById<View>(R.id.retry).visibility = View.GONE
    }

    private fun failed(url: String, message: String) {
        if (story != null || !valid(url) || isDestroyed) return
        handler.removeCallbacks(settle)
        ready = false
        failedUrl = url
        fallback.setImageBitmap(previousFrame)
        fallback.visibility = View.VISIBLE
        findViewById<Button>(R.id.retry).apply {
            visibility = View.VISIBLE
            text = "$message · 點此重試"
            setOnClickListener {
                clearFailure()
                if (currentWeb != null) web.loadUrl(url) else openPage(url)
            }
        }
    }

    private var currentWeb: String? = null
    private var webBook: JSONObject? = null
    private val positionScript by lazy { assets.open("position.js").bufferedReader().use { it.readText() } }
    private val settle = Runnable { finishWebPage() }
    private var generation = 0
    private val textView get() = findViewById<TextView>(R.id.storyText)
    private val palettes = listOf(
        "#F6EFE2" to "#2C2623",
        "#E6EFE3" to "#233024",
        "#1E1E1E" to "#D8CFC2"
    )
    private var palette = 0
    private var zoom = 160
    @Volatile private var clean = true
    private val adHosts = listOf("doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "securepubads.g.doubleclick.net", "ads.pubmatic.com", "adnxs.com", "taboola.com", "outbrain.com",
        "imasdk.googleapis.com", "adsrvr.org", "popads.net", "popcash.net", "adsterra.com")

    private fun adHost(host: String): Boolean =
        adHosts.any { host == it || host.endsWith(".$it") }
    private val readerScript by lazy { assets.open("reader.js").bufferedReader().use { it.readText() } }
    private val books by lazy { JSONArray(prefs.getString("books", "[]") ?: "[]") }
    private val handler = Handler(Looper.getMainLooper())
    private val minute = 60_000L
    private var total = 0L
    private var session = 0L
    private var due = 35 * minute
    private var started: Long? = null
    private var resting = false
    private var resumed = false
    private var reminder: AlertDialog? = null
    private val alarm = Runnable {
        stopClock()
        startClock()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_main)
        web = findViewById(R.id.web)
        val scroll = View.OnScrollChangeListener { source, _, _, _, _ ->
            if (source === paper) lastMovement = SystemClock.uptimeMillis()
            if (source === web) lastWebMovement = SystemClock.uptimeMillis()
            findViewById<View>(R.id.lineCue).visibility = View.GONE
            if (ready) {
                handler.removeCallbacks(saveLater)
                handler.postDelayed(saveLater, 250)
            }
        }
        paper.setOnScrollChangeListener(scroll)
        paper.isSaveEnabled = false
        web.setOnScrollChangeListener(scroll)
        nativeTaps()
        protectWebTouches()
        tapPages = prefs.getBoolean("tapPages", true)
        palette = prefs.getInt("palette", 0).coerceIn(0, 2)
        zoom = prefs.getInt("zoom", 160).coerceIn(100, 250)
        resting = prefs.getBoolean("resting", false)
        total = prefs.getLong("total", 0L)
        session = prefs.getLong("session", 0L)
        due = prefs.getLong("due", 35 * minute)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = false
            textZoom = zoom
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                if (!clean || request.isForMainFrame) return null
                val uri = request.url
                val path = uri.path.orEmpty().lowercase()
                if (!adHost(uri.host.orEmpty().lowercase()) &&
                    !path.endsWith(".mp4") && !path.endsWith(".m3u8") && !path.endsWith(".webm")) return null
                return android.webkit.WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(byteArrayOf()))
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (valid(url)) stylePage()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (story != null || !valid(request.url.toString())) return true
                if ((resting || reminder != null) && request.isForMainFrame) return true
                if (!request.isForMainFrame) return false
                val host = request.url.host.orEmpty().lowercase()
                if (clean && (adHost(host) || chapterLoad || !request.isRedirect)) return true
                if (host.contains("shopee") || host == "shp.ee" || host.endsWith(".shp.ee")) return true
                if (Story.matches(request.url)) {
                    openPage(request.url.toString())
                    return true
                }
                return clean && !request.hasGesture() && host != view.url?.let { Uri.parse(it).host }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) failed(request.url.toString(), "網頁載入失敗，請檢查連線")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                if (request.isForMainFrame) failed(request.url.toString(), "網站回應 ${response.statusCode}")
            }

            override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                if (story == null && valid(url)) {
                    if (failedUrl != null && failedUrl != url) clearFailure()
                    captureFrame()
                    if (clean) {
                        web.alpha = 0f
                        handler.removeCallbacks(reveal)
                        handler.postDelayed(reveal, 3000)
                    }
                    ready = false
                    handler.removeCallbacks(settle)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (failedUrl != null || story != null || !valid(url) || url != view.url) return
                stylePage()
                queueWebPage()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (failedUrl == null && story == null && valid(url) && url != currentWeb && view.progress == 100) queueWebPage()
            }
        }
        findViewById<Button>(R.id.mode).setOnClickListener {
            story?.let { current ->
                if (current.local) showHistory() else showStory(current, refresh = true)
                return@setOnClickListener
            }
            if (!clean) setReadingMode(true)
            else if (web.url != null) alert().setTitle("要開啟原網頁嗎？")
                .setMessage("原網頁可能有廣告，點擊保護會暫時關閉。")
                .setNegativeButton("繼續安全閱讀", null)
                .setPositiveButton("看原文") { _, _ -> setReadingMode(false) }.show()
        }
        findViewById<Button>(R.id.back).setOnClickListener {
            val current = story
            if (current != null) {
                if (current.page > 1) showStory(current.copy(page = current.page - 1))
                else note("已經是第一頁了")
            } else if (web.canGoBack()) web.goBack() else note("已經是第一頁了")
        }
        findViewById<Button>(R.id.themeButton).setOnClickListener {
            alert().setTitle("選擇護眼底色")
                .setNeutralButton("點擊翻頁") { _, _ -> tapSettings() }
                .setSingleChoiceItems(arrayOf("護眼米黃", "柔和豆沙綠", "夜間暗色"), palette) { dialog, index ->
                    palette = index
                    prefs.edit().putInt("palette", index).apply()
                    applyColors()
                    dialog.dismiss()
                }.show()
        }
        findViewById<Button>(R.id.paste).setOnClickListener { paste() }
        findViewById<Button>(R.id.smaller).setOnClickListener { resize(-15) }
        findViewById<Button>(R.id.larger).setOnClickListener { resize(15) }
        findViewById<Button>(R.id.save).setOnClickListener { bookmark() }
        findViewById<Button>(R.id.shelf).setOnClickListener { shelf() }
        applyColors()
        if (state != null && web.restoreState(state) != null) {
            findViewById<View>(R.id.welcome).visibility = View.GONE
        } else if (state != null || !receive(intent)) {
            prefs.getString("last", null)?.let { openPage(it) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (story == null && failedUrl == null) web.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun valid(url: String): Boolean {
        val uri = Uri.parse(url)
        return uri.scheme?.lowercase() in listOf("http", "https") && !uri.host.isNullOrBlank()
    }

    private fun sharedLink(input: String): String {
        var url = input
        repeat(3) {
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase() ?: return url
            val field = when {
                host in setOf("l.facebook.com", "lm.facebook.com", "m.facebook.com", "www.facebook.com", "facebook.com")
                    && uri.path == "/l.php" -> "u"
                host in setOf("l.instagram.com", "l.threads.net", "l.threads.com") -> "u"
                host == "l.messenger.com" && uri.path == "/l.php" -> "u"
                host == "www.google.com" && uri.path == "/url" -> if (uri.getQueryParameter("url") != null) "url" else "q"
                else -> return url
            }
            val target = uri.getQueryParameter(field) ?: return url
            if (!valid(target) || Uri.parse(target).userInfo != null) return url
            url = target
        }
        return url
    }

    private fun extract(text: String): String? =
        Regex("""https?://[^\s<>"「」]+""", RegexOption.IGNORE_CASE).findAll(text)
            .map { it.value.trimEnd('。', '，', '！', '）', '》') }.filter { valid(it) }.map { sharedLink(it) }.firstOrNull()

    private fun receive(source: Intent): Boolean {
        if (source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        val url = when (source.action) {
            Intent.ACTION_VIEW -> source.dataString?.takeIf { valid(it) }
            Intent.ACTION_SEND -> extract(source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
                ?: source.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.let {
                    extract(it.text?.toString().orEmpty()) ?: it.uri?.toString()?.takeIf { u -> valid(u) }
                }
            else -> return false
        }
        if (url == null) {
            val text = source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
            if (source.action == Intent.ACTION_SEND && text.isNotBlank()) {
                pasteText(text)
                return true
            }
            note("找不到網址或文字")
            return false
        }
        openPage(url)
        return true
    }

    private fun setReadingMode(guarded: Boolean) {
        clean = guarded
        web.settings.setSupportMultipleWindows(clean)
        findViewById<Button>(R.id.mode).text = if (clean) "看原文" else "純文字"
        stylePage()
    }

    private fun openPage(input: String) {
        chapterLoad = false
        if (!clean) setReadingMode(true)
        Story.parse(Uri.parse(input))?.takeIf { it.local }?.let { showStory(it); return }
        val url = sharedLink(input)
        if (!valid(url)) return
        clearFailure()
        val uri = Uri.parse(url)
        if (Story.matches(uri)) {
            val target = Story.parse(uri) ?: return note("請貼上喵喵網的文章網址")
            showStory(target)
            return
        }
        savePosition()
        captureFrame()
        ready = false
        handler.removeCallbacks(settle)
        currentWeb = null
        webBook = null
        generation++
        story = null
        findViewById<View>(R.id.paper).visibility = View.GONE
        findViewById<Button>(R.id.mode).text = if (clean) "看原文" else "純文字"
        web.visibility = View.VISIBLE
        web.onResume()
        findViewById<View>(R.id.welcome).visibility = View.GONE
        web.loadUrl(url)
    }

    private fun showStory(target: Story, refresh: Boolean = false) {
        savePosition()
        val ticket = ++generation
        val saved = book(target.url)?.takeIf { it.optString("url") == target.url } ?: historyItem(target.url)
        fun display(result: Story.Text?) {
            if (ticket != generation || isDestroyed || isFinishing) return
            if (result == null) {
                alert().setTitle("讀不到第 ${target.page} 頁")
                    .setMessage("請檢查網路，或稍後再試。已保留原本的閱讀進度。")
                    .setPositiveButton("重試") { _, _ -> showStory(target, true) }
                    .setNegativeButton("取消", null).show()
                return
            }
            savePosition()
            val offset = if (story == target && ready) currentOffset() else saved?.optInt("offset") ?: 0
            ready = false
            handler.removeCallbacks(settle)
            currentWeb = null
            webBook = null
            clearFailure()
            previousFrame = null
            story = target
            web.stopLoading()
            web.loadUrl("about:blank")
            web.onPause()
            web.visibility = View.GONE
            findViewById<View>(R.id.welcome).visibility = View.GONE
            findViewById<Button>(R.id.mode).text = if (target.local) "紀錄" else "重讀"
            paper.visibility = View.VISIBLE
            val next = findViewById<Button>(R.id.nextPage)
            next.visibility = View.GONE
            loaded = result
            visit(target.url, result.title)
            prefs.edit().putString("last", target.url).apply()
            storyTitle = if (target.local) book(target.url)?.optString("title") ?: result.title else result.title + " · 第 ${target.page} 頁"
            textView.text = "$storyTitle\n\n${result.body}"
            if (result.more) {
                next.visibility = View.VISIBLE
                next.setOnClickListener { showStory(target.copy(page = target.page + 1)) }
            }
            restoreLine(offset, ticket)
        }
        val cache = getSharedPreferences("page_" + target.id, MODE_PRIVATE)
        if (target.local) {
            val body = cache.getString("body", null)
            if (body.isNullOrEmpty()) return note("找不到這篇文字")
            display(Story.Text(cache.getString("title", null) ?: "貼上的文字", body, false))
            return
        }
        if (!refresh && saved != null && cache.getString("url", null) == target.url) {
            val body = cache.getString("body", null)
            if (!body.isNullOrEmpty()) {
                display(Story.Text(cache.getString("title", null) ?: "小說", body, cache.getBoolean("more", false)))
                return
            }
        }
        Thread {
            val result = runCatching { target.load() }.getOrNull()
            runOnUiThread { display(result) }
        }.start()
    }

    private fun paste() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        val input = EditText(dialogContext).apply {
            hint = "https://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(extract(text).orEmpty())
            selectAll()
        }
        val dialog = alert().setTitle("貼上或輸入小說網址").setView(input)
            .setNeutralButton("貼文字") { _, _ -> pasteText(text) }
            .setNegativeButton("取消", null).setPositiveButton("開啟", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw = input.text.toString().trim()
            val url = extract(raw) ?: "https://$raw".takeIf {
                raw.contains('.') && !raw.contains("://") && raw.none(Char::isWhitespace) && valid(it)
            }
            if (url == null) input.error = "請先複製小說連結，再按「貼網址」"
            else {
                openPage(url)
                dialog.dismiss()
            }
        }
    }

    private fun resize(delta: Int) {
        if (zoom + delta !in 100..250) {
            note(if (delta > 0) "字已經最大了" else "字已經最小了")
            return
        }
        val offset = if (story != null && ready) currentOffset() else null
        zoom += delta
        if (story == null && ready && web.url != null) {
            val url = web.url
            val ticket = generation
            web.evaluateJavascript("($positionScript)(null)") { raw ->
                if (url != web.url || ticket != generation || isDestroyed) return@evaluateJavascript
                val pos = runCatching { JSONObject(raw) }.getOrNull()
                web.settings.textZoom = zoom
                if (pos != null) {
                    // A partly clipped line can vanish after reflow. Align its first
                    // visible character to the top, then save the new geometry.
                    pos.optJSONObject("mark")?.put("inset", 0)
                    web.postDelayed({
                        if (!isDestroyed && ticket == generation && url == web.url && ready) {
                            restoreWeb(pos)
                            handler.removeCallbacks(saveLater)
                            handler.postDelayed(saveLater, 280)
                        }
                    }, 300)
                }
            }
        } else web.settings.textZoom = zoom
        textView.textSize = zoom * 0.17f
        if (offset != null) restoreLine(offset, generation)
        prefs.edit().putInt("zoom", zoom).apply()
        note("字體 $zoom%")
    }

    private fun applyColors() {
        val (bg, fg) = palettes[palette]
        findViewById<View>(R.id.root).setBackgroundColor(Color.parseColor(bg))
        web.setBackgroundColor(Color.parseColor(bg))
        fallback.setBackgroundColor(Color.parseColor(bg))
        window.statusBarColor = Color.parseColor(bg)
        window.navigationBarColor = Color.parseColor(bg)
        window.decorView.systemUiVisibility = if (palette == 2) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        for (id in listOf(R.id.nextPage, R.id.retry)) {
            val button = findViewById<Button>(id)
            button.setTextColor(Color.parseColor(fg))
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                Color.parseColor(if (palette == 2) "#383633" else "#E0DCCB"))
        }
        textView.textSize = zoom * 0.17f
        textView.setTextColor(Color.parseColor(fg))
        for (id in listOf(R.id.welcome, R.id.back, R.id.mode, R.id.themeButton, R.id.paste,
            R.id.smaller, R.id.larger, R.id.save, R.id.shelf)) {
            findViewById<TextView>(id).setTextColor(Color.parseColor(fg))
        }
        if (web.url != null) stylePage()
    }

    private val reveal = Runnable { web.alpha = 1f }

    private fun stylePage() {
        if (story != null) return
        val (bg, fg) = palettes[palette]
        web.evaluateJavascript("($readerScript)($clean)", null)
        if (!clean) {
            reveal.run()
            web.evaluateJavascript("document.getElementById('mama-reader-style')?.remove()", null)
            return
        }
        web.evaluateJavascript("""
            (function(){
              var s=document.getElementById('mama-reader-style');
              if(!s){
                s=document.createElement('style');
                s.id='mama-reader-style';
                (document.head || document.documentElement).appendChild(s);
              }
              s.textContent='html,body,main,article,section,div,p,span,li,blockquote,header,footer,nav,table,td,h1,h2,h3,h4,h5,h6,a,b,strong,em,pre,input,textarea,button,select{' +
                'background-color:$bg!important;color:$fg!important;text-shadow:none!important;}' +
                'body,main,article,section,div,p,li,blockquote,pre{' +
                'line-height:1.9!important;letter-spacing:0.04em!important;font-family:sans-serif!important;}' +
                'a[href]{text-decoration:underline!important;}';
            })();
        """.trimIndent()) {
            if (!isDestroyed && web.alpha == 0f) {
                val page = web.url
                web.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        if (!isDestroyed && page == web.url) reveal.run()
                    }
                })
            }
        }
    }

    private fun queueWebPage() {
        ready = false
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, 450)
    }

    private fun follows(entry: JSONObject, url: String): Boolean {
        val old = Uri.parse(entry.getString("url"))
        val next = Uri.parse(url)
        if (old.scheme != next.scheme || old.authority != next.authority) return false
        val links = entry.optJSONObject("position")?.optJSONArray("links")
        if (links != null && (0 until links.length()).any { links.optString(it) == url }) return true
        // Numeric pagination is safe to group only with a stable book identifier.
        val paging = setOf("page", "p", "chapter", "chapter_id", "chapterId", "chapterid", "cid", "volumeNo", "episodeNo")
        fun stable(uri: Uri) = uri.queryParameterNames.filterNot { it in paging }
            .associateWith { uri.getQueryParameters(it) }
        if (old.path == next.path && stable(old) == stable(next) &&
            (old.pathSegments.size >= 2 || stable(old).isNotEmpty()) &&
            paging.any { old.getQueryParameter(it) != next.getQueryParameter(it) }) return true
        val pattern = Regex("""(?i)^(.+/(?:book|novel|read|story)/[^/]+/)(?:chapter[-_]?)?[0-9]+(?:[._-][0-9]+)?(?:\.html?)?/?$""")
        val prefix = pattern.matchEntire(old.toString().substringBefore('?'))?.groupValues?.get(1)
        return prefix != null && next.toString().substringBefore('?').let {
            pattern.matchEntire(it)?.groupValues?.get(1) == prefix
        } && stable(old) == stable(next)
    }

    private fun finishWebPage() {
        val url = web.url ?: return
        chapterLoad = false
        if (failedUrl != null || story != null || !valid(url)) return
        previousFrame = null
        val entry = book(url) ?: webBook?.takeIf { follows(it, url) }
        currentWeb = url
        webBook = entry
        prefs.edit().putString("last", url).apply()
        visit(url, web.title.orEmpty())
        if (entry != null && entry.optString("url") != url) {
            entry.put("url", url).remove("position")
            entry.put("y", 0)
            persistBooks()
            web.scrollTo(0, 0)
        }
        val location = entry?.takeIf { it.has("position") || it.has("y") } ?: historyItem(url)
        val pos = location?.optJSONObject("position")
        if (pos != null) restoreWeb(pos) else if (location?.has("y") == true) web.scrollTo(0, location.optInt("y"))
        val ticket = generation
        web.postDelayed({
            if (failedUrl == null && ticket == generation && currentWeb == url && web.url == url && story == null) {
                ready = true
                savePosition()
            }
        }, 220)
    }

    private fun restoreWeb(pos: JSONObject) {
        val anchor = JSONObject().put("index", pos.optInt("index"))
            .put("key", pos.optString("key")).put("lines", pos.optDouble("lines", 0.0))
            .put("top", pos.optDouble("top", 0.0)).put("mark", pos.optJSONObject("mark"))
        web.evaluateJavascript("($positionScript)($anchor)", null)
    }

    private fun progressLabel(entry: JSONObject): String {
        val title = entry.getString("title")
        val storyPage = Story.parse(Uri.parse(entry.getString("url")))
        if (storyPage?.local == true) return "$title\n貼上文字・第 ${entry.optInt("line", 1)} 行"
        if (storyPage != null) return "$title\n第 ${storyPage.page} 頁・第 ${entry.optInt("line", 1)} 行"
        val pos = entry.optJSONObject("position") ?: return title
        val chapter = pos.optString("chapter")
        val page = Regex("[0-9]{1,7}").find(pos.optString("page"))?.value
        val line = pos.optDouble("lines", 0.0).toInt().coerceAtLeast(0) + 1
        val parts = listOfNotNull(chapter.takeIf { it.isNotBlank() }, page?.let { "第 $it 頁" },
            "第 ${pos.optInt("index") + 1} 段", "段內第 $line 行")
        return title + "\n" + parts.joinToString("・")
    }

    private fun book(url: String): JSONObject? {
        val id = Story.parse(Uri.parse(url))?.id
        return (0 until books.length()).asSequence().map { books.getJSONObject(it) }
            .firstOrNull { if (id != null) it.optString("id") == id else it.optString("url") == url }
    }

    private fun persistBooks() {
        prefs.edit().putString("books", books.toString()).putString("removed", removed.toString()).apply()
    }

    private fun currentOffset(): Int {
        val layout = textView.layout ?: return 0
        val y = paper.scrollY - textView.top - textView.totalPaddingTop
        return layout.getLineStart(layout.getLineForVertical(y.coerceAtLeast(0)))
    }

    // Resolve the saved character after Android wraps the text for this screen and font.
    private fun restoreLine(offset: Int, ticket: Int) {
        ready = false
        paper.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                paper.viewTreeObserver.removeOnPreDrawListener(this)
                if (ticket != generation || story == null) return true
                val layout = textView.layout ?: return true
                val line = layout.getLineForOffset(offset.coerceIn(0, textView.length()))
                paper.scrollTo(0, if (line == 0) 0 else
                    textView.top + textView.totalPaddingTop + layout.getLineTop(line))
                ready = true
                savePosition()
                return true
            }
        })
        paper.requestLayout()
    }

    private fun savePosition() {
        handler.removeCallbacks(saveLater)
        if (!ready) return
        val current = story
        val url = current?.url ?: web.url ?: return
        val recent = historyItem(url)
        val stored = book(url)
        val entry = stored ?: recent ?: return
        if (current == null) {
            if (currentWeb != url) return
            webBook = stored
            recent?.put("y", web.scrollY)
            entry.put("y", web.scrollY)
            web.evaluateJavascript("($positionScript)(null)") { raw ->
                if (entry.optString("url") != url || currentWeb != url) return@evaluateJavascript
                val position = runCatching { JSONObject(raw) }.getOrNull() ?: return@evaluateJavascript
                entry.put("position", position)
                recent?.put("position", position)
                persistHistory()
                persistBooks()
            }
        } else {
            val page = loaded ?: return
            val offset = currentOffset()
            val line = textView.layout?.getLineForOffset(offset) ?: 0
            recent?.put("offset", offset)?.put("line", line + 1)
            entry.put("url", url).put("offset", offset).put("line", line + 1)
            val cache = getSharedPreferences("page_" + current.id, MODE_PRIVATE)
            if (cache.getString("url", null) != url || cache.getString("body", null) != page.body) {
                cache.edit().putString("url", url).putString("title", page.title)
                    .putString("body", page.body).putBoolean("more", page.more).apply()
            }
        }
        persistHistory()
        if (stored != null) persistBooks()
    }

    private val resetSave = Runnable { findViewById<Button>(R.id.save).text = "存書籤" }

    private fun bookmark() {
        if (story == null && !ready && web.url != null) return note("請等網頁載入")
        if (story != null && !ready) return note("請等正文載入")
        val url = story?.url ?: web.url?.takeIf { valid(it) } ?: return note("請先開啟小說")
        val title = (loaded?.takeIf { story != null }?.title ?: web.title.orEmpty())
            .replace(Regex("""https?://\S+""", RegexOption.IGNORE_CASE), "").trim()
            .ifBlank { "未命名小說 ${books.length() + 1}" }
        if (book(url) == null) {
            val entry = JSONObject().put("url", url).put("title", title)
            story?.let { entry.put("id", it.id) }
            entry.put("recent",System.currentTimeMillis())
            books.put(entry)
            persistBooks()
        }
        savePosition()
        val button = findViewById<Button>(R.id.save)
        button.text = "已存好"
        button.announceForAccessibility("已存到書架")
        handler.removeCallbacks(resetSave)
        handler.postDelayed(resetSave, 2200)
    }

    private fun rename(entry: JSONObject) {
        val input = EditText(dialogContext).apply {
            setSingleLine()
            setText(entry.getString("title"))
            selectAll()
        }
        val dialog = alert().setTitle("更改書名").setView(input)
            .setPositiveButton("儲存", null).setNegativeButton("取消", null)
            .setOnDismissListener { if (!isFinishing && !isDestroyed) shelf() }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            if (name.isBlank() || name.contains("://")) input.error = "請輸入書名"
            else {
                entry.put("title", name)
                historyItem(entry.getString("url"))?.put("title", name)
                persistHistory()
                persistBooks()
                dialog.dismiss()
            }
        }
    }

    private val removed by lazy { JSONArray(prefs.getString("removed", "[]") ?: "[]") }

    private fun shelf() {
        savePosition()
        val items = List(books.length()) { books.getJSONObject(books.length() - 1 - it) }
            .sortedWith(compareByDescending<JSONObject> { it.optBoolean("pin") }
                .thenByDescending { it.optLong("recent") })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dialog = alert().setTitle("點書名繼續閱讀")
            .setNeutralButton("管理", null)
            .setView(ScrollView(this).apply { addView(rows) })
            .setNegativeButton("關閉", null).create()
        fun action(label: String, block: () -> Unit) = Button(dialogContext).apply {
            text = label
            textSize = 17f
            setOnClickListener { dialog.dismiss(); block() }
        }
        val tools = LinearLayout(this)
        fun LinearLayout.cell(button: Button) {
            addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        tools.cell(action("匯出") { exportShelf() })
        tools.cell(action("匯入") { document(false) })
        tools.cell(action("復原") { recover() }.apply { isEnabled = removed.length() > 0 })
        val controls = mutableListOf<View>(tools)
        tools.visibility = View.GONE
        rows.addView(tools)
        val search = EditText(dialogContext).apply {
            hint = "搜尋書名"
            setSingleLine()
            isFocusableInTouchMode = true
        }
        val filterBar = LinearLayout(this)
        filterBar.addView(search, LinearLayout.LayoutParams(0,-2,1f))
        filterBar.addView(action("閱讀紀錄") { showHistory() })
        rows.addView(filterBar)
        val matches = mutableListOf<Pair<String, View>>()
        val noMatch = TextView(dialogContext).apply {
            text = "找不到這本書"
            textSize = 18f
            visibility = View.GONE
        }
        rows.addView(noMatch)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val query = s.toString().trim()
                var count = 0
                matches.forEach { (title, item) ->
                    val hit = title.contains(query, true)
                    item.visibility = if (hit) View.VISIBLE else View.GONE
                    if (hit) count++
                }
                noMatch.visibility = if (count == 0 && query.isNotEmpty()) View.VISIBLE else View.GONE
            }
        })
        if (items.isEmpty()) rows.addView(TextView(dialogContext).apply {
            text = "尚未加入小說。\n讀到喜歡的書，按「存書籤」就能放在這裡。"
            textSize = 19f
            setPadding(36, 36, 36, 36)
        })
        items.forEach { entry ->
            val title = action(progressLabel(entry)) { openPage(entry.getString("url")) }
            title.isAllCaps = false
            title.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            title.textSize = 21f
            title.minHeight = (72 * resources.displayMetrics.density).toInt()
            title.setOnLongClickListener { dialog.dismiss(); rename(entry); true }
            val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            matches.add(entry.getString("title") to group)
            group.addView(title)
            val actions = LinearLayout(this)
            val pinned = entry.optBoolean("pin")
            actions.cell(action(if (pinned) "取消置頂" else "置頂") {
                entry.put("pin", !pinned)
                persistBooks()
                shelf()
            })
            actions.cell(action("改名") { rename(entry) })
            actions.cell(action("移除") {
                alert().setTitle("移除這本書？")
                    .setMessage(entry.getString("title") + "\n可從書架復原最近移除的 20 本書。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("確認移除") { _, _ ->
                        val index = (0 until books.length()).firstOrNull { books.getJSONObject(it) === entry }
                        if (index != null) {
                            books.remove(index)
                            if (webBook === entry) webBook = null
                            removed.put(entry)
                            if (removed.length() > 20) discardClip(removed.remove(0) as JSONObject)
                            persistBooks()
                        }
                    }.setOnDismissListener { if (!isDestroyed && !isFinishing) shelf() }.show()
            })
            controls.add(actions)
            actions.visibility = View.GONE
            group.addView(actions)
            rows.addView(group)
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.show()
        val manage = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        manage.textSize = 18f
        manage.setOnClickListener {
            val show = tools.visibility == View.GONE
            controls.forEach { it.visibility = if (show) View.VISIBLE else View.GONE }
            manage.text = if (show) "完成" else "管理"
        }
    }

    private fun recover() {
        val labels = Array(removed.length()) { removed.getJSONObject(removed.length()-1-it).getString("title") }
        alert().setTitle("選擇要復原的書").setItems(labels) { _, i ->
            val index = removed.length()-1-i
            val e = removed.getJSONObject(index)
            if (book(e.getString("url")) == null) {
                books.put(e)
                removed.remove(index)
                persistBooks()
            } else note("這本書已在書架，保留目前進度")
        }.setNegativeButton("取消", null)
            .setOnDismissListener { if (!isDestroyed && !isFinishing) shelf() }.show()
    }

    private fun exportShelf() {
        if (books.length() == 0) return note("書架還是空的")
        alert().setTitle("匯出書架")
            .setMessage("備份含書名、網址、閱讀位置、短文字片段及收藏的貼上文字全文。檔案未加密，請存放在私人位置。")
            .setPositiveButton("選擇位置") { _, _ -> document(true) }
            .setNegativeButton("取消", null).show()
    }

    private fun document(write: Boolean) {
        val intent = Intent(if (write) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(if (write) "application/json" else "*/*")
        if (write) intent.putExtra(Intent.EXTRA_TITLE, "MamaReader-books.json")
        try {
            startActivityForResult(intent, if (write) 61 else 62)
        } catch (_: android.content.ActivityNotFoundException) { note("找不到系統檔案選擇器") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode !in 61..62 || resultCode != RESULT_OK) return
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
        val output = if (requestCode == 61) JSONObject().put("format", "MamaReader/1")
            .put("books", JSONArray(books.toString()).apply {
                for (i in 0 until length()) {
                    val item = getJSONObject(i)
                    val page = Story.parse(Uri.parse(item.getString("url"))) ?: continue
                    if (page.local) item.put("body",getSharedPreferences("page_" + page.id, MODE_PRIVATE).getString("body",""))
                }
            }).toString().toByteArray() else null
        Thread {
            val result = runCatching {
                if (output != null) {
                    require(output.size <= 8_388_608)
                    checkNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(output) }
                    null
                } else {
                    val buffer = java.io.ByteArrayOutputStream()
                    checkNotNull(contentResolver.openInputStream(uri)).use { stream ->
                        val chunk = ByteArray(8192)
                        while (true) {
                            val n = stream.read(chunk)
                            if (n < 0) break
                            require(buffer.size() + n <= 8_388_608)
                            buffer.write(chunk, 0, n)
                        }
                    }
                    ShelfBackup.parse(buffer.toString("UTF-8"))
                }
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                val incoming = result.getOrNull()
                when {
                    result.isFailure -> note(if (output == null) "匯入失敗，請選擇有效的書架備份（最多 8 MB）" else "匯出失敗，請檢查儲存空間")
                    incoming == null -> note("已匯出書架")
                    else -> {
                        val additions = incoming.filter { book(it.getString("url")) == null }
                        val preview = additions.take(5).joinToString("\n") { it.getString("title") }
                        alert().setTitle("匯入預覽")
                            .setMessage("新增 ${additions.size} 本，重複 ${incoming.size-additions.size} 本。重複時保留手機進度。\n\n$preview")
                            .setNegativeButton("取消", null).setPositiveButton("確認匯入") { _, _ ->
                                additions.forEach { item ->
                                    val url = item.getString("url")
                                    if (book(url) == null) {
                                        if (item.has("body")) {
                                            getSharedPreferences("page_" + item.getString("id"), MODE_PRIVATE).edit()
                                                .putString("url", url).putString("title", item.getString("title"))
                                                .putString("body", item.remove("body") as String).apply()
                                        }
                                        books.put(item)
                                    }
                                }
                                persistBooks()
                                shelf()
                            }.show()
                    }
                }
            }
        }.start()
    }

    private fun note(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        resumed = true
        startClock()
    }

    override fun onPause() {
        savePosition()
        resumed = false
        stopClock()
        super.onPause()
    }

    private fun persistTime() {
        prefs.edit().putBoolean("resting", resting).putLong("total", total).putLong("session", session).putLong("due", due).apply()
    }

    private fun stopClock() {
        handler.removeCallbacks(alarm)
        val start = started ?: return
        started = null
        val elapsed = SystemClock.uptimeMillis() - start
        total += elapsed
        session += elapsed
        persistTime()
    }

    private fun startClock() {
        if (!resumed || started != null || reminder != null) return
        if (resting) {
            showRest()
            return
        }
        if (session >= due) {
            showReminder()
            return
        }
        started = SystemClock.uptimeMillis()
        handler.postDelayed(alarm, due - session)
    }

    private fun markReadingLine() {
        if (!ready || isDestroyed) return
        val cue = findViewById<View>(R.id.lineCue)
        fun highlight(top: Int, height: Int) {
            if (height <= 0 || top + height <= 0) return
            cue.animate().cancel()
            cue.layoutParams = cue.layoutParams.apply { this.height = height }
            cue.translationY = top.toFloat()
            cue.setBackgroundColor(if (palette == 2) 0x42FFD670 else 0x38DA9100)
            cue.visibility = View.VISIBLE
            cue.alpha = 1f
            cue.animate().alpha(0f).setStartDelay(850).setDuration(550)
                .withEndAction { cue.visibility = View.GONE }.start()
        }
        if (story != null) {
            val layout = textView.layout ?: return
            val y = paper.scrollY - (textView.parent as View).paddingTop - textView.totalPaddingTop
            val line = layout.getLineForVertical(y.coerceAtLeast(0))
            val top = layout.getLineTop(line)
            highlight(top - y, layout.getLineBottom(line) - top)
        } else {
            val url = web.url
            val y = web.scrollY
            web.evaluateJavascript("($positionScript)(null,true)") { raw ->
                if (isDestroyed || story != null || web.url != url || web.scrollY != y) return@evaluateJavascript
                val box = runCatching { JSONObject(raw) }.getOrNull() ?: return@evaluateJavascript
                highlight((web.height * box.optDouble("y")).toInt(), (web.height * box.optDouble("h")).toInt())
            }
        }
    }

    private fun showRest() {
        val dialog = alert().setTitle("休息中")
            .setMessage("喝口水，看看遠方。\n\n休息好了，按「繼續閱讀」回到剛才的地方。")
            .setCancelable(false)
            .setPositiveButton("繼續閱讀") { _, _ ->
                resting = false
                persistTime()
                markReadingLine()
            }.create()
        reminder = dialog
        dialog.setOnDismissListener {
            reminder = null
            if (!isFinishing && !isDestroyed) startClock()
        }
        dialog.show()
        dialog.findViewById<TextView>(android.R.id.message)?.textSize = 22f
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).textSize = 22f
    }

    private fun showReminder() {
        savePosition()
        val ticket = generation
        val originalY = paper.scrollY
        val originalUrl = currentWeb
        var snapshot: JSONObject? = null
        if (story == null && ready && originalUrl != null) {
            web.evaluateJavascript("($positionScript)(null)") { raw ->
                snapshot = runCatching { JSONObject(raw) }.getOrNull()
            }
        }
        val message = TextView(dialogContext).apply {
            textSize = 23f
            val pad = (22 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            text = "您已經看了 " + session / minute + " 分鐘囉！\n\n起來伸伸腰，讓眼睛休息一下吧。"
        }
        val dialog = alert()
            .setView(ScrollView(this).apply { addView(message) })
            .setCancelable(false)
            .setPositiveButton("我知道了，休息一下") { _, _ ->
                resting = true
                session = 0L
                due = 35 * minute
            }
            .setNegativeButton("再看 5 分鐘") { _, _ -> due = session + 5 * minute }
            .create()
        reminder = dialog
        dialog.setOnDismissListener {
            reminder = null
            if (ticket == generation && ready && !isFinishing && !isDestroyed) {
                if (story != null) paper.scrollTo(0, originalY)
                else if (originalUrl == web.url) snapshot?.let { restoreWeb(it) }
            }
            persistTime()
            startClock()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).textSize = 18f
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).textSize = 18f
    }

    override fun onDestroy() {
        handler.removeCallbacks(saveLater)
        handler.removeCallbacks(settle)
        reminder?.dismiss()
        web.destroy()
        handler.removeCallbacks(resetSave)
        handler.removeCallbacks(reveal)
        super.onDestroy()
    }
}
