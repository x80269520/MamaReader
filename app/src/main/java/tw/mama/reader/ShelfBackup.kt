package tw.mama.reader

import android.net.Uri
import org.json.JSONObject

object ShelfBackup {
    fun parse(json: String): List<JSONObject> {
        val root = JSONObject(json)
        require(root.getString("format") == "MamaReader/1")
        val rows = root.getJSONArray("books")
        require(rows.length() <= 5000)
        return List(rows.length()) { i ->
            val item = rows.getJSONObject(i)
            val url = item.getString("url")
            val uri = Uri.parse(url)
            require(uri.scheme in listOf("https","http") && !uri.host.isNullOrBlank() && uri.userInfo == null)
            val name = item.getString("title").trim()
            require(name.isNotEmpty() && !name.contains("://"))
            val clean = JSONObject().put("title",name).put("url",url)
            Story.parse(uri)?.let { clean.put("id",it.id) }
            listOf("line","offset","y").forEach { if (item.has(it)) clean.put(it,item.getInt(it).coerceAtLeast(0)) }
            item.optJSONObject("position")?.let { pos ->
                pos.remove("links")
                pos.put("chapter",pos.optString("chapter").take(48).substringBefore("://"))
                clean.put("position",pos)
            }
            clean
        }
    }
}
