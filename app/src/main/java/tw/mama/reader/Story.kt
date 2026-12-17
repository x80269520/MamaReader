package tw.mama.reader

import android.net.Uri
import org.jsoup.Jsoup

data class Story(val id: String, val page: Int) {
    val local get() = id.startsWith("clip-")
    val url get() = if (local) "reader://text/$id" else "https://www.celebuzzz.com/article/$id" + if (page == 1) "" else "?page=$page"

    data class Text(val title: String, val body: String, val more: Boolean)

    fun load(): Text {
        val doc = if (id == "0") {
            // Reserved offline sample for exercising the same parser and native reader.
            Jsoup.parse("""
                <main><h1>離線閱讀測試</h1>
                <script>window.onscroll=function(){location.href='https://shop.invalid/'}</script>
                <div style="position:fixed;bottom:0">浮動廣告</div>
                <div class="whitespace-pre-line" onclick="location.href='https://shop.invalid/'">
                <iframe src="https://shop.invalid/"></iframe>
                <video autoplay src="https://shop.invalid/ad"></video>
                <script>location.href='https://shop.invalid/'</script>
                ${"第${page}頁，午後的陽光照在院子裡，小貓正睡得香甜。\n".repeat(110)}
                </div>
                ${if (page == 1) "<button>下一頁</button>" else ""}
                </main>
            """)
        } else {
            val response = Jsoup.connect(url).timeout(18000).maxBodySize(4000000)
                .followRedirects(false).execute()
            check(response.statusCode() == 200)
            response.parse()
        }
        doc.select("script,style,iframe,video,ins,object,embed,noscript,form,svg,[hidden]").remove()
        val body = doc.select("main .whitespace-pre-line")
            .map { it.wholeText().trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        check(body.isNotBlank())
        val more = doc.select("main button:not([disabled])").any { it.text().trim() == "下一頁" }
        return Text(doc.selectFirst("main h1")?.text() ?: "小說", body, more)
    }

    companion object {
        fun matches(uri: Uri): Boolean {
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
            return host == "celebuzzz.com" || host.endsWith(".celebuzzz.com")
        }

        fun parse(uri: Uri): Story? {
            if (uri.scheme == "reader" && uri.host == "text") {
                val id = uri.lastPathSegment ?: return null
                return if (id.matches(Regex("clip-[0-9a-f-]{36}"))) Story(id, 1) else null
            }
            if (!matches(uri)) return null
            val id = Regex("/article/([0-9]+)/?").matchEntire(uri.path.orEmpty())?.groupValues?.get(1) ?: return null
            return Story(id, uri.getQueryParameter("page")?.toIntOrNull()?.coerceIn(1, 10000) ?: 1)
        }
    }
}
