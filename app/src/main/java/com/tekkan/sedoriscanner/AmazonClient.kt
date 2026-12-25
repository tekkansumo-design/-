package com.tekkan.sedoriscanner

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** group/rank=大カテゴリー、sub/subRank=小カテゴリー */
data class AmazonRank(
    val asin: String,
    val group: String?, val rank: Int?,
    val sub: String?, val subRank: Int?
)

/** Amazon SP-API（Catalog Items 2022-04-01）でランキングを取得。日本のストア専用 */
object AmazonClient {
    private const val MARKETPLACE = "A1VC38T7YXB528"
    private const val ITEMS = "https://sellingpartnerapi-fe.amazon.com/catalog/2022-04-01/items"
    private var token: String? = null
    private var tokenKey = ""
    private var expiresAt = 0L

    @Synchronized
    private fun getToken(id: String, secret: String, refresh: String): String {
        val now = System.currentTimeMillis()
        val key = "$id|$secret|$refresh"
        token?.let { if (key == tokenKey && now < expiresAt) return it }
        val conn = open("https://api.amazon.com/auth/o2/token")
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
        val form = "grant_type=refresh_token&refresh_token=${enc(refresh)}&client_id=${enc(id)}&client_secret=${enc(secret)}"
        conn.outputStream.use { it.write(form.toByteArray()) }
        val (code, body) = read(conn)
        if (code != 200) throw IOException("Amazon認証エラー（HTTP $code）設定の3つのキーを確認")
        val j = JSONObject(body)
        val t = j.getString("access_token")
        token = t
        tokenKey = key
        expiresAt = now + (j.optLong("expires_in", 3600) - 120) * 1000
        return t
    }

    /** 見つからなければ null */
    fun fetchRank(id: String, secret: String, refresh: String, code: String, preferAsin: String?): AmazonRank? {
        val t = getToken(id, secret, refresh)
        for (type in idTypes(code)) {
            val url = "$ITEMS?marketplaceIds=$MARKETPLACE&includedData=salesRanks&identifiersType=$type&identifiers=${enc(code)}"
            pick(JSONObject(get(url, t)), preferAsin)?.let { return it }
        }
        return null
    }

    fun idTypes(code: String): List<String> = when {
        code.length == 10 -> listOf("ASIN")
        code.length == 12 -> listOf("UPC")
        else -> listOf("JAN", "EAN")
    }

    /** 同じJANに複数のASINがあるときは、モノサーチと同じASIN → ランキング上位 の順で選ぶ */
    fun pick(json: JSONObject, preferAsin: String?): AmazonRank? {
        val items = json.optJSONArray("items") ?: return null
        val all = (0 until items.length()).map { parse(items.getJSONObject(it)) }
        val ranked = all.filter { it.rank != null || it.subRank != null }
        return ranked.firstOrNull { it.asin == preferAsin }
            ?: ranked.minByOrNull { it.rank ?: Int.MAX_VALUE }
            ?: all.firstOrNull { it.asin == preferAsin }
            ?: all.firstOrNull()
    }

    private fun parse(item: JSONObject): AmazonRank {
        val arr = item.optJSONArray("salesRanks")
        val sr = arr?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("marketplaceId") == MARKETPLACE }
        }
        val g = sr?.optJSONArray("displayGroupRanks")?.optJSONObject(0)
        val c = sr?.optJSONArray("classificationRanks")?.optJSONObject(0)
        return AmazonRank(item.optString("asin"),
            g?.optString("title"), g?.optInt("rank"), c?.optString("title"), c?.optInt("rank"))
    }

    private fun get(url: String, token: String): String {
        repeat(3) { attempt ->
            val conn = open(url)
            conn.setRequestProperty("x-amz-access-token", token)
            conn.setRequestProperty("Accept", "application/json")
            val (code, body) = read(conn)
            when {
                code == 200 -> return body
                code == 429 && attempt < 2 -> Thread.sleep(1000L * (attempt + 1)) // 上限は毎秒2回
                code == 403 -> throw IOException("Amazon権限エラー（403）アプリのロールを確認")
                else -> throw IOException("Amazon HTTP $code")
            }
        }
        throw IOException("Amazon HTTP 429")
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        setRequestProperty("User-Agent", "SedoriScanner/0.1 (Language=Kotlin)")
    }

    private fun read(conn: HttpURLConnection): Pair<Int, String> {
        val code = conn.responseCode
        val s = if (code in 200..299) conn.inputStream else conn.errorStream
        return code to (s?.bufferedReader()?.use { it.readText() } ?: "")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
