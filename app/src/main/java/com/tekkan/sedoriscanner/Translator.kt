package com.tekkan.sedoriscanner

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 商品名 → eBay検索用の英語キーワード。公開されている無料APIだけを使う。
 *  1. Wikipedia API：日本語記事の英語版題名（作品名・アーティスト名に強い）
 *  2. MyMemory翻訳API：無料枠（1日あたりの上限あり）
 * Claude APIキーが設定されているときだけ、最初にClaudeを使う（有料・任意）。
 */
object Translator {
    private const val UA = "SedoriScanner/0.1 (personal Android app)"
    private val JP = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff]")
    private val cache = HashMap<String, Pair<String, String>>()
    @Volatile var lastError: String? = null

    fun toEbayQuery(title: String, category: String?, claudeKey: String): Pair<String, String> {
        val cacheKey = "$category|$title|${claudeKey.isNotBlank()}"
        cache[cacheKey]?.let { return it }
        lastError = null
        if (claudeKey.isNotBlank()) {
            try {
                val r = claude(title, category, claudeKey) to "Claude"
                cache[cacheKey] = r
                return r
            } catch (e: Exception) { lastError = "Claude: ${e.message}" }
        }
        // 「作品名 - アーティスト」のように区切ってパーツごとに英語化
        val parts = cleanForSearch(title).split(" - ", " / ", "／").map { it.trim() }.filter { it.isNotEmpty() }
        val used = linkedSetOf<String>()
        val out = parts.map { part ->
            if (!JP.containsMatchIn(part)) return@map part
            val (en, by) = translatePart(part)
            if (by != null) used += by
            en
        }
        val query = out.joinToString(" ").replace(Regex("\\s+"), " ").trim().take(80)
        val r = query to (if (used.isEmpty()) "未翻訳" else used.joinToString("+"))
        if (used.isNotEmpty()) cache[cacheKey] = r
        return r
    }

    private fun translatePart(text: String): Pair<String, String?> {
        val tries: List<Pair<String, () -> String?>> = listOf(
            "Wikipedia" to { wikipedia(text) },
            "MyMemory" to { myMemory(text) },
        )
        for ((name, f) in tries) {
            try {
                val r = f()?.trim()
                if (!r.isNullOrBlank() && !JP.containsMatchIn(r)) return r to name
            } catch (e: Exception) {
                lastError = "$name: ${e.message}"
            }
        }
        return text to null
    }

    private fun wikipedia(text: String): String? {
        val url = "https://ja.wikipedia.org/w/api.php?action=query&format=json&redirects=1" +
            "&prop=langlinks&lllang=en&titles=" + enc(text)
        val pages = JSONObject(httpGet(url)).optJSONObject("query")?.optJSONObject("pages") ?: return null
        val it = pages.keys()
        while (it.hasNext()) {
            val links = pages.getJSONObject(it.next()).optJSONArray("langlinks") ?: continue
            val en = links.optJSONObject(0)?.optString("*") ?: continue
            return en.replace(Regex("\\s*\\([^)]*\\)$"), "") // 「(album)」などを外す
        }
        return null
    }

    private fun myMemory(text: String): String? {
        val url = "https://api.mymemory.translated.net/get?langpair=ja%7Cen&q=" + enc(text)
        val t = JSONObject(httpGet(url)).optJSONObject("responseData")?.optString("translatedText")
        if (t == null || t.contains("MYMEMORY WARNING", true)) throw IOException("無料枠の上限")
        return t
    }

    private fun claude(title: String, category: String?, key: String): String {
        val prompt = """
            次の日本の商品を eBay.com で探すための英語の検索キーワードを作ってください。
            - アーティスト名・作者名・メーカー名は公式の英語/ローマ字表記
            - 作品名は公式英題があればそれ、なければローマ字か自然な英訳
            - ゲームは機種名を入れる（例: Nintendo Switch, PS2, Game Boy）
            - DVD/Blu-rayは DVD / Blu-ray を入れる
            - 初回限定盤・帯付き などの版の説明や、価格・状態の語は入れない
            - 出力はキーワードだけを1行、60文字以内。説明や引用符は付けない
            種類: ${category ?: "不明"}
            商品名: $title
        """.trimIndent()
        val body = JSONObject()
            .put("model", "claude-haiku-5-5")
            .put("max_tokens", 100)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val conn = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("x-api-key", key)
        conn.setRequestProperty("anthropic-version", "2023-06-01")
        conn.setRequestProperty("content-type", "application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val out = JSONObject(readBody(conn)).getJSONArray("content").getJSONObject(0).getString("text")
            .lines().first().trim().trim('"', '「', '」')
        if (out.isBlank()) throw IOException("empty")
        return out.take(80)
    }

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.setRequestProperty("User-Agent", UA)
        return readBody(conn)
    }

    private fun readBody(c: HttpURLConnection): String {
        val code = c.responseCode
        val s = (if (code in 200..299) c.inputStream else c.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IOException("HTTP $code")
        return s
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** 括弧書き（初回限定盤など）を外して短くする */
    fun cleanForSearch(title: String): String =
        title.replace(Regex("[\\[［(（【].*?[\\]］)）】]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
}
