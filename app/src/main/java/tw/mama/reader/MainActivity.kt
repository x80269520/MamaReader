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
    private val prefs by lazy { getSharedPreferences("reader", MODE_PRIVATE) }
    private lateinit var web: WebView
    private var story: Story? = null
    private var storyTitle: String? = null
    private var loaded: Story.Text? = null
    private var ready = false
    private val paper get() = findViewById<ScrollView>(R.id.paper)
    private val saveLater = Runnable { savePosition() }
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
    private var clean = true
    private val readerScript by lazy { assets.open("reader.js").bufferedReader().use { it.readText() } }
    private val books by lazy { JSONArray(prefs.getString("books", "[]") ?: "[]") }
    private val handler = Handler(Looper.getMainLooper())
    private val minute = 60_000L
    private var total = 0L
    private var session = 0L
    private var due = 35 * minute
    private var started: Long? = null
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
        val scroll = View.OnScrollChangeListener { _, _, _, _, _ ->
            if (ready) {
                handler.removeCallbacks(saveLater)
                handler.postDelayed(saveLater, 250)
            }
        }
        paper.setOnScrollChangeListener(scroll)
        paper.isSaveEnabled = false
        web.setOnScrollChangeListener(scroll)
        palette = prefs.getInt("palette", 0).coerceIn(0, 2)
        zoom = prefs.getInt("zoom", 160).coerceIn(100, 250)
        total = prefs.getLong("total", 0L)
        session = prefs.getLong("session", 0L)
        due = prefs.getLong("due", 35 * minute)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = zoom
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageCommitVisible(view: WebView, url: String) {
                if (valid(url)) stylePage()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (story != null || !valid(request.url.toString())) return true
                if (reminder != null && request.isForMainFrame) return true
                if (!request.isForMainFrame) return false
                val host = request.url.host.orEmpty().lowercase()
                if (host.contains("shopee") || host == "shp.ee" || host.endsWith(".shp.ee")) return true
                if (Story.matches(request.url)) {
                    openPage(request.url.toString())
                    return true
                }
                return clean && !request.hasGesture() && host != view.url?.let { Uri.parse(it).host }
            }

            override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                if (story == null && valid(url)) {
                    ready = false
                    handler.removeCallbacks(settle)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (story != null || !valid(url) || url != view.url) return
                stylePage()
                queueWebPage()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (story == null && valid(url) && url != currentWeb) queueWebPage()
            }
        }
        findViewById<Button>(R.id.mode).setOnClickListener {
            story?.let { current ->
                showStory(current, refresh = true)
                return@setOnClickListener
            }
            clean = !clean
            (it as Button).text = if (clean) "看原文" else "純文字"
            stylePage()
        }
        findViewById<Button>(R.id.back).setOnClickListener {
            val current = story
            if (current != null) {
                if (current.page > 1) showStory(current.copy(page = current.page - 1))
                else note("已經是第一頁了")
            } else if (web.canGoBack()) web.goBack() else note("已經是第一頁了")
        }
        findViewById<Button>(R.id.themeButton).setOnClickListener {
            AlertDialog.Builder(this).setTitle("選擇護眼底色")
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
        if (story == null) web.saveState(outState)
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
            note("找不到網址，請分享含有連結的文字")
            return false
        }
        openPage(url)
        return true
    }

    private fun openPage(input: String) {
        val url = sharedLink(input)
        if (!valid(url)) return
        val uri = Uri.parse(url)
        if (Story.matches(uri)) {
            val target = Story.parse(uri) ?: return note("請貼上喵喵網的文章網址")
            showStory(target)
            return
        }
        savePosition()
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
        ready = false
        loaded = null
        handler.removeCallbacks(settle)
        currentWeb = null
        webBook = null
        val saved = book(target.url)?.takeIf { it.optString("url") == target.url }
        val offset = saved?.optInt("offset") ?: 0
        val ticket = ++generation
        story = target
        storyTitle = null
        web.stopLoading()
        web.loadUrl("about:blank")
        web.onPause()
        web.visibility = View.GONE
        findViewById<View>(R.id.welcome).visibility = View.GONE
        findViewById<Button>(R.id.mode).text = "重讀"
        val paper = findViewById<ScrollView>(R.id.paper)
        paper.visibility = View.VISIBLE
        paper.scrollTo(0, 0)
        textView.text = "正在讀取第 ${target.page} 頁…"
        val next = findViewById<Button>(R.id.nextPage)
        next.visibility = View.GONE
        fun display(result: Story.Text?) {
            if (ticket != generation || isDestroyed || isFinishing) return
            if (result == null) {
                textView.text = "暫時讀不到正文，請按上方「重讀」。"
                return
            }
            loaded = result
            prefs.edit().putString("last", target.url).apply()
            storyTitle = result.title + " · 第 ${target.page} 頁"
            textView.text = "$storyTitle\n\n${result.body}"
            if (result.more) {
                next.visibility = View.VISIBLE
                next.setOnClickListener { showStory(target.copy(page = target.page + 1)) }
            }
            restoreLine(offset, ticket)
        }
        val cache = getSharedPreferences("page_" + target.id, MODE_PRIVATE)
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
        val input = EditText(this).apply {
            hint = "https://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(extract(text).orEmpty())
            selectAll()
        }
        val dialog = AlertDialog.Builder(this).setTitle("貼上或輸入小說網址").setView(input)
            .setNegativeButton("取消", null).setPositiveButton("開啟", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw = input.text.toString().trim()
            val url = extract(raw) ?: "https://$raw".takeIf {
                raw.contains('.') && !raw.contains("://") && raw.none(Char::isWhitespace) && valid(it)
            }
            if (url == null) input.error = "請輸入有效的網頁網址"
            else {
                openPage(url)
                dialog.dismiss()
            }
        }
    }

    private fun resize(delta: Int) {
        val offset = if (story != null && ready) currentOffset() else null
        zoom = (zoom + delta).coerceIn(100, 250)
        if (story == null && ready && web.url != null) {
            val url = web.url
            val ticket = generation
            web.evaluateJavascript("($positionScript)(null)") { raw ->
                if (url != web.url || ticket != generation || isDestroyed) return@evaluateJavascript
                val pos = runCatching { JSONObject(raw) }.getOrNull()
                web.settings.textZoom = zoom
                if (pos != null) web.postDelayed({
                    if (!isDestroyed && ticket == generation && url == web.url) restoreWeb(pos)
                }, 200)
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
        textView.textSize = zoom * 0.17f
        textView.setTextColor(Color.parseColor(fg))
        for (id in listOf(R.id.welcome, R.id.back, R.id.mode, R.id.themeButton, R.id.paste,
            R.id.smaller, R.id.larger, R.id.save, R.id.shelf)) {
            findViewById<TextView>(id).setTextColor(Color.parseColor(fg))
        }
        if (web.url != null) stylePage()
    }

    private fun stylePage() {
        if (story != null) return
        val (bg, fg) = palettes[palette]
        web.evaluateJavascript("($readerScript)($clean)", null)
        if (!clean) {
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
        """.trimIndent(), null)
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
        if (story != null || !valid(url)) return
        val entry = book(url) ?: webBook?.takeIf { follows(it, url) }
        currentWeb = url
        webBook = entry
        prefs.edit().putString("last", url).apply()
        if (entry == null) {
            ready = true
            return
        }
        if (entry.optString("url") != url) {
            entry.put("url", url).remove("position")
            entry.put("y", 0)
            persistBooks()
            web.scrollTo(0, 0)
        }
        val pos = entry.optJSONObject("position")
        if (pos != null) restoreWeb(pos) else web.scrollTo(0, entry.optInt("y"))
        val ticket = generation
        web.postDelayed({
            if (ticket == generation && currentWeb == url && web.url == url && story == null) {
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
        prefs.edit().putString("books", books.toString()).apply()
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
        val entry = book(url) ?: return
        if (current == null) {
            if (currentWeb != url) return
            webBook = entry
            entry.put("y", web.scrollY)
            web.evaluateJavascript("($positionScript)(null)") { raw ->
                if (entry.optString("url") != url || currentWeb != url) return@evaluateJavascript
                val position = runCatching { JSONObject(raw) }.getOrNull() ?: return@evaluateJavascript
                entry.put("position", position)
                persistBooks()
            }
        } else {
            val page = loaded ?: return
            val offset = currentOffset()
            val line = textView.layout?.getLineForOffset(offset) ?: 0
            entry.put("url", url).put("offset", offset).put("line", line + 1)
            val cache = getSharedPreferences("page_" + current.id, MODE_PRIVATE)
            if (cache.getString("url", null) != url || cache.getString("body", null) != page.body) {
                cache.edit().putString("url", url).putString("title", page.title)
                    .putString("body", page.body).putBoolean("more", page.more).apply()
            }
        }
        persistBooks()
    }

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
            books.put(entry)
            persistBooks()
        }
        savePosition()
        note("已存到書架，之後會自動記住進度")
    }

    private fun rename(entry: JSONObject) {
        val input = EditText(this).apply {
            setSingleLine()
            setText(entry.getString("title"))
            selectAll()
        }
        val dialog = AlertDialog.Builder(this).setTitle("更改書名").setView(input)
            .setPositiveButton("儲存", null).setNegativeButton("取消", null)
            .setOnDismissListener { if (!isFinishing && !isDestroyed) shelf() }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            if (name.isBlank() || name.contains("://")) input.error = "請輸入書名"
            else {
                entry.put("title", name)
                persistBooks()
                dialog.dismiss()
            }
        }
    }

    private fun shelf() {
        savePosition()
        if (books.length() == 0) return note("書架還是空的，點「存書籤」加入小說")
        val items = List(books.length()) { books.getJSONObject(books.length() - 1 - it) }
        val labels = items.map { progressLabel(it) }.toTypedArray()
        val dialog = AlertDialog.Builder(this).setTitle("我的書架 · 長按改名")
            .setItems(labels) { _, i -> openPage(items[i].getString("url")) }
            .setNegativeButton("關閉", null).show()
        dialog.listView.setOnItemLongClickListener { _, _, i, _ ->
            dialog.dismiss()
            rename(items[i])
            true
        }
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
        prefs.edit().putLong("total", total).putLong("session", session).putLong("due", due).apply()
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
        if (session >= due) {
            showReminder()
            return
        }
        started = SystemClock.uptimeMillis()
        handler.postDelayed(alarm, due - session)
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
        val message = TextView(this).apply {
            textSize = 23f
            val pad = (22 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            text = "您已經看了 " + session / minute + " 分鐘囉！\n\n起來喝口水、伸伸懶腰，看看遠方，讓眼睛休息一下吧。\n\n累計閱讀 " + total / minute + " 分鐘"
        }
        val dialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(message) })
            .setCancelable(false)
            .setPositiveButton("我知道了，休息一下") { _, _ ->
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
        super.onDestroy()
    }
}
