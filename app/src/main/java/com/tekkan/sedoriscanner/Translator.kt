package com.tekkan.sedoriscanner

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 商品名を英語に訳す（Google翻訳の無料エンドポイント・キー不要） */
object Translator {
    private val cache = HashMap<String, String>()

    fun toEnglish(text: String): String {
        cache[text]?.let { return it }
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&tl=en&dt=t&q=" +
            URLEncoder.encode(text, "UTF-8")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val parts = JSONArray(body).getJSONArray(0)
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONArray(i).optString(0))
        val en = sb.toString().trim()
        cache[text] = en
        return en
    }

    /** eBay検索向けに整える：括弧書き（初回限定盤など）を外して短くする */
    fun cleanForSearch(title: String): String =
        title.replace(Regex("[\\[［(（【].*?[\\]］)）】]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
}
