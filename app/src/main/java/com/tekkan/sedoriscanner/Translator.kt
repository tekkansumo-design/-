package com.tekkan.sedoriscanner

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 商品名 → eBay検索用の英語キーワード。
 * Claude APIキーがあれば Claude（CD・ゲーム・DVD・本・グッズ何でも可）、
 * なければ／失敗したら Google翻訳。
 */
object Translator {
    private val cache = HashMap<String, Pair<String, String>>()

    fun toEbayQuery(title: String, category: String?, claudeKey: String): Pair<String, String> {
        val cacheKey = "$category|$title|${claudeKey.isNotBlank()}"
        cache[cacheKey]?.let { return it }
        val result = if (claudeKey.isNotBlank()) {
            try {
                claude(title, category, claudeKey) to "Claude"
            } catch (e: Exception) {
                google(cleanForSearch(title)) to "Google"
            }
        } else {
            google(cleanForSearch(title)) to "Google"
        }
        cache[cacheKey] = result
        return result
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
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IOException("Claude HTTP $code")
        val out = JSONObject(text).getJSONArray("content").getJSONObject(0).getString("text")
            .lines().first().trim().trim('"', '「', '」')
        if (out.isBlank()) throw IOException("empty")
        return out.take(80)
    }

    private fun google(text: String): String {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&tl=en&dt=t&q=" +
            URLEncoder.encode(text, "UTF-8")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val parts = JSONArray(body).getJSONArray(0)
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONArray(i).optString(0))
        return sb.toString().trim()
    }

    /** 括弧書き（初回限定盤など）を外して短くする */
    fun cleanForSearch(title: String): String =
        title.replace(Regex("[\\[［(（【].*?[\\]］)）】]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
}
