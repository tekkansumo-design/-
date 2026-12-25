package com.tekkan.sedoriscanner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** スキャン1件分 */
data class ScanItem(
    val code: String,
    val res: MnResult,
    val used: Boolean,
    val cost: Int?,
    val time: Long,
    val ebay: EbaySummary? = null,   // eBay画像検索の結果
    val ebayStatus: String? = null,  // null=検索中 / "ok" / エラー内容
    val amazon: AmazonRank? = null,
    val amazonStatus: String? = null // null=未取得 / "ok" / エラー内容
)

/** スキャンリストをアプリ内のファイルに保存・読込 */
object ItemStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "scans.json")

    fun load(ctx: Context): MutableList<ScanItem> {
        val f = file(ctx)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText())
            MutableList(arr.length()) { fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun save(ctx: Context, items: List<ScanItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(toJson(it)) }
        file(ctx).writeText(arr.toString())
    }

    private fun offersToJson(list: List<ShopOffer>) = JSONArray().also { a ->
        list.forEach {
            a.put(JSONObject().put("site", it.site).put("sellers", it.sellers ?: JSONObject.NULL)
                .put("price", it.price).put("shipping", it.shipping))
        }
    }

    private fun offersFromJson(a: JSONArray?): List<ShopOffer> {
        if (a == null) return emptyList()
        return List(a.length()) {
            val o = a.getJSONObject(it)
            ShopOffer(o.getString("site"), if (o.isNull("sellers")) null else o.getInt("sellers"),
                o.getInt("price"), o.optString("shipping"))
        }
    }

    private fun JSONObject.optStr(k: String): String? = if (isNull(k) || !has(k)) null else getString(k)

    private fun toJson(i: ScanItem): JSONObject {
        val r = i.res
        return JSONObject()
            .put("code", i.code).put("used", i.used).put("cost", i.cost ?: JSONObject.NULL).put("time", i.time)
            .put("title", r.title).put("asin", r.asin ?: JSONObject.NULL).put("jan", r.jan ?: JSONObject.NULL)
            .put("rank", r.rank ?: JSONObject.NULL).put("category", r.category ?: JSONObject.NULL)
            .put("imageUrl", r.imageUrl ?: JSONObject.NULL).put("complete", r.complete)
            .put("newOffers", offersToJson(r.newOffers)).put("usedOffers", offersToJson(r.usedOffers))
            .put("ebayStatus", i.ebayStatus ?: JSONObject.NULL)
            .put("amazonStatus", i.amazonStatus ?: JSONObject.NULL)
            .put("amazon", i.amazon?.let { a ->
                JSONObject().put("asin", a.asin)
                    .put("group", a.group ?: JSONObject.NULL).put("rank", a.rank ?: JSONObject.NULL)
                    .put("sub", a.sub ?: JSONObject.NULL).put("subRank", a.subRank ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
            .put("ebay", i.ebay?.let { e ->
                JSONObject().put("total", e.total).put("count", e.count)
                    .put("min", e.minUsd ?: JSONObject.NULL).put("median", e.medianUsd ?: JSONObject.NULL)
                    .put("p25", e.p25Usd ?: JSONObject.NULL).put("titles", JSONArray(e.topTitles))
            } ?: JSONObject.NULL)
    }

    private fun JSONObject.optD(k: String): Double? = if (isNull(k) || !has(k)) null else getDouble(k)

    private fun fromJson(o: JSONObject): ScanItem {
        val res = MnResult(
            title = o.optString("title"),
            asin = o.optStr("asin"),
            jan = o.optStr("jan"),
            rank = if (o.isNull("rank")) null else o.optInt("rank"),
            category = o.optStr("category"),
            imageUrl = o.optStr("imageUrl"),
            newOffers = offersFromJson(o.optJSONArray("newOffers")),
            usedOffers = offersFromJson(o.optJSONArray("usedOffers")),
            complete = o.optBoolean("complete")
        )
        val ebay = o.optJSONObject("ebay")?.let { e ->
            val t = e.optJSONArray("titles")
            EbaySummary(e.optInt("total"), e.optInt("count"), e.optD("min"), e.optD("median"), e.optD("p25"),
                if (t == null) emptyList() else List(t.length()) { t.getString(it) })
        }
        // 検索途中で終了していた場合は「中断」扱い
        val status = o.optStr("ebayStatus") ?: if (ebay != null) "ok" else "中断"
        val amazon = o.optJSONObject("amazon")?.let { a ->
            AmazonRank(a.optString("asin"), a.optStr("group"), if (a.isNull("rank")) null else a.optInt("rank"),
                a.optStr("sub"), if (a.isNull("subRank")) null else a.optInt("subRank"))
        }
        return ScanItem(o.getString("code"), res, o.optBoolean("used", true),
            if (o.isNull("cost")) null else o.optInt("cost"), o.optLong("time"), ebay, status,
            amazon, o.optStr("amazonStatus"))
    }
}
