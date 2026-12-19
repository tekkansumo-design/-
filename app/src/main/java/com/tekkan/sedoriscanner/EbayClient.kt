package com.tekkan.sedoriscanner

import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class EbaySummary(
    val total: Int, val count: Int, val minUsd: Double?, val medianUsd: Double?,
    val p25Usd: Double? = null,
    val topTitles: List<String> = emptyList()
)

/** eBay Browse API（出品中の商品）。売れた相場はリンクから確認する。 */
object EbayClient {
    private var token: String? = null
    private var expiresAt = 0L

    @Synchronized
    private fun getToken(id: String, secret: String): String {
        val now = System.currentTimeMillis()
        token?.let { if (now < expiresAt) return it }
        val conn = URL("https://api.ebay.com/identity/v1/oauth2/token").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        val basic = Base64.encodeToString("$id:$secret".toByteArray(), Base64.NO_WRAP)
        conn.setRequestProperty("Authorization", "Basic $basic")
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val form = "grant_type=client_credentials&scope=" + enc("https://api.ebay.com/oauth/api_scope")
        conn.outputStream.use { it.write(form.toByteArray()) }
        val j = JSONObject(readBody(conn))
        val t = j.getString("access_token")
        expiresAt = now + (j.optLong("expires_in", 7200) - 300) * 1000
        token = t
        return t
    }

    private const val BASE = "https://api.ebay.com/buy/browse/v1/item_summary/search?limit=50&"

    /** JANコード検索（gtin → 見つからなければキーワードとしてJAN） */
    fun searchByCode(id: String, secret: String, code: String): EbaySummary {
        val t = getToken(id, secret)
        var j = get(BASE + "gtin=" + enc(code), t)
        if (j.optInt("total", 0) == 0) j = get(BASE + "q=" + enc(code), t)
        return summarize(j)
    }

    /**
     * 画像検索（search_by_image）。categoryId で eBay のカテゴリーを絞る。
     */
    fun searchByImage(id: String, secret: String, image: ByteArray, categoryId: String?): EbaySummary {
        val t = getToken(id, secret)
        var url = "https://api.ebay.com/buy/browse/v1/item_summary/search_by_image?limit=50"
        if (categoryId != null) url += "&category_ids=$categoryId"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Authorization", "Bearer $t")
        conn.setRequestProperty("X-EBAY-C-MARKETPLACE-ID", "EBAY_US")
        conn.setRequestProperty("Content-Type", "application/json")
        val body = JSONObject().put("image", Base64.encodeToString(image, Base64.NO_WRAP))
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        return summarize(JSONObject(readBody(conn)))
    }

    /** モノサーチの「種類」→ eBayの大カテゴリー */
    fun categoryFor(mnCategory: String?): String? = when {
        mnCategory == null -> null
        mnCategory.contains("音楽") -> "11233"      // Music
        mnCategory.contains("ゲーム") -> "1249"     // Video Games & Consoles
        mnCategory.contains("DVD") || mnCategory.contains("ビデオ") || mnCategory.contains("Blu") -> "11232" // Movies & TV
        mnCategory.contains("本") || mnCategory.contains("書籍") || mnCategory.contains("コミック") -> "267" // Books
        else -> null
    }

    /** 英語タイトルのキーワード検索 */
    fun searchByKeyword(id: String, secret: String, keyword: String): EbaySummary {
        val t = getToken(id, secret)
        return summarize(get(BASE + "q=" + enc(keyword), t))
    }

    private fun summarize(j: JSONObject): EbaySummary {
        val arr = j.optJSONArray("itemSummaries")
        val prices = mutableListOf<Double>()
        val titles = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (titles.size < 3) arr.getJSONObject(i).optString("title").takeIf { it.isNotBlank() }?.let { titles += it }
                val price = arr.getJSONObject(i).optJSONObject("price") ?: continue
                if (price.optString("currency") != "USD") continue
                price.optString("value").toDoubleOrNull()?.let { prices += it }
            }
        }
        prices.sort()
        val median = if (prices.isEmpty()) null else prices[prices.size / 2]
        val p25 = if (prices.isEmpty()) null else prices[prices.size / 4]
        return EbaySummary(j.optInt("total", 0), prices.size, prices.firstOrNull(), median, p25, titles)
    }

    private fun get(url: String, token: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("X-EBAY-C-MARKETPLACE-ID", "EBAY_US")
        return JSONObject(readBody(conn))
    }

    private fun readBody(c: HttpURLConnection): String {
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val s = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IOException("eBay HTTP $code: ${s.take(150)}")
        return s
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
