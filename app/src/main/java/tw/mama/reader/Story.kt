package tw.mama.reader

import android.net.Uri
import org.jsoup.Jsoup

data class Story(val id: String, val page: Int) {
    val url get() = "https://www.celebuzzz.com/article/$id" + if (page == 1) "" else "?page=$page"

    data class Text(val title: String, val body: String, val more: Boolean)

    fun load(): Text {
        val response = Jsoup.connect(url).timeout(18000).maxBodySize(4000000)
            .followRedirects(false).execute()
        check(response.statusCode() == 200)
        val doc = response.parse()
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
            if (!matches(uri)) return null
            val id = Regex("/article/([0-9]+)/?").matchEntire(uri.path.orEmpty())?.groupValues?.get(1) ?: return null
            return Story(id, uri.getQueryParameter("page")?.toIntOrNull()?.coerceIn(1, 10000) ?: 1)
        }
    }
}
